/*
 * Easy TV — movie player modelled on NuvioPlusIPTV's built-in player (GPL-3.0).
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import app.easytv.TvViewModel
import app.easytv.addons.StreamOption
import app.easytv.player.NuvioPlayer
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay

/**
 * Plays a movie full screen with the Nuvio-style player: hardware video, Nuvio's FFmpeg decoder
 * for Dolby / DTS sound, quick start. Standard controls (OK or tap) for pause, seek, audio and
 * subtitles. If a source fails, the next working one is tried automatically.
 */
@OptIn(UnstableApi::class)
@Composable
fun MoviePlayerScreen(title: String, stream: StreamOption, startAtMs: Long, vm: TvViewModel) {
    val context = LocalContext.current
    var loading by remember(stream) { mutableStateOf(true) }
    var error by remember(stream) { mutableStateOf<String?>(null) }
    // Auto-play next episode: a countdown over the end credits.
    val nextLabel = remember(stream) { vm.nextEpisodeLabel() }
    val videoId = remember(stream) { vm.playingVideoId() }
    var castingTo by remember { mutableStateOf<String?>(null) }
    var nextCountdown by remember(stream) { mutableStateOf<Int?>(null) }
    var nextDismissed by remember(stream) { mutableStateOf(false) }

    val player = remember(stream) {
        NuvioPlayer.build(
            context,
            userAgent = stream.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: "EasyTV",
            headers = stream.headers,
        ).apply {
            // Pick up where it was left ("Continue watching").
            if (startAtMs > 0) setMediaItem(MediaItem.fromUri(stream.url), startAtMs) else setMediaItem(MediaItem.fromUri(stream.url))
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) {
        var startedAt = 0L
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                loading = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                if (state == Player.STATE_READY) { error = null; if (startedAt == 0L) startedAt = System.currentTimeMillis() }
                if (state == Player.STATE_ENDED) {
                    if (!nextDismissed && vm.nextEpisode() != null) vm.playNextEpisode()
                    else { vm.markFinished(); vm.stopMovie() }
                }
            }
            override fun onPlayerError(e: PlaybackException) {
                loading = false
                // Failed before or soon after starting: move on to the next source by itself.
                val early = startedAt == 0L || System.currentTimeMillis() - startedAt < 20_000
                if (!(early && vm.moviePlaybackFailed(stream))) error = "This source stopped playing."
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            // Remember the spot on the way out (Back, Home, or moving to another source).
            if (player.playbackState != Player.STATE_ENDED && player.duration > 0) vm.saveMovieProgress(player.currentPosition, player.duration, videoId)
            player.release()
        }
    }
    if (nextLabel != null) {
        LaunchedEffect(player) {
            while (true) {
                delay(1_000)
                val left = player.duration - player.currentPosition
                val counting = nextCountdown
                when {
                    nextDismissed || player.duration <= 0 -> Unit
                    counting == null && left in 1..30_000 && player.isPlaying -> nextCountdown = 15
                    counting != null && counting <= 1 -> { nextCountdown = 0; vm.playNextEpisode(); break }
                    counting != null -> nextCountdown = counting - 1
                }
            }
        }
    }
    // ...and every 10 seconds while it plays, in case the TV is switched off at the wall.
    LaunchedEffect(player) {
        while (true) {
            delay(10_000)
            if (player.isPlaying && player.duration > 0) vm.saveMovieProgress(player.currentPosition, player.duration, videoId)
        }
    }
    PauseWhenInBackground(player)
    FullScreenVideo()
    BackHandler { vm.stopMovie() }

    // The "trying another source" note fades after a few seconds.
    LaunchedEffect(vm.movieNotice) {
        if (vm.movieNotice != null) { delay(4_000); vm.clearMovieNotice() }
    }

    fun openElsewhere() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(stream.url), "video/*")
            putExtra("title", title)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try { context.startActivity(Intent.createChooser(intent, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) {}
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = true
                    controllerShowTimeoutMs = 4_000
                    setShowSubtitleButton(true)
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    keepScreenOn = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    this.player = player
                    requestFocus()
                }
            },
            update = { view -> if (view.player !== player) view.player = player },
            modifier = Modifier.fillMaxSize(),
        )

        if (loading && error == null) {
            Column(
                Modifier.align(Alignment.Center).background(Color(0xCC000000), RoundedCornerShape(16.dp)).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(Modifier.size(56.dp), strokeWidth = 5.dp)
                Spacer(Modifier.height(14.dp))
                Text("Loading $title…", style = MaterialTheme.typography.titleLarge, color = Color.White)
                Text(stream.title, style = MaterialTheme.typography.bodyMedium, color = EasyColors.SoftText, maxLines = 1)
            }
        }

        if (app.easytv.cast.Cast.AVAILABLE) {
            app.easytv.cast.Cast.CastButton(
                title = title,
                url = stream.url,
                live = false,
                positionMs = { player.currentPosition },
                onCasting = { name -> castingTo = name; if (name != null) player.pause() else player.play() },
                modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
            )
            castingTo?.let { name -> CastingPanel(name, Modifier.align(Alignment.Center)) { app.easytv.cast.Cast.stop(context) } }
        }

        val countdown = nextCountdown
        if (nextLabel != null && countdown != null && countdown > 0 && !nextDismissed && error == null) {
            val playNow = remember { FocusRequester() }
            LaunchedEffect(Unit) { awaitFrame(); runCatching { playNow.requestFocus() } }
            Column(
                Modifier.align(Alignment.BottomEnd).padding(32.dp)
                    .background(Color(0xE6101016), RoundedCornerShape(20.dp)).padding(22.dp),
            ) {
                Text("Next episode in $countdown", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(nextLabel, style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 1)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { nextCountdown = 0; vm.playNextEpisode() }, modifier = Modifier.focusRequester(playNow)) { Text("▶  Play now") }
                    OutlinedButton(onClick = { nextDismissed = true; nextCountdown = null }) { Text("Cancel") }
                }
            }
        }

        vm.movieNotice?.let {
            Text(
                it,
                style = MaterialTheme.typography.titleMedium,
                color = Color.Black,
                modifier = Modifier.align(Alignment.TopCenter).padding(24.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        error?.let { message ->
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { awaitFrame(); runCatching { focus.requestFocus() } }
            Column(
                Modifier.align(Alignment.Center).background(EasyColors.ProblemPanel, RoundedCornerShape(16.dp)).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("$message Choose another link to try.", style = MaterialTheme.typography.titleLarge, color = Color.White, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { vm.stopMovie(); vm.openLinkPicker() }, modifier = Modifier.focusRequester(focus)) { Text("Choose another link") }
                    OutlinedButton(onClick = vm::stopMovie) { Text("Back") }
                    OutlinedButton(onClick = ::openElsewhere) { Text("Open in another app") }
                }
            }
        }
    }
}
