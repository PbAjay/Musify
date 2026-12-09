package com.ajayrajesh.musify.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.ajayrajesh.musify.MainActivity
import com.ajayrajesh.musify.R
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

@OptIn(UnstableApi::class)
class MusifyPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private val mainHandler = Handler(Looper.getMainLooper())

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

        val hiResRenderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                // Float output is off on purpose: ExoPlayer skips custom processors on its float path.
                // The Musify DSP runs in 64-bit math and writes dithered 16-bit PCM.
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf<AudioProcessor>(MusifyAudioEnhancer.processor))
                    .build()
            }
        }

        // Start playing after 0.3s of buffered audio instead of ExoPlayer's default 2.5s.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 300, 1_500)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val rawPlayer = ExoPlayer.Builder(this, hiResRenderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        if (rawPlayer.audioSessionId != 0) {
            MusifyAudioEnhancer.attachToSession(this, rawPlayer.audioSessionId)
        }

        rawPlayer.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                MusifyAudioEnhancer.attachToSession(this@MusifyPlaybackService, audioSessionId)
            }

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
                MusifyPlaybackBridge.onSkipNext?.invoke()
            }

            override fun seekToNextMediaItem() {
                MusifyPlaybackBridge.onSkipNext?.invoke()
            }

            override fun seekToPrevious() {
                MusifyPlaybackBridge.onSkipPrevious?.invoke()
            }

            override fun seekToPreviousMediaItem() {
                MusifyPlaybackBridge.onSkipPrevious?.invoke()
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
                val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                    .buildUpon()
                    .add(likeCommand)
                    .add(shuffleCommand)
                    .build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(sessionCommands)
                    .build()
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle
            ): ListenableFuture<SessionResult> {
                when (customCommand.customAction) {
                    ACTION_TOGGLE_LIKE -> MusifyPlaybackBridge.onToggleLikeCurrent?.invoke()
                    ACTION_TOGGLE_SHUFFLE -> MusifyPlaybackBridge.onToggleShuffle?.invoke()
                }
                refreshCustomButtons()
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
        mediaSession?.let { session ->
            runCatching { onUpdateNotification(session, true) }
        }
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

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        MusifyPlaybackBridge.onNotificationButtonsUpdated = null
        MusifyPlaybackBridge.onMetadataRefreshRequested = null
        MusifyAudioEnhancer.releaseEffects()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_TOGGLE_LIKE = "com.ajayrajesh.musify.ACTION_TOGGLE_LIKE"
        const val ACTION_TOGGLE_SHUFFLE = "com.ajayrajesh.musify.ACTION_TOGGLE_SHUFFLE"
    }
}
