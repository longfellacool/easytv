/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.easytv.HomeTab
import app.easytv.MovieRow
import app.easytv.TvViewModel
import app.easytv.addons.MetaItem
import app.easytv.addons.WatchEntry
import app.easytv.addons.WatchProgressStore
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.android.awaitFrame

/** Free, official Stremio catalog add-on (film listings only, no sources). */
const val CINEMETA_URL = "https://v3-cinemeta.strem.io/manifest.json"

/**
 * The MOVIES and TV SHOWS tabs: "Continue watching", a search box, then rows of posters from
 * your add-ons' movie (or TV show) lists. Press OK on a movie and it gets ready and plays by
 * itself; a TV show opens its episodes.
 */
@Composable
fun MoviesScreen(vm: TvViewModel, showsTab: Boolean) {
    val rows = vm.catalogRows(series = showsTab)
    val started = vm.continueWatching.filter { it.isSeries == showsTab }
    var removing by remember { mutableStateOf<WatchEntry?>(null) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        HomeMenu(
            if (showsTab) HomeTab.SHOWS else HomeTab.MOVIES,
            onGuide = vm::openGuide,
            onSports = vm::openSports,
            onMovies = if (showsTab) vm::openMovies else ({}),
            onSettings = vm::openSettings,
            onShows = if (showsTab) ({}) else vm::openShows,
            onSleep = vm::openSleepMenu,
            sleepOn = vm.sleepAt > 0L,
        )
        if (rows.isEmpty() && started.isEmpty() && vm.addons.isEmpty()) {
            NoAddons(vm)
        } else {
            val first = remember { FocusRequester() }
            var focusedOnce by remember { mutableStateOf(false) }
            LazyColumn(
                contentPadding = PaddingValues(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item(key = "search") { SearchBar(vm, showsTab) }
                val movies = vm.searchMovies
                val shows = vm.searchShows
                if (vm.searching || movies != null || shows != null) {
                    item(key = "search-results") { SearchResults(vm, movies, shows, showsFirst = showsTab) }
                } else {
                    if (started.isNotEmpty()) {
                        item(key = "continue") {
                            if (!focusedOnce) LaunchedEffect(Unit) { awaitFrame(); runCatching { first.requestFocus() }; focusedOnce = true }
                            ContinueRow(started, first, onOpen = vm::resume, onHold = { removing = it })
                        }
                    }
                    val saved = vm.myList.filter { it.isSeries == showsTab }
                    if (saved.isNotEmpty()) {
                        item(key = "mylist") {
                            if (started.isEmpty() && !focusedOnce) LaunchedEffect(Unit) { awaitFrame(); runCatching { first.requestFocus() }; focusedOnce = true }
                            CatalogRow("My List", saved, firstFocus = if (started.isEmpty()) first else null, onOpen = vm::openMovie)
                        }
                    }
                    if (started.isEmpty() && saved.isEmpty() && rows.isEmpty()) {
                        item(key = "none") {
                            Text(
                                if (showsTab) "None of your add-ons list TV shows. Cinemeta does — add it in Settings."
                                else "None of your add-ons list movies. Cinemeta does — add it in Settings.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 24.dp),
                            )
                        }
                    }
                    items(rows, key = { it.key }) { row ->
                        LaunchedEffect(row.key) { vm.ensureCatalog(row) }
                        val items = vm.catalogItems[row.key]
                        val isFirstRow = row.key == rows.first().key && started.isEmpty() && saved.isEmpty()
                        if (isFirstRow && !items.isNullOrEmpty() && !focusedOnce) {
                            LaunchedEffect(Unit) { awaitFrame(); runCatching { first.requestFocus() }; focusedOnce = true }
                        }
                        CatalogRow(
                            title = "${row.catalog.name}  ·  ${row.addon.name}",
                            items = items,
                            firstFocus = if (isFirstRow) first else null,
                            onOpen = vm::openMovie,
                        )
                    }
                }
            }
        }
    }

    vm.selectedMovie?.let { TitlePage(vm, it) }
    if (vm.linkPickerOpen) LinkPicker(vm)
    removing?.let { entry ->
        ChoiceDialog(
            title = "Remove from Continue watching?",
            message = entry.name + (entry.episodeLabel?.let { " · $it" } ?: ""),
            confirm = "Remove",
            onConfirm = { vm.removeFromContinue(entry); removing = null },
            onDismiss = { removing = null },
        )
    }
}

/** "Continue watching": the movies or shows you've started, with how far you got. */
@Composable
private fun ContinueRow(entries: List<WatchEntry>, firstFocus: FocusRequester, onOpen: (WatchEntry) -> Unit, onHold: (WatchEntry) -> Unit) {
    Column {
        Row(Modifier.padding(start = 24.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
            Text("Continue watching", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(14.dp))
            Text("$holdWords for $holdSecondsText to remove", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(entries, key = { it.key }) { entry ->
                ContinueCard(
                    entry,
                    onClick = { onOpen(entry) },
                    onHold = { onHold(entry) },
                    modifier = if (entry.key == entries.first().key) Modifier.focusRequester(firstFocus) else Modifier,
                )
            }
        }
    }
}

@Composable
private fun ContinueCard(entry: WatchEntry, onClick: () -> Unit, onHold: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier
            .width(250.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickOrHold(onClick = onClick, onHold = onHold),
    ) {
        Box(
            Modifier
                .size(width = 250.dp, height = 140.dp)
                .focusLift(focused, 1.05f)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(if (focused) 3.dp else 0.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(entry.name, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(8.dp))
            AsyncImage(model = entry.background ?: entry.poster, contentDescription = entry.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Text(
                "▶",
                fontSize = 26.sp,
                color = Color.White,
                modifier = Modifier.background(Color(0x99000000), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 6.dp),
            )
            // How far through: a yellow bar along the bottom.
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(6.dp).background(Color(0x88FFFFFF))) {
                Box(Modifier.fillMaxWidth(entry.fraction).height(6.dp).background(MaterialTheme.colorScheme.primary))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            entry.name,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.SemiBold,
            color = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val left = (entry.durationMs - entry.positionMs).coerceAtLeast(0)
        val detail = listOfNotNull(
            entry.episodeLabel,
            when {
                entry.positionMs == 0L && entry.isSeries -> "Next episode"
                entry.durationMs > 0 -> "${(left / 60_000).coerceAtLeast(1)} min left"
                else -> null
            },
        ).joinToString("  ·  ")
        if (detail.isNotBlank()) {
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SearchBar(vm: TvViewModel, showsTab: Boolean) {
    var text by rememberSaveable { mutableStateOf(vm.searchQuery) }
    var stremioOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RemoteTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(if (showsTab) "Search TV shows and movies" else "Search movies and TV shows") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.weight(1f),
        )
        Button(onClick = { vm.search(text) }, enabled = text.isNotBlank()) {
            Icon(Icons.Filled.Search, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Search")
        }
        if (vm.searchMovies != null || vm.searchShows != null || vm.searching) {
            OutlinedButton(onClick = { text = ""; vm.clearSearch() }) { Text("Clear") }
        }
        // Stremio account: sign in to bring its add-ons here.
        OutlinedButton(onClick = { stremioOpen = true }) {
            Text(
                if (isCompactScreen()) (if (vm.stremioEmail != null) "✓" else "Stremio")
                else if (vm.stremioEmail != null) "✓  Stremio" else "Sign in to Stremio",
            )
        }
    }
    if (stremioOpen) StremioDialog(vm, onClose = { stremioOpen = false })
}

@Composable
private fun SearchResults(vm: TvViewModel, movies: List<MetaItem>?, shows: List<MetaItem>?, showsFirst: Boolean) {
    val first = remember { FocusRequester() }
    val firstId = (if (showsFirst) shows.orEmpty() + movies.orEmpty() else movies.orEmpty() + shows.orEmpty()).firstOrNull()?.id
    LaunchedEffect(firstId) { if (firstId != null) { awaitFrame(); runCatching { first.requestFocus() } } }
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (vm.searching) {
            Row(Modifier.padding(start = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Searching for \"${vm.searchQuery}\"…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (movies.isNullOrEmpty() && shows.isNullOrEmpty()) {
            Text(
                if (vm.addons.none { a -> a.catalogs.any { it.supportsSearch } }) "None of your add-ons can search. Cinemeta can — add it in Settings."
                else "Nothing found for \"${vm.searchQuery}\".",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp),
            )
        }
        val movieRow: @Composable () -> Unit = {
            if (!movies.isNullOrEmpty()) {
                CatalogRow(
                    "Movies matching \"${vm.searchQuery}\"",
                    movies,
                    firstFocus = if (!showsFirst || shows.isNullOrEmpty()) first else null,
                    onOpen = vm::openMovie,
                )
            }
        }
        val showRow: @Composable () -> Unit = {
            if (!shows.isNullOrEmpty()) {
                CatalogRow(
                    "TV shows matching \"${vm.searchQuery}\"",
                    shows,
                    firstFocus = if (showsFirst || movies.isNullOrEmpty()) first else null,
                    onOpen = vm::openMovie,
                )
            }
        }
        if (showsFirst) { showRow(); movieRow() } else { movieRow(); showRow() }
        val basis = vm.searchSuggestFor
        val key = vm.searchSuggestKey()
        if (!vm.searching && basis != null && key != null) {
            SimilarRow(vm, "You might also like  ·  more like ${basis.name}", key, loading = true, startPadding = 24)
        }
    }
}

@Composable
private fun CatalogRow(title: String, items: List<MetaItem>?, firstFocus: FocusRequester?, onOpen: (MetaItem) -> Unit) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 24.dp, top = 8.dp, bottom = 10.dp),
        )
        when {
            items == null -> Box(Modifier.height(80.dp).padding(start = 24.dp), contentAlignment = Alignment.CenterStart) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            }
            items.isEmpty() -> Text(
                "Nothing in this list right now.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp),
            )
            else -> LazyRow(
                contentPadding = PaddingValues(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(items, key = { it.type + it.id }) { item ->
                    PosterCard(
                        item,
                        onClick = { onOpen(item) },
                        modifier = if (firstFocus != null && item.id == items.first().id) Modifier.focusRequester(firstFocus) else Modifier,
                    )
                }
            }
        }
    }
}

@Composable
private fun PosterCard(item: MetaItem, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier
            .width(140.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
    ) {
        Box(
            Modifier
                .size(width = 140.dp, height = 210.dp)
                .focusLift(focused, 1.06f)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(if (focused) 3.dp else 0.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(item.name, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(8.dp))
            AsyncImage(model = item.poster, contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(6.dp))
        Text(
            item.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal,
            color = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            listOfNotNull(if (item.isSeries) "TV show" else null, item.releaseInfo).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NoAddons(vm: TvViewModel) {
    val focus = remember { FocusRequester() }
    var stremioOpen by remember { mutableStateOf(false) }
    if (stremioOpen) StremioDialog(vm, onClose = { stremioOpen = false })
    LaunchedEffect(Unit) { awaitFrame(); runCatching { focus.requestFocus() } }
    Column(
        Modifier.fillMaxSize().padding(48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("No movie add-ons yet", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(12.dp))
        Text(
            "Movies and TV shows come from Stremio add-ons. Add one in Settings by pasting its link, or from your phone with a QR code.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 700.dp),
        )
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            Button(onClick = { stremioOpen = true }, modifier = Modifier.focusRequester(focus)) { Text("Sign in to Stremio") }
            OutlinedButton(onClick = vm::openSettings) { Text("Open Settings") }
            OutlinedButton(onClick = { vm.installAddon(CINEMETA_URL) }, enabled = !vm.addonBusy) {
                Text(if (vm.addonBusy) "Adding…" else "Add Cinemeta (free listings)")
            }
        }
        vm.addonMessage?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * A movie's or TV show's page. Sources are never shown: a movie gets ready in the background and
 * plays by itself; a TV show lists its seasons and episodes, and an episode plays the same way.
 */
@Composable
private fun TitlePage(vm: TvViewModel, title: MetaItem) {
    Dialog(onDismissRequest = vm::closeMovie, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler { vm.closeMovie() }
        androidx.compose.runtime.key(title.type + title.id) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            AsyncImage(model = title.background, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xF2000000), Color(0xCC000000), Color(0x66000000)))))
            if (isCompactScreen()) {
                CompactTitlePage(vm, title)
                return@Box
            }
            Row(Modifier.fillMaxSize().padding(40.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                AsyncImage(
                    model = title.poster,
                    contentDescription = title.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(width = 220.dp, height = 330.dp).clip(RoundedCornerShape(12.dp)),
                )
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(title.name, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    val facts = listOfNotNull(if (title.isSeries) "TV show" else null, title.releaseInfo, title.runtime, title.rating?.let { "★ $it" }).joinToString("   ")
                    if (facts.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(facts, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    if (title.genres.isNotEmpty()) {
                        Text(title.genres.joinToString(" · "), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    title.description?.let {
                        Spacer(Modifier.height(14.dp))
                        Text(it, style = MaterialTheme.typography.bodyLarge, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 760.dp))
                    }
                    Spacer(Modifier.height(24.dp))
                    PlayStatus(vm, showPlayButton = !title.isSeries)
                    Spacer(Modifier.height(12.dp))
                    MyListButton(vm, title)
                    if (title.isSeries) {
                        Spacer(Modifier.height(16.dp))
                        Episodes(vm, title)
                    }
                    Spacer(Modifier.height(24.dp))
                    SimilarRow(vm, "More like this", vm.similarKey(title), loading = true, startPadding = 0)
                }
            }
        }
        }
    }
}

/** Phone layout of a title page: small poster beside the name, everything else below it. */
@Composable
private fun CompactTitlePage(vm: TvViewModel, title: MetaItem) {
    Column(Modifier.fillMaxSize().background(Color(0xCC000000)).verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AsyncImage(
                model = title.poster,
                contentDescription = title.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 110.dp, height = 165.dp).clip(RoundedCornerShape(10.dp)),
            )
            Column(Modifier.weight(1f)) {
                Text(title.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                val facts = listOfNotNull(if (title.isSeries) "TV show" else null, title.releaseInfo, title.runtime, title.rating?.let { "★ $it" }).joinToString("  ")
                if (facts.isNotBlank()) Text(facts, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                if (title.genres.isNotEmpty()) {
                    Text(title.genres.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        title.description?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = MaterialTheme.typography.bodyLarge)
        }
        Spacer(Modifier.height(18.dp))
        PlayStatus(vm, showPlayButton = !title.isSeries)
        Spacer(Modifier.height(12.dp))
        MyListButton(vm, title)
        if (title.isSeries) {
            Spacer(Modifier.height(16.dp))
            Episodes(vm, title)
        }
        Spacer(Modifier.height(20.dp))
        SimilarRow(vm, "More like this", vm.similarKey(title), loading = true, startPadding = 0)
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = vm::closeMovie) { Text("Back") }
    }
}

/** "Getting it ready…", why nothing played, or a Play button — never a list of sources. */
@Composable
private fun PlayStatus(vm: TvViewModel, showPlayButton: Boolean) {
    val status = vm.movieAutoStatus
    val problem = vm.movieProblem
    val focus = remember { FocusRequester() }
    LaunchedEffect(status == null, problem) {
        if (status == null && (problem != null || showPlayButton)) { awaitFrame(); runCatching { focus.requestFocus() } }
    }
    when {
        status != null -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
            Spacer(Modifier.width(14.dp))
            Text("$status It will start playing by itself.", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        }
        problem != null -> Column {
            Text(problem, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.widthIn(max = 760.dp))
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (vm.pickableLinks.isNotEmpty()) {
                    Button(onClick = vm::openLinkPicker, modifier = Modifier.focusRequester(focus)) { Text("Choose a link myself") }
                    OutlinedButton(onClick = vm::retryPlay) { Text("Try again") }
                } else {
                    Button(onClick = vm::retryPlay, modifier = Modifier.focusRequester(focus)) { Text("Try again") }
                }
                OutlinedButton(onClick = vm::closeMovie) { Text("Back") }
            }
        }
        showPlayButton && vm.resumeOfferMs > 0 -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { vm.playMovie(fromStart = false) }, modifier = Modifier.focusRequester(focus)) {
                Text("▶  Resume from ${WatchProgressStore.formatTime(vm.resumeOfferMs)}")
            }
            OutlinedButton(onClick = { vm.playMovie(fromStart = true) }) { Text("Start over") }
        }
        showPlayButton -> Button(onClick = { vm.playMovie(fromStart = true) }, modifier = Modifier.focusRequester(focus)) { Text("▶  Play") }
    }
}

@Composable
private fun Episodes(vm: TvViewModel, show: MetaItem) {
    val episodes = show.episodes
    if (episodes.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text("Loading episodes…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val seasons = episodes.map { it.season }.distinct().sortedWith(compareBy<Int>({ it == 0 }, { it })) // specials last
    val upTo = vm.continueFor(show)?.let { entry -> episodes.firstOrNull { it.id == entry.videoId }?.let { entry to it } }
    var season by remember(show.id) { mutableIntStateOf(upTo?.second?.season?.takeIf { it in seasons } ?: seasons.first()) }
    val firstEpisode = remember { FocusRequester() }
    if (upTo != null) {
        val (entry, ep) = upTo
        Button(onClick = vm::continueShow, modifier = Modifier.focusRequester(firstEpisode)) {
            Text(
                if (entry.positionMs > 0) "▶  Continue S${ep.season} E${ep.episode} from ${WatchProgressStore.formatTime(entry.positionMs)}"
                else "▶  Play next: S${ep.season} E${ep.episode}",
            )
        }
        Spacer(Modifier.height(16.dp))
    }
    LaunchedEffect(show.id) { if (vm.movieAutoStatus == null && vm.movieProblem == null) { awaitFrame(); runCatching { firstEpisode.requestFocus() } } }

    Text("Seasons", style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        seasons.forEach { s ->
            FilterChip(selected = s == season, onClick = { season = s }, label = { Text(if (s == 0) "Specials" else "Season $s") })
        }
    }
    Spacer(Modifier.height(14.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.widthIn(max = 820.dp)) {
        episodes.filter { it.season == season }.forEachIndexed { i, ep ->
            BigTile(
                onClick = { vm.playEpisode(ep) },
                modifier = Modifier.fillMaxWidth().then(if (i == 0 && upTo == null) Modifier.focusRequester(firstEpisode) else Modifier),
            ) { focused ->
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (ep.thumbnail != null) {
                        AsyncImage(
                            model = ep.thumbnail,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(width = 128.dp, height = 72.dp).clip(RoundedCornerShape(8.dp)),
                        )
                        Spacer(Modifier.width(14.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${ep.episode}.  ${ep.title}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (focused) EasyColors.OnFocus else EasyColors.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val spot = vm.watchedSpot(ep.id)
                        if (spot != null && spot.second > 0) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                                Box(Modifier.width(120.dp).height(5.dp).background(Color(0x55FFFFFF), RoundedCornerShape(3.dp))) {
                                    Box(Modifier.fillMaxWidth((spot.first.toFloat() / spot.second).coerceIn(0f, 1f)).height(5.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)))
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Resumes at ${WatchProgressStore.formatTime(spot.first)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (focused) EasyColors.OnFocus else MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        val sub = listOfNotNull(ep.released, ep.overview).joinToString("  ·  ")
                        if (sub.isNotBlank()) {
                            Text(
                                sub,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (focused) EasyColors.OnFocus else EasyColors.SoftText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * "More like this": titles sharing the genres of the one you're looking at (or of the best
 * search match). Choosing one opens its page; Back comes back here.
 */
@Composable
private fun SimilarRow(vm: TvViewModel, title: String, key: String, loading: Boolean, startPadding: Int) {
    val items = vm.similarItems[key]
    if (items != null && items.isEmpty()) return
    Column {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = startPadding.dp, top = 8.dp, bottom = 10.dp),
        )
        if (items == null) {
            if (loading) {
                Row(Modifier.padding(start = startPadding.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Finding similar titles…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            LazyRow(
                contentPadding = PaddingValues(start = startPadding.dp, end = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(items, key = { it.type + it.id }) { item ->
                    PosterCard(item, onClick = { vm.openSuggestion(item) })
                }
            }
        }
    }
}

/**
 * Every link the add-ons found, for when auto-play couldn't get one going: pick one and it plays
 * straight away. Links that were already tried are marked.
 */
@Composable
private fun LinkPicker(vm: TvViewModel) {
    val links = vm.pickableLinks
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { awaitFrame(); runCatching { first.requestFocus() } }
    Dialog(onDismissRequest = vm::closeLinkPicker, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler { vm.closeLinkPicker() }
        val compact = isCompactScreen()
        Column(
            Modifier
                .fillMaxSize()
                .background(Color(0xF2000000))
                .padding(if (compact) 16.dp else 40.dp),
        ) {
            Text("Choose a link", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text(vm.linkPickerTitle, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Text(
                "${links.size} link${if (links.size == 1) "" else "s"} found, best first. Pick one to play it.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            LazyColumn(
                Modifier.weight(1f).widthIn(max = 900.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(links.size) { i ->
                    val link = links[i]
                    val tried = link.url in vm.triedLinks
                    BigTile(
                        onClick = { vm.playChosenLink(link) },
                        modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                    ) { focused ->
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${i + 1}",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (focused) EasyColors.OnFocus else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.width(44.dp),
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    link.title.lines().firstOrNull { it.isNotBlank() } ?: "Link ${i + 1}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (focused) EasyColors.OnFocus else EasyColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val more = link.title.lines().drop(1).filter { it.isNotBlank() }.joinToString("  ·  ")
                                Text(
                                    listOf(link.addonName, more).filter { it.isNotBlank() }.joinToString("  ·  "),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (focused) EasyColors.OnFocus else EasyColors.SoftText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (tried) {
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    "Already tried",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (focused) EasyColors.OnFocus else MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = vm::closeLinkPicker) { Text("Back") }
        }
    }
}

/** Save to (or take off) My List, to watch later. */
@Composable
private fun MyListButton(vm: TvViewModel, title: MetaItem) {
    val saved = vm.inMyList(title)
    OutlinedButton(onClick = { vm.toggleMyList(title) }) {
        Text(if (saved) "✓  In My List" else "＋  Add to My List", color = if (saved) MaterialTheme.colorScheme.primary else Color.White)
    }
}
