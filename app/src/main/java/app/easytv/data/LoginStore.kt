/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.data

import android.content.Context
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One saved TV service: a name the viewer chose and how to sign in to it.
 * [serverIp] makes the app connect to that IP address whenever it contacts the provider's
 * server name (like pointing the name at a different address in DNS). Null = normal lookup.
 */
data class Provider(val id: String, val name: String, val login: Login, val serverIp: String? = null)

/**
 * Keeps the saved providers on the device, and which one is in use, so details are only
 * typed once. Stored in the app's private preferences, which other apps cannot read.
 */
class LoginStore(context: Context) {
    private val prefs = context.getSharedPreferences("easytv", Context.MODE_PRIVATE)

    init {
        migrateSingleLogin()
        applyPresets()
    }

    /**
     * Server addresses set up for this build: ezpz928.com is pointed at 152.233.94.39 once.
     * After that it's the viewer's to change or clear in Settings, and it isn't put back.
     */
    private fun applyPresets() {
        if (prefs.getBoolean(KEY_PRESET_EZPZ, false)) return
        val list = providers()
        val match = list.filter { p ->
            val server = (p.login as? Login.Account)?.server ?: return@filter false
            server.contains("ezpz928.com", ignoreCase = true) && p.serverIp == null
        }
        if (match.isEmpty()) return
        write(list.map { p -> if (p in match) p.copy(serverIp = "152.233.94.39") else p })
        prefs.edit().putBoolean(KEY_PRESET_EZPZ, true).apply()
    }

    // ---- Providers ----------------------------------------------------------------------------

