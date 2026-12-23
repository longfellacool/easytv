/*
 * Easy TV — sign in with a Stremio account to bring its add-ons into Movies & TV Shows.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.addons

import android.content.Context
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * A Stremio account, through Stremio's own public API (api.strem.io), the same one Stremio's
 * apps use. Only the session key Stremio hands back is kept on this device, never the password.
 */
class StremioAccount(context: Context, http: OkHttpClient) {
    private val prefs = context.getSharedPreferences("easytv_stremio", Context.MODE_PRIVATE)
    private val client = http.newBuilder().callTimeout(30, TimeUnit.SECONDS).build()

    /** The signed-in email, or null. */
    val email: String? get() = prefs.getString("email", null)?.takeIf { authKey != null }
    private val authKey: String? get() = prefs.getString("auth_key", null)

    /** Returns null on success, or a message to show. */
    fun signIn(email: String, password: String): String? {
        val result = call("login", mapOf("type" to "Login", "email" to email.trim(), "password" to password, "facebook" to false))
            .getOrElse { return it.message }
        val key = (result["authKey"] as? JsonPrimitive)?.contentOrNull ?: return "Stremio didn't accept that sign-in."
        val shown = ((result["user"] as? JsonObject)?.get("email") as? JsonPrimitive)?.contentOrNull ?: email.trim()
        prefs.edit().putString("auth_key", key).putString("email", shown).apply()
        return null
    }

    /** The add-ons on the account, as (manifest link, manifest text). */
    fun addons(): Result<List<Pair<String, String>>> {
        val key = authKey ?: return Result.failure(IllegalStateException("Not signed in to Stremio."))
        val result = call("addonCollectionGet", mapOf("type" to "AddonCollectionGet", "authKey" to key, "update" to true))
            .getOrElse { return Result.failure(it) }
        val list = (result["addons"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val url = (o["transportUrl"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val manifest = o["manifest"] as? JsonObject ?: return@mapNotNull null
            // Stremio's "Local files" add-on only runs inside Stremio on a computer.
            if (url.contains("127.0.0.1") || url.contains("localhost")) return@mapNotNull null
            url to manifest.toString()
        }
        return Result.success(list)
    }

    fun signOut() {
        val key = authKey
        prefs.edit().clear().apply()
        if (key != null) runCatching { call("logout", mapOf("type" to "Logout", "authKey" to key)) }
    }

    private fun call(method: String, body: Map<String, Any>): Result<JsonObject> = runCatching {
        val json = JsonObject(
            body.mapValues { (_, v) ->
                when (v) {
                    is Boolean -> JsonPrimitive(v)
                    is Number -> JsonPrimitive(v)
                    else -> JsonPrimitive(v.toString())
                }
            },
        )
        val request = Request.Builder()
            .url("https://api.strem.io/api/$method")
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val text = try {
            client.newCall(request).execute().use { it.body?.string().orEmpty() }
        } catch (e: Exception) {
            throw IllegalStateException("Couldn't reach Stremio. Check the internet connection and try again.", e)
        }
        val root = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull()
            ?: throw IllegalStateException("Stremio sent back something unexpected. Try again in a moment.")
        (root["error"] as? JsonObject)?.let { err ->
            val msg = (err["message"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            throw IllegalStateException(
                when {
                    msg.contains("password", true) || msg.contains("user not found", true) || msg.contains("wrong", true) ->
                        "That email or password isn't right."
                    msg.contains("session", true) -> "Your Stremio sign-in has expired. Please sign in again."
                    msg.isNotBlank() -> "Stremio says: $msg"
                    else -> "Stremio didn't accept that."
                },
            )
        }
        root["result"] as? JsonObject ?: throw IllegalStateException("Stremio sent back something unexpected.")
    }
}
