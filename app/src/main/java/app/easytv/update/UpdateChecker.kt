/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.update

import app.easytv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Asks GitHub whether a newer Easy TV has been published (adapted from OpenTV's UpdateChecker).
 *
 * Each online build is released as `v<number>`, and the same number is the app's versionCode,
 * so "newer" simply means a bigger number. Any problem (no internet, GitHub busy) quietly
 * means "no update": checking must never get in the way of watching TV.
 */
class UpdateChecker(private val http: OkHttpClient) {

    data class Update(val build: Int, val apkUrl: String, val sizeBytes: Long, val notes: String)

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun check(): Update? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "EasyTV")
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val release = json.parseToJsonElement(response.body?.string().orEmpty()) as? JsonObject
                    ?: return@runCatching null
                if (release["draft"].text == "true" || release["prerelease"].text == "true") return@runCatching null

                val build = release["tag_name"].text?.trimStart('v', 'V')?.toIntOrNull() ?: return@runCatching null
                if (build <= BuildConfig.VERSION_CODE) return@runCatching null

                val asset = (release["assets"] as? JsonArray)
                    ?.mapNotNull { it as? JsonObject }
                    // Each release carries both apps; pick this app's own file.
                    ?.firstOrNull { it["name"].text.equals(BuildConfig.APK_NAME, ignoreCase = true) }
                    ?: return@runCatching null
                Update(
                    build = build,
                    apkUrl = asset["browser_download_url"].text ?: return@runCatching null,
                    sizeBytes = (asset["size"] as? JsonPrimitive)?.longOrNull ?: -1L,
                    notes = release["body"].text.orEmpty().lines().firstOrNull { it.isNotBlank() }.orEmpty().take(200),
                )
            }
        }.getOrNull()
    }

    private val Any?.text: String?
        get() = (this as? JsonPrimitive)?.contentOrNull
}
