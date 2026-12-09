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

/** Team sports have two teams per game; fight sports have cards of bouts (boxing, MMA). */
enum class SportKind { TEAM, FIGHT }

/** A league or promotion. Scores come from ESPN, or from TheSportsDB for boxing (as in VesperTV). */
data class League(
    val id: String,
    /** ESPN path, e.g. "basketball/nba". */
    val espnPath: String,
    val name: String,
    val shortName: String,
    /** Extra scoreboard filter (college basketball needs "50" = all of Division I). */
    val scoreboardGroup: String? = null,
    val kind: SportKind = SportKind.TEAM,
    /** TheSportsDB league id, for leagues ESPN doesn't cover. */
    val sportsDbId: String? = null,
    /** How channels and guide listings name the series ("UFC", "BOXING"). */
    val seriesPhrases: List<String> = emptyList(),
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

/** Boxing and MMA: VesperTV's fight leagues. UFC and PFL from ESPN, boxing from TheSportsDB. */
val FightLeagues = listOf(
    League("mma.ufc", "mma/ufc", "UFC", "UFC", kind = SportKind.FIGHT, seriesPhrases = listOf("UFC")),
    League("mma.pfl", "mma/pfl", "PFL", "PFL", kind = SportKind.FIGHT, seriesPhrases = listOf("PFL")),
    League("boxing", "boxing/boxing", "Boxing", "BOXING", kind = SportKind.FIGHT, sportsDbId = "4445", seriesPhrases = listOf("BOXING")),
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
    /** Fight cards: the event's name ("UFC 310: Pantoja vs. Asakura"). */
    val eventName: String? = null,
    val venue: String? = null,
) {
    val isFight: Boolean get() = league.kind == SportKind.FIGHT
    val key: String get() = "${league.id}:$id"
    val title: String get() = eventName ?: "${away.shortName} @ ${home.shortName}"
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

    /**
     * Upcoming (and just-finished) boxing and MMA events from yesterday to [daysAhead] days out:
     * fight cards are weekly or rarer, so they're looked up across weeks, not one day.
     */
    suspend fun fights(daysAhead: Int = 45): List<Game> = coroutineScope {
        FightLeagues.map { league ->
            async(Dispatchers.IO) {
                runCatching {
                    if (league.sportsDbId != null) sportsDbFights(league, daysAhead) else espnFights(league, daysAhead)
                }.getOrDefault(emptyList())
            }
        }.awaitAll().flatten().sortedBy { it.startMillis }
    }

    private suspend fun espnFights(league: League, daysAhead: Int): List<Game> = withContext(Dispatchers.IO) {
        val url = "$BASE/${league.espnPath}/scoreboard?dates=${espnDate(-1)}-${espnDate(daysAhead)}&limit=100"
        val root = getJson(url) as? JsonObject ?: return@withContext emptyList()
        (root["events"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { e -> parseFightEvent(e, league) } }
    }

    /** One ESPN MMA event (a whole card) as one entry, billed by its main event. */
    private fun parseFightEvent(e: JsonObject, league: League): Game? {
        val name = e.text("name") ?: return null
        val comps = (e["competitions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val type = (e["status"] as? JsonObject)?.get("type") as? JsonObject
            ?: ((comps.lastOrNull()?.get("status") as? JsonObject)?.get("type") as? JsonObject)
        val state = when (type?.text("state")) {
            "in" -> GameState.LIVE
            "post" -> GameState.POST
            else -> GameState.PRE
        }
        val broadcasts = LinkedHashSet<String>()
        for (comp in comps) {
            for (b in (comp["broadcasts"] as? JsonArray).orEmpty()) {
                val m = b as? JsonObject ?: continue
                (m["names"] as? JsonArray).orEmpty().forEach { n -> (n as? JsonPrimitive)?.contentOrNull?.let(broadcasts::add) }
            }
            for (g in (comp["geoBroadcasts"] as? JsonArray).orEmpty()) {
                (((g as? JsonObject)?.get("media") as? JsonObject)?.text("shortName"))?.takeIf { it.isNotBlank() }?.let(broadcasts::add)
            }
        }
        // The headliners: from the title ("…: Pantoja vs. Asakura"), else the card's last bout.
        val (first, second) = splitBout(name) ?: comps.lastOrNull()?.let { mainBout ->
            val names = (mainBout["competitors"] as? JsonArray).orEmpty().mapNotNull { c ->
                ((c as? JsonObject)?.get("athlete") as? JsonObject)?.text("displayName")
            }
            if (names.size == 2) names[0] to names[1] else null
        } ?: ("" to "")
        val venue = ((comps.firstOrNull()?.get("venue") as? JsonObject)?.text("fullName"))
        return Game(
            id = e.text("id") ?: return null,
            league = league,
            startMillis = parseIso(e.text("date") ?: comps.firstOrNull()?.text("date")) ?: return null,
            state = state,
            statusText = type?.text("shortDetail") ?: "",
            home = fighter(first),
            away = fighter(second),
            broadcasts = broadcasts.toList(),
            eventName = name,
            venue = venue,
        )
    }

    /** Boxing from TheSportsDB (free public key), as VesperTV does: this year's and next year's cards. */
    private suspend fun sportsDbFights(league: League, daysAhead: Int): List<Game> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val from = now - 36 * 60 * 60_000L
        val until = now + daysAhead * 24 * 60 * 60_000L
        val year = Calendar.getInstance().get(Calendar.YEAR)
        val urls = buildList {
            add("$SPORTSDB/eventsnextleague.php?id=${league.sportsDbId}")
            add("$SPORTSDB/eventsseason.php?id=${league.sportsDbId}&s=$year")
            if (Calendar.getInstance().get(Calendar.MONTH) >= Calendar.NOVEMBER) add("$SPORTSDB/eventsseason.php?id=${league.sportsDbId}&s=${year + 1}")
        }
        val seen = HashSet<String>()
        urls.flatMap { url ->
            val root = runCatching { getJson(url) }.getOrNull() as? JsonObject
            ((root?.get("events") ?: root?.get("results")) as? JsonArray).orEmpty().mapNotNull { el ->
                val e = el as? JsonObject ?: return@mapNotNull null
                val id = e.text("idEvent") ?: return@mapNotNull null
                if (!seen.add(id)) return@mapNotNull null
                parseSportsDbFight(e, league, id)
            }
        }.filter { it.startMillis in from..until }
    }

    private fun parseSportsDbFight(e: JsonObject, league: League, id: String): Game? {
        val title = e.text("strEvent") ?: return null
        val start = parseIso(e.text("strTimestamp")?.replace("+00:00", "")?.removeSuffix("Z")?.let { it.take(19) + "Z" })
            ?: parseIso(e.text("dateEvent")?.let { d -> "${d}T${(e.text("strTime") ?: "00:00:00").take(8)}Z" })
            ?: return null
        val status = e.text("strStatus").orEmpty().uppercase()
        val state = when {
            status in setOf("FT", "MATCH FINISHED", "FINISHED", "AET", "AWARDED") -> GameState.POST
            status.isNotEmpty() && status !in setOf("NS", "NOT STARTED", "TBD", "POSTPONED", "CANCELLED") -> GameState.LIVE
            start < System.currentTimeMillis() - 8 * 60 * 60_000L -> GameState.POST
            else -> GameState.PRE
        }
        val home = e.text("strHomeTeam")
        val away = e.text("strAwayTeam")
        val (first, second) = if (home != null && away != null) home to away else splitBout(title) ?: ("" to "")
        val venue = listOfNotNull(e.text("strVenue"), e.text("strCity"), e.text("strCountry")).distinct().joinToString(", ")
        return Game(
            id = id,
            league = league,
            startMillis = start,
            state = state,
            statusText = if (state == GameState.POST) "Final" else "",
            home = fighter(first),
            away = fighter(second),
            broadcasts = emptyList(),
            eventName = title,
            venue = venue.ifBlank { null },
        )
    }

    /** "UFC 310: Pantoja vs. Asakura" -> ("Pantoja", "Asakura"). Null when it isn't a named bout. */
    private fun splitBout(title: String): Pair<String, String>? {
        val billed = title.substringAfterLast(": ")
        val sides = billed.split(Regex("\\s+(?:vs\\.?|v\\.)\\s+", RegexOption.IGNORE_CASE))
        if (sides.size != 2 || sides.any { it.isBlank() || it.any(Char::isDigit) }) return null
        return sides[0].trim() to sides[1].trim()
    }

    private fun fighter(name: String): Team {
        val surname = name.trim().split(Regex("\\s+")).lastOrNull().orEmpty()
        return Team(
            displayName = name,
            shortName = surname.ifBlank { name },
            nickname = surname,
            location = "",
            abbreviation = name.split(' ').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase(),
            logoUrl = null,
            score = null,
            winner = false,
        )
    }

    private fun getJson(url: String): kotlinx.serialization.json.JsonElement? {
        val request = Request.Builder().url(url).header("User-Agent", "EasyTV").build()
        val body = http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
        return json.parseToJsonElement(body)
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
        private const val SPORTSDB = "https://www.thesportsdb.com/api/v1/json/123"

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
