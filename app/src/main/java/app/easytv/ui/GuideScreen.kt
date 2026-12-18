/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.easytv.AppMode
import app.easytv.HomeTab
import app.easytv.TvViewModel
import app.easytv.data.AccountApi
import app.easytv.data.Category
import app.easytv.data.Channel
import app.easytv.data.Programme
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

/**
 * The TV guide, laid out like OpenTV's Live TV screen:
 *  - a "Live TV" rail of channel groups on the left, which slides shut while you browse the
 *    guide and comes back when you press LEFT from the channel column;
 *  - a preview pane on top: the highlighted channel playing (with sound) in a 16:9 card, with its
 *    now / next details beside it;
 *  - the programme grid: channels down the left, a time-line to the right, each programme a
 *    block as wide as its duration.
 * On a phone held upright it becomes OpenTV's compact layout: group chips and a channel list.
 */
@Composable
fun GuideScreen(vm: TvViewModel) {
    // Phone app: everything a bit smaller so more channels fit.
    PhoneCompact {
    var favouriteAsk by remember { mutableStateOf<Channel?>(null) }
    var hideAsk by remember { mutableStateOf<Category?>(null) }
    val isTv = vm.appMode == AppMode.TV
    val now = rememberNow()

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        HomeMenu(HomeTab.GUIDE, onGuide = {}, onSports = vm::openSports, onMovies = vm::openMovies, onSettings = vm::openSettings, onShows = vm::openShows, onSleep = vm::openSleepMenu, sleepOn = vm.sleepAt > 0L)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            if (maxWidth < 600.dp) {
                CompactGuide(vm, now, onHoldChannel = { favouriteAsk = it })
            } else {
                WideGuide(vm, isTv, now, onOpenSettings = vm::openSettings, onHoldChannel = { favouriteAsk = it }, onHoldGroup = { hideAsk = it })
            }
            MultiViewBar(vm, Modifier.align(Alignment.BottomCenter))
        }
    }

    favouriteAsk?.let { channel ->
        val fav = vm.isFavourite(channel)
        ChoiceDialog(
            title = channel.name,
            message = if (fav) "Remove this channel from your Favourites?" else "Save this channel to your Favourites?",
            confirm = when {
                fav -> "Remove from Favourites"
                app.easytv.BuildConfig.IS_MOBILE -> "★  Save to Favourites"
                else -> "★  Add to Favourites"
            },
            onConfirm = { vm.toggleFavourite(channel); favouriteAsk = null },
            onDismiss = { favouriteAsk = null },
            extra = when {
                vm.inMultiView(channel) -> "⊞  Take out of Multi-view"
                vm.multiView.size >= 4 -> null
                else -> "⊞  Add to Multi-view (${vm.multiView.size + 1} of 4)"
            }?.let { label -> label to { vm.toggleMultiView(channel); favouriteAsk = null } },
        )
    }
    hideAsk?.let { group ->
        ChoiceDialog(
            title = group.name,
            message = "Hide this group (you can show it again in Settings), or lock it so it needs your PIN.",
            confirm = "Hide",
            onConfirm = { vm.hideCategory(group.id); hideAsk = null },
            onDismiss = { hideAsk = null },
            extra = (if (vm.isGroupLockedByHand(group.id)) "🔓  Unlock this group" else "🔒  Lock with PIN") to {
                vm.toggleGroupLock(group.id)
                hideAsk = null
            },
        )
    }
    }
}

// ---- Wide (TV / tablet) layout ------------------------------------------------------------------

