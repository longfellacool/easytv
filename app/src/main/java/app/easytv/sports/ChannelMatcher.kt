/*
 * Easy TV — Sports Hub, ported from VesperTV's live-scores feature
 * (https://github.com/NoXqc/VesperTV, GPL-3.0). Independent port; not affiliated with VesperTV.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.sports

import app.easytv.data.Channel
import app.easytv.data.Programme
import java.text.Normalizer

/** Why a channel was suggested for a game, shown next to it (as in VesperTV). */
enum class MatchReason(val label: String) {
    NAME("Found by its name"),
    GUIDE("Found in the guide"),
    TEAM_CHANNEL("Team's channel, no guide listing"),
    EVENT_FEED("Event / pay-per-view channel, no guide listing"),
    NETWORK("Broadcaster, no guide listing"),
}

data class ChannelMatch(val channel: Channel, val reason: MatchReason, val score: Int)

/**
 * Finds the channels in the viewer's playlist that show a game, the way VesperTV does:
 *  1. an event channel whose name names both teams ("NBA 05: Lakers @ Celtics"),
 *  2. a guide listing around the game's start time that names the teams,
 *  3. a channel that names one team and the league ("NBA: LAKERS"),
 *  4. the broadcaster ESPN lists for the game ("ESPN", "TNT", "FanDuel SN SO"), matched against
 *     the playlist's channel names.
 * Best first, at most [LIMIT] channels.
 */
class ChannelMatcher(channels: List<Channel>) {

    private class Entry(val channel: Channel, val name: String)

    private val entries = channels.map { Entry(it, " " + normalise(it.name) + " ") }

    fun match(game: Game, guideFor: (Channel) -> List<Programme>?): List<ChannelMatch> {
        if (game.isFight) return matchFight(game, guideFor)
        val home = teamTokens(game.home)
        val away = teamTokens(game.away)
        val league = " " + normalise(game.league.shortName) + " "
        val networks = game.broadcasts.map { normalise(it) }.filter { it.isNotBlank() }
        val windowStart = game.startMillis - 30 * 60_000L
        val windowEnd = game.startMillis + 3 * 60 * 60_000L

        val found = HashMap<String, ChannelMatch>()
        fun offer(m: ChannelMatch) {
            val old = found[m.channel.id]
            if (old == null || m.score > old.score) found[m.channel.id] = m
        }

        for (e in entries) {
            val hasHome = home.any { e.name.contains(it) }
            val hasAway = away.any { e.name.contains(it) }

            // 1. The channel's own name names the game.
            if (hasHome && hasAway) {
                offer(ChannelMatch(e.channel, MatchReason.NAME, 100))
                continue
            }

            // 2. The guide names the game around its start time.
            val listing = guideFor(e.channel)?.firstOrNull { p ->
                p.endMillis > windowStart && p.startMillis < windowEnd && run {
                    val t = " " + normalise(p.title + " " + (p.description ?: "")) + " "
                    val h = home.any { t.contains(it) }
                    val a = away.any { t.contains(it) }
                    (h && a) || ((h || a) && t.contains(league))
                }
            }
            if (listing != null) {
                offer(ChannelMatch(e.channel, MatchReason.GUIDE, 90))
                continue
            }

            // 3. A team's own channel: one team and the league in its name.
            if ((hasHome || hasAway) && e.name.contains(league)) {
                offer(ChannelMatch(e.channel, MatchReason.TEAM_CHANNEL, 70))
                continue
            }

            // 4. The listed broadcaster.
            val stripped = stripRegion(e.name)
            for (n in networks) {
                val exact = stripped == n || stripped.startsWith("$n HD") || stripped.startsWith("$n FHD") ||
                    stripped.startsWith("$n 4K") || stripped.startsWith("$n SD") || stripped.startsWith("$n EAST") ||
                    stripped.startsWith("$n US")
                val starts = stripped.startsWith("$n ")
                if (exact || starts) {
                    val usBonus = if (US_TAG.containsMatchIn(e.name)) 5 else 0
                    offer(ChannelMatch(e.channel, MatchReason.NETWORK, (if (exact) 55 else 45) + usBonus))
                    break
                }
            }
        }
        return found.values.sortedWith(compareByDescending<ChannelMatch> { it.score }.thenBy { it.channel.number }).take(LIMIT)
    }

