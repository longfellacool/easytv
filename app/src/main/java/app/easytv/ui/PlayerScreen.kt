/*
 * Easy TV — a large-print IPTV player derived from OpenTV (https://github.com/opentvproject/opentv).
 * Portions Copyright (C) 2026 The OpenTV Contributors.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.easytv.TvViewModel
import app.easytv.data.AccountApi
import app.easytv.data.Channel
import app.easytv.data.NowNext
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay

/**
 * Full-screen TV. Works like an ordinary television:
 *  - ▲ / ▼ (or the channel buttons) change channel,
 *  - OK shows what's on and three big buttons,
 *  - Back always returns to the TV guide.
 * If a channel stops, it quietly tries again a few times before asking the viewer what to do.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(channel: Channel, vm: TvViewModel) {
    val context = LocalContext.current
    val time = rememberTimeFormatter()
    val info: NowNext? = vm.nowNext(channel, rememberNow())

    var showBanner by remember { mutableStateOf(true) }
    var bannerTick by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var retries by remember { mutableIntStateOf(0) }
    var swallowKeyUp by remember { mutableStateOf(false) }
    val rootFocus = remember { FocusRequester() }
    val guideButtonFocus = remember { FocusRequester() }

    val player = remember {
        app.easytv.player.NuvioPlayer.build(context, live = true).apply { playWhenReady = true }
    }
    /** Phone app: the name of the TV it's casting to, or null. */
    var castingTo by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { onDispose { player.release() } }
    PauseWhenInBackground(player)
    FullScreenVideo()

    // A new channel: fresh retry count, and show its name like a real TV does.
    LaunchedEffect(channel.id) {
        retries = 0
        showBanner = true
        bannerTick++
    }

    // Start (or restart) the channel whenever it changes or we retry.
    LaunchedEffect(channel.id, attempt) {
        vm.ensureGuide(channel)
        loading = true
        failed = false
        val (url, headers) = splitHeaders(channel.streamUrl)
        val dataSource = OkHttpDataSource.Factory(TvViewModel.http)
            .setUserAgent(headers["User-Agent"] ?: AccountApi.USER_AGENT)
            .setDefaultRequestProperties(headers - "User-Agent")
        val item = MediaItem.Builder().setUri(url).apply {
            if (url.contains(".m3u8", ignoreCase = true)) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        player.setMediaSource(DefaultMediaSourceFactory(dataSource).createMediaSource(item))
        player.prepare()
        if (castingTo == null) player.play() else player.pause()
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                loading = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                if (state == Player.STATE_READY) { failed = false; retries = 0 }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition()
                    player.prepare()
                    return
                }
                loading = false
                failed = true
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // Automatic retries: three tries, a few seconds apart, before asking the viewer.
    LaunchedEffect(failed) {
        if (failed && retries < 3) {
            delay(3_000)
            retries++
            attempt++
        } else if (failed) {
            showBanner = true
            bannerTick++
        }
    }

    // The information banner hides itself after a while, unless something is wrong.
    // Any key press restarts the countdown (bannerTick).
    LaunchedEffect(showBanner, bannerTick, failed) {
        if (showBanner && !failed) {
            delay(8_000)
            showBanner = false
        }
    }
    // When the banner appears, put the remote on "TV Guide"; when it goes, back on the picture.
    val bannerUp = showBanner || (failed && retries >= 3)
    LaunchedEffect(bannerUp) {
        awaitFrame()
        awaitFrame()
        runCatching { if (bannerUp) guideButtonFocus.requestFocus() else rootFocus.requestFocus() }
    }

    BackHandler { vm.backToGuide() }

    fun revealBanner() {
        showBanner = true
        bannerTick++
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .onPreviewKeyEvent { event ->
                val down = event.type == KeyEventType.KeyDown
                when (event.key) {
                    // Channel up / down always works, like a normal TV.
                    Key.DirectionUp, Key.ChannelUp, Key.PageUp -> { if (down) vm.changeChannel(+1); true }
                    Key.DirectionDown, Key.ChannelDown, Key.PageDown -> { if (down) vm.changeChannel(-1); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Info, Key.Menu,
                    Key.DirectionLeft, Key.DirectionRight -> when {
                        // Banner hidden: this press only brings it up. Swallow its key-up too,
                        // so it can't also "click" whichever button appears under it.
                        !showBanner && down -> { revealBanner(); swallowKeyUp = true; true }
                        !down && swallowKeyUp -> { swallowKeyUp = false; true }
                        else -> { if (down) bannerTick++; false }
                    }
                    else -> false
                }
            }
            .focusable()
            .pointerInput(Unit) {
                detectTapGestures { if (showBanner) showBanner = false else revealBanner() }
            }
            .then(
                // Phone and tablet app: swipe up for the next channel, down for the previous one.
                if (app.easytv.BuildConfig.IS_MOBILE) {
                    Modifier.pointerInput(Unit) {
                        var dragged = 0f
                        detectVerticalDragGestures(
                            onDragStart = { dragged = 0f },
                            onVerticalDrag = { change, amount -> dragged += amount; change.consume() },
                            onDragEnd = {
                                val needed = 80.dp.toPx()
                                if (dragged <= -needed) vm.changeChannel(+1) else if (dragged >= needed) vm.changeChannel(-1)
                            },
                        )
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    keepScreenOn = true
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    this.player = player
                    isFocusable = false
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (loading && !failed) {
            Column(
                Modifier.align(Alignment.Center).background(Color(0xCC000000), RoundedCornerShape(20.dp)).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(color = EasyColors.Focus, strokeWidth = 7.dp, modifier = Modifier.size(72.dp))
                Text(
                    "Loading ${channel.number}  ${channel.name}…",
                    color = Color.White,
                    fontSize = 30.sp,
                    modifier = Modifier.padding(top = 20.dp),
                )
                if (retries > 0) {
                    Text("Trying again…", color = EasyColors.SoftText, fontSize = 24.sp)
                }
            }
        }

        if (failed && retries >= 3) {
            Text(
                "Sorry, this channel isn't working right now.\nTry another channel, or try again later.",
                color = Color.White,
                fontSize = 30.sp,
                lineHeight = 40.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(bottom = 200.dp)
                    .background(EasyColors.ProblemPanel, RoundedCornerShape(20.dp))
                    .padding(32.dp),
            )
        }

        if (app.easytv.cast.Cast.AVAILABLE) {
            app.easytv.cast.Cast.CastButton(
                title = "${channel.number}  ${channel.name}",
                url = channel.streamUrl,
                live = true,
                positionMs = { 0L },
                onCasting = { name -> castingTo = name; if (name != null) player.pause() else player.play() },
                modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
            )
            castingTo?.let { name -> CastingPanel(name, Modifier.align(Alignment.Center)) { app.easytv.cast.Cast.stop(context) } }
        }

        AnimatedVisibility(
            visible = bannerUp,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Banner(
                channel = channel,
                info = info,
                time = time,
                failed = failed && retries >= 3,
                guideButtonFocus = guideButtonFocus,
                onPrevious = { vm.changeChannel(-1) },
                onGuide = { vm.backToGuide() },
                onNext = { vm.changeChannel(+1) },
                onRetry = { retries = 0; attempt++ },
            )
        }
    }
}

@Composable
private fun Banner(
    channel: Channel,
    info: NowNext?,
    time: (Long) -> String,
    failed: Boolean,
    guideButtonFocus: FocusRequester,
    onPrevious: () -> Unit,
    onGuide: () -> Unit,
    onNext: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF2000814), Color(0xFF000814))))
            .padding(start = 40.dp, end = 40.dp, top = 60.dp, bottom = 28.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                channel.number.toString(),
                color = EasyColors.Focus,
                fontSize = 44.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(end = 20.dp),
            )
            Text(
                channel.name,
                color = Color.White,
                fontSize = 40.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        info?.now?.let {
            Text(
                "On now: ${it.title}  (${time(it.startMillis)} – ${time(it.endMillis)})",
                color = Color.White,
                fontSize = 28.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            it.description?.let { d ->
                Text(d, color = EasyColors.SoftText, fontSize = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 1100.dp))
            }
        }
        info?.next?.let {
            Text("Next at ${time(it.startMillis)}: ${it.title}", color = EasyColors.SoftText, fontSize = 24.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            BigButton("◀ Previous channel", onPrevious, Modifier.weight(1f).height(84.dp), fontSize = 24)
            if (failed) {
                BigButton("Try again", onRetry, Modifier.weight(1f).height(84.dp), fontSize = 24)
            }
            BigButton(
                "TV Guide",
                onGuide,
                Modifier.weight(1f).height(84.dp).focusRequester(guideButtonFocus),
                fontSize = 26,
            )
            BigButton("Next channel ▶", onNext, Modifier.weight(1f).height(84.dp), fontSize = 24)
        }
    }
}

/** Shown on the phone while the picture is on the TV. */
@Composable
internal fun CastingPanel(name: String, modifier: Modifier = Modifier, onStop: () -> Unit) {
    Column(
        modifier.background(Color(0xE6101016), RoundedCornerShape(24.dp)).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("📺", fontSize = 44.sp)
        Text("Playing on $name", color = Color.White, fontSize = 24.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        androidx.compose.foundation.layout.Spacer(Modifier.size(16.dp))
        androidx.compose.material3.Button(onClick = onStop) { Text("Stop casting") }
    }
}

/** Splits Kodi-style "url|User-Agent=x&Referer=y" into the address and its request headers. */
internal fun splitHeaders(raw: String): Pair<String, Map<String, String>> {
    val url = raw.substringBefore('|')
    val tail = raw.substringAfter('|', "")
    if (tail.isEmpty()) return url to emptyMap()
    val headers = tail.split('&').mapNotNull { part ->
        val key = part.substringBefore('=', "").trim()
        val value = part.substringAfter('=', "").trim()
        if (key.isEmpty()) null else key to java.net.URLDecoder.decode(value, "UTF-8")
    }.toMap()
    return url to headers
}
