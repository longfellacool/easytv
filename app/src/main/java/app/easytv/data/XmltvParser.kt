/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.data

import android.util.Xml
import java.io.InputStream
import java.util.Calendar
import java.util.TimeZone
import org.xmlpull.v1.XmlPullParser

/**
 * Streaming XMLTV guide reader, adapted from OpenTV. Programmes are handed out one at a time
 * so a very large guide never has to fit in memory, and every time is converted to UTC using
 * the offset written in the file (getting this wrong shifts the whole guide by hours).
 */
object XmltvParser {

    fun parse(input: InputStream, onProgramme: (channelId: String, programme: Programme) -> Unit) {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, null)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "programme") {
                readProgramme(parser)?.let { (channel, programme) -> onProgramme(channel, programme) }
            }
            event = parser.next()
        }
    }

    private fun readProgramme(parser: XmlPullParser): Pair<String, Programme>? {
        val channel = parser.getAttributeValue(null, "channel")
        val start = parseTime(parser.getAttributeValue(null, "start"))
        val stop = parseTime(parser.getAttributeValue(null, "stop"))
        var title: String? = null
        var desc: String? = null
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    depth++
                    when (parser.name) {
                        "title" -> if (title == null) { title = parser.nextText().trim(); depth-- }
                        "desc" -> if (desc == null) { desc = parser.nextText().trim(); depth-- }
                    }
                }
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> depth = 0
            }
        }
        if (channel.isNullOrBlank() || start == null) return null
        val end = stop ?: (start + 30 * 60_000L)
        if (end <= start) return null
        return channel to Programme(
            title = title?.takeIf { it.isNotEmpty() } ?: "No information",
            description = desc?.takeIf { it.isNotEmpty() },
            startMillis = start,
            endMillis = end,
        )
    }

    /** `20261208183000 +0100` → epoch millis (UTC). No offset means UTC. */
    fun parseTime(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val t = raw.trim()
        val digits = t.takeWhile { it.isDigit() }
        if (digits.length < 8) return null
        val offset = parseOffset(t.drop(digits.length).trim()) ?: 0
        fun seg(from: Int) = if (digits.length >= from + 2) digits.substring(from, from + 2).toIntOrNull() ?: 0 else 0
        return runCatching {
            Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                clear()
                set(digits.substring(0, 4).toInt(), digits.substring(4, 6).toInt() - 1, digits.substring(6, 8).toInt(),
                    seg(8), seg(10), seg(12))
            }.timeInMillis - offset * 60_000L
        }.getOrNull()
    }

    private fun parseOffset(raw: String): Int? {
        if (raw.isEmpty()) return null
        val sign = when (raw.first()) { '+' -> 1; '-' -> -1; else -> return 0 }
        val body = raw.drop(1).replace(":", "")
        if (body.length < 4) return null
        val h = body.substring(0, 2).toIntOrNull() ?: return null
        val m = body.substring(2, 4).toIntOrNull() ?: return null
        return sign * (h * 60 + m)
    }
}