@Composable
private fun WideGuide(
    vm: TvViewModel,
    isTv: Boolean,
    now: Long,
    onOpenSettings: () -> Unit,
    onHoldChannel: (Channel) -> Unit,
    onHoldGroup: (Category) -> Unit,
) {
    var highlighted by remember { mutableStateOf<Channel?>(null) }
    var railExpanded by remember { mutableStateOf(true) }
    var railHasFocus by remember { mutableStateOf(false) }
    val railWidth by animateDpAsState(
        targetValue = if (railExpanded || !isTv) (if (app.easytv.BuildConfig.IS_MOBILE) 200.dp else 240.dp) else 0.dp,
        label = "railWidth",
    )
    val railFocus = remember { FocusRequester() }
    var pendingRailFocus by remember { mutableStateOf(false) }
    LaunchedEffect(pendingRailFocus, railWidth) {
        if (pendingRailFocus && railWidth > 200.dp) {
            runCatching { railFocus.requestFocus() }
            pendingRailFocus = false
        }
    }

    Row(Modifier.fillMaxSize()) {
        // ---- Category rail ----
        Column(
            Modifier
                .width(railWidth)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.surface)
                .clipToBounds()
                .focusGroup()
                .onFocusChanged { railHasFocus = it.hasFocus }
                .padding(vertical = 16.dp),
        ) {
            Text("Live TV", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(12.dp))
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                item(key = "favourites") {
                    val selected = vm.selectedCategoryId == TvViewModel.FAVOURITES
                    RailEntry(
                        label = "★  Favourites (${vm.favouriteIds.size})",
                        selected = selected,
                        onClick = { vm.showCategory(TvViewModel.FAVOURITES) },
                        modifier = if (selected) Modifier.focusRequester(railFocus) else Modifier,
                    )
                }
                item(key = "all") {
                    val selected = vm.selectedCategoryId == TvViewModel.ALL
                    RailEntry(
                        label = "All channels",
                        selected = selected,
                        onClick = { vm.showCategory(TvViewModel.ALL) },
                        modifier = if (selected) Modifier.focusRequester(railFocus) else Modifier,
                    )
                }
                items(vm.visibleCategories, key = { it.id }) { group ->
                    val selected = vm.selectedCategoryId == group.id
                    RailEntry(
                        label = group.name,
                        selected = selected,
                        onClick = { vm.showCategory(group.id) },
                        onHold = { onHoldGroup(group) },
                        modifier = if (selected) Modifier.focusRequester(railFocus) else Modifier,
                    )
                }
                item(key = "hold-hint") {
                    Text(
                        "$holdWords on a group for $holdSecondsText to hide it.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
                item(key = "settings") {
                    Spacer(Modifier.height(16.dp))
                    RailEntry(label = "⚙  Settings", selected = false, onClick = onOpenSettings)
                }
            }
        }

        // ---- Preview + guide ----
        Column(Modifier.weight(1f)) {
            val rows = vm.channelsShown
            if (rows.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (vm.selectedCategoryId == TvViewModel.FAVOURITES) "No favourites yet. $holdWords on a channel for $holdSecondsText to add it."
                        else "No channels in this group",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                return@Column
            }
            GuidePreview(
                vm = vm,
                channel = highlighted,
                nowMillis = now,
                refreshing = vm.refreshing,
                onWatch = { highlighted?.let(vm::watch) },
                onRefresh = vm::refreshNow,
                onAddSource = onOpenSettings,
            )
            GuideGrid(
                vm = vm,
                rows = rows,
                nowMillis = now,
                selected = highlighted,
                onSelectRow = vm::watch,
                onHoldRow = onHoldChannel,
                onFocusRow = {
                    highlighted = it
                    railExpanded = false
                },
                onExitLeft = {
                    if (!railHasFocus && isTv) {
                        railExpanded = true
                        pendingRailFocus = true
                        true
                    } else {
                        false
                    }
                },
                modifier = Modifier.weight(1f).padding(start = 12.dp, end = 12.dp),
            )
        }
    }
}

