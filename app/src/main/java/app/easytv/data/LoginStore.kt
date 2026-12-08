/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.data

import android.content.Context

/**
 * Keeps the login on the device so the viewer only ever types it once. After that the app
 * opens straight to the TV guide every time.
 *
 * Stored in the app's private preferences, which other apps cannot read.
 */
class LoginStore(context: Context) {
    private val prefs = context.getSharedPreferences("easytv", Context.MODE_PRIVATE)

    fun load(): Login? = when (prefs.getString(KEY_KIND, null)) {
        KIND_ACCOUNT -> Login.Account(
            server = prefs.getString(KEY_SERVER, "").orEmpty(),
            username = prefs.getString(KEY_USER, "").orEmpty(),
            password = prefs.getString(KEY_PASS, "").orEmpty(),
        )
        KIND_PLAYLIST -> Login.Playlist(prefs.getString(KEY_URL, "").orEmpty())
        else -> null
    }

    fun save(login: Login) {
        prefs.edit().apply {
            clear()
            when (login) {
                is Login.Account -> {
                    putString(KEY_KIND, KIND_ACCOUNT)
                    putString(KEY_SERVER, login.server)
                    putString(KEY_USER, login.username)
                    putString(KEY_PASS, login.password)
                }
                is Login.Playlist -> {
                    putString(KEY_KIND, KIND_PLAYLIST)
                    putString(KEY_URL, login.url)
                }
            }
        }.apply()
    }

    fun signOut() = prefs.edit().clear().apply()

    var lastChannelId: String?
        get() = prefs.getString(KEY_LAST_CHANNEL, null)
        set(value) = prefs.edit().putString(KEY_LAST_CHANNEL, value).apply()

    var lastCategoryId: String?
        get() = prefs.getString(KEY_LAST_CATEGORY, null)
        set(value) = prefs.edit().putString(KEY_LAST_CATEGORY, value).apply()

    private companion object {
        const val KEY_KIND = "kind"
        const val KIND_ACCOUNT = "account"
        const val KIND_PLAYLIST = "playlist"
        const val KEY_SERVER = "server"
        const val KEY_USER = "username"
        const val KEY_PASS = "password"
        const val KEY_URL = "url"
        const val KEY_LAST_CHANNEL = "last_channel"
        const val KEY_LAST_CATEGORY = "last_category"
    }
}
