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
        val result = open(url).use { M3uParser.parse(it) }
        if (result.channels.isEmpty()) {
            throw FriendlyException("That link opened, but no TV channels were found in it. Please check the link.")
        }
        val categories = result.channels.mapNotNull { it.categoryId }.distinct().map { Category(it, it) }
        Loaded(result.channels, categories, result.guideUrl)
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

    private fun open(url: String): InputStream {
        val request = Request.Builder().url(url).header("User-Agent", AccountApi.USER_AGENT).build()
        val response = try {
            http.newCall(request).execute()
        } catch (e: IllegalArgumentException) {
            throw FriendlyException("That link doesn't look right. It usually starts with http://", e)
        } catch (e: IOException) {
            throw FriendlyException("Could not open that link. Please check the internet is working and the link is right.", e)
        }
        if (!response.isSuccessful) {
            response.close()
            throw FriendlyException("The link could not be opened (code ${response.code}). Please check it with your TV provider.")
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
