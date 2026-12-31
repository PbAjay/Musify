package com.ajayrajesh.musify.player

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.buildArtworkFallbackChain
import com.ajayrajesh.musify.model.highResThumbnailUrl
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

class PlayerController(
    private val context: Context,
    private val onPlaybackStateChanged: (isPlaying: Boolean, ended: Boolean) -> Unit,
    private val onStreamError: (message: String) -> Unit = {},
    private val onBufferingChanged: (isBuffering: Boolean) -> Unit = {}
) {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var artworkJob: Job? = null
    private var autoPlayWatchdogJob: Job? = null
    private var initialStallWatchdogJob: Job? = null
    private var midSongStallWatchdogJob: Job? = null
    @Volatile private var currentStreamIsOnline: Boolean = false
    @Volatile private var pausedWhileBuffering: Boolean = false
    private val artworkCache = LruCache<String, ByteArray>(12)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    // Overlap-crossfade carrier for the ending track (see CrossfadeTailPlayer).
    private var crossfadeTail: CrossfadeTailPlayer? = null
    private fun tail(): CrossfadeTailPlayer =
        crossfadeTail ?: CrossfadeTailPlayer(context).also { crossfadeTail = it }

    fun prepareCrossfadeTail(url: String, startPositionMs: Long) = tail().prepare(url, startPositionMs)
    fun crossfadeTailReady(): Boolean = crossfadeTail?.isReady() == true
    fun crossfadeTailIsPlaying(): Boolean = crossfadeTail?.isPlaying() == true
    fun crossfadeTailPositionMs(): Long = crossfadeTail?.positionMs() ?: 0L
    fun seekCrossfadeTail(positionMs: Long) { crossfadeTail?.seekTo(positionMs) }
    fun startCrossfadeTailFade(fadeMs: Long) { crossfadeTail?.startFadeOut(fadeMs) }
    fun cancelCrossfadeTail() { crossfadeTail?.release() }

    @Volatile private var isSwitchingTrack: Boolean = false
    @Volatile private var currentTrackId: String? = null
    @Volatile private var hasReportedEndedForTrack: Boolean = false
    @Volatile private var autoPlayPendingForTrack: String? = null
    @Volatile private var hasAudioStartedForTrack: Boolean = false

    /** Actions that arrived before MediaController finished connecting to the service. */
    private val pendingActions = mutableListOf<() -> Unit>()

    private val listener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            if (isSwitchingTrack) return
            val activeId = controller?.currentMediaItem?.mediaId
            if (activeId != null && currentTrackId != null && activeId != currentTrackId) return
            autoPlayPendingForTrack = null
            autoPlayWatchdogJob?.cancel()
            initialStallWatchdogJob?.cancel()
            midSongStallWatchdogJob?.cancel()
            // Do NOT clear loading spinner before onStreamError decides whether to retry —
            // avoids the jarring spinner -> paused -> spinner flash during automatic retries!
            val detail = "${error.errorCodeName}: ${error.cause?.message ?: error.message.orEmpty()}"
            onStreamError(detail)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val activeId = controller?.currentMediaItem?.mediaId
            if (isPlaying && (activeId == null || currentTrackId == null || activeId == currentTrackId)) {
                hasAudioStartedForTrack = true
                autoPlayPendingForTrack = null
                pausedWhileBuffering = false
                autoPlayWatchdogJob?.cancel()
                initialStallWatchdogJob?.cancel()
                midSongStallWatchdogJob?.cancel()
                onBufferingChanged(false)
            }
            onPlaybackStateChanged(isPlaying, false)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val mc = controller
            val activeId = mc?.currentMediaItem?.mediaId ?: currentTrackId

            if (playbackState == Player.STATE_BUFFERING && (mc?.playWhenReady == true || autoPlayPendingForTrack != null)) {
                onBufferingChanged(true)
                if (currentStreamIsOnline && midSongStallWatchdogJob?.isActive != true && initialStallWatchdogJob?.isActive != true) {
                    val targetId = currentTrackId
                    val stuckPos = mc?.currentPosition ?: 0L
                    midSongStallWatchdogJob = scope.launch {
                        delay(9_500L)
                        val c = controller ?: return@launch
                        if (currentTrackId != targetId || !c.playWhenReady) return@launch
                        if (!c.isPlaying && c.playbackState == Player.STATE_BUFFERING) {
                            onStreamError("MID_SONG_BUFFERING_STALL: stalled at ${stuckPos}ms")
                        }
                    }
                }
            } else if (playbackState == Player.STATE_READY) {
                midSongStallWatchdogJob?.cancel()
                if (mc != null && autoPlayPendingForTrack != null) {
                    if (!mc.isPlaying) {
                        mc.playWhenReady = true
                        mc.play()
                        // Keep spinner briefly while play() IPC transitions to isPlaying=true
                        // (autoPlayWatchdogJob + onIsPlayingChanged clear it immediately once playing)
                    } else {
                        autoPlayPendingForTrack = null
                        autoPlayWatchdogJob?.cancel()
                        initialStallWatchdogJob?.cancel()
                        onBufferingChanged(false)
                    }
                } else {
                    onBufferingChanged(false)
                }
            } else if (playbackState == Player.STATE_ENDED) {
                initialStallWatchdogJob?.cancel()
                midSongStallWatchdogJob?.cancel()
                onBufferingChanged(false)
            } else if (playbackState == Player.STATE_IDLE) {
                // Ignore asynchronous STATE_IDLE caused by prepareForTrackSwitch()'s stop/clearMediaItems
                // while a new track is pending resolution!
                if (!isSwitchingTrack && autoPlayPendingForTrack == null) {
                    onBufferingChanged(false)
                }
            }

            val isRealTrackEnd = playbackState == Player.STATE_ENDED &&
                !isSwitchingTrack &&
                !hasReportedEndedForTrack &&
                mc != null &&
                activeId == currentTrackId

            if (isRealTrackEnd) {
                hasReportedEndedForTrack = true
            }
            // Report genuine mc.isPlaying only — never fake true during STATE_BUFFERING
            // (which previously cleared the loading spinner and flickered Play <-> Pause at 0:00).
            onPlaybackStateChanged(mc?.isPlaying == true, isRealTrackEnd)
        }
    }

    fun connect() {
        if (controller != null || controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, MusifyPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                val result = runCatching { future.get() }
                val mc = result.getOrNull()
                if (mc == null) {
                    // Reset failed future and unblock UI loading spinner on connect failure.
                    controllerFuture = null
                    pendingActions.clear()
                    onBufferingChanged(false)
                    onStreamError("MEDIA_CONTROLLER_CONNECT_FAILED")
                    return@addListener
                }
                controller = mc
                mc.addListener(listener)
                onPlaybackStateChanged(mc.isPlaying, false)
                if (mc.playbackState == Player.STATE_ENDED && !hasReportedEndedForTrack && currentTrackId != null) {
                    hasReportedEndedForTrack = true
                    onPlaybackStateChanged(false, true)
                }
                if (pendingActions.isNotEmpty()) {
                    val queued = pendingActions.toList()
                    pendingActions.clear()
                    queued.forEach { action -> runCatching { action() } }
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    fun playAudioStream(
        song: Song,
        streamUrl: String,
        artworkSourceUrl: String = song.thumbnailUrl,
        initialVolume: Float = 1f,
        startPositionMs: Long = 0L
    ) {
        val mc = controller
        if (mc == null) {
            pendingActions.clear(); pendingActions.add { playAudioStream(song, streamUrl, artworkSourceUrl, initialVolume, startPositionMs) }
            connect()
            return
        }
        artworkJob?.cancel()
        autoPlayWatchdogJob?.cancel()
        initialStallWatchdogJob?.cancel()
        midSongStallWatchdogJob?.cancel()
        pausedWhileBuffering = false

        isSwitchingTrack = true
        MusifyPlaybackBridge.isTrackSwitching = true
        currentTrackId = song.id
        currentStreamIsOnline = streamUrl.startsWith("http://", ignoreCase = true) ||
            streamUrl.startsWith("https://", ignoreCase = true)
        hasReportedEndedForTrack = false
        hasAudioStartedForTrack = false
        autoPlayPendingForTrack = song.id

        val cachedArt = artworkCache.get(artworkSourceUrl) ?: artworkCache.get(song.thumbnailUrl)
        val item = buildMediaItem(song, streamUrl, artworkBytes = cachedArt)

        mc.volume = initialVolume.coerceIn(0.02f, 1f)
        mc.playWhenReady = true
        mc.setMediaItem(item, startPositionMs.coerceAtLeast(0L))
        mc.prepare()
        mc.play()
        isSwitchingTrack = false
        MusifyPlaybackBridge.isTrackSwitching = false
        MusifyPlaybackBridge.notifyMetadataChanged()

        // Safety watchdog #1: if MediaSession/AudioFocus delayed initial start after STATE_READY, kick cleanly
        val targetId = song.id
        val isOnlineUrl = streamUrl.startsWith("http://", ignoreCase = true) ||
            streamUrl.startsWith("https://", ignoreCase = true)
        autoPlayWatchdogJob = scope.launch {
            for (waitMs in longArrayOf(350L, 650L)) {
                delay(waitMs)
                val c = controller ?: return@launch
                if (currentTrackId != targetId || autoPlayPendingForTrack != targetId) return@launch
                if (c.isPlaying) {
                    autoPlayPendingForTrack = null
                    onBufferingChanged(false)
                    return@launch
                }
                if (c.playbackState == Player.STATE_READY && c.playWhenReady) {
                    c.playWhenReady = true
                    c.play()
                }
            }
            val c = controller ?: return@launch
            if (currentTrackId == targetId && c.playbackState == Player.STATE_READY && !c.isPlaying) {
                autoPlayPendingForTrack = null
                onBufferingChanged(false)
            }
        }

        // Safety watchdog #2: if an online stream stalls at startPositionMs for 6.0s without playing
        // (common on throttled YouTube CDN connections), escalate to fallback/retry automatically!
        if (isOnlineUrl) {
            initialStallWatchdogJob = scope.launch {
                delay(6_000L)
                val c = controller ?: return@launch
                if (currentTrackId != targetId || !c.playWhenReady) return@launch
                val stuckAtStart = !c.isPlaying &&
                    (c.playbackState == Player.STATE_BUFFERING || c.playbackState == Player.STATE_IDLE ||
                        (c.playbackState == Player.STATE_READY && c.currentPosition <= startPositionMs + 250L))
                if (stuckAtStart) {
                    autoPlayPendingForTrack = null
                    autoPlayWatchdogJob?.cancel()
                    onStreamError("BUFFERING_STALL_TIMEOUT: stream stalled at ${c.currentPosition}ms")
                }
            }
        }
    }

    fun replaceCurrentStream(song: Song, streamUrl: String, positionMs: Long, resumePlaying: Boolean) {
        val mc = controller
        if (mc == null) {
            pendingActions.clear(); pendingActions.add { replaceCurrentStream(song, streamUrl, positionMs, resumePlaying) }
            connect()
            return
        }
        midSongStallWatchdogJob?.cancel()
        pausedWhileBuffering = false
        isSwitchingTrack = true
        currentTrackId = song.id
        currentStreamIsOnline = streamUrl.startsWith("http://", ignoreCase = true) ||
            streamUrl.startsWith("https://", ignoreCase = true)
        hasReportedEndedForTrack = false
        autoPlayPendingForTrack = if (resumePlaying) song.id else null
        val item = buildMediaItem(song, streamUrl, artworkBytes = artworkCache.get(song.thumbnailUrl))
        mc.volume = 1f
        mc.setMediaItem(item, positionMs.coerceAtLeast(0L))
        mc.playWhenReady = resumePlaying
        mc.prepare()
        if (resumePlaying) mc.play()
        isSwitchingTrack = false
        MusifyPlaybackBridge.notifyMetadataChanged()
    }

    fun prefetchArtwork(url: String) {
        if (url.isBlank() || artworkCache.get(url) != null) return
        artworkJob?.cancel()
        artworkJob = scope.launch {
            val bytes = fetchCompressedArtworkBytes(url) ?: return@launch
            artworkCache.put(url, bytes)
        }
    }

    private fun buildMediaItem(song: Song, streamUrl: String, artworkBytes: ByteArray?): MediaItem {
        val albumName = song.album.ifBlank { "Musify" }
        val metadata = MediaMetadata.Builder()
            .setTitle(song.title)
            .setDisplayTitle(song.title)
            .setArtist(song.artist)
            .setSubtitle(song.artist)
            .setAlbumTitle(albumName)
            .setAlbumArtist(song.artist)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setIsPlayable(true)
            .apply {
                if (artworkBytes != null && artworkBytes.isNotEmpty()) {
                    setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                }
                if (song.thumbnailUrl.isNotBlank()) {
                    setArtworkUri(Uri.parse(song.highResThumbnailUrl))
                }
            }
            .build()

        return MediaItem.Builder()
            .setMediaId(song.id)
            .setUri(streamUrl)
            .setMediaMetadata(metadata)
            .build()
    }

    private suspend fun fetchCompressedArtworkBytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
        val candidates = buildArtworkFallbackChain(url)
        for (candidateUrl in candidates) {
            if (candidateUrl.startsWith("content://") || candidateUrl.startsWith("file://")) continue
            val bytes = runCatching {
                val req = Request.Builder()
                    .url(candidateUrl)
                    .header("User-Agent", "Mozilla/5.0")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    val raw = resp.body?.bytes() ?: return@runCatching null
                    val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return@runCatching null
                    // Reject YouTube's tiny 120x90 gray 404 placeholder
                    if (decoded.width <= 120 && decoded.height <= 90 && candidates.size > 1) {
                        decoded.recycle()
                        return@runCatching null
                    }
                    val maxDim = 768
                    val scaled = if (decoded.width > maxDim || decoded.height > maxDim) {
                        val ratio = maxDim.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
                        val w = (decoded.width * ratio).toInt().coerceAtLeast(1)
                        val h = (decoded.height * ratio).toInt().coerceAtLeast(1)
                        Bitmap.createScaledBitmap(decoded, w, h, true).also {
                            if (it !== decoded) decoded.recycle()
                        }
                    } else {
                        decoded
                    }
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 92, out)
                    scaled.recycle()
                    out.toByteArray()
                }
            }.getOrNull()
            if (bytes != null) return@withContext bytes
        }
        null
    }

    /**
     * Immediately halts and evicts the previous MediaItem when switching to [newTrackId] so
     * tapping Play while the new track resolves can NEVER resume the previous song.
     */
    fun prepareForTrackSwitch(newTrackId: String) {
        cancelCrossfadeTail()
        artworkJob?.cancel()
        autoPlayWatchdogJob?.cancel()
        initialStallWatchdogJob?.cancel()
        midSongStallWatchdogJob?.cancel()
        pausedWhileBuffering = false
        isSwitchingTrack = true
        MusifyPlaybackBridge.isTrackSwitching = true
        currentTrackId = newTrackId
        hasReportedEndedForTrack = false
        hasAudioStartedForTrack = false
        autoPlayPendingForTrack = newTrackId
        controller?.let { mc ->
            runCatching {
                // Pause silently WITHOUT calling stop() or clearMediaItems()!
                // Clearing MediaItems caused Media3 to dismiss the lock-screen notification
                // and drop foreground service priority during every song transition.
                mc.volume = 0f
                mc.pause()
            }
        }
        isSwitchingTrack = false
    }

    fun currentMediaId(): String? = controller?.currentMediaItem?.mediaId

    fun isIdleOrEnded(): Boolean {
        val mc = controller ?: return true
        return mc.mediaItemCount == 0 ||
            mc.playbackState == Player.STATE_IDLE ||
            mc.playbackState == Player.STATE_ENDED
    }

    fun togglePlayPause() {
        val mc = controller ?: return
        if (mc.isPlaying || (mc.playWhenReady && mc.playbackState == Player.STATE_BUFFERING)) {
            pausedWhileBuffering = (mc.playbackState == Player.STATE_BUFFERING)
            cancelCrossfadeTail()
            autoPlayPendingForTrack = null
            initialStallWatchdogJob?.cancel()
            midSongStallWatchdogJob?.cancel()
            mc.pause()
        } else {
            if (mc.mediaItemCount == 0) return
            val resumeFromBuffering = pausedWhileBuffering || mc.playbackState == Player.STATE_BUFFERING
            pausedWhileBuffering = false
            mc.volume = 1f
            mc.playWhenReady = true
            if (mc.playbackState == Player.STATE_IDLE) {
                mc.prepare()
            } else if (mc.playbackState == Player.STATE_ENDED) {
                mc.seekTo(0L)
            } else if (resumeFromBuffering) {
                // Flush any stalled HTTP socket / wedged AudioTrack cleanly at the exact current position.
                mc.seekTo(mc.currentPosition.coerceAtLeast(0L))
                mc.prepare()
            }
            mc.play()
        }
    }

    fun play() {
        controller?.let {
            it.volume = 1f
            it.playWhenReady = true
            it.play()
        }
    }

    fun pause() {
        pausedWhileBuffering = (controller?.playbackState == Player.STATE_BUFFERING)
        cancelCrossfadeTail()
        autoPlayPendingForTrack = null
        initialStallWatchdogJob?.cancel()
        midSongStallWatchdogJob?.cancel()
        controller?.pause()
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun currentPositionMs(): Long {
        val mc = controller ?: return 0L
        val activeId = mc.currentMediaItem?.mediaId
        if (isSwitchingTrack) return 0L
        if (currentTrackId != null && activeId != null && activeId != currentTrackId) return 0L
        if (!hasAudioStartedForTrack && autoPlayPendingForTrack != null) return 0L
        return mc.currentPosition.coerceAtLeast(0L)
    }

    fun rawPositionMs(): Long = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L

    fun durationMs(): Long {
        val d = controller?.duration ?: 0L
        return if (d > 0L) d else 0L
    }

    fun isPlaying(): Boolean {
        return controller?.isPlaying == true
    }

    fun setPlaybackSpeedAndPitch(speed: Float, pitch: Float) {
        val safeSpeed = speed.coerceIn(0.5f, 2.0f)
        val safePitch = pitch.coerceIn(0.5f, 2.0f)
        controller?.setPlaybackParameters(PlaybackParameters(safeSpeed, safePitch))
    }

    fun setVolume(volume: Float) {
        controller?.volume = volume.coerceIn(0f, 1f)
    }

    fun release() {
        crossfadeTail?.release()
        crossfadeTail = null
        artworkJob?.cancel()
        autoPlayWatchdogJob?.cancel()
        initialStallWatchdogJob?.cancel()
        midSongStallWatchdogJob?.cancel()
        scope.cancel()
        controller?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        controllerFuture = null
    }
}
