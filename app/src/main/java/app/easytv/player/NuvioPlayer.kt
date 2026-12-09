/*
 * Easy TV — player setup modelled on NuvioPlusIPTV's built-in player
 * (https://github.com/homelessbrian/NuvioPlusIPTV, GPL-3.0), using its FFmpeg audio decoder.
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.easytv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import app.easytv.TvViewModel

/**
 * Builds the player the way Nuvio does:
 *  - video on the TV's own hardware decoder (fast to start, light on the CPU);
 *  - sound through Nuvio's FFmpeg decoder whenever the TV can't decode it itself (Dolby
 *    Digital / Plus, DTS, TrueHD — common on movies and sports channels), with fallback to
 *    another decoder if one fails;
 *  - a short start-up buffer and a high first bandwidth guess, so playback begins quickly and
 *    at a good picture quality.
 */
@OptIn(UnstableApi::class)
object NuvioPlayer {

    fun build(
        context: Context,
        userAgent: String = "EasyTV",
        headers: Map<String, String> = emptyMap(),
        live: Boolean = false,
    ): ExoPlayer {
        val renderers = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)

        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ if (live) 10_000 else 15_000,
                /* maxBufferMs = */ if (live) 30_000 else 60_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 3_000,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val bandwidth = DefaultBandwidthMeter.Builder(context)
            .setInitialBitrateEstimate(20_000_000L)
            .build()

        val tracks = DefaultTrackSelector(context).apply {
            setParameters(
                buildUponParameters()
                    .setConstrainAudioChannelCountToDeviceCapabilities(true)
                    .setPreferredAudioLanguage(java.util.Locale.getDefault().language),
            )
        }

        val dataSource = OkHttpDataSource.Factory(TvViewModel.http)
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) })

        return ExoPlayer.Builder(context, renderers)
            .setLoadControl(load)
            .setBandwidthMeter(bandwidth)
            .setTrackSelector(tracks)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .build()
    }
}
