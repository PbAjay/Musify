package com.ajayrajesh.musify.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.upstream.DefaultAllocator

/**
 * Pure-Kotlin 4 MB audio-burst buffer policy (zero Android/Media3 framework coupling).
 *
 * Starts audio quickly (~750 ms; ~2000 ms after a rebuffer), then buffers ahead up to 4 MB
 * (capped at 180 s) so typical 3-4 minute tracks finish in one radio burst and avoid mid-song
 * stalls while letting the cellular/Wi-Fi modem sleep.
 */
object BurstBufferPolicy {
    const val AUDIO_BURST_TARGET_BYTES = 4 * 1024 * 1024
    const val VIDEO_TARGET_BYTES = 16 * 1024 * 1024

    const val AUDIO_MIN_BUFFER_MS = 15_000
    const val AUDIO_MAX_BUFFER_MS = 180_000
    const val AUDIO_BUFFER_FOR_PLAYBACK_MS = 750
    const val AUDIO_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 2_000
    const val AUDIO_BACK_BUFFER_MS = 15_000
    const val AUDIO_REFILL_DURATION_US = 20_000_000L
    const val AUDIO_MAX_BUFFER_US = 180_000_000L

    const val VIDEO_MIN_BUFFER_MS = 10_000
    const val VIDEO_MAX_BUFFER_MS = 30_000
    const val VIDEO_BUFFER_FOR_PLAYBACK_MS = 500
    const val VIDEO_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 2_000

    fun targetBufferBytes(hasVideo: Boolean): Int =
        if (hasVideo) VIDEO_TARGET_BYTES else AUDIO_BURST_TARGET_BYTES

    /**
     * Hysteresis burst loader decision:
     * - While already bursting, keep loading until the 4 MB budget or 180 s cap is reached.
     * - Once paused, wait until the remaining buffer falls to [AUDIO_REFILL_DURATION_US]
     *   (scaled for playback speed) before waking the radio again.
     */
    fun shouldContinueBurstLoading(
        allocatedBytes: Long,
        bufferedDurationUs: Long,
        playbackSpeed: Float,
        currentlyLoadingBurst: Boolean,
        hasVideo: Boolean = false
    ): Boolean {
        val budgetReached = allocatedBytes >= targetBufferBytes(hasVideo).toLong()
        val maxCapUs = if (hasVideo) VIDEO_MAX_BUFFER_MS * 1_000L else AUDIO_MAX_BUFFER_US
        val safeSpeed = if (playbackSpeed.isFinite()) playbackSpeed.coerceAtLeast(1f) else 1f
        val refillThresholdUs = (AUDIO_REFILL_DURATION_US.toDouble() * safeSpeed.toDouble())
            .toLong()
            .coerceAtMost(maxCapUs)
        return when {
            budgetReached || bufferedDurationUs >= maxCapUs -> false
            currentlyLoadingBurst -> true
            else -> bufferedDurationUs <= refillThresholdUs
        }
    }
}

/**
 * Factory creating a Media3 1.5.1-compatible [DefaultLoadControl] tuned for 4 MB audio-burst
 * playback without relying on fragile version-specific LoadControl interface overrides.
 */
@OptIn(UnstableApi::class)
object MusifyAudioBurstLoadControl {
    fun create(
        hasVideo: Boolean = false,
        bufferForPlaybackMs: Int = BurstBufferPolicy.AUDIO_BUFFER_FOR_PLAYBACK_MS,
        bufferForPlaybackAfterRebufferMs: Int = BurstBufferPolicy.AUDIO_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
    ): DefaultLoadControl {
        val minMs = if (hasVideo) BurstBufferPolicy.VIDEO_MIN_BUFFER_MS else BurstBufferPolicy.AUDIO_MIN_BUFFER_MS
        val maxMs = if (hasVideo) BurstBufferPolicy.VIDEO_MAX_BUFFER_MS else BurstBufferPolicy.AUDIO_MAX_BUFFER_MS
        val playMs = if (hasVideo) BurstBufferPolicy.VIDEO_BUFFER_FOR_PLAYBACK_MS else bufferForPlaybackMs.coerceIn(250, minMs)
        val rebufMs = if (hasVideo) BurstBufferPolicy.VIDEO_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS else bufferForPlaybackAfterRebufferMs.coerceIn(500, minMs)

        return DefaultLoadControl.Builder()
            .setAllocator(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE))
            .setBufferDurationsMs(minMs, maxMs, playMs, rebufMs)
            .setTargetBufferBytes(BurstBufferPolicy.targetBufferBytes(hasVideo))
            .setPrioritizeTimeOverSizeThresholds(false)
            .setBackBuffer(BurstBufferPolicy.AUDIO_BACK_BUFFER_MS, false)
            .build()
    }
}