    /**
     * Boxing and MMA: channels name a card by its event ("UFC 310"), its headliners' surnames
     * ("PANTOJA VS ASAKURA") or as a pay-per-view / event feed of the series ("UFC PPV 1").
     */
    private fun matchFight(game: Game, guideFor: (Channel) -> List<Programme>?): List<ChannelMatch> {
        val a = game.home.nickname.let(::normalise).takeIf { it.length >= 3 }?.let { " $it " }
        val b = game.away.nickname.let(::normalise).takeIf { it.length >= 3 }?.let { " $it " }
        val event = eventCode(game.eventName.orEmpty())
        val series = game.league.seriesPhrases.map { " " + normalise(it) + " " }
        val networks = game.broadcasts.map { normalise(it) }.filter { it.isNotBlank() }
        val windowStart = game.startMillis - 60 * 60_000L
        val windowEnd = game.startMillis + 7 * 60 * 60_000L

        fun namesBout(t: String) = a != null && b != null && t.contains(a) && t.contains(b)
        fun namesEvent(t: String) = event != null && t.contains(event)
        fun namesOne(t: String) = (a != null && t.contains(a)) || (b != null && t.contains(b))
        fun namesSeries(t: String) = series.any { t.contains(it) }

        val found = HashMap<String, ChannelMatch>()
        fun offer(m: ChannelMatch) {
            val old = found[m.channel.id]
            if (old == null || m.score > old.score) found[m.channel.id] = m
        }
        for (e in entries) {
            if (namesBout(e.name) || namesEvent(e.name)) {
                offer(ChannelMatch(e.channel, MatchReason.NAME, 100)); continue
            }
            val listed = guideFor(e.channel)?.any { p ->
                p.endMillis > windowStart && p.startMillis < windowEnd && run {
                    val t = " " + normalise(p.title + " " + (p.description ?: "")) + " "
                    namesBout(t) || namesEvent(t) || (namesSeries(t) && namesOne(t))
                }
            } == true
            if (listed) {
                offer(ChannelMatch(e.channel, MatchReason.GUIDE, 90)); continue
            }
            if (namesSeries(e.name) && PPV.containsMatchIn(e.name)) {
                offer(ChannelMatch(e.channel, MatchReason.EVENT_FEED, 60)); continue
            }
            val stripped = stripRegion(e.name)
            if (networks.any { n -> stripped == n || stripped.startsWith("$n ") }) {
                offer(ChannelMatch(e.channel, MatchReason.NETWORK, 45))
            }
        }
        return found.values.sortedWith(compareByDescending<ChannelMatch> { it.score }.thenBy { it.channel.number }).take(LIMIT)
    }

    /** "UFC 310: Pantoja vs. Asakura" -> " UFC 310 "; "UFC Fight Night: …" has no number -> null. */
    private fun eventCode(name: String): String? {
        val m = EVENT_NUMBER.find(normalise(name)) ?: return null
        return " ${m.value} "
    }

    /** The names a channel or guide might use for a team, each padded with spaces for whole-word matching. */
    private fun teamTokens(t: Team): List<String> {
        val names = linkedSetOf(t.displayName, t.shortName, t.nickname)
        // "Lakers" is safe on its own; very short nicknames ("Sky", "Red") are not, so need the city too.
        return names.map { normalise(it) }
            .filter { it.length >= 4 }
            .map { " $it " }
            .ifEmpty { listOf(" " + normalise(t.displayName) + " ") }
    }

    /** "US: ESPN HD" / "USA | ESPN" / "(US) ESPN" -> "ESPN HD". */
    private fun stripRegion(padded: String): String =
        padded.trim().replace(REGION_PREFIX, "").trim()

    companion object {
        const val LIMIT = 8
        private val REGION_PREFIX = Regex("^(US|USA|UK|CA|CAN|EN|ENG|NA)\\s+")
        private val US_TAG = Regex("\\b(US|USA)\\b")
        private val PPV = Regex("\\b(PPV|PAY PER VIEW|EVENT|EVENTS|FIGHT NIGHT|LIVE)\\b")
        private val EVENT_NUMBER = Regex("\\b(UFC|PFL|BKFC) \\d{1,4}\\b")

        /** Upper case, accents removed, punctuation turned into spaces, spaces collapsed. */
        fun normalise(s: String): String {
            val plain = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            return plain.uppercase().replace(Regex("[^A-Z0-9+]+"), " ").trim()
        }
    }
}
