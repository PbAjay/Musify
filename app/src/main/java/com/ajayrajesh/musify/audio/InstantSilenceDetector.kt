package com.ajayrajesh.musify.audio

import kotlin.math.abs

/**
 * Pure-Kotlin PCM silence detector and DSP silence self-heal watchdog.
 *
 * - [InstantSilenceDetector] detects sustained near-zero PCM output (e.g. a stalled codec
 *   or silent gap inside an audio stream).
 * - [DspSilenceSelfHealWatchdog] compares incoming dry RMS against processed wet RMS so a
 *   poisoned filter or collapsed limiter gain triggers an instant DSP reset and dry fallback
 *   instead of letting the song go silent mid-playback.
 *
 * Clean-room implementation for Musify v1.6.0 main branch. Zero telemetry or external deps.
 */
class InstantSilenceDetector(
    private val sampleRate: Int,
    private val peakThreshold: Int = DEFAULT_PEAK_THRESHOLD,
    triggerSeconds: Double = DEFAULT_TRIGGER_SECONDS
) {
    init {
        require(sampleRate > 0) { "sampleRate must be positive" }
        require(peakThreshold > 0) { "peakThreshold must be positive" }
        require(triggerSeconds > 0.0) { "triggerSeconds must be positive" }
    }

    private val triggerFrames: Long = (sampleRate * triggerSeconds).toLong().coerceAtLeast(1L)
    private var silentFrames: Long = 0L

    val isSilent: Boolean
        get() = silentFrames >= triggerFrames

    val silentDurationMs: Double
        get() = (silentFrames.toDouble() * 1000.0) / sampleRate.toDouble()

    fun observeFrame(peakAbs: Int) {
        val safePeak = if (peakAbs == Int.MIN_VALUE) Int.MAX_VALUE else abs(peakAbs)
        silentFrames = if (safePeak < peakThreshold) {
            (silentFrames + 1L).coerceAtMost(triggerFrames + sampleRate.toLong())
        } else {
            0L
        }
    }

    fun observePcm16(sample: Short) {
        observeFrame(abs(sample.toInt()))
    }

    fun observeFloat(sample: Float) {
        if (!sample.isFinite()) {
            // Non-finite samples output silence after safe clamping.
            silentFrames = (silentFrames + 1L).coerceAtMost(triggerFrames + sampleRate.toLong())
            return
        }
        val scaled = (abs(sample.toDouble()).coerceAtMost(1.0) * 32_767.0).toInt()
        observeFrame(scaled)
    }

    fun observeDouble(sample: Double) {
        if (!sample.isFinite()) {
            silentFrames = (silentFrames + 1L).coerceAtMost(triggerFrames + sampleRate.toLong())
            return
        }
        val scaled = (abs(sample).coerceAtMost(1.0) * 32_767.0).toInt()
        observeFrame(scaled)
    }

    fun reset() {
        silentFrames = 0L
    }

    companion object {
        const val DEFAULT_PEAK_THRESHOLD = 256
        const val DEFAULT_TRIGGER_SECONDS = 2.0

        /** Computes a safe forward seek target when skipping an unrecoverable silent stretch. */
        fun silenceRecoverySeekTargetMs(
            positionMs: Long,
            durationMs: Long,
            jumpAheadMs: Long = 15_000L
        ): Long? {
            if (durationMs <= jumpAheadMs || positionMs < 0L) return null
            val target = minOf(positionMs + jumpAheadMs, durationMs - 500L)
            return target.takeIf { it > positionMs }
        }
    }
}

/**
 * Compares dry input RMS against processed wet output RMS across consecutive audio buffers.
 * Triggers self-healing when audible dry audio is crushed to silence or poisoned by non-finite
 * samples inside the DSP rack.
 */
class DspSilenceSelfHealWatchdog(
    private val dryAudibleRmsThreshold: Double = 0.008,
    private val wetSilentRmsThreshold: Double = 0.0001,
    private val triggerDurationMs: Double = 200.0,
    private val nonFiniteBurstThreshold: Int = 8,
    /** Wet output more than ~34 dB below the dry input counts as a collapse, not only exact silence. */
    private val relativeCollapseRatio: Double = 0.02
) {
    private var collapsedDurationMs: Double = 0.0
    private var nonFiniteAccumulator: Int = 0

    val accumulatedSilentMs: Double
        get() = collapsedDurationMs

    /**
     * Returns `true` when the DSP processor should immediately reset its rack, restore dry
     * passthrough, and rewrite the current buffer with clean dry samples.
     */
    fun observeBuffer(
        dryRms: Double,
        wetRms: Double,
        frameCount: Int,
        sampleRate: Int,
        nonFiniteOutputCount: Int = 0
    ): Boolean {
        if (frameCount <= 0 || sampleRate <= 0) return false

        // Immediate heal on any non-finite RMS or burst of NaN/Infinity samples.
        if (!wetRms.isFinite() || nonFiniteOutputCount >= nonFiniteBurstThreshold) {
            reset()
            return true
        }
        if (nonFiniteOutputCount > 0) {
            nonFiniteAccumulator += nonFiniteOutputCount
            if (nonFiniteAccumulator >= nonFiniteBurstThreshold) {
                reset()
                return true
            }
        } else {
            nonFiniteAccumulator = 0
        }

        if (!dryRms.isFinite()) return false

        val bufferMs = (frameCount.toDouble() * 1000.0) / sampleRate.toDouble()
        val dryAudible = dryRms >= dryAudibleRmsThreshold
        val wetCollapsed = wetRms <= wetSilentRmsThreshold || wetRms <= dryRms * relativeCollapseRatio

        return if (dryAudible && wetCollapsed) {
            collapsedDurationMs += bufferMs
            if (collapsedDurationMs >= triggerDurationMs) {
                reset()
                true
            } else {
                false
            }
        } else {
            if (!wetCollapsed) {
                collapsedDurationMs = 0.0
            }
            false
        }
    }

    fun reset() {
        collapsedDurationMs = 0.0
        nonFiniteAccumulator = 0
    }
}
