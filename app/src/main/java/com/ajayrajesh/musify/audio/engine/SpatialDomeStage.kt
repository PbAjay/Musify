package com.ajayrajesh.musify.audio.engine

/**
 * 3D soundstage, bass-mono tightening, and early-reflection dome ambience.
 *
 * Width and ambience are smoothed (20 ms) so changing mode/hardware never clicks. The reflection
 * delay lines are written continuously, so switching ambience on never replays old audio.
 */
class SpatialDomeStage : AudioStage {

    private val sideHp = Biquad64()
    private val ambienceLp = Biquad64()

    private val delayL = DoubleArray(DELAY_SIZE)
    private val delayR = DoubleArray(DELAY_SIZE)
    private var writePos: Int = 0
    private var tapA: Int = 480
    private var tapB: Int = 792

    private var targetWidth: Double = 1.0
    private var width: Double = 1.0
    private var targetAmbience: Double = 0.0
    private var ambience: Double = 0.0
    private var smoothCoef: Double = 0.0
    private var bassMonoHz: Double = 120.0
    private var sampleRate: Int = 48000
    private var ambienceRunning: Boolean = false

    fun setParams(width: Float, bassMonoHz: Float, ambience: Float) {
        this.targetWidth = width.toDouble().coerceIn(0.6, 2.4)
        this.targetAmbience = ambience.toDouble().coerceIn(0.0, 0.75)
        val monoHz = bassMonoHz.toDouble().coerceIn(60.0, 220.0)
        if (monoHz != this.bassMonoHz) {
            this.bassMonoHz = monoHz
            configure(sampleRate)
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate
        val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        smoothCoef = onePoleCoef(0.020, sampleRate)
        sideHp.setHighPass(sr, bassMonoHz, 0.7071)
        ambienceLp.setLowPass(sr, 4500.0, 0.7071)
        tapA = ((sr * 0.011).toInt()).coerceIn(64, DELAY_SIZE - 2)
        tapB = ((sr * 0.019).toInt()).coerceIn(128, DELAY_SIZE - 2)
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

        if (ambience > AMBIENCE_OFF) {
            if (!ambienceRunning) {
                ambienceRunning = true
                ambienceLp.reset()
            }
            val reflL = ambienceLp.processL(delayR[idxA] * 0.62 - delayL[idxB] * 0.38)
            val reflR = ambienceLp.processR(delayL[idxA] * 0.62 - delayR[idxB] * 0.38)
            val wet = ambience * 0.28
            // Delay lines hold the pre-reflection signal, so there is no feedback loop.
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
