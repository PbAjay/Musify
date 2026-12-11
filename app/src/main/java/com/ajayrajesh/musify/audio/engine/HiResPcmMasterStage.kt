package com.ajayrajesh.musify.audio.engine

/**
 * Hi-Res 64-bit PCM master stage:
 * - Cleans sub-20 Hz DC offset & rumble at input (improves clarity & headroom)
 * - Applies TPDF + first-order noise-shaped dither on 16-bit PCM output
 */
class HiResPcmMasterStage : AudioStage {

    private val dcBlocker = Biquad64()
    private var ditherEnabled: Boolean = true
    private var rngState: Long = 0x5DEECE66DL
    private var errL: Double = 0.0
    private var errR: Double = 0.0

    fun setParams(enableNoiseShaping: Boolean) {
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
     */
    fun quantize16Bit(sample: Double, isRight: Boolean): Short {
        val clamped = sample.coerceIn(-1.0, 1.0)
        if (!ditherEnabled) {
            return (clamped * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
        }
        val prevErr = if (isRight) errR else errL
        val shaped = clamped + prevErr * 0.45
        val tpdf = (nextRand() - nextRand()) / 32768.0
        val scaled = (shaped + tpdf) * 32767.0
        val q = scaled.toInt().coerceIn(-32768, 32767)
        val newErr = shaped - (q / 32767.0)
        if (isRight) errR = newErr else errL = newErr
        return q.toShort()
    }

    private fun nextRand(): Double {
        rngState = rngState * 6364136223846793005L + 1442695040888963407L
        val bits = ((rngState ushr 33) and 0x7FFFFFFFL).toDouble()
        return bits / 2147483647.0
    }

    override fun reset() {
        dcBlocker.reset()
        errL = 0.0
        errR = 0.0
    }
}
