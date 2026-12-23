/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.addons

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The installed add-ons, saved on the device with each manifest's text so they still list
 * when offline. Safe to call from the phone-manager's server thread.
 */
class AddonStore(context: Context, private val client: StremioClient) {
    private val prefs = context.getSharedPreferences("easytv_addons", Context.MODE_PRIVATE)
    private val _addons = MutableStateFlow(read())
    val addons: StateFlow<List<Addon>> = _addons.asStateFlow()

    /** Fetches the manifest and installs (or updates) the add-on. Returns a message for the viewer. */
    @Synchronized
    fun install(rawUrl: String): Result<Addon> {
        val url = StremioClient.normaliseUrl(rawUrl)
            ?: return Result.failure(IllegalArgumentException("That doesn't look like an add-on link."))
        val (addon, text) = client.fetchManifest(url)
            ?: return Result.failure(IllegalStateException("Couldn't read an add-on at that link. Check it and try again."))
        val saved = savedEntries().filterNot { it.first.equals(addon.manifestUrl, ignoreCase = true) } + (addon.manifestUrl to text)
        write(saved)
        return Result.success(addon)
    }

    @Synchronized
    fun remove(manifestUrl: String) {
        write(savedEntries().filterNot { it.first == manifestUrl })
    }

    /** Re-reads every add-on's manifest (new catalogs, new version). Keeps the old copy if one fails. */
    @Synchronized
    fun refreshAll(): Int {
        var updated = 0
        val fresh = savedEntries().map { (url, text) ->
            val got = client.fetchManifest(url)
            if (got != null) { updated++; url to got.second } else url to text
        }
        write(fresh)
        return updated
    }

    /**
     * Installs the add-ons that come with Easy TV, once each. One that installed is remembered,
     * so if the viewer removes it later it stays removed; one that couldn't be reached (no
     * internet yet) is tried again next time the app starts.
     */
    @Synchronized
    fun installDefaults(urls: List<String>) {
        val done = prefs.getStringSet(KEY_DEFAULTS_DONE, emptySet()).orEmpty().toMutableSet()
        for (url in urls) {
            if (url in done) continue
            val alreadyThere = _addons.value.any { it.manifestUrl.equals(StremioClient.normaliseUrl(url), ignoreCase = true) }
            if (alreadyThere || install(url).isSuccess) done += url
        }
        prefs.edit().putStringSet(KEY_DEFAULTS_DONE, done).apply()
    }

    /** The add-ons, for copying to another device. */
    fun exportForLink(): JsonObject = JsonObject(
        mapOf(
            "addons" to JsonArray(savedEntries().map { (url, text) -> JsonObject(mapOf("url" to JsonPrimitive(url), "manifest" to JsonPrimitive(text))) }),
            "defaultsDone" to JsonArray(prefs.getStringSet(KEY_DEFAULTS_DONE, emptySet()).orEmpty().map { JsonPrimitive(it) }),
        ),
    )

    /** Adds the add-ons another device sent (same link = replaced). Returns how many came over. */
    @Synchronized
    fun importFromLink(o: JsonObject): Int {
        val incoming = (o["addons"] as? JsonArray).orEmpty().mapNotNull { el ->
            val a = el as? JsonObject ?: return@mapNotNull null
            val url = (a["url"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val manifest = (a["manifest"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            if (client.parseManifest(url, manifest) == null) null else url to manifest
        }
        val urls = incoming.map { it.first }.toSet()
        write(savedEntries().filterNot { it.first in urls } + incoming)
        // Add-ons the other device removed on purpose shouldn't come back here either.
        val done = prefs.getStringSet(KEY_DEFAULTS_DONE, emptySet()).orEmpty() +
            (o["defaultsDone"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        prefs.edit().putStringSet(KEY_DEFAULTS_DONE, done).apply()
        return incoming.size
    }

    /**
     * Adds the add-ons from a Stremio account (manifest link, manifest text). Ones already here
     * are updated. Returns how many were new.
     */
    @Synchronized
    fun addFromAccount(list: List<Pair<String, String>>): Int {
        val incoming = list.mapNotNull { (raw, text) ->
            val url = StremioClient.normaliseUrl(raw) ?: return@mapNotNull null
            if (client.parseManifest(url, text) == null) null else url to text
        }
        val have = savedEntries()
        val haveUrls = have.map { it.first.lowercase() }.toSet()
        val urls = incoming.map { it.first.lowercase() }.toSet()
        write(have.filterNot { it.first.lowercase() in urls } + incoming)
        return incoming.count { it.first.lowercase() !in haveUrls }
    }

    private fun savedEntries(): List<Pair<String, String>> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        val array = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val url = (o["url"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val manifest = (o["manifest"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            url to manifest
        }
    }

    private fun write(entries: List<Pair<String, String>>) {
        val array = JsonArray(entries.map { (url, text) -> JsonObject(mapOf("url" to JsonPrimitive(url), "manifest" to JsonPrimitive(text))) })
        prefs.edit().putString(KEY, array.toString()).apply()
        _addons.value = read()
    }

    private fun read(): List<Addon> = savedEntries().mapNotNull { (url, text) -> client.parseManifest(url, text) }

    companion object {
        private const val KEY = "addons"
        private const val KEY_DEFAULTS_DONE = "defaults_installed"

        /** Add-ons that come with Easy TV. */
        val DEFAULT_ADDONS = listOf(
            // Cinemeta: Stremio's official movie and series listings.
            "https://v3-cinemeta.strem.io/manifest.json",
            // Streaming Catalogs: what's on Netflix, Disney+, Prime Video, Max and others (US).
            "https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club/bmZ4LGRucCxhbXAsYXRwLGhibSxwbXAscGNwLGhsdSxkcGUsbmZrOjpVUzoxNzk2Nzg5MDE4NDIwOjA6MDpVUw%3D%3D/manifest.json",
        )
    }
}
