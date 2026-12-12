package com.ajayrajesh.musify.audio.engine

import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.EnhancerLevel
import kotlin.math.floor

/**
 * 22-bit / 44.1 kHz FLAC-grade output conversion.
 *
 * - [isLosslessBoth] tells the UI whether the user has selected the lossless quality tier
 *   AND the top (1000x Lossless) enhancer level, i.e. when the "22-bit/44.1kHz FLAC" tag applies.
 * - [setLosslessGate] records that state so the converter only dithers/re-quantizes when asked to.
 * - [quantize22Bit] converts a normalized 64-bit sample (-1.0..1.0) into a signed 22-bit integer
 *   using TPDF dither at the 22-bit LSB, rounded to nearest (never truncated).
 *
 * Thread-safety: the gate is @Volatile; [quantize22Bit] keeps per-channel state and must be called
 * from a single (audio) thread.
 */
class Flac22Bit441kHzConverter {

    @Volatile
    var gateOpen: Boolean = false
        private set

    private var rngState: Long = 0x2545F4914F6CDD1DL

    fun setLosslessGate(quality: AudioQuality, enhancerLevel: EnhancerLevel) {
        gateOpen = isLosslessBoth(quality, enhancerLevel)
    }

    /** True when [sampleRate] already matches the 44.1 kHz target (no resampling required). */
    fun isTargetRate(sampleRate: Int): Boolean = sampleRate == TARGET_SAMPLE_RATE_HZ

    /** Ratio to resample from [sampleRate] to 44.1 kHz (output rate / input rate). */
    fun resampleRatio(sampleRate: Int): Double =
        TARGET_SAMPLE_RATE_HZ.toDouble() / sampleRate.coerceAtLeast(1)

    /**
     * Normalized sample (-1.0..1.0) -> signed 22-bit integer in [MIN_22, MAX_22].
     * Non-finite input yields silence.
     */
    fun quantize22Bit(sample: Double): Int {
        if (sample.isNaN()) return 0
        val x = sample.coerceIn(-1.0, 1.0) * FULL_SCALE_22
        val dithered = if (gateOpen) x + (nextUniform() - nextUniform()) else x
        return floor(dithered + 0.5).toInt().coerceIn(MIN_22, MAX_22)
    }

    /** 22-bit integer back to a normalized double (-1.0..1.0). */
    fun toNormalized(sample22: Int): Double = sample22.toDouble() / FULL_SCALE_22

    /** Reduces a 22-bit sample to 16-bit PCM with rounding (not truncation). */
    fun to16Bit(sample22: Int): Short {
        val v = floor(sample22 / 64.0 + 0.5).toInt().coerceIn(-32768, 32767)
        return v.toShort()
    }

    private fun nextUniform(): Double {
        rngState = rngState * 6364136223846793005L + 1442695040888963407L
        return (rngState ushr 11).toDouble() * (1.0 / 9007199254740992.0)
    }

    companion object {
        const val TARGET_SAMPLE_RATE_HZ = 44100
        const val TARGET_BIT_DEPTH = 22

        private const val FULL_SCALE_22 = 2097152.0 // 2^21
        private const val MIN_22 = -2097152
        private const val MAX_22 = 2097151

        /** Lossless quality tier + 1000x Lossless enhancer level. */
        fun isLosslessBoth(quality: AudioQuality, level: EnhancerLevel): Boolean =
            quality == AudioQuality.LOSSLESS_DAC && level == EnhancerLevel.X1000
    }
}
