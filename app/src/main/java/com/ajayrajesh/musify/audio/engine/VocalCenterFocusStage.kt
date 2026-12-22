package com.ajayrajesh.musify.audio.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Musify Zero-EQ Mid/Side Vocal Coherence & Dynamic De-Esser Stage (v3.0).
 *
 * Brings vocals forward naturally via Mid/Side harmonic definition and tames
 * harsh sibilance around 6.8 kHz without introducing static equalizer boosts.
 *
 * v3.0 change: the de-esser threshold follows the vocal-body level instead of being a fixed
 * absolute value. The old fixed threshold (0.14) only reacted on very loud masters; on a normal
 * or quiet YouTube source harsh "s" sounds passed through untouched. Reduction is now a
 * fraction of the excess, so the strength is consistent at every loudness.
 */
class VocalCenterFocusStage : AudioStage {

    private class VocalFilter64 {
        private var b0: Double = 1.0
        private var b1: Double = 0.0
        private var b2: Double = 0.0
        private var a1: Double = 0.0
        private var a2: Double = 0.0

        private var z1: Double = 0.0
        private var z2: Double = 0.0

        fun setHighPass(sampleRate: Int, freqHz: Double, q: Double = 0.7071) {
            val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
            val f = freqHz.coerceIn(50.0, sr * 0.45)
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
            val f = freqHz.coerceIn(200.0, sr * 0.45)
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

        fun setBandPass(sampleRate: Int, freqHz: Double, q: Double = 2.2) {
            val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
            val f = freqHz.coerceIn(500.0, sr * 0.45)
            val w0 = 2.0 * PI * f / sr
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.2, 16.0))
            val cosW0 = cos(w0)
            val a0 = 1.0 + alpha
            b0 = alpha / a0
            b1 = 0.0
            b2 = -alpha / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun processMono(x: Double): Double {
            val y = b0 * x + z1
            z1 = flush(b1 * x - a1 * y + z2)
            z2 = flush(b2 * x - a2 * y)
            return y
        }

        fun reset() {
            z1 = 0.0; z2 = 0.0
        }

        private fun flush(v: Double): Double = if (!v.isFinite() || abs(v) < 1e-24) 0.0 else v
    }

    private val vocalBandHp = VocalFilter64()
    private val vocalBandLp = VocalFilter64()
    private val sibilanceDetect = VocalFilter64()

    private var targetFocus: Double = 0.0
    private var focusAmount: Double = 0.0
    private var smoothCoef: Double = 0.0
    private var sibEnv: Double = 0.0
    private var bodyEnv: Double = 0.0
    private var bodyAttCoef: Double = 0.0
    private var bodyRelCoef: Double = 0.0
    private var attackCoef: Double = 0.0
    private var releaseCoef: Double = 0.0
    private var sampleRate: Int = 48_000
    private var running: Boolean = false
    private var lastDeEssReduction: Double = 0.0

    fun setParams(focusAmount: Float) {
        this.targetFocus = focusAmount.toDouble().coerceIn(0.0, 1.35)
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        val sr = this.sampleRate.toDouble()
        smoothCoef = onePoleCoef(0.020, this.sampleRate)
        vocalBandHp.setHighPass(this.sampleRate, 320.0, 0.7071)
        vocalBandLp.setLowPass(this.sampleRate, 3800.0, 0.7071)
        sibilanceDetect.setBandPass(this.sampleRate, 6800.0, 2.2)
        attackCoef = exp(-1.0 / (0.002 * sr))
        releaseCoef = exp(-1.0 / (0.040 * sr))
        bodyAttCoef = exp(-1.0 / (0.005 * sr))
        bodyRelCoef = exp(-1.0 / (0.120 * sr))
    }

    override fun processStereo(frame: DoubleArray) {
        if (targetFocus <= AMOUNT_OFF && focusAmount <= AMOUNT_OFF) {
            if (running) {
                resetInternal()
            }
            return
        }
        if (!running) {
            running = true
            vocalBandHp.reset()
            vocalBandLp.reset()
            sibilanceDetect.reset()
            sibEnv = 0.0
            bodyEnv = 0.0
            lastDeEssReduction = 0.0
        }

        focusAmount = targetFocus + (focusAmount - targetFocus) * smoothCoef

        var mid = (frame[0] + frame[1]) * 0.5
        val side = (frame[0] - frame[1]) * 0.5

        val core = vocalBandLp.processMono(vocalBandHp.processMono(mid))
        val coreAbs = abs(core)
        bodyEnv = if (coreAbs > bodyEnv) {
            bodyAttCoef * bodyEnv + (1.0 - bodyAttCoef) * coreAbs
        } else {
            bodyRelCoef * bodyEnv + (1.0 - bodyRelCoef) * coreAbs
        }
        val harmonicCore = tanh(core * 1.45) - core * 0.72
        mid += harmonicCore * (focusAmount * 0.20)

        val sib = sibilanceDetect.processMono(mid)
        val sibAbs = abs(sib)
        sibEnv = if (sibAbs > sibEnv) {
            attackCoef * sibEnv + (1.0 - attackCoef) * sibAbs
        } else {
            releaseCoef * sibEnv + (1.0 - releaseCoef) * sibAbs
        }

        // Threshold tracks the vocal body: 35% of it, bounded between a quiet floor and the old fixed value.
        val threshold = (bodyEnv * BODY_TO_THRESHOLD).coerceIn(SIBILANCE_FLOOR, SIBILANCE_THRESHOLD)
        val excess = (sibEnv - threshold).coerceAtLeast(0.0)
        if (excess > 0.0) {
            // Reduction is the fraction of the sibilant envelope that is above the threshold.
            val atten = (excess / (sibEnv + 1e-9) * DEESS_STRENGTH * focusAmount).coerceAtMost(0.42)
            lastDeEssReduction = atten
            mid -= sib * atten
        } else {
            lastDeEssReduction *= 0.90
        }

        frame[0] = sanitize(mid + side)
        frame[1] = sanitize(mid - side)
    }

    override fun reset() {
        resetInternal()
    }

    private fun resetInternal() {
        vocalBandHp.reset()
        vocalBandLp.reset()
        sibilanceDetect.reset()
        sibEnv = 0.0
        bodyEnv = 0.0
        focusAmount = 0.0
        running = false
        lastDeEssReduction = 0.0
    }

    private fun sanitize(v: Double): Double =
        if (v.isNaN() || v.isInfinite()) 0.0 else v.coerceIn(-1.05, 1.05)

    fun currentDeEssAttenuation(): Double = lastDeEssReduction

    private companion object {
        const val SIBILANCE_THRESHOLD = 0.14
        const val SIBILANCE_FLOOR = 0.012
        const val BODY_TO_THRESHOLD = 0.35
        const val DEESS_STRENGTH = 0.42
    }

}
