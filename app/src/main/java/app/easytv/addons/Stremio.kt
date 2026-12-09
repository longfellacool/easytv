/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.addons

import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** One catalog an add-on offers ("Popular movies"). */
data class AddonCatalog(val type: String, val id: String, val name: String, val needsInput: Boolean)

/** One resource an add-on serves: "catalog", "meta" or "stream", for some types / id prefixes. */
data class AddonResource(val name: String, val types: List<String>?, val idPrefixes: List<String>?)

/** A Stremio add-on, read from its manifest. */
data class Addon(
    val manifestUrl: String,
    val id: String,
    val name: String,
    val version: String,
    val description: String?,
    val logo: String?,
    val types: List<String>,
    val idPrefixes: List<String>?,
    val catalogs: List<AddonCatalog>,
    val resources: List<AddonResource>,
) {
    /** Resource URLs hang off the folder the manifest is in. */
    val base: String get() = manifestUrl.substringBeforeLast("/manifest.json").trimEnd('/')

    fun serves(resource: String, type: String, itemId: String? = null): Boolean {
        val r = resources.firstOrNull { it.name == resource } ?: return false
        val typesOk = (r.types ?: types).contains(type)
        val prefixes = r.idPrefixes ?: idPrefixes
        val idOk = itemId == null || prefixes.isNullOrEmpty() || prefixes.any { itemId.startsWith(it) }
        return typesOk && idOk
    }
}

/** A title in a catalog. */
data class MetaItem(
    val id: String,
    val type: String,
    val name: String,
    val poster: String?,
    val background: String?,
    val description: String?,
    val releaseInfo: String?,
    val rating: String?,
    val runtime: String?,
    val genres: List<String>,
)

/** A source for a title. Torrent sources are listed (to explain why there's nothing to play) but can't be played. */
data class StreamOption(
    val url: String,
    val title: String,
    val addonName: String,
    val headers: Map<String, String>,
    val isTorrent: Boolean = false,
) {
    val playable: Boolean get() = !isTorrent && url.startsWith("http")
}

/**
 * Talks to Stremio add-ons over their plain HTTP protocol (manifest, catalog, meta, stream),
 * extended from OpenTV's StremioClient. Only streams with a direct link are kept: torrent-only
 * entries need a torrent engine, which Easy TV doesn't have.
 */
class StremioClient(private val http: OkHttpClient) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Reads an add-on's manifest. Returns the add-on and the raw text (kept so it works offline). */
    fun fetchManifest(rawUrl: String): Pair<Addon, String>? {
        val url = normaliseUrl(rawUrl) ?: return null
        val text = getText(url) ?: return null
        val addon = parseManifest(url, text) ?: return null
        return addon to text
    }

    fun parseManifest(manifestUrl: String, text: String): Addon? {
        val o = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val id = o.text("id") ?: return null
        val name = o.text("name") ?: return null
        val catalogs = (o["catalogs"] as? JsonArray).orEmpty().mapNotNull { el ->
            val c = el as? JsonObject ?: return@mapNotNull null
            val needsInput = (c["extra"] as? JsonArray).orEmpty().any { x ->
                ((x as? JsonObject)?.get("isRequired") as? JsonPrimitive)?.booleanOrNull == true
            } || (c["extraRequired"] as? JsonArray)?.isNotEmpty() == true
            AddonCatalog(
                type = c.text("type") ?: return@mapNotNull null,
                id = c.text("id") ?: return@mapNotNull null,
                name = c.text("name") ?: c.text("id") ?: "",
                needsInput = needsInput,
            )
        }
        val resources = (o["resources"] as? JsonArray).orEmpty().mapNotNull { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull?.let { AddonResource(it, null, null) }
                is JsonObject -> el.text("name")?.let { AddonResource(it, el.list("types"), el.list("idPrefixes")) }
                else -> null
            }
        }
        return Addon(
            manifestUrl = manifestUrl,
            id = id,
            name = name,
            version = o.text("version") ?: "",
            description = o.text("description"),
            logo = o.text("logo"),
            types = o.list("types").orEmpty(),
            idPrefixes = o.list("idPrefixes"),
            catalogs = catalogs,
            resources = resources,
        )
    }

    fun catalog(addon: Addon, catalog: AddonCatalog): List<MetaItem> {
        val o = getJson("${addon.base}/catalog/${catalog.type}/${enc(catalog.id)}.json") as? JsonObject ?: return emptyList()
        return (o["metas"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::parseMeta) }
    }

    fun meta(addon: Addon, type: String, id: String): MetaItem? {
        val o = getJson("${addon.base}/meta/$type/${enc(id)}.json") as? JsonObject ?: return null
        return (o["meta"] as? JsonObject)?.let(::parseMeta)
    }

    fun streams(addon: Addon, type: String, id: String): List<StreamOption> {
        val o = getJson("${addon.base}/stream/$type/${enc(id)}.json") as? JsonObject ?: return emptyList()
        return (o["streams"] as? JsonArray).orEmpty().mapNotNull { el ->
            val s = el as? JsonObject ?: return@mapNotNull null
            val url = s.text("url")?.takeIf { it.startsWith("http") }
            val torrent = url == null && s.text("infoHash") != null
            if (url == null && !torrent) return@mapNotNull null // external links and the like
            val label = listOfNotNull(s.text("name"), s.text("title") ?: s.text("description"))
                .joinToString(" · ") { it.replace('\n', ' ').trim() }
                .ifBlank { "Stream" }
            val headers = (((s["behaviorHints"] as? JsonObject)?.get("proxyHeaders") as? JsonObject)?.get("request") as? JsonObject)
                ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
            StreamOption(url.orEmpty(), label, addon.name, headers, isTorrent = torrent)
        }
    }

    private fun parseMeta(m: JsonObject): MetaItem? {
        val id = m.text("id") ?: return null
        val name = m.text("name") ?: return null
        return MetaItem(
            id = id,
            type = m.text("type") ?: "movie",
            name = name,
            poster = m.text("poster"),
            background = m.text("background"),
            description = m.text("description"),
            releaseInfo = m.text("releaseInfo") ?: m.text("year"),
            rating = m.text("imdbRating"),
            runtime = m.text("runtime"),
            genres = m.list("genres") ?: m.list("genre").orEmpty(),
        )
    }

    private fun getJson(url: String): JsonElement? =
        getText(url)?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }

    private fun getText(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val request = Request.Builder().url(parsed).header("User-Agent", "EasyTV").build()
        return runCatching {
            http.newCall(request).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.list(key: String): List<String>? =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    companion object {
        /** stremio:// links become https://; a bare add-on address gets /manifest.json added. */
        fun normaliseUrl(raw: String): String? {
            var s = raw.trim()
            if (s.isEmpty()) return null
            if (s.startsWith("stremio://", ignoreCase = true)) s = "https://" + s.substring("stremio://".length)
            if (!s.contains("://")) s = "https://$s"
            if (!s.substringBefore('?').endsWith(".json")) s = s.trimEnd('/') + "/manifest.json"
            return s.takeIf { it.toHttpUrlOrNull() != null }
        }
    }
}
