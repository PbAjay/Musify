package com.ajayrajesh.musify.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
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

class MusifyPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        // Custom Musify small badge icon for notification & status bar
        val notificationProvider = DefaultMediaNotificationProvider.Builder(this).build().apply {
            setSmallIcon(R.drawable.ic_stat_musify)
        }
        setMediaNotificationProvider(notificationProvider)

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        if (exoPlayer.audioSessionId != 0) {
            MusifyAudioEnhancer.attachToSession(this, exoPlayer.audioSessionId)
        }

        exoPlayer.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                MusifyAudioEnhancer.attachToSession(this@MusifyPlaybackService, audioSessionId)
            }
        })

        // ForwardingPlayer ensures Previous & Next buttons ALWAYS appear in Android Media Notification
        val forwardingPlayer = object : ForwardingPlayer(exoPlayer) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun hasNextMediaItem(): Boolean = true
            override fun hasPreviousMediaItem(): Boolean = true

            override fun seekToNext() {
                mainHandler.post { MediaActionBridge.onSkipNext?.invoke() }
            }

            override fun seekToNextMediaItem() {
                mainHandler.post { MediaActionBridge.onSkipNext?.invoke() }
            }

            override fun seekToPrevious() {
                mainHandler.post { MediaActionBridge.onSkipPrevious?.invoke() }
            }

            override fun seekToPreviousMediaItem() {
                mainHandler.post { MediaActionBridge.onSkipPrevious?.invoke() }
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
                    .add(SessionCommand(ACTION_TOGGLE_LIKE, Bundle.EMPTY))
                    .add(SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY))
                    .build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(sessionCommands)
                    .setCustomLayout(buildCustomNotificationButtons())
                    .build()
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle
            ): ListenableFuture<SessionResult> {
                when (customCommand.customAction) {
                    ACTION_TOGGLE_LIKE -> mainHandler.post { MediaActionBridge.onToggleLike?.invoke() }
                    ACTION_TOGGLE_SHUFFLE -> mainHandler.post { MediaActionBridge.onToggleShuffle?.invoke() }
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
        }

        mediaSession = MediaSession.Builder(this, forwardingPlayer)
            .setSessionActivity(sessionActivityPendingIntent)
            .setCallback(callback)
            .setCustomLayout(buildCustomNotificationButtons())
            .build()

        MediaActionBridge.onRefreshNotificationLayout = {
            mainHandler.post {
                mediaSession?.setCustomLayout(buildCustomNotificationButtons())
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun buildCustomNotificationButtons(): ImmutableList<CommandButton> {
        val likeIcon = if (MediaActionBridge.isCurrentSongLiked) {
            R.drawable.ic_notif_liked
        } else {
            R.drawable.ic_notif_like
        }
        val shuffleIcon = if (MediaActionBridge.isShuffleEnabled) {
            R.drawable.ic_notif_shuffle_on
        } else {
            R.drawable.ic_notif_shuffle
        }

        val likeBtn = CommandButton.Builder()
            .setDisplayName(if (MediaActionBridge.isCurrentSongLiked) "Liked" else "Save")
            .setIconResId(likeIcon)
            .setSessionCommand(SessionCommand(ACTION_TOGGLE_LIKE, Bundle.EMPTY))
            .build()

        val shuffleBtn = CommandButton.Builder()
            .setDisplayName(if (MediaActionBridge.isShuffleEnabled) "Shuffle On" else "Shuffle")
            .setIconResId(shuffleIcon)
            .setSessionCommand(SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY))
            .build()

        return ImmutableList.of(likeBtn, shuffleBtn)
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
        MediaActionBridge.onRefreshNotificationLayout = null
        MusifyAudioEnhancer.releaseEffects()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    companion object {
        private const val ACTION_TOGGLE_LIKE = "com.ajayrajesh.musify.ACTION_TOGGLE_LIKE"
        private const val ACTION_TOGGLE_SHUFFLE = "com.ajayrajesh.musify.ACTION_TOGGLE_SHUFFLE"
    }
}
