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

    private companion object { const val KEY = "addons" }
}