    fun providers(): List<Provider> {
        val raw = prefs.getString(KEY_PROVIDERS, null) ?: return emptyList()
        val array = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.text("id") ?: return@mapNotNull null
            val login = when (o.text("kind")) {
                KIND_PLAYLIST -> Login.Playlist(o.text("url").orEmpty())
                else -> Login.Account(o.text("server").orEmpty(), o.text("username").orEmpty(), o.text("password").orEmpty())
            }
            Provider(id, o.text("name") ?: "My provider", login, o.text("serverIp")?.takeIf { it.isNotBlank() })
        }
    }

    fun active(): Provider? {
        val all = providers()
        val id = prefs.getString(KEY_ACTIVE, null)
        return all.firstOrNull { it.id == id } ?: all.firstOrNull()
    }

    /** The login in use, or null if nothing has been set up yet. */
    fun load(): Login? = active()?.login

    /** Adds a new provider or replaces the one with the same id. */
    fun upsert(provider: Provider) {
        val list = providers().toMutableList()
        val index = list.indexOfFirst { it.id == provider.id }
        if (index >= 0) list[index] = provider else list += provider
        write(list)
    }

    fun setActive(id: String) {
        if (prefs.getString(KEY_ACTIVE, null) == id) return
        prefs.edit()
            .putString(KEY_ACTIVE, id)
            .remove(KEY_LAST_CHANNEL)
            .remove(KEY_LAST_CATEGORY)
            .apply()
    }

    fun delete(id: String) {
        val remaining = providers().filterNot { it.id == id }
        write(remaining)
        if (prefs.getString(KEY_ACTIVE, null) == id) {
            remaining.firstOrNull()?.let { setActive(it.id) } ?: prefs.edit().remove(KEY_ACTIVE).apply()
        }
    }

    /** First sign-in: saves the login as a provider and makes it the one in use. */
    fun save(login: Login, name: String = defaultName(login)): Provider {
        val provider = Provider(newId(), name, login)
        upsert(provider)
        setActive(provider.id)
        applyPresets()
        return providers().first { it.id == provider.id }
    }

    fun signOut() = prefs.edit().clear().apply()

    // ---- Per-provider choices: favourite channels and hidden channel groups ----

    fun favourites(providerId: String): Set<String> = prefs.getStringSet("fav_$providerId", emptySet()).orEmpty().toSet()
    fun setFavourites(providerId: String, ids: Set<String>) = prefs.edit().putStringSet("fav_$providerId", ids).apply()
    fun hiddenGroups(providerId: String): Set<String> = prefs.getStringSet("hidden_$providerId", emptySet()).orEmpty().toSet()
    fun setHiddenGroups(providerId: String, ids: Set<String>) = prefs.edit().putStringSet("hidden_$providerId", ids).apply()

    var lastChannelId: String?
        get() = prefs.getString(KEY_LAST_CHANNEL, null)
        set(value) = prefs.edit().putString(KEY_LAST_CHANNEL, value).apply()

    var lastCategoryId: String?
        get() = prefs.getString(KEY_LAST_CATEGORY, null)
        set(value) = prefs.edit().putString(KEY_LAST_CATEGORY, value).apply()

    // ---- Linking another device ----------------------------------------------------------------

    /** Everything about the providers, for copying to another device. */
    fun exportForLink(): JsonObject {
        val list = providers()
        fun sets(prefix: String) = JsonObject(
            list.associate { p ->
                p.id to JsonArray(prefs.getStringSet("$prefix${p.id}", emptySet()).orEmpty().map { JsonPrimitive(it) })
            },
        )
        val raw = prefs.getString(KEY_PROVIDERS, null)
        return JsonObject(
            mapOf(
                "providers" to (raw?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } ?: JsonArray(emptyList())),
                "active" to JsonPrimitive(active()?.id ?: ""),
                "favourites" to sets("fav_"),
                "hidden" to sets("hidden_"),
            ),
        )
    }

    /**
     * Takes in what another device sent: its providers are added (or replace ones with the same
     * id), with their favourites and hidden groups, and its provider in use becomes this one's.
     * Returns how many providers came over.
     */
    fun importFromLink(o: JsonObject): Int {
        val incoming = (o["providers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        if (incoming.isEmpty()) return 0
        val ids = incoming.mapNotNull { (it["id"] as? JsonPrimitive)?.contentOrNull }.toSet()
        val mine = (prefs.getString(KEY_PROVIDERS, null)?.let { runCatching { Json.parseToJsonElement(it) as? JsonArray }.getOrNull() }
            .orEmpty()).mapNotNull { it as? JsonObject }
            .filter { (it["id"] as? JsonPrimitive)?.contentOrNull !in ids }
        val edit = prefs.edit().putString(KEY_PROVIDERS, JsonArray(mine + incoming).toString())
        for ((key, prefix) in listOf("favourites" to "fav_", "hidden" to "hidden_")) {
            (o[key] as? JsonObject)?.forEach { (pid, v) ->
                edit.putStringSet("$prefix$pid", (v as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet())
            }
        }
        (o["active"] as? JsonPrimitive)?.contentOrNull?.takeIf { it in ids }?.let {
            edit.putString(KEY_ACTIVE, it).remove(KEY_LAST_CHANNEL).remove(KEY_LAST_CATEGORY)
        }
        edit.putBoolean(KEY_PRESET_EZPZ, true) // the sender's own Server IP setting wins
        edit.apply()
        return incoming.size
    }

    // ---- Plumbing -----------------------------------------------------------------------------

    private fun write(list: List<Provider>) {
        val array = JsonArray(
            list.map { p ->
                val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>(
                    "id" to JsonPrimitive(p.id),
                    "name" to JsonPrimitive(p.name),
                )
                p.serverIp?.let { fields["serverIp"] = JsonPrimitive(it) }
                when (val l = p.login) {
                    is Login.Account -> {
                        fields["kind"] = JsonPrimitive(KIND_ACCOUNT)
                        fields["server"] = JsonPrimitive(l.server)
                        fields["username"] = JsonPrimitive(l.username)
                        fields["password"] = JsonPrimitive(l.password)
                    }
                    is Login.Playlist -> {
                        fields["kind"] = JsonPrimitive(KIND_PLAYLIST)
                        fields["url"] = JsonPrimitive(l.url)
                    }
                }
                JsonObject(fields)
            },
        )
        prefs.edit().putString(KEY_PROVIDERS, array.toString()).apply()
    }

    /** Versions before 1.4 kept a single login in separate keys; turn it into a provider. */
    private fun migrateSingleLogin() {
        if (prefs.contains(KEY_PROVIDERS)) return
        val old = when (prefs.getString(OLD_KIND, null)) {
            KIND_ACCOUNT -> Login.Account(
                prefs.getString("server", "").orEmpty(),
                prefs.getString("username", "").orEmpty(),
                prefs.getString("password", "").orEmpty(),
            )
            KIND_PLAYLIST -> Login.Playlist(prefs.getString("url", "").orEmpty())
            else -> return
        }
        val provider = Provider(newId(), defaultName(old), old)
        write(listOf(provider))
        prefs.edit()
            .putString(KEY_ACTIVE, provider.id)
            .remove(OLD_KIND).remove("server").remove("username").remove("password").remove("url")
            .apply()
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    companion object {
        fun newId(): String = UUID.randomUUID().toString()
        fun defaultName(login: Login) = if (login is Login.Playlist) "My playlist" else "My provider"

        private const val KEY_PROVIDERS = "providers"
        private const val KEY_PRESET_EZPZ = "preset_ezpz928_ip"
        private const val KEY_ACTIVE = "active_provider"
        private const val OLD_KIND = "kind"
        private const val KIND_ACCOUNT = "account"
        private const val KIND_PLAYLIST = "playlist"
        private const val KEY_LAST_CHANNEL = "last_channel"
        private const val KEY_LAST_CATEGORY = "last_category"
    }
}
