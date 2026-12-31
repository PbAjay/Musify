package com.ajayrajesh.musify.player

object MusifyPlaybackBridge {
    @Volatile var onSkipNext: (() -> Unit)? = null
    @Volatile var onSkipPrevious: (() -> Unit)? = null
    @Volatile var onToggleLikeCurrent: (() -> Unit)? = null
    @Volatile var onToggleShuffle: (() -> Unit)? = null
    @Volatile var onAudioSinkFallbackReload: (() -> Unit)? = null

    @Volatile var isCurrentSongLiked: Boolean = false
    @Volatile var isShuffleEnabled: Boolean = false
    @Volatile var isTrackSwitching: Boolean = false
    @Volatile var onNotificationButtonsUpdated: (() -> Unit)? = null
    @Volatile var onMetadataRefreshRequested: (() -> Unit)? = null

    fun syncNotificationState(liked: Boolean, shuffle: Boolean) {
        isCurrentSongLiked = liked
        isShuffleEnabled = shuffle
        onNotificationButtonsUpdated?.invoke()
    }

    fun notifyMetadataChanged() {
        onMetadataRefreshRequested?.invoke()
    }
}
