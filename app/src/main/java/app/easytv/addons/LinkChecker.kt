/*
 * Easy TV — derived from OpenTV and NuvioPlusIPTV (GPL-3.0).
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.addons

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Finds sources that actually work before playing them, so picking a movie just plays it.
 *
 * Sources are put in a sensible order first (1080p before 4K, which stutters on most TV
 * sticks; cam/telesync copies last), then each is asked for its first byte. A source counts
 * as working if it answers within a few seconds with something other than an error page.
 */
object LinkChecker {

    /** Best first. Keeps the add-ons' own order among equally good sources. */
    fun rank(streams: List<StreamOption>): List<StreamOption> =
        streams.withIndex().sortedWith(compareByDescending<IndexedValue<StreamOption>> { score(it.value.title) }.thenBy { it.index }).map { it.value }

    private fun score(title: String): Int {
        val t = title.lowercase()
        var s = 0
        when {
            "1080" in t -> s += 30
            "720" in t -> s += 20
            "2160" in t || "4k" in t || "uhd" in t -> s += 10
            "480" in t -> s += 5
        }
        if (Regex("\\b(cam|camrip|hdcam|ts|telesync|tc|telecine)\\b").containsMatchIn(t)) s -= 50
        if ("hevc" in t || "x265" in t || "h265" in t) s += 2
        if ("remux" in t) s -= 5 // huge files, slow to start
        return s
    }

    suspend fun works(http: OkHttpClient, stream: StreamOption, timeoutSeconds: Long = 7): Boolean = withContext(Dispatchers.IO) {
        val client = http.newBuilder().callTimeout(timeoutSeconds, TimeUnit.SECONDS).build()
        val request = Request.Builder()
            .url(stream.url)
            .header("Range", "bytes=0-1")
            .apply {
                header("User-Agent", stream.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: "EasyTV")
                stream.headers.forEach { (k, v) -> if (!k.equals("User-Agent", true)) header(k, v) }
            }
            .build()
        runCatching {
            client.newCall(request).execute().use { r ->
                val type = r.header("Content-Type").orEmpty().lowercase()
                r.isSuccessful && !type.startsWith("text/html") && !type.startsWith("application/json")
            }
        }.getOrDefault(false)
    }
}
