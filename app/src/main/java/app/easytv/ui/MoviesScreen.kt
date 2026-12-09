/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.easytv.HomeTab
import app.easytv.MovieRow
import app.easytv.TvViewModel
import app.easytv.addons.MetaItem
import coil.compose.AsyncImage
import kotlinx.coroutines.android.awaitFrame

/** Free, official Stremio catalog add-on (film listings only, no sources). */
const val CINEMETA_URL = "https://v3-cinemeta.strem.io/manifest.json"

/**
 * Movies: rows of posters from the movie catalogs of your Stremio add-ons. Press OK on a movie
 * to see its details and the sources your add-ons have for it.
 */
@Composable
fun MoviesScreen(vm: TvViewModel) {
    val rows = vm.movieRows
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        HomeMenu(HomeTab.MOVIES, onGuide = vm::openGuide, onSports = vm::openSports, onMovies = {}, onSettings = vm::openSettings)
        if (rows.isEmpty()) {
            NoAddons(vm)
        } else {
            val first = remember { FocusRequester() }
            var focusedOnce by remember { mutableStateOf(false) }
            LazyColumn(
                contentPadding = PaddingValues(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                items(rows, key = { it.key }) { row ->
                    LaunchedEffect(row.key) { vm.ensureCatalog(row) }
                    val items = vm.catalogItems[row.key]
                    val isFirstRow = row.key == rows.first().key
                    if (isFirstRow && !items.isNullOrEmpty() && !focusedOnce) {
                        LaunchedEffect(Unit) { awaitFrame(); runCatching { first.requestFocus() }; focusedOnce = true }
                    }
                    CatalogRow(row, items, firstFocus = if (isFirstRow) first else null, onOpen = vm::openMovie)
                }
            }
        }
    }

    vm.selectedMovie?.let { MovieDetails(vm, it) }
}

@Composable
private fun CatalogRow(row: MovieRow, items: List<MetaItem>?, firstFocus: FocusRequester?, onOpen: (MetaItem) -> Unit) {
    Column {
        Text(
            "${row.catalog.name}  ·  ${row.addon.name}",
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
                items(items, key = { it.id }) { item ->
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
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(if (focused) 4.dp else 0.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(10.dp)),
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
        item.releaseInfo?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun NoAddons(vm: TvViewModel) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { awaitFrame(); runCatching { focus.requestFocus() } }
    Column(
        Modifier.fillMaxSize().padding(48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("No movie add-ons yet", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(12.dp))
        Text(
            "Movies come from Stremio add-ons. Add one in Settings by pasting its link, or from your phone with a QR code.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 700.dp),
        )
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = vm::openSettings, modifier = Modifier.focusRequester(focus)) { Text("Open Settings") }
            OutlinedButton(onClick = { vm.installAddon(CINEMETA_URL) }, enabled = !vm.addonBusy) {
                Text(if (vm.addonBusy) "Adding…" else "Add Cinemeta (free movie listings)")
            }
        }
        vm.addonMessage?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A movie's page: backdrop, poster, details, and the sources your add-ons found. */
@Composable
private fun MovieDetails(vm: TvViewModel, movie: MetaItem) {
    Dialog(
        onDismissRequest = vm::closeMovie,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BackHandler { vm.closeMovie() }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            AsyncImage(
                model = movie.background,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(listOf(Color(0xF2000000), Color(0xCC000000), Color(0x66000000))),
                ),
            )
            Row(Modifier.fillMaxSize().padding(40.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                AsyncImage(
                    model = movie.poster,
                    contentDescription = movie.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(width = 220.dp, height = 330.dp).clip(RoundedCornerShape(12.dp)),
                )
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(movie.name, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    val facts = listOfNotNull(movie.releaseInfo, movie.runtime, movie.rating?.let { "★ $it" }).joinToString("   ")
                    if (facts.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(facts, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    if (movie.genres.isNotEmpty()) {
                        Text(movie.genres.joinToString(" · "), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    movie.description?.let {
                        Spacer(Modifier.height(14.dp))
                        Text(it, style = MaterialTheme.typography.bodyLarge, maxLines = 6, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 760.dp))
                    }
                    Spacer(Modifier.height(24.dp))
                    Text("Sources", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(10.dp))
                    val all = vm.movieStreams
                    val streams = all?.filter { it.playable }
                    val torrents = all?.count { it.isTorrent } ?: 0
                    vm.movieAutoStatus?.let { status ->
                        val stopFocus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { awaitFrame(); runCatching { stopFocus.requestFocus() } }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(status + " It will start playing by itself.", color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = vm::cancelAutoPlay, modifier = Modifier.focusRequester(stopFocus)) { Text("Let me choose") }
                        Spacer(Modifier.height(16.dp))
                    }
                    if (vm.movieAutoFailed) {
                        Text(
                            "None of the sources answered just now. You can still try one below.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    when {
                        streams == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Asking your add-ons…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        streams.isEmpty() -> {
                            val back = remember { FocusRequester() }
                            LaunchedEffect(Unit) { awaitFrame(); runCatching { back.requestFocus() } }
                            Text(
                                when {
                                    torrents > 0 ->
                                        "Your add-ons found $torrents torrent source${if (torrents == 1) "" else "s"} for this movie, " +
                                            "but Easy TV can't play torrents. You need an add-on that gives direct web (http) links."
                                    vm.addons.none { it.resources.any { r -> r.name == "stream" } } ->
                                        "None of your add-ons provides sources to play. Cinemeta and the streaming catalog only list " +
                                            "movies — add an add-on that provides sources in Settings."
                                    else -> "None of your add-ons has a source for this movie."
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.widthIn(max = 760.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(onClick = vm::closeMovie, modifier = Modifier.focusRequester(back)) { Text("Back") }
                        }
                        else -> {
                            val first = remember { FocusRequester() }
                            LaunchedEffect(streams.size, vm.movieAutoStatus == null) {
                                if (vm.movieAutoStatus == null) { awaitFrame(); runCatching { first.requestFocus() } }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.widthIn(max = 760.dp)) {
                                streams.take(30).forEachIndexed { i, stream ->
                                    BigTile(
                                        onClick = { vm.playMovie(stream) },
                                        modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                                    ) { focused ->
                                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                            Text(
                                                "▶  " + stream.title,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = if (focused) EasyColors.OnFocus else EasyColors.Text,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                stream.addonName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (focused) EasyColors.OnFocus else EasyColors.SoftText,
                                            )
                                        }
                                    }
                                }
                                if (torrents > 0) {
                                    Text(
                                        "$torrents torrent source${if (torrents == 1) "" else "s"} hidden — Easy TV can't play torrents.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
