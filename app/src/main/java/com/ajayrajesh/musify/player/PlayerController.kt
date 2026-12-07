package com.ajayrajesh.musify.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.ajayrajesh.musify.model.Song
import com.google.common.util.concurrent.ListenableFuture

class PlayerController(
    private val context: Context,
    private val onPlaybackStateChanged: (isPlaying: Boolean, ended: Boolean) -> Unit
) {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            onPlaybackStateChanged(isPlaying, false)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ended = playbackState == Player.STATE_ENDED
            onPlaybackStateChanged(controller?.isPlaying == true, ended)
        }
    }

    fun connect() {
        if (controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, MusifyPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching {
                    val mc = future.get()
                    controller = mc
                    mc.addListener(listener)
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    fun playAudioStream(song: Song, streamUrl: String) {
        val mc = controller ?: return
        val metadata = MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(song.artist)
            .setAlbumTitle(song.album.ifBlank { "Musify" })
            .apply {
                if (song.thumbnailUrl.isNotBlank()) {
                    setArtworkUri(Uri.parse(song.thumbnailUrl))
                }
            }
            .build()

        val mediaItem = MediaItem.Builder()
            .setMediaId(song.id)
            .setUri(streamUrl)
            .setMediaMetadata(metadata)
            .build()

        mc.setMediaItem(mediaItem)
        mc.prepare()
        mc.play()
    }

    fun togglePlayPause() {
        val mc = controller ?: return
        if (mc.isPlaying) mc.pause() else mc.play()
    }

    fun play() {
        controller?.play()
    }

    fun pause() {
        controller?.pause()
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun currentPositionMs(): Long = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L

    fun durationMs(): Long {
        val d = controller?.duration ?: 0L
        return if (d > 0L) d else 0L
    }

    fun isPlaying(): Boolean = controller?.isPlaying == true

    fun release() {
        controller?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        controllerFuture = null
    }
}
