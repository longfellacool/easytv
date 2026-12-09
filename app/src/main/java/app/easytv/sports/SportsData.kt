/*
 * Easy TV — Sports Hub, ported from VesperTV's live-scores feature
 * (https://github.com/NoXqc/VesperTV, GPL-3.0). "VesperTV" and its feature names are
 * trademarks of NoXqc and are not used here; this is an independent port.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.sports

import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** A league whose scoreboard comes from ESPN's public scores feed. */
data class League(
    val id: String,
    /** ESPN path, e.g. "basketball/nba". */
    val espnPath: String,
    val name: String,
    val shortName: String,
    /** Extra scoreboard filter (college basketball needs "50" = all of Division I). */
    val scoreboardGroup: String? = null,
)

/** VesperTV's default league line-up (team sports). */
val DefaultLeagues = listOf(
    League("nfl", "football/nfl", "NFL", "NFL"),
    League("nba", "basketball/nba", "NBA", "NBA"),
    League("nhl", "hockey/nhl", "NHL", "NHL"),
    League("mlb", "baseball/mlb", "MLB", "MLB"),
    League("college-football", "football/college-football", "College Football", "NCAAF"),
    League("mens-college-basketball", "basketball/mens-college-basketball", "College Basketball", "NCAAB", scoreboardGroup = "50"),
    League("wnba", "basketball/wnba", "WNBA", "WNBA"),
    League("cfl", "football/cfl", "CFL", "CFL"),
    League("usa.1", "soccer/usa.1", "MLS", "MLS"),
    League("eng.1", "soccer/eng.1", "Premier League", "EPL"),
    League("uefa.champions", "soccer/uefa.champions", "Champions League", "UCL"),
    League("esp.1", "soccer/esp.1", "LaLiga", "LaLiga"),
    League("ger.1", "soccer/ger.1", "Bundesliga", "BUN"),
    League("ita.1", "soccer/ita.1", "Serie A", "SA"),
    League("fra.1", "soccer/fra.1", "Ligue 1", "L1"),
)

enum class GameState { PRE, LIVE, POST }

data class Team(
    val displayName: String,     // "Los Angeles Lakers"
    val shortName: String,       // "Lakers"
    val nickname: String,        // "Lakers"
    val location: String,        // "Los Angeles"
    val abbreviation: String,    // "LAL"
    val logoUrl: String?,
    val score: String?,
    val winner: Boolean,
)

data class Game(
    val id: String,
    val league: League,
    val startMillis: Long,
    val state: GameState,
    /** ESPN's short status: "7:30 PM ET", "Q3 5:12", "Final", "Halftime". */
    val statusText: String,
    val home: Team,
    val away: Team,
    /** TV networks ESPN lists for the game: "ESPN", "ABC", "TNT"... */
    val broadcasts: List<String>,
) {
    val key: String get() = "${league.id}:$id"
    val title: String get() = "${away.shortName} @ ${home.shortName}"
}

/**
 * Reads ESPN's public scoreboard, the same feed VesperTV uses. One request per league per day;
 * a league that fails is simply left out rather than failing the whole page.
 */
class SportsApi(private val http: OkHttpClient) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun games(leagues: List<League>, dayOffset: Int): List<Game> = coroutineScope {
        val date = espnDate(dayOffset)
        leagues.map { league -> async(Dispatchers.IO) { runCatching { scoreboard(league, date) }.getOrDefault(emptyList()) } }
            .awaitAll()
            .flatten()
            .sortedWith(compareBy<Game>({ stateOrder(it.state) }, { it.startMillis }))
    }

    private fun stateOrder(s: GameState) = when (s) { GameState.LIVE -> 0; GameState.PRE -> 1; GameState.POST -> 2 }

    private suspend fun scoreboard(league: League, date: String): List<Game> = withContext(Dispatchers.IO) {
        val group = league.scoreboardGroup?.let { "&groups=$it&limit=300" } ?: ""
        val url = "$BASE/${league.espnPath}/scoreboard?dates=$date$group"
        val request = Request.Builder().url(url).header("User-Agent", "EasyTV").build()
        val body = http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
        val root = json.parseToJsonElement(body) as? JsonObject ?: return@withContext emptyList()
        (root["events"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { e -> parseEvent(e, league) } }
    }

    private fun parseEvent(e: JsonObject, league: League): Game? {
        val comp = (e["competitions"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        var home: Team? = null
        var away: Team? = null
        for (c in (comp["competitors"] as? JsonArray).orEmpty()) {
            val m = c as? JsonObject ?: continue
            val team = parseTeam(m) ?: continue
            if (m.text("homeAway") == "home") home = team else away = team
        }
        if (home == null || away == null) return null

        val type = ((comp["status"] ?: e["status"]) as? JsonObject)?.get("type") as? JsonObject
        val state = when (type?.text("state")) {
            "in" -> GameState.LIVE
            "post" -> GameState.POST
            else -> GameState.PRE
        }
        val broadcasts = LinkedHashSet<String>()
        for (b in (comp["broadcasts"] as? JsonArray).orEmpty()) {
            val m = b as? JsonObject ?: continue
            (m["names"] as? JsonArray).orEmpty().forEach { n -> (n as? JsonPrimitive)?.contentOrNull?.let(broadcasts::add) }
            ((m["media"] as? JsonObject)?.text("shortName"))?.takeIf { it.isNotBlank() }?.let(broadcasts::add)
        }
        for (g in (comp["geoBroadcasts"] as? JsonArray).orEmpty()) {
            (((g as? JsonObject)?.get("media") as? JsonObject)?.text("shortName"))?.takeIf { it.isNotBlank() }?.let(broadcasts::add)
        }
        return Game(
            id = e.text("id") ?: return null,
            league = league,
            startMillis = parseIso(comp.text("date") ?: e.text("date")) ?: return null,
            state = state,
            statusText = type?.text("shortDetail") ?: type?.text("detail") ?: "",
            home = home,
            away = away,
            broadcasts = broadcasts.toList(),
        )
    }

    private fun parseTeam(m: JsonObject): Team? {
        val t = (m["team"] ?: m["athlete"]) as? JsonObject ?: return null
        val display = t.text("displayName") ?: return null
        val logo = t.text("logo") ?: ((t["logos"] as? JsonArray)?.firstOrNull() as? JsonObject)?.text("href")
        return Team(
            displayName = display,
            shortName = t.text("shortDisplayName") ?: display,
            nickname = t.text("name") ?: t.text("shortDisplayName") ?: display,
            location = t.text("location") ?: "",
            abbreviation = t.text("abbreviation") ?: "",
            logoUrl = logo,
            score = m.text("score"),
            winner = m["winner"]?.let { (it as? JsonPrimitive)?.contentOrNull } == "true",
        )
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

    companion object {
        private const val BASE = "https://site.api.espn.com/apis/site/v2/sports"

        /** ESPN's day in yyyyMMdd, counted on US Eastern time like ESPN itself. */
        fun espnDate(dayOffset: Int): String {
            val zone = TimeZone.getTimeZone("America/New_York")
            val cal = Calendar.getInstance(zone).apply { add(Calendar.DAY_OF_YEAR, dayOffset) }
            return SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = zone }.format(cal.time)
        }

        fun parseIso(raw: String?): Long? {
            if (raw.isNullOrBlank()) return null
            for (pattern in listOf("yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")) {
                val f = SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                runCatching { return f.parse(raw)?.time }
            }
            return null
        }
    }
}
