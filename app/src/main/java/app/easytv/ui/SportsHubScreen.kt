/*
 * Easy TV — Sports Hub, ported from VesperTV's live-scores feature
 * (https://github.com/NoXqc/VesperTV, GPL-3.0). Independent port; not affiliated with VesperTV.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.easytv.HomeTab
import app.easytv.TvViewModel
import app.easytv.sports.ChannelMatch
import app.easytv.sports.DefaultLeagues
import app.easytv.sports.FightLeagues
import app.easytv.sports.Game
import app.easytv.sports.GameState
import app.easytv.sports.MatchReason
import app.easytv.sports.Team
import coil.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.android.awaitFrame

/**
 * Sports Hub: today's games from ESPN with live scores, each matched to the channels in your
 * playlist that show it. Leagues on the left; press OK on a game to pick a channel and watch.
 */
@Composable
fun SportsHubScreen(vm: TvViewModel) {
    var picking by remember { mutableStateOf<Game?>(null) }
    val games = vm.sportsGames
    val fights = vm.sportsFights
    val (dayStart, dayEnd) = remember(vm.sportsDay) { dayBounds(vm.sportsDay) }
    val fightsThatDay = fights.filter { it.startMillis in dayStart until dayEnd }
    val live = (games + fights).count { it.state == GameState.LIVE }
    val upcomingFights = fights.filter { it.state != GameState.POST || System.currentTimeMillis() - it.startMillis < 36 * 3_600_000L }
    val shown = when (vm.sportsFilter) {
        TvViewModel.SPORTS_ALL -> (games + fightsThatDay).sortedWith(compareBy<Game>({ order(it.state) }, { it.startMillis }))
        TvViewModel.SPORTS_LIVE -> (games + fights).filter { it.state == GameState.LIVE }
        TvViewModel.SPORTS_FIGHTS -> upcomingFights
        else -> if (FightLeagues.any { it.id == vm.sportsFilter }) upcomingFights.filter { it.league.id == vm.sportsFilter }
        else games.filter { it.league.id == vm.sportsFilter }
    }
    val isFightView = vm.sportsFilter == TvViewModel.SPORTS_FIGHTS || FightLeagues.any { it.id == vm.sportsFilter }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        HomeMenu(HomeTab.SPORTS, onGuide = vm::openGuide, onSports = {}, onMovies = vm::openMovies, onSettings = vm::openSettings, onShows = vm::openShows)
        if (isCompactScreen()) {
            // Phone: groups as a row of chips above the list.
            Column(Modifier.fillMaxSize()) {
                LeagueChips(vm, games, fightsThatDay, live, upcomingFights)
                GamesPane(vm, games, shown, isFightView, onPick = { picking = it }, Modifier.fillMaxSize().padding(horizontal = 10.dp))
            }
        } else {
        Row(Modifier.fillMaxSize()) {
            // ---- League rail ----
            LazyColumn(
                Modifier
                    .width(240.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surface),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                item {
                    Text("Sports Hub", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 10.dp, bottom = 12.dp))
                }
                item {
                    LeagueEntry("●  Live now ($live)", vm.sportsFilter == TvViewModel.SPORTS_LIVE) {
                        vm.filterSports(TvViewModel.SPORTS_LIVE)
                    }
                }
                item {
                    LeagueEntry("All games (${games.size + fightsThatDay.size})", vm.sportsFilter == TvViewModel.SPORTS_ALL) {
                        vm.filterSports(TvViewModel.SPORTS_ALL)
                    }
                }
                val counts = games.groupingBy { it.league.id }.eachCount()
                items(DefaultLeagues.filter { (counts[it.id] ?: 0) > 0 }, key = { it.id }) { league ->
                    LeagueEntry("${league.name} (${counts[league.id]})", vm.sportsFilter == league.id) {
                        vm.filterSports(league.id)
                    }
                }
                item {
                    Text(
                        "Boxing & MMA",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 12.dp, top = 18.dp, bottom = 6.dp),
                    )
                }
                item {
                    LeagueEntry("🥊  All fights (${upcomingFights.size})", vm.sportsFilter == TvViewModel.SPORTS_FIGHTS) {
                        vm.filterSports(TvViewModel.SPORTS_FIGHTS)
                    }
                }
                items(FightLeagues, key = { it.id }) { league ->
                    val n = upcomingFights.count { it.league.id == league.id }
                    LeagueEntry("${league.name} ($n)", vm.sportsFilter == league.id) { vm.filterSports(league.id) }
                }
            }

            // ---- Games ----
            GamesPane(vm, games, shown, isFightView, onPick = { picking = it }, Modifier.weight(1f).padding(horizontal = 16.dp))
        }
        }
    }

    picking?.let { game ->
        WatchGameDialog(
            game = game,
            matches = vm.sportsMatches[game.key].orEmpty(),
            onWatch = { picking = null; vm.watch(it.channel) },
            onClose = { picking = null },
        )
    }
}

