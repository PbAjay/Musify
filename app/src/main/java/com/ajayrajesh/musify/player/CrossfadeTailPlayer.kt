package com.ajayrajesh.musify.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.ajayrajesh.musify.security.MusifyRoutingDataSourceFactory
import kotlin.math.PI
import kotlin.math.cos

/**
 * Second, lightweight player used ONLY to carry the ending track while the next one fades in,
 * which is what makes the crossfade a real overlap (equal-power: out = cos, in = sin) instead of
 * "fade to silence, then fade in".
 *
 * Life cycle: prepare() (paused, buffering ahead) -> startFadeOut() (plays + ramps volume 1 -> 0) -> auto release.
 * It never takes audio focus, never touches the MediaSession, and releases itself after 20 s if it was
 * prepared but never started (e.g. the next track failed to resolve). Main thread only.
 */
@OptIn(UnstableApi::class)
class CrossfadeTailPlayer(context: Context) {

    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var fadeRunnable: Runnable? = null
    private val autoRelease = Runnable { release() }

    fun prepare(url: String, startPositionMs: Long) {
        release()
        val p = try {
            ExoPlayer.Builder(appContext)
                .setMediaSourceFactory(DefaultMediaSourceFactory(MusifyRoutingDataSourceFactory(appContext)))
                .setLoadControl(
                    MusifyAudioBurstLoadControl.create(
                        hasVideo = false,
                        bufferForPlaybackMs = 250,
                        bufferForPlaybackAfterRebufferMs = 500
                    )
                )
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    /* handleAudioFocus = */ false
                )
                .setHandleAudioBecomingNoisy(true)
                .build()
        } catch (t: Throwable) {
            Log.w(TAG, "tail player unavailable: ${t.javaClass.simpleName}")
            return
        }
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "tail error ${error.errorCodeName}")
                if (player === p) release()
            }
        })
        p.volume = 1f
        p.playWhenReady = false
        p.setMediaItem(MediaItem.fromUri(url), startPositionMs.coerceAtLeast(0L))
        p.prepare()
        player = p
        handler.postDelayed(autoRelease, AUTO_RELEASE_MS)
    }

    fun isReady(): Boolean = player?.playbackState == Player.STATE_READY

    fun isPlaying(): Boolean = player?.isPlaying == true

    fun positionMs(): Long = player?.currentPosition?.coerceAtLeast(0L) ?: 0L

    fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs.coerceAtLeast(0L))
    }

    /** Starts playing the carried track and fades it out over [fadeMs]; releases itself when done. */
    fun startFadeOut(fadeMs: Long) {
        val p = player ?: return
        handler.removeCallbacks(autoRelease)
        fadeRunnable?.let { handler.removeCallbacks(it) }
        p.volume = 1f
        p.playWhenReady = true
        p.play()
        val total = fadeMs.coerceIn(300L, 12_000L)
        val t0 = SystemClock.elapsedRealtime()
        val r = object : Runnable {
            override fun run() {
                val cur = player ?: return
                val frac = ((SystemClock.elapsedRealtime() - t0).toFloat() / total).coerceIn(0f, 1f)
                cur.volume = cos(frac * PI / 2.0).toFloat().coerceIn(0f, 1f)
                if (frac >= 1f || cur.playbackState == Player.STATE_ENDED) release()
                else handler.postDelayed(this, STEP_MS)
            }
        }
        fadeRunnable = r
        handler.post(r)
    }

    fun release() {
        handler.removeCallbacks(autoRelease)
        fadeRunnable?.let { handler.removeCallbacks(it) }
        fadeRunnable = null
        val p = player
        player = null
        runCatching { p?.release() }
    }

    private companion object {
        const val TAG = "MusifyCrossfade"
        const val AUTO_RELEASE_MS = 20_000L
        const val STEP_MS = 40L
    }
}
