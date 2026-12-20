package com.ajayrajesh.musify.player

/**
 * Clean-room Hardware Audio Offload Eligibility Policy & Dynamic Next-Track Preload Planner
 * for Musify v1.6.2 (inspired by Metrolist's playback stability policies).
 *
 * - Enables battery-saving hardware audio DSP offload strictly when software DSP/EQ,
 *   crossfeed, skip-silence, pitch/speed scaling, crossfade, and live meters are inactive.
 * - Triggers next-track stream & artwork prefetch dynamically when playback enters the final
 *   35 seconds or crosses 65% completion instead of using a blind fixed timer.
 */
data class AudioOffloadEligibility(
    val dspOrEqActive: Boolean,
    val crossfeedActive: Boolean,
    val skipSilenceEnabled: Boolean,
    val speed: Float = 1.0f,
    val pitch: Float = 1.0f,
    val crossfadeEnabled: Boolean = false,
    val liveMeterActive: Boolean = false,
    val audioOutputFailed: Boolean = false
) {
    val canUseHardwareOffload: Boolean
        get() = !audioOutputFailed &&
            !dspOrEqActive &&
            !crossfeedActive &&
            !skipSilenceEnabled &&
            !crossfadeEnabled &&
            !liveMeterActive &&
            kotlin.math.abs(speed - 1.0f) < 0.005f &&
            kotlin.math.abs(pitch - 1.0f) < 0.005f
}

data class PreloadDecision(
    val shouldPreload: Boolean,
    val reason: String
)

object NextTrackPreloadPlanner {
    const val REMAINING_THRESHOLD_MS = 35_000L
    const val PROGRESS_RATIO_THRESHOLD = 0.65
    const val MIN_PLAYED_MS = 6_000L

    fun evaluate(
        currentTrackId: String?,
        nextTrackId: String?,
        alreadyPreloadedForTrackId: String?,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        isDataSaverActive: Boolean,
        stopAfterCurrentTrack: Boolean
    ): PreloadDecision {
        if (isDataSaverActive) return PreloadDecision(false, "Data Saver active")
        if (stopAfterCurrentTrack) return PreloadDecision(false, "Sleep timer stops after current track")
        if (!isPlaying) return PreloadDecision(false, "Not playing")
        if (currentTrackId.isNullOrBlank() || nextTrackId.isNullOrBlank()) return PreloadDecision(false, "No next track")
        if (alreadyPreloadedForTrackId == currentTrackId) return PreloadDecision(false, "Already preloaded")
        if (durationMs <= 0L || positionMs < MIN_PLAYED_MS) return PreloadDecision(false, "Too early in track")

        val remainingMs = (durationMs - positionMs).coerceAtLeast(0L)
        val ratio = positionMs.toDouble() / durationMs.toDouble()
        return when {
            remainingMs <= REMAINING_THRESHOLD_MS ->
                PreloadDecision(true, "Final ${remainingMs / 1000L}s window")
            ratio >= PROGRESS_RATIO_THRESHOLD ->
                PreloadDecision(true, "Past ${(ratio * 100).toInt()}% progress")
            else ->
                PreloadDecision(false, "Waiting for preload window")
        }
    }
}
