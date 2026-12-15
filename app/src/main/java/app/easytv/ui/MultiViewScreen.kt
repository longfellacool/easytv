/*
 * Easy TV — Multi-view: two to four live channels on screen at once (great for sports).
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.ui

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.easytv.TvViewModel
import app.easytv.data.AccountApi
import app.easytv.data.Channel
import kotlinx.coroutines.android.awaitFrame

/**
 * Two channels side by side, or three / four in a grid. The yellow-edged one has the sound:
 * press OK (or tap) on another to hear it instead. Hold one to watch it full screen or take
 * it out. Back returns to the guide.
 */
@Composable
fun MultiViewScreen(vm: TvViewModel) {
    val channels = vm.multiView.toList()
    var asking by remember { mutableStateOf<Channel?>(null) }
    val first = remember { FocusRequester() }
    BackHandler { vm.closeMultiView() }
    FullScreenVideo()
    LaunchedEffect(Unit) { awaitFrame(); runCatching { first.requestFocus() } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (channels.size < 2) {
            LaunchedEffect(Unit) { vm.closeMultiView() }
            return@Box
        }
        val tile: @Composable RowScope.(Int) -> Unit = { i ->
            if (i < channels.size) {
                MultiTile(
                    channel = channels[i],
                    hasSound = vm.multiAudio == i,
                    onSelect = { vm.multiAudio = i },
                    onHold = { asking = channels[i] },
                    modifier = Modifier.weight(1f).fillMaxSize().then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                )
            } else {
                Box(Modifier.weight(1f).fillMaxSize())
            }
        }
        if (channels.size == 2) {
            Row(Modifier.fillMaxSize().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                tile(0); tile(1)
            }
        } else {
            Column(Modifier.fillMaxSize().padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) { tile(0); tile(1) }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) { tile(2); tile(3) }
            }
        }
    }

    asking?.let { channel ->
        ChoiceDialog(
            title = channel.name,
            message = "Watch this channel on the whole screen, or take it out of Multi-view.",
            confirm = "Watch full screen",
            onConfirm = { asking = null; vm.watch(channel) },
            onDismiss = { asking = null },
            extra = "Take out of Multi-view" to { asking = null; vm.toggleMultiView(channel) },
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun MultiTile(channel: Channel, hasSound: Boolean, onSelect: () -> Unit, onHold: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    var focused by remember { mutableStateOf(false) }
    var loading by remember(channel.id) { mutableStateOf(true) }
    val player = remember(channel.id) {
        app.easytv.player.NuvioPlayer.build(context, live = true).apply {
            val (url, headers) = splitHeaders(channel.streamUrl)
            val source = OkHttpDataSource.Factory(TvViewModel.http)
                .setUserAgent(headers["User-Agent"] ?: AccountApi.USER_AGENT)
                .setDefaultRequestProperties(headers - "User-Agent")
            val item = MediaItem.Builder().setUri(url).apply {
                if (url.contains(".m3u8", ignoreCase = true)) setMimeType(MimeTypes.APPLICATION_M3U8)
            }.build()
            setMediaSource(DefaultMediaSourceFactory(source).createMediaSource(item))
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                loading = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // Live streams drop now and then: start again from the live edge.
                player.seekToDefaultPosition()
                player.prepare()
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); player.release() }
    }
    PauseWhenInBackground(player)
    LaunchedEffect(hasSound) { player.volume = if (hasSound) 1f else 0f }

    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .clip(shape)
            .background(Color(0xFF111116))
            .border(
                width = if (focused) 4.dp else if (hasSound) 3.dp else 0.dp,
                color = if (focused) Color.White else if (hasSound) MaterialTheme.colorScheme.primary else Color.Transparent,
                shape = shape,
            )
            .onFocusChanged { focused = it.isFocused }
            .clickOrHold(onClick = onSelect, onHold = onHold),
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    isFocusable = false
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    this.player = player
                }
            },
            update = { view -> if (view.player !== player) view.player = player },
            modifier = Modifier.fillMaxSize(),
        )
        if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center))
        Text(
            (if (hasSound) "🔊  " else "🔇  ") + channel.name,
            color = if (hasSound) Color.Black else Color.White,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
                .background(if (hasSound) MaterialTheme.colorScheme.primary else Color(0xB3000000), RoundedCornerShape(50))
                .padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

/** On the guide while channels are picked for Multi-view: how many, Watch together, Clear. */
@Composable
fun MultiViewBar(vm: TvViewModel, modifier: Modifier = Modifier) {
    val count = vm.multiView.size
    if (count == 0) return
    Row(
        modifier
            .padding(12.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(50))
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("⊞  Multi-view: $count of 4", fontWeight = FontWeight.Bold)
        if (count >= 2) {
            androidx.compose.material3.Button(onClick = vm::openMultiView) { Text("▶  Watch together") }
        } else {
            Text("Hold another channel to add it", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.OutlinedButton(onClick = vm::clearMultiView) { Text("Clear") }
    }
}
