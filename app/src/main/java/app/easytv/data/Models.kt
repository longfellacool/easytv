/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.data

/** How the viewer signs in. Exactly the two kinds of login an IPTV provider hands out. */
sealed interface Login {
    /** "Xtream Codes" style: a server address, a username and a password. */
    data class Account(val server: String, val username: String, val password: String) : Login

    /** A single playlist link (M3U / M3U8). */
    data class Playlist(val url: String) : Login
}

data class Category(val id: String, val name: String)

data class Channel(
    /** Stable id used to remember the last channel watched. */
    val id: String,
    /** The number shown to the viewer, 1, 2, 3... */
    val number: Int,
    val name: String,
    val categoryId: String?,
    val logoUrl: String?,
    val streamUrl: String,
    /** XMLTV channel id, used to find programme information for playlist logins. */
    val guideId: String?,
    /** Xtream stream id, used to ask the provider what is on now / next. */
    val accountStreamId: String?,
)

data class Programme(
    val title: String,
    val description: String?,
    val startMillis: Long,
    val endMillis: Long,
)

/** What is on now and what comes on next. Either may be missing. */
data class NowNext(val now: Programme?, val next: Programme?) {
    companion object {
        val Empty = NowNext(null, null)
    }
}

/**
 * A problem worded for the viewer, not for a developer. [detail] is the technical reason
 * (HTTP code, network error) shown in small print so a problem can be reported precisely.
 * [retryable] is false when trying again can't help (wrong password, expired account).
 */
class FriendlyException(
    message: String,
    cause: Throwable? = null,
    val detail: String? = cause?.let { "${it.javaClass.simpleName}: ${it.message.orEmpty()}".take(200) },
    val retryable: Boolean = true,
) : Exception(message, cause)
