/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.data

import android.util.Base64
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Talks to an "Xtream Codes" provider (server + username + password).
 *
 * Adapted from OpenTV's XtreamApi, cut down to live TV only. Like the original it reads the
 * JSON defensively: providers return the same field as a number, a quoted number, an empty
 * string or nothing at all, and one odd field must never cost the viewer their channel list.
 */
class AccountApi(private val http: OkHttpClient) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Checks the username and password. Throws [FriendlyException] with a plain-English reason. */
    suspend fun signIn(login: Login.Account) = withContext(Dispatchers.IO) {
        val body = getJson(login, action = null) as? JsonObject
            ?: throw FriendlyException("The TV service did not answer properly. Please check the server address.")
        val user = body["user_info"] as? JsonObject
            ?: throw FriendlyException("The TV service did not answer properly. Please check the server address.")
        if (user["auth"].int == 0) {
            throw FriendlyException("The username or password is not right. Please check them and try again.")
        }
        val status = user["status"].str
        if (status != null && !status.equals("Active", ignoreCase = true)) {
            throw FriendlyException("Your TV service account is not active (it says \"$status\"). Please contact your TV provider.")
        }
    }

    suspend fun categories(login: Login.Account): List<Category> = withContext(Dispatchers.IO) {
        getJson(login, "get_live_categories").list.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o["category_id"].str ?: return@mapNotNull null
            Category(id = id, name = o["category_name"].str ?: id)
        }
    }

    suspend fun channels(login: Login.Account): List<Channel> = withContext(Dispatchers.IO) {
        var counter = 0
        getJson(login, "get_live_streams").list.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val streamId = o["stream_id"].str ?: return@mapNotNull null
            val name = o["name"].str ?: return@mapNotNull null
            counter++
            Channel(
                id = "x:$streamId",
                number = o["num"].int ?: counter,
                name = name.trim(),
                categoryId = o["category_id"].str,
                logoUrl = o["stream_icon"].str?.takeIf { it.startsWith("http") },
                streamUrl = "${base(login)}/live/${login.username}/${login.password}/$streamId.ts",
                guideId = o["epg_channel_id"].str,
                accountStreamId = streamId,
            )
        }.sortedBy { it.number }
    }

    /**
     * The coming programmes for one channel, from the provider's per-channel guide
     * (`get_short_epg`). No huge guide file to download on a slow TV box. Titles come back
     * base64-encoded on most providers.
     */
    suspend fun programmes(login: Login.Account, streamId: String, limit: Int = 30): List<Programme> =
        withContext(Dispatchers.IO) {
            val body = runCatching {
                getJson(login, "get_short_epg") {
                    it.addQueryParameter("stream_id", streamId)
                    it.addQueryParameter("limit", limit.toString())
                }
            }.getOrNull() as? JsonObject ?: return@withContext emptyList()

            val now = System.currentTimeMillis()
            (body["epg_listings"] as? JsonArray).orEmpty().mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val start = o["start_timestamp"].long?.times(1000) ?: return@mapNotNull null
                val end = o["stop_timestamp"].long?.times(1000) ?: return@mapNotNull null
                if (end <= start) return@mapNotNull null
                Programme(
                    title = decode(o["title"].str) ?: return@mapNotNull null,
                    description = decode(o["description"].str),
                    startMillis = start,
                    endMillis = end,
                )
            }.filter { it.endMillis > now }.sortedBy { it.startMillis }.distinctBy { it.startMillis }
        }

    // ---- Plumbing ----------------------------------------------------------------------------

    private fun base(login: Login.Account): String = normaliseServer(login.server)

    private fun getJson(
        login: Login.Account,
        action: String?,
        extra: (HttpUrl.Builder) -> Unit = {},
    ): JsonElement {
        val url = base(login).toHttpUrlOrNull()
            ?: throw FriendlyException("The server address doesn't look right. It usually starts with http://")
        val builder = url.newBuilder()
            .encodedPath("/player_api.php")
            .addQueryParameter("username", login.username)
            .addQueryParameter("password", login.password)
        if (action != null) builder.addQueryParameter("action", action)
        extra(builder)

        val request = Request.Builder().url(builder.build()).header("User-Agent", USER_AGENT).build()
        val text = try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw FriendlyException(describe(response.code))
                response.body?.string().orEmpty()
            }
        } catch (e: FriendlyException) {
            throw e
        } catch (e: IOException) {
            throw FriendlyException(
                "Could not reach the TV service. Please check the internet is working and the server address is right.",
                e,
            )
        }
        if (text.isBlank()) throw FriendlyException("The TV service sent back nothing. Please try again in a minute.")
        return try {
            json.parseToJsonElement(text)
        } catch (e: Exception) {
            throw FriendlyException("The server address doesn't seem to be a TV service. Please check it.", e)
        }
    }

    private fun describe(code: Int) = when (code) {
        401, 403 -> "The username or password is not right. Please check them and try again."
        404 -> "The server address doesn't seem to be right. Please check it with your TV provider."
        in 500..599 -> "The TV service is having problems right now. Please try again later."
        else -> "The TV service had a problem (code $code). Please try again."
    }

    private fun decode(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val decoded = runCatching { String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8) }.getOrNull()
        // If it wasn't really base64, the decode produces junk; fall back to the raw text.
        val text = if (decoded != null && decoded.isNotBlank() && decoded.none { it == '�' }) decoded else raw
        return text.trim().takeIf { it.isNotEmpty() }
    }

    companion object {
        const val USER_AGENT = "EasyTV/1.0"

        /**
         * Makes what the viewer typed into a usable address: adds http:// if it was left off,
         * and drops anything after the port (people often paste the whole player_api link).
         */
        fun normaliseServer(raw: String): String {
            var s = raw.trim().trimEnd('/')
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
            val parsed = s.toHttpUrlOrNull() ?: return s
            val port = if (parsed.port == HttpUrl.defaultPort(parsed.scheme)) "" else ":${parsed.port}"
            return "${parsed.scheme}://${parsed.host}$port"
        }
    }
}

// Defensive JSON readers: never throw, return null for anything odd.
private val JsonElement?.str: String?
    get() = (this as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
private val JsonElement?.int: Int? get() = str?.substringBefore('.')?.toIntOrNull()
private val JsonElement?.long: Long? get() = str?.substringBefore('.')?.toLongOrNull()
private val JsonElement.list: List<JsonElement> get() = (this as? JsonArray)?.toList() ?: emptyList()
