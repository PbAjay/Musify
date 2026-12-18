package com.ajayrajesh.musify.audio.engine

import kotlin.math.floor

/**
 * Hi-Res 64-bit PCM master stage:
 * - Cleans sub-20 Hz DC offset & rumble at input
 * - Converts to signed 24-bit integer PCM with TPDF dither at the 24-bit LSB
 * - Converts to 16-bit integer PCM with TPDF dither + first-order error-feedback noise shaping
 *
 * Uses symmetric 2^23 (8,388,608) for 24-bit and 2^15 (32,768) for 16-bit.
 */
class HiResPcmMasterStage : AudioStage {

    private val dcBlocker = Biquad64()
    private var ditherEnabled: Boolean = true
    private var rngState: Long = 0x5DEECE66DL
    private var errL: Double = 0.0
    private var errR: Double = 0.0
    private var err24L: Double = 0.0
    private var err24R: Double = 0.0

    fun setParams(enableNoiseShaping: Boolean) {
        if (enableNoiseShaping != ditherEnabled) {
            errL = 0.0
            errR = 0.0
            err24L = 0.0
            err24R = 0.0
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

    fun quantize24Bit(sample: Double, isRight: Boolean): Int {
        if (sample.isNaN() || sample.isInfinite()) return 0
        val target = sample.coerceIn(-1.0, 1.0) * FULL_SCALE_24

        if (!ditherEnabled) {
            return roundToPcm24(target)
        }

        val prevErr = if (isRight) err24R else err24L
        val v = target - prevErr * SHAPING_COEF_24
        val dithered = v + (nextUniform() - nextUniform())
        val q = roundToPcm24(dithered)

        val err = (q - dithered).coerceIn(-1.5, 1.5)
        if (isRight) err24R = err else err24L = err
        return q
    }

    fun quantize16Bit(sample: Double, isRight: Boolean): Short {
        if (sample.isNaN() || sample.isInfinite()) return 0
        val target = sample.coerceIn(-1.0, 1.0) * FULL_SCALE_16

        if (!ditherEnabled) {
            return roundToPcm16(target).toShort()
        }

        val prevErr = if (isRight) errR else errL
        val v = target - prevErr * SHAPING_COEF_16
        val dithered = v + (nextUniform() - nextUniform())
        val q = roundToPcm16(dithered)

        val err = (q - dithered).coerceIn(-1.5, 1.5)
        if (isRight) errR = err else errL = err
        return q.toShort()
    }

    private fun roundToPcm24(value: Double): Int =
        floor(value + 0.5).toInt().coerceIn(MIN_24, MAX_24)

    private fun roundToPcm16(value: Double): Int =
        floor(value + 0.5).toInt().coerceIn(-32768, 32767)

    private fun nextUniform(): Double {
        rngState = rngState * 6364136223846793005L + 1442695040888963407L
        return (rngState ushr 11).toDouble() * (1.0 / 9007199254740992.0)
    }

    override fun reset() {
        dcBlocker.reset()
        errL = 0.0
        errR = 0.0
        err24L = 0.0
        err24R = 0.0
    }

    private companion object {
        const val FULL_SCALE_16 = 32768.0
        const val SHAPING_COEF_16 = 0.45
        const val FULL_SCALE_24 = 8_388_608.0
        const val SHAPING_COEF_24 = 0.35
        const val MIN_24 = -8_388_608
        const val MAX_24 = 8_388_607
    }
}