@Composable
private fun RailEntry(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onHold: (() -> Unit)? = null,
) {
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
        modifier = modifier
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
            .then(if (onHold != null) Modifier.clickOrHold(onClick, onHold) else Modifier.clickable(onClick = onClick))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

// ---- Preview pane (OpenTV's GuidePreview) -------------------------------------------------------

@OptIn(UnstableApi::class)
@Composable
private fun GuidePreview(
    vm: TvViewModel,
    channel: Channel?,
    nowMillis: Long,
    refreshing: Boolean,
    onWatch: () -> Unit,
    onRefresh: () -> Unit,
    onAddSource: () -> Unit,
) {
    val context = LocalContext.current
    val time = rememberTimeFormatter()
    // One player (with sound) for the highlighted channel, started once the highlight settles so
    // scrolling past channels doesn't open a stream for each. Released when the guide closes,
    // before full-screen playback starts, so there's never more than one stream at a time.
    val previewPlayer = remember {
        app.easytv.player.NuvioPlayer.build(context, live = true).apply { volume = 1f; playWhenReady = true }
    }
    DisposableEffect(Unit) { onDispose { previewPlayer.release() } }
    PauseWhenInBackground(previewPlayer)
    LaunchedEffect(channel?.id) {
        previewPlayer.stop()
        val target = channel ?: return@LaunchedEffect
        delay(1_000)
        val url = target.streamUrl.substringBefore('|')
        val ua = target.streamUrl.substringAfter("User-Agent=", "").substringBefore('&').ifEmpty { AccountApi.USER_AGENT }
        val source = DefaultMediaSourceFactory(OkHttpDataSource.Factory(TvViewModel.http).setUserAgent(ua))
            .createMediaSource(MediaItem.fromUri(url))
        previewPlayer.setMediaSource(source)
        previewPlayer.prepare()
    }

    Row(
        Modifier
            .fillMaxWidth()
            .height(if (app.easytv.BuildConfig.IS_MOBILE) 160.dp else 212.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        // ---- Logo / "watch" card ----
        Box(
            Modifier
                .fillMaxHeight()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black)
                .clickable(onClick = onWatch),
            contentAlignment = Alignment.Center,
        ) {
            if (channel != null) {
                AsyncImage(model = channel.logoUrl, contentDescription = null, modifier = Modifier.fillMaxSize(0.6f))
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                            player = previewPlayer
                            isFocusable = false
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                        }
                    },
                    update = { view -> if (view.player !== previewPlayer) view.player = previewPlayer },
                )
            }
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Watch", color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }

        Spacer(Modifier.width(18.dp))

        // ---- Now / next detail ----
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Today", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(12.dp))
                Text(time(nowMillis), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                if (refreshing) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, contentDescription = "Refresh") }
                }
                IconButton(onClick = onAddSource) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
            }

            if (channel == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        "Highlight a channel to see what's on",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                return@Column
            }

            Text(
                channel.name,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))

            val info = vm.nowNext(channel, nowMillis)
            val nowProg = info?.now
            if (nowProg != null) {
                Text(
                    "${time(nowProg.startMillis)}–${time(nowProg.endMillis)}   ${nowProg.title}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { progressOf(nowProg, nowMillis) },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                )
                nowProg.description?.takeIf { it.isNotBlank() }?.let { synopsis ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        synopsis,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    "No guide information for this channel",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            info?.next?.let { next ->
                Spacer(Modifier.weight(1f))
                Text(
                    "$holdWords for $holdSecondsText to add to Favourites",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "Next  ${time(next.startMillis)}  ${next.title}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ---- Programme grid (OpenTV's GuideGrid) --------------------------------------------------------

@Composable
private fun GuideGrid(
    vm: TvViewModel,
    rows: List<Channel>,
    nowMillis: Long,
    selected: Channel?,
    onSelectRow: (Channel) -> Unit,
    onHoldRow: (Channel) -> Unit,
    onFocusRow: (Channel) -> Unit,
    onExitLeft: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    val listState = rememberLazyListState()
    val returnFocus = remember { FocusRequester() }
    // The guide starts at the current half hour, so what's on now is always on screen.
    val windowStart = nowMillis - nowMillis % HALF_HOUR_MS
    val time = rememberTimeFormatter()

    // Land on the channel that was last watched (or the first one).
    val focusIndex = remember(rows) { rows.indexOfFirst { it.id == vm.lastChannelId }.coerceAtLeast(0) }
    LaunchedEffect(rows) {
        listState.scrollToItem(focusIndex)
        repeat(6) {
            delay(if (it == 0) 100 else 250)
            if (runCatching { returnFocus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }

    Column(modifier.fillMaxSize()) {
        TimeHeader(windowStart, scroll, time)
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(rows, key = { _, c -> c.id }) { index, channel ->
                LaunchedEffect(channel.id, vm.guideVersion) { vm.ensureGuide(channel) }
                GuideRow(
                    channel = channel,
                    programmes = vm.programmes[channel.id],
                    isLastRow = index == rows.lastIndex,
                    windowStart = windowStart,
                    nowMillis = nowMillis,
                    scroll = scroll,
                    isSelected = channel.id == selected?.id,
                    focusRequester = if (index == focusIndex) returnFocus else null,
                    onSelect = { onSelectRow(channel) },
                    onHold = { onHoldRow(channel) },
                    isFavourite = vm.isFavourite(channel),
                    onFocus = { onFocusRow(channel) },
                    onExitLeft = onExitLeft,
                )
            }
        }
    }
}

@Composable
private fun TimeHeader(windowStart: Long, scroll: ScrollState, time: (Long) -> String) {
    Row(Modifier.fillMaxWidth().height(28.dp)) {
        Box(Modifier.width(CHANNEL_COLUMN))
        Row(Modifier.horizontalScroll(scroll).background(MaterialTheme.colorScheme.surface)) {
            repeat(HOURS_IN_WINDOW * 2) { i ->
                Box(
                    Modifier.width(HALF_HOUR_WIDTH).height(28.dp).padding(start = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        time(windowStart + i * HALF_HOUR_MS),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun GuideRow(
    channel: Channel,
    programmes: List<Programme>?,
    isLastRow: Boolean,
    windowStart: Long,
    nowMillis: Long,
    scroll: ScrollState,
    isSelected: Boolean,
    focusRequester: FocusRequester?,
    onSelect: () -> Unit,
    onHold: () -> Unit,
    isFavourite: Boolean,
    onFocus: () -> Unit,
    onExitLeft: () -> Boolean,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .onPreviewKeyEvent { e ->
                // Never let a held DOWN fall out of the bottom of the guide.
                e.type == KeyEventType.KeyDown && isLastRow && e.key == Key.DirectionDown
            },
    ) {
        // ---- Fixed channel cell ----
        Row(
            Modifier
                .width(CHANNEL_COLUMN)
                .fillMaxHeight()
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .background(
                    if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    CELL_SHAPE,
                )
                .then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CELL_SHAPE) else Modifier)
                .onPreviewKeyEvent { e ->
                    e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft && onExitLeft()
                }
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocus()
                }
                .clickOrHold(onClick = onSelect, onHold = onHold)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${channel.number}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.width(28.dp),
            )
            AsyncImage(
                model = channel.logoUrl,
                contentDescription = null,
                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                channel.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isFavourite) Text("★", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
        }

        Spacer(Modifier.width(3.dp))

        // ---- Scrolling programme strip ----
        Row(Modifier.horizontalScroll(scroll)) {
            val list = programmes.orEmpty().filter { it.endMillis > windowStart }
            if (list.isEmpty()) {
                Box(
                    Modifier
                        .width(HALF_HOUR_WIDTH * (HOURS_IN_WINDOW * 2).toFloat())
                        .fillMaxHeight()
                        .padding(end = 3.dp)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.4f), BLOCK_SHAPE)
                        .padding(start = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        if (programmes == null) "Loading guide…" else "No guide information",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                // Each block is floored at a minimum width so a nearly-finished show still shows
                // its name; the borrowed width is repaid from later gaps to stay time-aligned.
                var cursor = windowStart
                var debt = 0.dp
                for (programme in list) {
                    val start = programme.startMillis.coerceAtLeast(windowStart)
                    val gap = widthFor(cursor, start)
                    val repaid = minOf(debt, gap)
                    debt -= repaid
                    val spacer = gap - repaid
                    if (spacer > 0.dp) Spacer(Modifier.width(spacer))
                    val isNow = nowMillis in programme.startMillis until programme.endMillis
                    val trueWidth = widthFor(start, programme.endMillis)
                    val drawnWidth = maxOf(trueWidth, MIN_BLOCK_WIDTH)
                    debt += drawnWidth - trueWidth
                    ProgrammeBlock(
                        title = programme.title,
                        width = drawnWidth,
                        isNow = isNow,
                        progress = if (isNow) progressOf(programme, nowMillis) else 0f,
                        onClick = onSelect,
                        onHold = onHold,
                    )
                    cursor = programme.endMillis
                }
            }
        }
    }
}

@Composable
private fun ProgrammeBlock(title: String, width: Dp, isNow: Boolean, progress: Float, onClick: () -> Unit, onHold: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .width(width)
            .fillMaxHeight()
            .padding(end = 4.dp)
            .background(
                when {
                    focused -> MaterialTheme.colorScheme.primary
                    isNow -> MaterialTheme.colorScheme.primaryContainer
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
                BLOCK_SHAPE,
            )
            .then(
                if (focused || isNow) Modifier.border(
                    if (focused) 2.dp else 1.dp,
                    MaterialTheme.colorScheme.primary,
                    BLOCK_SHAPE,
                ) else Modifier,
            )
            .onFocusChanged { focused = it.isFocused }
            .clickOrHold(onClick = onClick, onHold = onHold),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            color = when {
                focused -> MaterialTheme.colorScheme.onPrimary
                isNow -> MaterialTheme.colorScheme.onPrimaryContainer
                else -> MaterialTheme.colorScheme.onSurface
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = 8.dp),
        )
        if (isNow && progress > 0f) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 4.dp)
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .height(3.dp)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

// ---- Compact (phone) layout: OpenTV's chips + channel list --------------------------------------

@Composable
private fun CompactGuide(vm: TvViewModel, now: Long, onHoldChannel: (Channel) -> Unit) {
    val time = rememberTimeFormatter()
    Column(Modifier.fillMaxSize()) {
        LazyRow(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                FilterChip(
                    selected = vm.selectedCategoryId == TvViewModel.FAVOURITES,
                    onClick = { vm.showCategory(TvViewModel.FAVOURITES) },
                    label = { Text("★ Favourites") },
                )
            }
            item {
                FilterChip(
                    selected = vm.selectedCategoryId == TvViewModel.ALL,
                    onClick = { vm.showCategory(TvViewModel.ALL) },
                    label = { Text("All channels") },
                )
            }
            items(vm.visibleCategories, key = { it.id }) { group ->
                FilterChip(
                    selected = vm.selectedCategoryId == group.id,
                    onClick = { vm.showCategory(group.id) },
                    label = { Text(group.name) },
                )
            }
            item { FilterChip(selected = false, onClick = vm::openSettings, label = { Text("⚙ Settings") }) }
        }
        Text(
            "Tap a channel to watch. $holdWords for $holdSecondsText to save it to Favourites.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
        )
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 6.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(vm.channelsShown, key = { it.id }) { channel ->
                LaunchedEffect(channel.id, vm.guideVersion) { vm.ensureGuide(channel) }
                val info = vm.nowNext(channel, now)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, CELL_SHAPE)
                        .clickOrHold(onClick = { vm.watch(channel) }, onHold = { onHoldChannel(channel) })
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${channel.number}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(30.dp),
                    )
                    AsyncImage(model = channel.logoUrl, contentDescription = null, modifier = Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(channel.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(2.dp))
                        val nowProg = info?.now
                        Text(
                            nowProg?.let { "${time(it.startMillis)}  ${it.title}" } ?: "No guide information",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (nowProg != null) {
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { progressOf(nowProg, now) },
                                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                            )
                        }
                        info?.next?.let { next ->
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "Next  ${time(next.startMillis)}  ${next.title}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---- Shared -------------------------------------------------------------------------------------

private fun progressOf(p: Programme, now: Long): Float =
    ((now - p.startMillis).toFloat() / (p.endMillis - p.startMillis).coerceAtLeast(1)).coerceIn(0f, 1f)

private fun widthFor(fromMillis: Long, toMillis: Long): Dp {
    val minutes = ((toMillis - fromMillis) / 60_000L).coerceAtLeast(0)
    return (minutes * MINUTE_DP).dp
}

private const val MINUTE_DP = 4f
private const val HOURS_IN_WINDOW = 12
private const val HALF_HOUR_MS = 30 * 60 * 1000L
private val CHANNEL_COLUMN = 220.dp
private val ROW_HEIGHT = 64.dp
private val MIN_BLOCK_WIDTH = 72.dp
private val BLOCK_SHAPE = RoundedCornerShape(12.dp)
private val CELL_SHAPE = RoundedCornerShape(14.dp)
private val HALF_HOUR_WIDTH: Dp = (30 * MINUTE_DP).dp
