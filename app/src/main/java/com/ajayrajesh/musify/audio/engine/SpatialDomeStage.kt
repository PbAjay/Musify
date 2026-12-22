package com.ajayrajesh.musify.audio.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Musify 3D Atmos Dome, Bass-Mono Tightening & Natural Crossfeed Stage (v2.0).
 *
 * Shapes stereo width and early acoustic reflections while keeping low-frequency
 * bass anchored in mono and reducing earbud fatigue via subtle crossfeed.
 */
class SpatialDomeStage : AudioStage {

    private class DomeFilter64 {
        private var b0: Double = 1.0
        private var b1: Double = 0.0
        private var b2: Double = 0.0
        private var a1: Double = 0.0
        private var a2: Double = 0.0

        private var z1L: Double = 0.0
        private var z2L: Double = 0.0
        private var z1R: Double = 0.0
        private var z2R: Double = 0.0

        fun setHighPass(sampleRate: Int, freqHz: Double, q: Double = 0.7071) {
            val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
            val f = freqHz.coerceIn(30.0, sr * 0.45)
            val w0 = 2.0 * PI * f / sr
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.15, 16.0))
            val cosW0 = cos(w0)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cosW0) * 0.5) / a0
            b1 = (-(1.0 + cosW0)) / a0
            b2 = ((1.0 + cosW0) * 0.5) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun setLowPass(sampleRate: Int, freqHz: Double, q: Double = 0.7071) {
            val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
            val f = freqHz.coerceIn(120.0, sr * 0.45)
            val w0 = 2.0 * PI * f / sr
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.15, 16.0))
            val cosW0 = cos(w0)
            val a0 = 1.0 + alpha
            b0 = ((1.0 - cosW0) * 0.5) / a0
            b1 = (1.0 - cosW0) / a0
            b2 = ((1.0 - cosW0) * 0.5) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun processL(x: Double): Double {
            val y = b0 * x + z1L
            z1L = flush(b1 * x - a1 * y + z2L)
            z2L = flush(b2 * x - a2 * y)
            return y
        }

        fun processR(x: Double): Double {
            val y = b0 * x + z1R
            z1R = flush(b1 * x - a1 * y + z2R)
            z2R = flush(b2 * x - a2 * y)
            return y
        }

        fun processMono(x: Double): Double = processL(x)

        fun reset() {
            z1L = 0.0; z2L = 0.0; z1R = 0.0; z2R = 0.0
        }

        private fun flush(v: Double): Double = if (!v.isFinite() || abs(v) < 1e-24) 0.0 else v
    }

    private val sideHp = DomeFilter64()
    private val ambienceLp = DomeFilter64()
    private val crossfeedLp = DomeFilter64()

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
        if (abs(monoHz - this.bassMonoHz) > 0.5) {
            this.bassMonoHz = monoHz
            rebuildFilters(this.sampleRate)
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        smoothCoef = onePoleCoef(0.020, this.sampleRate)
        rebuildFilters(this.sampleRate)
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

        frame[0] = sanitize(outL)
        frame[1] = sanitize(outR)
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

    private fun rebuildFilters(sr: Int) {
        sideHp.setHighPass(sr, bassMonoHz, 0.7071)
        ambienceLp.setLowPass(sr, 4800.0, 0.7071)
        crossfeedLp.setLowPass(sr, 750.0, 0.7071)
        tapA = ((sr * 0.011).toInt()).coerceIn(64, DELAY_SIZE - 2)
        tapB = ((sr * 0.019).toInt()).coerceIn(128, DELAY_SIZE - 2)
        crossTap = ((sr * 0.0003).toInt()).coerceIn(4, 32)
    }

    private fun sanitize(v: Double): Double =
        if (v.isNaN() || v.isInfinite()) 0.0 else v.coerceIn(-1.05, 1.05)

    fun currentEffectiveWidth(): Double = width

    fun currentEffectiveAmbience(): Double = ambience

    private companion object {
        const val DELAY_SIZE = 4096
        const val DELAY_MASK = DELAY_SIZE - 1
        const val AMBIENCE_OFF = 0.001
    }

}
