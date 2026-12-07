package com.ajayrajesh.musify.player

/**
 * In-process bridge allowing the Android MediaSession notification
 * (Next, Previous, Like/Add, Shuffle) to trigger MusifyViewModel actions
 * and sync button states instantly back to the notification bar.
 */
object MediaActionBridge {
    var onSkipNext: (() -> Unit)? = null
    var onSkipPrevious: (() -> Unit)? = null
    var onToggleLike: (() -> Unit)? = null
    var onToggleShuffle: (() -> Unit)? = null

    var isCurrentSongLiked: Boolean = false
    var isShuffleEnabled: Boolean = false

    var onRefreshNotificationLayout: (() -> Unit)? = null

    fun notifyStateChanged(liked: Boolean, shuffle: Boolean) {
        isCurrentSongLiked = liked
        isShuffleEnabled = shuffle
        onRefreshNotificationLayout?.invoke()
    }
}
