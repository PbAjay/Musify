package com.ajayrajesh.musify.audio.engine

/**
 * 3D soundstage, bass-mono tightening, and early-reflection dome ambience.
 */
class SpatialDomeStage : AudioStage {

    private val sideHp = Biquad64()
    private val ambienceLp = Biquad64()

    private val delayL = DoubleArray(DELAY_SIZE)
    private val delayR = DoubleArray(DELAY_SIZE)
    private var writePos: Int = 0
    private var tapA: Int = 480
    private var tapB: Int = 792

    private var width: Double = 1.0
    private var bassMonoHz: Double = 120.0
    private var ambience: Double = 0.0
    private var sampleRate: Int = 48000

    fun setParams(width: Float, bassMonoHz: Float, ambience: Float) {
        this.width = width.toDouble().coerceIn(0.6, 2.4)
        this.ambience = ambience.toDouble().coerceIn(0.0, 0.75)
        val monoHz = bassMonoHz.toDouble().coerceIn(60.0, 220.0)
        if (monoHz != this.bassMonoHz) {
            this.bassMonoHz = monoHz
            configure(sampleRate)
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate
        val sr = sampleRate.coerceAtLeast(8000)
        sideHp.setHighPass(sr, bassMonoHz, 0.7071)
        ambienceLp.setLowPass(sr, 4500.0, 0.7071)
        tapA = ((sr * 0.011).toInt()).coerceIn(64, DELAY_SIZE - 2)
        tapB = ((sr * 0.019).toInt()).coerceIn(128, DELAY_SIZE - 2)
    }

    override fun processStereo(frame: DoubleArray) {
        val mid = (frame[0] + frame[1]) * 0.5
        val rawSide = (frame[0] - frame[1]) * 0.5
        val cleanSide = sideHp.processMono(rawSide) * width

        var outL = mid + cleanSide
        var outR = mid - cleanSide

        if (ambience > 0.001) {
            val idxA = (writePos - tapA) and DELAY_MASK
            val idxB = (writePos - tapB) and DELAY_MASK

            val reflL = ambienceLp.processL(delayR[idxA] * 0.62 - delayL[idxB] * 0.38)
            val reflR = ambienceLp.processR(delayL[idxA] * 0.62 - delayR[idxB] * 0.38)

            delayL[writePos] = outL
            delayR[writePos] = outR
            writePos = (writePos + 1) and DELAY_MASK

            val wet = ambience * 0.28
            outL += reflL * wet
            outR += reflR * wet
        }

        frame[0] = outL
        frame[1] = outR
    }

    override fun reset() {
        sideHp.reset()
        ambienceLp.reset()
        delayL.fill(0.0)
        delayR.fill(0.0)
        writePos = 0
    }

    private companion object {
        const val DELAY_SIZE = 4096
        const val DELAY_MASK = DELAY_SIZE - 1
    }
}
