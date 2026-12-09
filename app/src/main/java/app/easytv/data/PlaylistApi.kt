/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.data

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Loads a playlist link (M3U / M3U8) and, if the playlist names one, its programme guide (XMLTV).
 */
class PlaylistApi(private val http: OkHttpClient) {

    data class Loaded(val channels: List<Channel>, val categories: List<Category>, val guideUrl: String?)

    suspend fun load(login: Login.Playlist): Loaded = withContext(Dispatchers.IO) {
        val url = login.url.trim().let { if (it.contains("://")) it else "http://$it" }
        // Some providers only hand the playlist to apps they recognise: try the usual app names.
        var problem: FriendlyException? = null
        for (ua in AccountApi.USER_AGENTS) {
            val result = try {
                open(url, ua).use { M3uParser.parse(it) }
            } catch (e: FriendlyException) {
                problem = e
                if (!e.retryable) throw e
                continue
            }
            if (result.channels.isEmpty()) {
                problem = FriendlyException(
                    "That link opened, but no TV channels were found in it. Please check the link.",
                    detail = "0 channels ($ua)",
                )
                continue
            }
            // Play with the same app name the provider accepted.
            val channels = result.channels.map { c -> if ('|' in c.streamUrl) c else c.copy(streamUrl = "${c.streamUrl}|User-Agent=$ua") }
            val categories = channels.mapNotNull { it.categoryId }.distinct().map { Category(it, it) }
            return@withContext Loaded(channels, categories, result.guideUrl)
        }
        throw problem ?: FriendlyException("Could not open that link.")
    }

    /**
     * Downloads the guide and keeps only what is useful: the next 12 hours, for channels that
     * are actually in the playlist. That keeps memory small even for very large guides.
     */
    suspend fun loadGuide(guideUrl: String, guideIds: Set<String>): Map<String, List<Programme>> =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val until = now + 12 * 60 * 60 * 1000L
            val byChannel = HashMap<String, MutableList<Programme>>()
            runCatching {
                open(guideUrl).use { stream ->
                    XmltvParser.parse(stream) { channelId, programme ->
                        if (channelId in guideIds && programme.endMillis > now && programme.startMillis < until) {
                            byChannel.getOrPut(channelId) { ArrayList() }.add(programme)
                        }
                    }
                }
            }
            byChannel.mapValues { (_, list) -> list.sortedBy { it.startMillis } }
        }

    private fun open(url: String, userAgent: String = AccountApi.USER_AGENT): InputStream {
        val request = try {
            Request.Builder().url(url).header("User-Agent", userAgent).build()
        } catch (e: IllegalArgumentException) {
            throw FriendlyException("That link doesn't look right. It usually starts with http://", e, retryable = false)
        }
        val response = try {
            http.newCall(request).execute()
        } catch (e: IOException) {
            // A connection problem won't be fixed by another app name.
            throw FriendlyException("Could not open that link. Please check the internet is working and the link is right.", e, retryable = false)
        }
        if (!response.isSuccessful) {
            response.close()
            throw FriendlyException(
                "The link could not be opened (code ${response.code}). Please check it with your TV provider.",
                detail = "HTTP ${response.code} ($userAgent)",
            )
        }
        val body = response.body ?: throw FriendlyException("The link sent back nothing.")
        // Guide files are often gzipped (.xml.gz). Peek at the first two bytes to find out.
        val buffered = BufferedInputStream(body.byteStream())
        buffered.mark(2)
        val b1 = buffered.read()
        val b2 = buffered.read()
        buffered.reset()
        return if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(buffered) else buffered
    }
}
