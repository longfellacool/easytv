/*
 * Easy TV — "Continue watching": remembers where you stopped in movies and TV episodes.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.addons

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** One title in "Continue watching": a movie, or the episode of a show you're up to. */
data class WatchEntry(
    /** The movie's or show's id (Cinemeta "tt…"). */
    val titleId: String,
    /** "movie" or "series". */
    val type: String,
    val name: String,
    val poster: String?,
    val background: String?,
    /** What to play: the movie id, or the episode id ("tt…:1:3"). */
    val videoId: String,
    /** "S1 E3 · Pilot" for an episode; null for a movie. */
    val episodeLabel: String?,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
) {
    val key: String get() = "$type:$titleId"
    val isSeries: Boolean get() = type == "series"
    /** How far through, 0–1 (0 for the next episode that hasn't been started). */
    val fraction: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/**
 * Stored on this device: the "Continue watching" list (newest first, one entry per movie or
 * show) and the spot reached in every movie and episode, so an episode list can show where
 * you got to.
 */
class WatchProgressStore(context: Context) {
    private val prefs = context.getSharedPreferences("easytv_watching", Context.MODE_PRIVATE)

    @Synchronized
    fun entries(): List<WatchEntry> = readEntries().sortedByDescending { it.updatedAt }

    /** Where you stopped in this movie or episode (position, length), or null if not started. */
    @Synchronized
    fun spot(videoId: String): Pair<Long, Long>? {
        val o = readSpots()[videoId] as? JsonObject ?: return null
        val pos = (o["p"] as? JsonPrimitive)?.longOrNull ?: return null
        val dur = (o["d"] as? JsonPrimitive)?.longOrNull ?: 0L
        return pos to dur
    }

    /** Remembers the spot and moves the title to the front of "Continue watching". */
    @Synchronized
    fun save(entry: WatchEntry) {
        val list = readEntries().filter { it.key != entry.key } + entry
        writeEntries(list.sortedByDescending { it.updatedAt }.take(MAX_ENTRIES))
        val spots = readSpots().toMutableMap()
        spots.remove(entry.videoId)
        if (entry.positionMs > 0) {
            spots[entry.videoId] = JsonObject(mapOf("p" to JsonPrimitive(entry.positionMs), "d" to JsonPrimitive(entry.durationMs), "t" to JsonPrimitive(entry.updatedAt)))
        }
        writeSpots(spots)
    }

    /**
     * A movie or episode was watched to the end. Its spot is cleared; the title leaves
     * "Continue watching" unless [next] (the following episode) takes its place.
     */
    @Synchronized
    fun finished(type: String, titleId: String, videoId: String, next: WatchEntry?) {
        val spots = readSpots().toMutableMap()
        spots.remove(videoId)
        writeSpots(spots)
        val list = readEntries().filter { it.key != "$type:$titleId" }
        writeEntries((if (next != null) list + next else list).sortedByDescending { it.updatedAt })
    }

    @Synchronized
    fun remove(key: String) {
        writeEntries(readEntries().filter { it.key != key })
    }

    // ---- Device linking ----

    @Synchronized
    fun exportForLink(): JsonObject = JsonObject(
        mapOf(
            "entries" to (runCatching { Json.parseToJsonElement(prefs.getString(KEY_ENTRIES, "[]")!!) }.getOrNull() ?: JsonArray(emptyList())),
            "spots" to JsonObject(readSpots()),
        ),
    )

    /** Adds what another device has watched; whichever device watched more recently wins. */
    @Synchronized
    fun importFromLink(o: JsonObject): Int {
        val incoming = (o["entries"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::parse) }
        val merged = (readEntries() + incoming).groupBy { it.key }.values.map { group -> group.maxBy { it.updatedAt } }
        writeEntries(merged.sortedByDescending { it.updatedAt }.take(MAX_ENTRIES))
        val spots = readSpots().toMutableMap()
        (o["spots"] as? JsonObject)?.forEach { (id, v) ->
            val mine = (spots[id] as? JsonObject)?.get("t")?.let { (it as? JsonPrimitive)?.longOrNull } ?: -1L
            val theirs = ((v as? JsonObject)?.get("t") as? JsonPrimitive)?.longOrNull ?: 0L
            if (v is JsonObject && theirs >= mine) spots[id] = v
        }
        writeSpots(spots)
        return incoming.size
    }

    // ---- Storage ----

    private fun readEntries(): List<WatchEntry> = runCatching {
        (Json.parseToJsonElement(prefs.getString(KEY_ENTRIES, "[]")!!) as JsonArray).mapNotNull { (it as? JsonObject)?.let(::parse) }
    }.getOrDefault(emptyList())

    private fun writeEntries(list: List<WatchEntry>) {
        prefs.edit().putString(KEY_ENTRIES, JsonArray(list.map(::toJson)).toString()).apply()
    }

    private fun readSpots(): Map<String, kotlinx.serialization.json.JsonElement> = runCatching {
        Json.parseToJsonElement(prefs.getString(KEY_SPOTS, "{}")!!) as JsonObject
    }.getOrDefault(JsonObject(emptyMap()))

    private fun writeSpots(spots: Map<String, kotlinx.serialization.json.JsonElement>) {
        // Keep the most recent few hundred so this never grows without limit.
        val kept = if (spots.size <= MAX_SPOTS) spots else spots.entries
            .sortedByDescending { ((it.value as? JsonObject)?.get("t") as? JsonPrimitive)?.longOrNull ?: 0L }
            .take(MAX_SPOTS).associate { it.key to it.value }
        prefs.edit().putString(KEY_SPOTS, JsonObject(kept).toString()).apply()
    }

    private fun toJson(e: WatchEntry) = JsonObject(
        buildMap {
            put("titleId", JsonPrimitive(e.titleId))
            put("type", JsonPrimitive(e.type))
            put("name", JsonPrimitive(e.name))
            e.poster?.let { put("poster", JsonPrimitive(it)) }
            e.background?.let { put("background", JsonPrimitive(it)) }
            put("videoId", JsonPrimitive(e.videoId))
            e.episodeLabel?.let { put("episodeLabel", JsonPrimitive(it)) }
            put("positionMs", JsonPrimitive(e.positionMs))
            put("durationMs", JsonPrimitive(e.durationMs))
            put("updatedAt", JsonPrimitive(e.updatedAt))
        },
    )

    private fun parse(o: JsonObject): WatchEntry? {
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        fun l(k: String) = (o[k] as? JsonPrimitive)?.longOrNull
        return WatchEntry(
            titleId = s("titleId") ?: return null,
            type = s("type") ?: return null,
            name = s("name") ?: return null,
            poster = s("poster"),
            background = s("background"),
            videoId = s("videoId") ?: return null,
            episodeLabel = s("episodeLabel"),
            positionMs = l("positionMs") ?: 0L,
            durationMs = l("durationMs") ?: 0L,
            updatedAt = l("updatedAt") ?: 0L,
        )
    }

    companion object {
        private const val KEY_ENTRIES = "entries"
        private const val KEY_SPOTS = "spots"
        private const val MAX_ENTRIES = 40
        private const val MAX_SPOTS = 400

        /** "1:02:15" or "42:10". */
        fun formatTime(ms: Long): String {
            val total = ms / 1000
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        }
    }
}

/** "My List": movies and shows saved to watch later, newest first. Kept on this device. */
class MyListStore(context: Context) {
    private val prefs = context.getSharedPreferences("easytv_mylist", Context.MODE_PRIVATE)

    @Synchronized
    fun items(): List<MetaItem> = runCatching {
        (Json.parseToJsonElement(prefs.getString("items", "[]")!!) as JsonArray).mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            MetaItem(
                id = s("id") ?: return@mapNotNull null,
                type = s("type") ?: return@mapNotNull null,
                name = s("name") ?: return@mapNotNull null,
                poster = s("poster"),
                background = s("background"),
                description = null,
                releaseInfo = s("releaseInfo"),
                rating = null,
                runtime = null,
                genres = emptyList(),
            )
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun add(item: MetaItem) = write(listOf(item) + items().filterNot { it.id == item.id && it.type == item.type })

    @Synchronized
    fun remove(item: MetaItem) = write(items().filterNot { it.id == item.id && it.type == item.type })

    @Synchronized
    fun exportForLink(): JsonArray = runCatching { Json.parseToJsonElement(prefs.getString("items", "[]")!!) as JsonArray }.getOrDefault(JsonArray(emptyList()))

    @Synchronized
    fun importFromLink(a: JsonArray) {
        val mine = items()
        prefs.edit().putString("items", a.toString()).apply()
        val theirs = items()
        write(mine + theirs.filterNot { t -> mine.any { it.id == t.id && it.type == t.type } })
    }

    private fun write(list: List<MetaItem>) {
        val arr = JsonArray(
            list.take(200).map { i ->
                JsonObject(
                    buildMap {
                        put("id", JsonPrimitive(i.id))
                        put("type", JsonPrimitive(i.type))
                        put("name", JsonPrimitive(i.name))
                        i.poster?.let { put("poster", JsonPrimitive(it)) }
                        i.background?.let { put("background", JsonPrimitive(it)) }
                        i.releaseInfo?.let { put("releaseInfo", JsonPrimitive(it)) }
                    },
                )
            },
        )
        prefs.edit().putString("items", arr.toString()).apply()
    }
}
