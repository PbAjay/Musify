package com.ajayrajesh.musify.audio.engine

import kotlin.math.floor

/**
 * Hi-Res 64-bit PCM master stage:
 * - Cleans sub-20 Hz DC offset & rumble at input (improves clarity & headroom)
 * - Converts to 16-bit PCM with TPDF dither + first-order error-feedback noise shaping
 *
 * Quantization is done in LSB units with a symmetric 32768 scale (matches the 1/32768 used when
 * reading 16-bit input) and rounds to nearest, so with shaping off a 16-bit source passes through
 * bit-exactly.
 */
class HiResPcmMasterStage : AudioStage {

    private val dcBlocker = Biquad64()
    private var ditherEnabled: Boolean = true
    private var rngState: Long = 0x5DEECE66DL
    private var errL: Double = 0.0
    private var errR: Double = 0.0

    fun setParams(enableNoiseShaping: Boolean) {
        if (enableNoiseShaping != ditherEnabled) {
            errL = 0.0
            errR = 0.0
        }
        ditherEnabled = enableNoiseShaping
    }

    override fun configure(sampleRate: Int) {
        dcBlocker.setHighPass(sampleRate, 18.0, 0.7071)
    }

    override fun processStereo(frame: DoubleArray) {
        frame[0] = dcBlocker.processL(frame[0])
        frame[1] = dcBlocker.processR(frame[1])
    }

    /**
     * Converts a 64-bit normalized sample (-1.0..1.0) into noise-shaped 16-bit PCM.
     * Non-finite input yields silence.
     */
    fun quantize16Bit(sample: Double, isRight: Boolean): Short {
        if (sample.isNaN()) return 0
        val target = sample.coerceIn(-1.0, 1.0) * FULL_SCALE

        if (!ditherEnabled) {
            return roundToPcm16(target).toShort()
        }

        val prevErr = if (isRight) errR else errL
        val v = target - prevErr * SHAPING_COEF
        val dithered = v + (nextUniform() - nextUniform()) // TPDF, +/-1 LSB
        val q = roundToPcm16(dithered)

        // Error of the quantizer (output - input); clamped so clipping can never wind the loop up.
        val err = (q - dithered).coerceIn(-1.5, 1.5)
        if (isRight) errR = err else errL = err
        return q.toShort()
    }

    private fun roundToPcm16(value: Double): Int =
        floor(value + 0.5).toInt().coerceIn(-32768, 32767)

    /** Uniform [0, 1) from the upper 53 bits of a 64-bit LCG (low LCG bits are weak). */
    private fun nextUniform(): Double {
        rngState = rngState * 6364136223846793005L + 1442695040888963407L
        return (rngState ushr 11).toDouble() * (1.0 / 9007199254740992.0)
    }

    override fun reset() {
        dcBlocker.reset()
        errL = 0.0
        errR = 0.0
    }

    private companion object {
        const val FULL_SCALE = 32768.0
        const val SHAPING_COEF = 0.45
    }

}
