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
            throw FriendlyException(
                "The username or password is not right. Please check them and try again.",
                detail = "auth=0",
                retryable = false,
            )
        }
        // Only a status that really means "no service" stops sign-in. Panels also say "Active",
        // "Trial", "Enabled" and other things for working accounts.
        val status = user["status"].str
        if (status != null && status.lowercase() in setOf("expired", "banned", "disabled", "inactive", "suspended")) {
            throw FriendlyException(
                "Your TV service account is not active (it says \"$status\"). Please contact your TV provider.",
                detail = "status=$status",
                retryable = false,
            )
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
        val items = getJson(login, "get_live_streams").list
        val route = routeFor(login)
        items.mapNotNull { el ->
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
                // The address and app name that worked for this provider are used for playback too.
                streamUrl = "${route.base}/live/${login.username}/${login.password}/$streamId.ts|User-Agent=${route.userAgent}",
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

    /** An address and app name ("User-Agent") the provider answered. */
    data class Route(val base: String, val userAgent: String)

    /** What worked last time for each provider, so later requests go straight there. */
    private val working = java.util.concurrent.ConcurrentHashMap<String, Route>()

    fun routeFor(login: Login.Account): Route =
        working[login.server] ?: Route(normaliseServer(login.server), USER_AGENTS.first())

    /**
     * Asks the provider's API, trying the ways IPTV panels commonly need before giving up:
     *  - several app names, because many panels (and Cloudflare in front of them) turn away apps
     *    they don't recognise with "403" or a web page instead of data;
     *  - plain http:// when https:// fails (broken certificates are common on panels);
     *  - the bare host when the address had a path the panel doesn't serve.
     * The first combination that answers is remembered.
     */
    private fun getJson(
        login: Login.Account,
        action: String?,
        extra: (HttpUrl.Builder) -> Unit = {},
    ): JsonElement {
        val known = working[login.server]
        val attempts = buildList {
            if (known != null) add(known)
            for (base in candidateBases(login.server)) for (ua in USER_AGENTS) add(Route(base, ua))
        }.distinct()

        var lastProblem: FriendlyException? = null
        val unreachable = HashSet<String>()
        for (route in attempts) {
            if (route.base in unreachable) continue
            try {
                val result = fetch(route, login, action, extra)
                working[login.server] = route
                return result
            } catch (e: Unreachable) {
                unreachable += route.base // another app name won't help a connection that failed
                lastProblem = e.problem
            } catch (e: Refused) {
                lastProblem = e.problem
            }
        }
        throw lastProblem ?: FriendlyException("Could not reach the TV service.", detail = "no address to try")
    }

    private class Unreachable(val problem: FriendlyException) : Exception()
    private class Refused(val problem: FriendlyException) : Exception()

    private fun fetch(route: Route, login: Login.Account, action: String?, extra: (HttpUrl.Builder) -> Unit): JsonElement {
        val url = "${route.base}/player_api.php".toHttpUrlOrNull()
            ?: throw Refused(FriendlyException("The server address doesn't look right. It usually starts with http://", detail = "bad url: ${route.base}", retryable = false))
        val builder = url.newBuilder()
            .addQueryParameter("username", login.username)
            .addQueryParameter("password", login.password)
        if (action != null) builder.addQueryParameter("action", action)
        extra(builder)

        val request = Request.Builder()
            .url(builder.build())
            .header("User-Agent", route.userAgent)
            .header("Accept", "application/json, */*")
            .build()
        val text = try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw Refused(FriendlyException(describe(response.code), detail = "HTTP ${response.code} from ${route.base} (${route.userAgent})"))
                }
                response.body?.string().orEmpty()
            }
        } catch (e: Refused) {
            throw e
        } catch (e: IOException) {
            throw Unreachable(
                FriendlyException(
                    "Could not reach the TV service. Please check the internet is working and the server address is right.",
                    e,
                    detail = "${e.javaClass.simpleName}: ${e.message.orEmpty().take(120)} (${route.base})",
                ),
            )
        }
        if (text.isBlank()) throw Refused(FriendlyException("The TV service sent back nothing. Please try again in a minute.", detail = "empty reply from ${route.base}"))
        return try {
            json.parseToJsonElement(text.trimStart('\uFEFF'))
        } catch (e: Exception) {
            throw Refused(
                FriendlyException(
                    "The TV service answered with a web page instead of channel data. It may be blocking this app, or the address may be wrong.",
                    e,
                    detail = "not JSON from ${route.base} (${route.userAgent}): ${text.take(60).replace('\n', ' ')}",
                ),
            )
        }
    }

    private fun describe(code: Int) = when (code) {
        401, 403 -> "The TV service refused the connection (code $code). The username or password may be wrong, or the service may be blocking this app."
        404 -> "The server address doesn't seem to be right. Please check it with your TV provider."
        429 -> "The TV service says too many requests. Please wait a minute and try again."
        in 500..599 -> "The TV service is having problems right now (code $code). Please try again later."
        else -> "The TV service had a problem (code $code). Please try again."
    }

    /** The address as typed (path kept), then plain http, then the bare host. */
    private fun candidateBases(raw: String): List<String> {
        val first = normaliseServer(raw)
        val parsed = first.toHttpUrlOrNull() ?: return listOf(first)
        val port = if (parsed.port == HttpUrl.defaultPort(parsed.scheme)) "" else ":${parsed.port}"
        val path = parsed.encodedPath.trimEnd('/')
        return buildList {
            add(first)
            if (parsed.isHttps) add("http://${parsed.host}${if (parsed.port == 443) "" else port}$path")
            if (path.isNotEmpty()) add("${parsed.scheme}://${parsed.host}$port")
        }.distinct()
    }

    private fun decode(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val decoded = runCatching { String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8) }.getOrNull()
        // If it wasn't really base64, the decode produces junk; fall back to the raw text.
        val text = if (decoded != null && decoded.isNotBlank() && decoded.none { it == '�' }) decoded else raw
        return text.trim().takeIf { it.isNotEmpty() }
    }

    companion object {
        /** Used for requests that aren't to the provider (add-ons, scores, updates). */
        const val USER_AGENT = "EasyTV/1.0 (Android)"

        /** App names tried with the provider, in order. Widely accepted IPTV players first. */
        val USER_AGENTS = listOf(
            "IPTVSmartersPlayer",
            "VLC/3.0.20 LibVLC/3.0.20",
            "okhttp/4.12.0",
            USER_AGENT,
        )

        /**
         * Makes what the viewer typed into a usable address: adds http:// if it was left off and
         * drops a pasted API link's end ("/player_api.php?…", "/get.php?…"), but keeps any other
         * path, which some providers need.
         */
        fun normaliseServer(raw: String): String {
            var s = raw.trim().substringBefore('?').trimEnd('/')
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
            for (end in listOf("/player_api.php", "/get.php", "/xmltv.php", "/panel_api.php", "/c")) {
                if (s.endsWith(end, ignoreCase = true)) s = s.dropLast(end.length)
            }
            val parsed = s.trimEnd('/').toHttpUrlOrNull() ?: return s
            val port = if (parsed.port == HttpUrl.defaultPort(parsed.scheme)) "" else ":${parsed.port}"
            val path = parsed.encodedPath.trimEnd('/')
            return "${parsed.scheme}://${parsed.host}$port$path"
        }
    }
}

// Defensive JSON readers: never throw, return null for anything odd.
private val JsonElement?.str: String?
    get() = (this as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
private val JsonElement?.int: Int? get() = str?.substringBefore('.')?.toIntOrNull()
private val JsonElement?.long: Long? get() = str?.substringBefore('.')?.toLongOrNull()
private val JsonElement.list: List<JsonElement> get() = (this as? JsonArray)?.toList() ?: emptyList()
