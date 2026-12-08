/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.data

import java.io.InputStream

/**
 * Reads an M3U playlist line by line (big playlists can be tens of megabytes, so it never holds
 * the whole file in memory). A broken entry is skipped rather than failing the whole list.
 * Simplified from OpenTV's M3uParser.
 */
object M3uParser {

    private val ATTRIBUTE = Regex("""([\w-]+)="([^"]*)"""")

    data class Result(val channels: List<Channel>, val guideUrl: String?)

    fun parse(input: InputStream): Result {
        val channels = ArrayList<Channel>()
        val seen = HashSet<String>()
        var guideUrl: String? = null
        var pendingName: String? = null
        var pendingAttrs: Map<String, String> = emptyMap()
        var userAgent: String? = null

        input.bufferedReader().forEachLine { raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTM3U", true) -> {
                    val attrs = attributes(line)
                    guideUrl = (attrs["url-tvg"] ?: attrs["x-tvg-url"])?.split(',')?.firstOrNull()?.trim()
                        ?.takeIf { it.isNotEmpty() } ?: guideUrl
                }
                line.startsWith("#EXTINF", true) -> {
                    pendingAttrs = attributes(line)
                    pendingName = (pendingAttrs["tvg-name"]?.takeIf { it.isNotBlank() }
                        ?: line.substringAfterLast(',', "").trim()).takeIf { it.isNotEmpty() }
                }
                line.startsWith("#EXTVLCOPT:http-user-agent=", true) ->
                    userAgent = line.substringAfter('=').trim()
                line.startsWith("#") -> Unit
                else -> {
                    val name = pendingName
                    if (name != null && seen.add(line)) {
                        val number = pendingAttrs["tvg-chno"]?.toIntOrNull() ?: (channels.size + 1)
                        channels += Channel(
                            id = "p:${line.hashCode()}:${name.hashCode()}",
                            number = number,
                            name = name,
                            categoryId = pendingAttrs["group-title"]?.takeIf { it.isNotBlank() },
                            logoUrl = (pendingAttrs["tvg-logo"] ?: pendingAttrs["logo"])?.takeIf { it.startsWith("http") },
                            // Kodi-style "url|User-Agent=..." is understood by the player.
                            streamUrl = if (userAgent != null && '|' !in line) "$line|User-Agent=$userAgent" else line,
                            guideId = pendingAttrs["tvg-id"]?.takeIf { it.isNotBlank() },
                            accountStreamId = null,
                        )
                    }
                    pendingName = null
                    pendingAttrs = emptyMap()
                    userAgent = null
                }
            }
        }
        return Result(channels, guideUrl)
    }

    private fun attributes(line: String): Map<String, String> =
        ATTRIBUTE.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
}
