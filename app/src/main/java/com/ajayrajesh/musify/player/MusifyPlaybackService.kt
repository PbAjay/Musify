package com.ajayrajesh.musify.player

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Bundle
import android.os.Handler
import android.util.Log
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink.AudioProcessorChain
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.ajayrajesh.musify.MainActivity
import com.ajayrajesh.musify.R
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
import com.ajayrajesh.musify.security.MusifyRoutingDataSourceFactory
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

@OptIn(UnstableApi::class)
class MusifyPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val notificationRefreshRunnable = Runnable {
        mediaSession?.let { session ->
            val p = session.player
            if (p.mediaItemCount == 0) return@let
            if (p.playbackState == Player.STATE_IDLE && !MusifyPlaybackBridge.isTrackSwitching) return@let
            val needForeground = p.isPlaying ||
                MusifyPlaybackBridge.isTrackSwitching ||
                (p.playWhenReady && p.playbackState == Player.STATE_BUFFERING)
            runCatching { onUpdateNotification(session, needForeground) }
                .onFailure { Log.w("MusifyService", "Notification update skipped: ${it.message}") }
        }
    }

    private val likeCommand = SessionCommand(ACTION_TOGGLE_LIKE, Bundle.EMPTY)
    private val shuffleCommand = SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY)

    override fun onCreate() {
        super.onCreate()

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this).build().apply {
            setSmallIcon(R.drawable.ic_musify_notification)
        }
        setMediaNotificationProvider(notificationProvider)

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val hiResProcessorChain = object : AudioProcessorChain {
            override fun getAudioProcessors(): Array<AudioProcessor> =
                arrayOf(MusifyAudioEnhancer.skipSilenceProcessor, MusifyAudioEnhancer.processor)

            override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters =
                playbackParameters

            override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean {
                MusifyAudioEnhancer.setSkipSilenceEnabled(skipSilenceEnabled)
                return skipSilenceEnabled
            }

            override fun getMediaDuration(playoutDuration: Long): Long = playoutDuration

            override fun getSkippedOutputFrameCount(): Long =
                MusifyAudioEnhancer.skipSilenceProcessor.skippedFrames
        }

        val hiResRenderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                // Omits SonicAudioProcessor so packed 24-bit / 32-bit float PCM can pass cleanly
                // in Lossless mode; speed/pitch uses native AudioTrack PlaybackParams.
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(true)
                    .setEnableAudioTrackPlaybackParams(true)
                    .setAudioProcessorChain(hiResProcessorChain)
                    .build()
            }
        }

        val loadControl = MusifyAudioBurstLoadControl.create(hasVideo = false)

        val mediaSourceFactory = DefaultMediaSourceFactory(MusifyRoutingDataSourceFactory(this))

        val rawPlayer = ExoPlayer.Builder(this, hiResRenderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        if (rawPlayer.audioSessionId != 0) {
            MusifyAudioEnhancer.attachToSession(this, rawPlayer.audioSessionId)
        }

        rawPlayer.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime,
                audioTrackConfig: AudioSink.AudioTrackConfig
            ) {
                val channels = if (audioTrackConfig.channelConfig == AudioFormat.CHANNEL_OUT_MONO) 1 else 2
                MusifyAudioEnhancer.onAudioTrackConfirmed(
                    encoding = audioTrackConfig.encoding,
                    sampleRateHz = audioTrackConfig.sampleRate,
                    channels = channels
                )
            }

            override fun onAudioSinkError(
                eventTime: AnalyticsListener.EventTime,
                audioSinkError: Exception
            ) {
                // Record the rejected high-res encoding immediately; PlayerController.onPlayerError
                // handles the single serialized reload so we never trigger two competing reloads.
                Log.w(TAG, "${ctx()} AudioSink error: ${clean(audioSinkError.message)}")
                MusifyAudioEnhancer.onAudioSinkErrorFallback()
            }

            override fun onAudioUnderrun(
                eventTime: AnalyticsListener.EventTime,
                bufferSize: Int,
                bufferSizeMs: Long,
                elapsedSinceLastFeedMs: Long
            ) {
                Log.w(TAG, "${ctx()} AudioTrack underrun: bufferMs=$bufferSizeMs sinceLastFeedMs=$elapsedSinceLastFeedMs")
            }

            override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) {
                Log.w(TAG, "${ctx()} Audio codec error: ${clean(audioCodecError.message)}")
            }

            override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: androidx.media3.common.PlaybackException) {
                Log.w(TAG, "${ctx()} Player error ${error.errorCodeName} at ${eventTime.currentPlaybackPositionMs}ms: ${clean(error.message)}")
            }

            override fun onLoadError(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
                mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
                error: java.io.IOException,
                wasCanceled: Boolean
            ) {
                if (!wasCanceled) Log.w(TAG, "${ctx()} Load error: ${error.javaClass.simpleName}: ${clean(error.message)}")
            }

            override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (state == Player.STATE_BUFFERING) {
                    bufferingSinceMs = now
                } else if (bufferingSinceMs != 0L) {
                    Log.d(TAG, "${ctx()} buffering lasted ${now - bufferingSinceMs}ms -> ${stateName(state)}")
                    bufferingSinceMs = 0L
                }
                Log.d(TAG, "${ctx()} state=${stateName(state)} pos=${eventTime.currentPlaybackPositionMs}ms")
            }

            override fun onPlaybackSuppressionReasonChanged(eventTime: AnalyticsListener.EventTime, reason: Int) {
                Log.w(TAG, "${ctx()} playback suppressed reason=$reason (1 = audio focus loss)")
            }

            override fun onPlayWhenReadyChanged(eventTime: AnalyticsListener.EventTime, playWhenReady: Boolean, reason: Int) {
                // reason 2 = AUDIO_FOCUS_LOSS, 3 = AUDIO_BECOMING_NOISY, 1 = USER_REQUEST
                Log.d(TAG, "${ctx()} playWhenReady=$playWhenReady reason=$reason")
            }
        })

        rawPlayer.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                MusifyAudioEnhancer.attachToSession(this@MusifyPlaybackService, audioSessionId)
            }

            // Media3 MediaSessionService natively handles play/pause foreground transitions.
            // Manually calling onUpdateNotification on every isPlaying/playWhenReady flicker
            // caused stopForeground/startForeground thrashing & flickering notifications in background!
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                forceRefreshNotification()
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                forceRefreshNotification()
            }
        })

        val sessionPlayer = object : ForwardingPlayer(rawPlayer) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands().buildUpon()
                    .add(COMMAND_SEEK_TO_NEXT)
                    .add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(COMMAND_SEEK_TO_PREVIOUS)
                    .add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    COMMAND_SEEK_TO_NEXT,
                    COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    COMMAND_SEEK_TO_PREVIOUS,
                    COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun hasNextMediaItem(): Boolean = true
            override fun hasPreviousMediaItem(): Boolean = true

            override fun seekToNext() {
                mainHandler.post { MusifyPlaybackBridge.onSkipNext?.invoke() }
                forceRefreshNotification()
            }

            override fun seekToNextMediaItem() {
                mainHandler.post { MusifyPlaybackBridge.onSkipNext?.invoke() }
                forceRefreshNotification()
            }

            override fun seekToPrevious() {
                mainHandler.post { MusifyPlaybackBridge.onSkipPrevious?.invoke() }
                forceRefreshNotification()
            }

            override fun seekToPreviousMediaItem() {
                mainHandler.post { MusifyPlaybackBridge.onSkipPrevious?.invoke() }
                forceRefreshNotification()
            }
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val callback = object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo
            ): MediaSession.ConnectionResult {
                // Keep standard media controls available to Android/system controllers, but
                // expose app-specific state-changing commands only to Musify itself.
                val sessionCommandsBuilder = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                    .buildUpon()
                if (controller.packageName == packageName) {
                    sessionCommandsBuilder.add(likeCommand).add(shuffleCommand)
                }
                val sessionCommands = sessionCommandsBuilder.build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(sessionCommands)
                    .build()
            }

            // RESULT_ERROR_UNKNOWN is valid on every media3 version; newer lint
            // only lists SessionError.* for this parameter.
            @SuppressLint("WrongConstant")
            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle
            ): ListenableFuture<SessionResult> {
                if (controller.packageName != packageName ||
                    (customCommand.customAction != ACTION_TOGGLE_LIKE &&
                     customCommand.customAction != ACTION_TOGGLE_SHUFFLE)
                ) {
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_UNKNOWN))
                }
                mainHandler.post {
                    when (customCommand.customAction) {
                        ACTION_TOGGLE_LIKE -> MusifyPlaybackBridge.onToggleLikeCurrent?.invoke()
                        ACTION_TOGGLE_SHUFFLE -> MusifyPlaybackBridge.onToggleShuffle?.invoke()
                    }
                    refreshCustomButtons()
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
        }

        mediaSession = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(sessionActivityPendingIntent)
            .setCallback(callback)
            .setCustomLayout(buildCustomButtons())
            .build()

        MusifyPlaybackBridge.onNotificationButtonsUpdated = {
            mainHandler.post { refreshCustomButtons() }
        }
        MusifyPlaybackBridge.onMetadataRefreshRequested = {
            mainHandler.post { forceRefreshNotification() }
        }
    }

    private fun forceRefreshNotification() {
        mainHandler.removeCallbacks(notificationRefreshRunnable)
        mainHandler.postDelayed(notificationRefreshRunnable, 180L)
    }

    private fun buildCustomButtons(): ImmutableList<CommandButton> {
        val likeIcon = if (MusifyPlaybackBridge.isCurrentSongLiked) {
            R.drawable.ic_notif_liked
        } else {
            R.drawable.ic_notif_like
        }
        val likeBtn = CommandButton.Builder()
            .setDisplayName(if (MusifyPlaybackBridge.isCurrentSongLiked) "Saved" else "Save")
            .setIconResId(likeIcon)
            .setSessionCommand(likeCommand)
            .build()

        val shuffleBtn = CommandButton.Builder()
            .setDisplayName(if (MusifyPlaybackBridge.isShuffleEnabled) "Shuffle On" else "Shuffle")
            .setIconResId(R.drawable.ic_notif_shuffle)
            .setSessionCommand(shuffleCommand)
            .build()

        return ImmutableList.of(likeBtn, shuffleBtn)
    }

    private fun refreshCustomButtons() {
        mediaSession?.setCustomLayout(buildCustomButtons())
        forceRefreshNotification()
    }

    @Volatile private var bufferingSinceMs: Long = 0L

    /** Short correlation tag: current media id (YouTube video id, not a URL). Safe to call from any listener. */
    private fun ctx(): String = "[song=${mediaSession?.player?.currentMediaItem?.mediaId ?: "-"}]"

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (MusifyPlaybackBridge.isTrackSwitching) return
        if (player == null ||
            player.mediaItemCount == 0 ||
            player.playbackState == Player.STATE_IDLE ||
            (!player.playWhenReady && player.playbackState == Player.STATE_ENDED)
        ) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        Log.w(TAG, "PlaybackService onDestroy (playing=${mediaSession?.player?.isPlaying})")
        MusifyPlaybackBridge.onNotificationButtonsUpdated = null
        MusifyPlaybackBridge.onMetadataRefreshRequested = null
        mainHandler.removeCallbacksAndMessages(null)
        MusifyAudioEnhancer.releaseEffects()
        mediaSession?.let { session ->
            runCatching { session.player.release() }
            runCatching { session.release() }
        }
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "MusifyPlayback"
        private val urlRegex = Regex("""https?://\S+""")
        /** Strip signed stream URLs / tokens from anything we log. */
        private fun clean(msg: String?): String = (msg ?: "").replace(urlRegex, "<url>").take(200)
        private fun stateName(s: Int) = when (s) {
            Player.STATE_IDLE -> "IDLE"; Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> "READY"; Player.STATE_ENDED -> "ENDED"; else -> "?$s"
        }
        const val ACTION_TOGGLE_LIKE = "com.ajayrajesh.musify.ACTION_TOGGLE_LIKE"
        const val ACTION_TOGGLE_SHUFFLE = "com.ajayrajesh.musify.ACTION_TOGGLE_SHUFFLE"
    }
}
