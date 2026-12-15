/*
 * Easy TV Mobile — send what's playing to a Chromecast or Google TV.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.cast

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import app.easytv.ui.BigButton
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider

/** Tells Google's Cast library to use the standard receiver (no app of our own on the TV). */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions =
        CastOptions.Builder().setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID).build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

object Cast {
    const val AVAILABLE = true

    private fun castContext(context: Context): CastContext? = runCatching {
        @Suppress("DEPRECATION")
        CastContext.getSharedInstance(context)
    }.getOrNull()

    /** Stops playing on the TV. */
    fun stop(context: Context) {
        castContext(context)?.sessionManager?.endCurrentSession(true)
    }

    /**
     * The cast button. Pick a Chromecast / Google TV and [url] plays there (from [positionMs] for
     * movies). [onCasting] gets the TV's name once it plays there, or null when casting ends.
     */
    @Composable
    fun CastButton(
        title: String,
        url: String,
        live: Boolean,
        positionMs: () -> Long,
        onCasting: (String?) -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val context = LocalContext.current
        val cast = remember { castContext(context) } ?: return
        val router = remember { MediaRouter.getInstance(context) }
        val selector = remember {
            MediaRouteSelector.Builder()
                .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
                .build()
        }
        var open by remember { mutableStateOf(false) }
        var connecting by remember { mutableStateOf<String?>(null) }
        var castingTo by remember { mutableStateOf<String?>(null) }
        val routes = remember { mutableStateListOf<MediaRouter.RouteInfo>() }
        val latestUrl by rememberUpdatedState(url)
        val latestTitle by rememberUpdatedState(title)
        val latestOnCasting by rememberUpdatedState(onCasting)

        fun load(session: CastSession) {
            val meta = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply { putString(MediaMetadata.KEY_TITLE, latestTitle) }
            val address = latestUrl.substringBefore('|')
            val type = when {
                address.contains(".m3u8", true) -> "application/x-mpegURL"
                address.contains(".ts", true) -> "video/mp2t"
                address.contains(".mkv", true) -> "video/x-matroska"
                else -> "video/mp4"
            }
            val info = MediaInfo.Builder(address)
                .setStreamType(if (live) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
                .setContentType(type)
                .setMetadata(meta)
                .build()
            val request = MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true)
                .apply { if (!live) setCurrentTime(positionMs()) }
                .build()
            session.remoteMediaClient?.load(request)
            val name = session.castDevice?.friendlyName ?: "your TV"
            connecting = null
            castingTo = name
            latestOnCasting(name)
        }

        // Changing channel while casting: the TV follows.
        androidx.compose.runtime.LaunchedEffect(url) {
            val session = cast.sessionManager.currentCastSession
            if (castingTo != null && session != null && session.isConnected) load(session)
        }

        DisposableEffect(cast) {
            val listener = object : SessionManagerListener<CastSession> {
                override fun onSessionStarted(session: CastSession, sessionId: String) { if (connecting != null) load(session) }
                override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) { if (connecting != null) load(session) }
                override fun onSessionEnded(session: CastSession, error: Int) { castingTo = null; connecting = null; latestOnCasting(null) }
                override fun onSessionStartFailed(session: CastSession, error: Int) { connecting = null }
                override fun onSessionStarting(session: CastSession) {}
                override fun onSessionEnding(session: CastSession) {}
                override fun onSessionResuming(session: CastSession, sessionId: String) {}
                override fun onSessionResumeFailed(session: CastSession, error: Int) { connecting = null }
                override fun onSessionSuspended(session: CastSession, reason: Int) {}
            }
            cast.sessionManager.addSessionManagerListener(listener, CastSession::class.java)
            onDispose { cast.sessionManager.removeSessionManagerListener(listener, CastSession::class.java) }
        }

        if (open) {
            DisposableEffect(Unit) {
                fun refresh() {
                    routes.clear()
                    routes.addAll(router.routes.filter { !it.isDefault && it.isEnabled && it.matchesSelector(selector) })
                }
                val callback = object : MediaRouter.Callback() {
                    override fun onRouteAdded(r: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
                    override fun onRouteRemoved(r: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
                    override fun onRouteChanged(r: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
                }
                router.addCallback(selector, callback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
                refresh()
                onDispose { router.removeCallback(callback) }
            }
            Dialog(onDismissRequest = { open = false }) {
                Column(
                    Modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(28.dp)).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Play on a TV", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(12.dp))
                    val current = cast.sessionManager.currentCastSession
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        if (current != null && current.isConnected) {
                            BigButton("Play here on ${current.castDevice?.friendlyName ?: "the TV"}", onClick = {
                                open = false; connecting = "now"; load(current)
                            }, modifier = Modifier.fillMaxWidth())
                            BigButton("Stop casting", onClick = { open = false; stop(context) }, modifier = Modifier.fillMaxWidth())
                        } else if (routes.isEmpty()) {
                            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                            Text(
                                "Looking for a Chromecast or Google TV on your Wi-Fi…",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            routes.forEach { route ->
                                BigButton("📺  ${route.name}", onClick = {
                                    open = false
                                    connecting = route.name
                                    router.selectRoute(route)
                                }, modifier = Modifier.fillMaxWidth())
                            }
                        }
                        BigButton("Cancel", onClick = { open = false }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        IconButton(
            onClick = { open = true },
            modifier = modifier.size(48.dp).background(Color(0x99000000), CircleShape),
        ) {
            if (connecting != null) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    if (castingTo != null) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                    contentDescription = "Play on a TV",
                    tint = if (castingTo != null) MaterialTheme.colorScheme.primary else Color.White,
                )
            }
        }
    }
}
