/*
 * Easy TV — derived from OpenTV (https://github.com/opentvproject/opentv).
 * Uses LibVLC (VideoLAN, LGPL-2.1) for playback.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.easytv.TvViewModel
import app.easytv.addons.StreamOption
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * The built-in movie player, powered by VLC's engine: plays nearly any format a source can
 * send (MKV, HEVC/H.265, AC3/DTS/EAC3 sound, embedded subtitles).
 *
 * Remote: OK pauses / plays and shows the controls; LEFT / RIGHT skip back / forward 10 seconds
 * (30 seconds when held); UP / DOWN show the controls; Back returns to the movie.
 */
@Composable
fun MoviePlayerScreen(title: String, stream: StreamOption, vm: TvViewModel) {
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var timeMs by remember { mutableLongStateOf(0L) }
    var lengthMs by remember { mutableLongStateOf(0L) }
    var bufferPercent by remember { mutableFloatStateOf(0f) }
    var controls by remember { mutableStateOf(true) }
    var poke by remember { mutableIntStateOf(0) }
    var audioLabel by remember { mutableStateOf("Default") }
    var subtitleLabel by remember { mutableStateOf("Off") }
    val rootFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }

    val libVlc = remember {
        LibVLC(context, arrayListOf("--network-caching=3000", "--http-reconnect", "--no-drop-late-frames", "--no-skip-frames"))
    }
    val player = remember { MediaPlayer(libVlc) }

    DisposableEffect(Unit) {
        player.setEventListener { e ->
            when (e.type) {
                MediaPlayer.Event.Playing -> { playing = true; loading = false; error = null }
                MediaPlayer.Event.Paused -> playing = false
                MediaPlayer.Event.Stopped -> playing = false
                MediaPlayer.Event.Buffering -> { bufferPercent = e.buffering; loading = e.buffering < 100f }
                MediaPlayer.Event.TimeChanged -> timeMs = e.timeChanged
                MediaPlayer.Event.LengthChanged -> lengthMs = e.lengthChanged
                MediaPlayer.Event.EncounteredError -> { loading = false; error = "This source didn't play." }
                MediaPlayer.Event.EndReached -> vm.stopMovie()
                else -> Unit
            }
        }
        onDispose {
            player.setEventListener(null)
            player.stop()
            player.detachViews()
            player.release()
            libVlc.release()
        }
    }

    // Pause while the app is off screen; carry on when it's back.
    @Suppress("DEPRECATION")
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> player.pause()
                Lifecycle.Event.ON_START -> if (error == null) player.play()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    fun showControls() { controls = true; poke++ }
    fun togglePlay() { if (player.isPlaying) player.pause() else player.play(); showControls() }
    fun seekBy(ms: Long) {
        if (lengthMs <= 0) return
        player.setTime((player.getTime() + ms).coerceIn(0, lengthMs - 1_000))
        showControls()
    }
    fun cycleAudio() {
        val tracks = player.getAudioTracks()?.filter { it.id >= 0 }.orEmpty()
        if (tracks.isEmpty()) return
        val next = tracks[(tracks.indexOfFirst { it.id == player.getAudioTrack() } + 1) % tracks.size]
        player.setAudioTrack(next.id)
        audioLabel = next.name
        showControls()
    }
    fun cycleSubtitles() {
        val tracks = player.getSpuTracks().orEmpty().toList() // includes "Disable" (id -1)
        if (tracks.isEmpty()) { subtitleLabel = "None"; return }
        val next = tracks[(tracks.indexOfFirst { it.id == player.getSpuTrack() } + 1) % tracks.size]
        player.setSpuTrack(next.id)
        subtitleLabel = if (next.id < 0) "Off" else next.name
        showControls()
    }
    fun openElsewhere() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(stream.url), "video/*")
            putExtra("title", title)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try { context.startActivity(Intent.createChooser(intent, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) {}
    }

    // Controls hide 5 seconds after the last press while playing.
    LaunchedEffect(controls, poke, playing) {
        if (controls && playing && error == null) {
            delay(5_000)
            controls = false
        }
    }
    LaunchedEffect(controls) {
        awaitFrame()
        runCatching { if (controls) playFocus.requestFocus() else rootFocus.requestFocus() }
    }

    BackHandler { vm.stopMovie() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val held = e.nativeKeyEvent.repeatCount > 0
                when (e.key) {
                    Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> { togglePlay(); true }
                    Key.MediaFastForward -> { seekBy(30_000); true }
                    Key.MediaRewind -> { seekBy(-30_000); true }
                    else -> if (!controls) {
                        when (e.key) {
                            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { togglePlay(); true }
                            Key.DirectionLeft -> { seekBy(if (held) -30_000 else -10_000); true }
                            Key.DirectionRight -> { seekBy(if (held) 30_000 else 10_000); true }
                            Key.DirectionUp, Key.DirectionDown, Key.Menu, Key.Info -> { showControls(); true }
                            else -> false
                        }
                    } else {
                        poke++
                        false
                    }
                }
            }
            .focusable()
            .pointerInput(Unit) { detectTapGestures { if (controls) controls = false else showControls() } },
    ) {
        AndroidView(
            factory = { ctx ->
                VLCVideoLayout(ctx).also { layout ->
                    player.attachViews(layout, null, true, false)
                    val media = Media(libVlc, Uri.parse(stream.url)).apply {
                        setHWDecoderEnabled(true, false)
                        val ua = stream.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: "EasyTV"
                        addOption(":http-user-agent=$ua")
                        stream.headers.entries.firstOrNull { it.key.equals("Referer", true) }?.let { addOption(":http-referrer=${it.value}") }
                    }
                    player.setMedia(media)
                    media.release()
                    player.play()
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (loading && error == null) {
            Column(
                Modifier.align(Alignment.Center).background(Color(0xCC000000), RoundedCornerShape(16.dp)).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(Modifier.size(56.dp), strokeWidth = 5.dp)
                Spacer(Modifier.height(14.dp))
                Text(
                    if (bufferPercent in 1f..99f) "Loading $title… ${bufferPercent.toInt()}%" else "Loading $title…",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                )
            }
        }

        error?.let { message ->
            val retryFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { awaitFrame(); runCatching { retryFocus.requestFocus() } }
            Column(
                Modifier.align(Alignment.Center).background(EasyColors.ProblemPanel, RoundedCornerShape(16.dp)).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("$message Try another source.", style = MaterialTheme.typography.titleLarge, color = Color.White, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = vm::stopMovie, modifier = Modifier.focusRequester(retryFocus)) { Text("Back to sources") }
                    OutlinedButton(onClick = ::openElsewhere) { Text("Open in another app") }
                }
            }
        }

        AnimatedVisibility(
            visible = controls && error == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000), Color.Black)))
                    .padding(start = 32.dp, end = 32.dp, top = 48.dp, bottom = 24.dp),
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { if (lengthMs > 0) (timeMs.toFloat() / lengthMs).coerceIn(0f, 1f) else 0f },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                )
                Spacer(Modifier.height(6.dp))
                Row {
                    Text(clock(timeMs), color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.weight(1f))
                    Text(if (lengthMs > 0) "-" + clock(lengthMs - timeMs) + "   " + clock(lengthMs) else "", color = Color.White, style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    BigButton("⏪ 10s", { seekBy(-10_000) })
                    BigButton(if (playing) "❚❚  Pause" else "▶  Play", ::togglePlay, Modifier.focusRequester(playFocus))
                    BigButton("10s ⏩", { seekBy(10_000) })
                    BigButton("Audio: $audioLabel", ::cycleAudio)
                    BigButton("Subtitles: $subtitleLabel", ::cycleSubtitles)
                    BigButton("Back", vm::stopMovie)
                }
            }
        }
    }
}

private fun clock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