/** The list of games (or fights) with its day / refresh bar, and the empty and loading states. */
@Composable
private fun GamesPane(
    vm: TvViewModel,
    games: List<Game>,
    shown: List<Game>,
    isFightView: Boolean,
    onPick: (Game) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        if (isFightView) FightsBar(vm) else DayBar(vm)
        when {
            vm.sportsLoading && games.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            vm.sportsError != null && games.isEmpty() -> Message(vm.sportsError.orEmpty())
            shown.isEmpty() -> Message(
                when {
                    vm.sportsFilter == TvViewModel.SPORTS_LIVE -> "No games are live right now."
                    isFightView -> "No fights found in the next few weeks."
                    else -> "No games on this day."
                },
            )
            else -> GameList(vm, shown, onPick = onPick)
        }
    }
}

/** Phone layout: Live now, All games, each league, then the fight groups, as chips. */
@Composable
private fun LeagueChips(vm: TvViewModel, games: List<Game>, fightsThatDay: List<Game>, live: Int, upcomingFights: List<Game>) {
    val counts = games.groupingBy { it.league.id }.eachCount()
    val chips = buildList {
        add(TvViewModel.SPORTS_LIVE to "● Live ($live)")
        add(TvViewModel.SPORTS_ALL to "All (${games.size + fightsThatDay.size})")
        DefaultLeagues.filter { (counts[it.id] ?: 0) > 0 }.forEach { add(it.id to "${it.shortName} (${counts[it.id]})") }
        add(TvViewModel.SPORTS_FIGHTS to "🥊 Fights (${upcomingFights.size})")
        FightLeagues.forEach { l -> add(l.id to "${l.name} (${upcomingFights.count { it.league.id == l.id }})") }
    }
    androidx.compose.foundation.lazy.LazyRow(
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(chips, key = { it.first }) { (id, label) ->
            androidx.compose.material3.FilterChip(
                selected = vm.sportsFilter == id,
                onClick = { vm.filterSports(id) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
private fun DayBar(vm: TvViewModel) {
    val time = rememberTimeFormatter()
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.changeSportsDay(-1) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous day")
        }
        Text(dayLabel(vm.sportsDay), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        IconButton(onClick = { vm.changeSportsDay(1) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next day")
        }
        Spacer(Modifier.weight(1f))
        if (vm.sportsUpdatedAt > 0) {
            Text(
                "Scores updated ${time(vm.sportsUpdatedAt)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (vm.sportsLoading) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        } else {
            IconButton(onClick = vm::refreshSports) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh scores") }
        }
    }
}

@Composable
private fun GameList(vm: TvViewModel, games: List<Game>, onPick: (Game) -> Unit) {
    val compact = isCompactScreen()
    val first = remember { FocusRequester() }
    LaunchedEffect(games.firstOrNull()?.key) {
        awaitFrame()
        runCatching { first.requestFocus() }
    }
    LazyColumn(
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(games, key = { it.key }) { game ->
            val modifier = if (game.key == games.first().key) Modifier.focusRequester(first) else Modifier
            when {
                compact -> CompactGameCard(game, vm.sportsMatches[game.key].orEmpty(), onClick = { onPick(game) }, modifier = modifier)
                game.isFight -> FightCard(game, vm.sportsMatches[game.key].orEmpty(), onClick = { onPick(game) }, modifier = modifier)
                else -> GameCard(game, vm.sportsMatches[game.key].orEmpty(), onClick = { onPick(game) }, modifier = modifier)
            }
        }
    }
}

@Composable
private fun GameCard(game: Game, matches: List<ChannelMatch>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val time = rememberTimeFormatter()
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 112.dp)
            .background(if (focused) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface, shape)
            .border(if (focused) 3.dp else 1.dp, if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // League and status
        Column(Modifier.width(120.dp)) {
            Text(game.league.shortName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            when (game.state) {
                GameState.LIVE -> {
                    Text(
                        "LIVE",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Black,
                        color = Color.White,
                        modifier = Modifier.background(Color(0xFFD32F2F), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(game.statusText, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                }
                GameState.PRE -> Text(time(game.startMillis), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                GameState.POST -> Text(game.statusText.ifBlank { "Final" }, style = MaterialTheme.typography.titleMedium)
            }
        }

        // Teams and scores
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TeamLine(game.away, game.state)
            TeamLine(game.home, game.state)
        }

        Spacer(Modifier.width(16.dp))

        // Where to watch
        Column(Modifier.width(260.dp)) {
            if (game.broadcasts.isNotEmpty()) {
                Text(
                    "TV: " + game.broadcasts.joinToString(", "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
            }
            val best = matches.firstOrNull()
            if (best != null) {
                Text(
                    "▶ " + best.channel.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    best.reason.label + if (matches.size > 1) "  ·  ${matches.size - 1} more" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (game.state != GameState.POST) {
                Text("No channel found", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A boxing or MMA card: event name, headliners, date and time, venue and where to watch. */
@Composable
private fun FightCard(game: Game, matches: List<ChannelMatch>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val time = rememberTimeFormatter()
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 112.dp)
            .background(if (focused) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface, shape)
            .border(if (focused) 3.dp else 1.dp, if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(150.dp)) {
            Text(game.league.shortName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            when (game.state) {
                GameState.LIVE -> Text(
                    "LIVE",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Black,
                    color = Color.White,
                    modifier = Modifier.background(Color(0xFFD32F2F), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                )
                GameState.POST -> Text("Finished", style = MaterialTheme.typography.titleMedium)
                GameState.PRE -> {
                    Text(shortDate(game.startMillis), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(time(game.startMillis), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                game.eventName ?: game.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (game.home.displayName.isNotBlank() && game.away.displayName.isNotBlank()) {
                Text(
                    "${game.home.displayName}  vs  ${game.away.displayName}",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            game.venue?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.width(260.dp)) {
            if (game.broadcasts.isNotEmpty()) {
                Text(
                    "TV: " + game.broadcasts.joinToString(", "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
            }
            val best = matches.firstOrNull()
            if (best != null) {
                Text(
                    "▶ " + best.channel.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    best.reason.label + if (matches.size > 1) "  ·  ${matches.size - 1} more" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (game.state != GameState.POST) {
                Text("No channel found yet", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Phone layout of a game or fight: everything stacked so it fits a narrow screen. */
@Composable
private fun CompactGameCard(game: Game, matches: List<ChannelMatch>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val time = rememberTimeFormatter()
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(game.league.shortName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            when (game.state) {
                GameState.LIVE -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "LIVE",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Black,
                        color = Color.White,
                        modifier = Modifier.background(Color(0xFFD32F2F), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                    if (game.statusText.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(game.statusText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                GameState.PRE -> Text(
                    (if (game.isFight) shortDate(game.startMillis) + " · " else "") + time(game.startMillis),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                GameState.POST -> Text(game.statusText.ifBlank { "Final" }, style = MaterialTheme.typography.titleMedium)
            }
        }
        if (game.isFight) {
            Text(game.eventName ?: game.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (game.home.displayName.isNotBlank() && game.away.displayName.isNotBlank()) {
                Text("${game.home.displayName} vs ${game.away.displayName}", style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            TeamLine(game.away, game.state)
            TeamLine(game.home, game.state)
        }
        if (game.broadcasts.isNotEmpty()) {
            Text("TV: " + game.broadcasts.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        matches.firstOrNull()?.let { best ->
            Text(
                "▶ " + best.channel.name + if (matches.size > 1) "  (+${matches.size - 1} more)" else "",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FightsBar(vm: TvViewModel) {
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Upcoming fights", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        if (vm.sportsLoading) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        } else {
            IconButton(onClick = vm::refreshSports) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
    }
}

@Composable
private fun TeamLine(team: Team, state: GameState) {
    val showScore = state != GameState.PRE && team.score != null
    val dim = state == GameState.POST && !team.winner
    Row(verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(model = team.logoUrl, contentDescription = null, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            team.displayName,
            style = MaterialTheme.typography.titleMedium,
            color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (showScore) {
            Text(
                team.score.orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Black,
                color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun LeagueEntry(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Text(
        text = label,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = when {
            focused -> MaterialTheme.colorScheme.onPrimary
            selected -> MaterialTheme.colorScheme.onPrimaryContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    focused -> MaterialTheme.colorScheme.primary
                    selected -> MaterialTheme.colorScheme.primaryContainer
                    else -> MaterialTheme.colorScheme.surface
                },
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Pick which of your channels to watch a game on. */
@Composable
private fun WatchGameDialog(game: Game, matches: List<ChannelMatch>, onWatch: (ChannelMatch) -> Unit, onClose: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { awaitFrame(); runCatching { first.requestFocus() } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(game.title) },
        text = {
            if (matches.isEmpty()) {
                Text(
                    "No channel in your playlist names this game." +
                        if (game.broadcasts.isNotEmpty()) "\n\nIt's on: ${game.broadcasts.joinToString(", ")}." else "",
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.heightIn(max = 420.dp)) {
                    items(matches, key = { it.channel.id }) { m ->
                        BigTile(
                            onClick = { onWatch(m) },
                            modifier = Modifier.fillMaxWidth().then(if (m === matches.first()) Modifier.focusRequester(first) else Modifier),
                        ) { focused ->
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Text(
                                    "${m.channel.number}  ${m.channel.name}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (focused) EasyColors.OnFocus else EasyColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    m.reason.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (focused) EasyColors.OnFocus else EasyColors.SoftText,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

private fun order(s: GameState) = when (s) { GameState.LIVE -> 0; GameState.PRE -> 1; GameState.POST -> 2 }

/** The selected day as local midnight to midnight. */
private fun dayBounds(offset: Int): Pair<Long, Long> {
    val cal = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, offset)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val start = cal.timeInMillis
    cal.add(Calendar.DAY_OF_YEAR, 1)
    return start to cal.timeInMillis
}

private fun shortDate(millis: Long): String = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(java.util.Date(millis))

private fun dayLabel(offset: Int): String = when (offset) {
    0 -> "Today"
    1 -> "Tomorrow"
    -1 -> "Yesterday"
    else -> {
        val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }
        SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(cal.time)
    }
}
