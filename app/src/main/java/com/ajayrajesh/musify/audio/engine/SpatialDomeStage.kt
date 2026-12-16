package com.ajayrajesh.musify.audio.engine

/**
 * Upgraded Zero-EQ TWS-Safe 3D Soundstage, Bass-Mono Tightening & Natural Crossfeed.
 * Expands stereo instrument separation cleanly without hollow comb-filtering on earbuds.
 */
class SpatialDomeStage : AudioStage {

    private val sideHp = Biquad64()
    private val ambienceLp = Biquad64()
    private val crossfeedLp = Biquad64()

    private val delayL = DoubleArray(DELAY_SIZE)
    private val delayR = DoubleArray(DELAY_SIZE)
    private var writePos: Int = 0
    private var tapA: Int = 480
    private var tapB: Int = 792
    private var crossTap: Int = 14

    private var targetWidth: Double = 1.0
    private var width: Double = 1.0
    private var targetAmbience: Double = 0.0
    private var ambience: Double = 0.0
    private var smoothCoef: Double = 0.0
    private var bassMonoHz: Double = 110.0
    private var sampleRate: Int = 48_000
    private var ambienceRunning: Boolean = false

    fun setParams(width: Float, bassMonoHz: Float, ambience: Float) {
        this.targetWidth = width.toDouble().coerceIn(0.75, 2.15)
        this.targetAmbience = ambience.toDouble().coerceIn(0.0, 0.50)
        val monoHz = bassMonoHz.toDouble().coerceIn(60.0, 200.0)
        if (monoHz != this.bassMonoHz) {
            this.bassMonoHz = monoHz
            configure(sampleRate)
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        val sr = this.sampleRate
        smoothCoef = onePoleCoef(0.020, sr)
        sideHp.setHighPass(sr, bassMonoHz, 0.7071)
        ambienceLp.setLowPass(sr, 4800.0, 0.7071)
        crossfeedLp.setLowPass(sr, 750.0, 0.7071)
        tapA = ((sr * 0.011).toInt()).coerceIn(64, DELAY_SIZE - 2)
        tapB = ((sr * 0.019).toInt()).coerceIn(128, DELAY_SIZE - 2)
        crossTap = ((sr * 0.0003).toInt()).coerceIn(4, 32)
    }

    override fun processStereo(frame: DoubleArray) {
        width = targetWidth + (width - targetWidth) * smoothCoef
        ambience = targetAmbience + (ambience - targetAmbience) * smoothCoef

        val mid = (frame[0] + frame[1]) * 0.5
        val rawSide = (frame[0] - frame[1]) * 0.5
        val cleanSide = sideHp.processMono(rawSide) * width

        var outL = mid + cleanSide
        var outR = mid - cleanSide

        val idxA = (writePos - tapA) and DELAY_MASK
        val idxB = (writePos - tapB) and DELAY_MASK
        val idxCross = (writePos - crossTap) and DELAY_MASK

        // Subtle natural acoustic crossfeed when stage is widened (reduces TWS ear fatigue)
        if (width > 1.15) {
            val cfAmt = ((width - 1.15) * 0.06).coerceAtMost(0.045)
            val cfL = crossfeedLp.processL(delayR[idxCross]) * cfAmt
            val cfR = crossfeedLp.processR(delayL[idxCross]) * cfAmt
            outL = outL * (1.0 - cfAmt * 0.5) + cfL
            outR = outR * (1.0 - cfAmt * 0.5) + cfR
        }

        if (ambience > AMBIENCE_OFF) {
            if (!ambienceRunning) {
                ambienceRunning = true
                ambienceLp.reset()
            }
            val reflL = ambienceLp.processL(delayR[idxA] * 0.62 - delayL[idxB] * 0.38)
            val reflR = ambienceLp.processR(delayL[idxA] * 0.62 - delayR[idxB] * 0.38)
            val wet = ambience * 0.24
            delayL[writePos] = outL
            delayR[writePos] = outR
            outL += reflL * wet
            outR += reflR * wet
        } else {
            ambienceRunning = false
            delayL[writePos] = outL
            delayR[writePos] = outR
        }
        writePos = (writePos + 1) and DELAY_MASK

        frame[0] = outL
        frame[1] = outR
    }

    override fun reset() {
        sideHp.reset()
        ambienceLp.reset()
        crossfeedLp.reset()
        delayL.fill(0.0)
        delayR.fill(0.0)
        writePos = 0
        width = targetWidth
        ambience = targetAmbience
        ambienceRunning = false
    }

    private companion object {
        const val DELAY_SIZE = 4096
        const val DELAY_MASK = DELAY_SIZE - 1
        const val AMBIENCE_OFF = 0.001
    }
}
