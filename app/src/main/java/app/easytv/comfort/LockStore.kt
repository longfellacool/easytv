/*
 * Easy TV — PIN lock settings, kept on this device.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.comfort

import android.content.Context
import java.security.MessageDigest

/**
 * The 4-digit PIN and what it protects: Settings, adult groups (by name) and groups chosen by
 * holding them in the guide. The PIN itself is stored only as a salted hash.
 */
class LockStore(context: Context) {
    private val prefs = context.getSharedPreferences("easytv_lock", Context.MODE_PRIVATE)

    val hasPin: Boolean get() = prefs.contains("pin_hash")

    fun setPin(pin: String) {
        val salt = java.util.UUID.randomUUID().toString()
        prefs.edit().putString("pin_salt", salt).putString("pin_hash", hash(salt, pin)).apply()
    }

    fun checkPin(pin: String): Boolean {
        val salt = prefs.getString("pin_salt", null) ?: return false
        return prefs.getString("pin_hash", null) == hash(salt, pin)
    }

    /** Turns the PIN off and unlocks everything. */
    fun clear() = prefs.edit().clear().apply()

    var lockSettings: Boolean
        get() = prefs.getBoolean("lock_settings", false)
        set(v) = prefs.edit().putBoolean("lock_settings", v).apply()

    var lockAdult: Boolean
        get() = prefs.getBoolean("lock_adult", true)
        set(v) = prefs.edit().putBoolean("lock_adult", v).apply()

    fun lockedGroups(providerId: String): Set<String> = prefs.getStringSet("groups_$providerId", emptySet()).orEmpty().toSet()
    fun setLockedGroups(providerId: String, ids: Set<String>) = prefs.edit().putStringSet("groups_$providerId", ids).apply()

    private fun hash(salt: String, pin: String): String =
        MessageDigest.getInstance("SHA-256").digest("$salt:$pin".toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        private val ADULT = Regex("""(?i)\b(xxx|adult|adults|18\+|\+18|porn|erotic|for adults)\b|xxx""")
        fun looksAdult(name: String) = ADULT.containsMatchIn(name)
    }
}
