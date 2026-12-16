package com.ajayrajesh.musify.audio.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Upgraded 100% Zero-EQ Vocal Center Coherence & Dynamic De-Esser.
 * Replaces peaking EQ completely: isolates center vocal harmonics via Mid/Side
 * band coherence, adds micro-harmonic clarity without EQ boost, and smoothly
 * tames harsh sibilance around 6.8 kHz.
 */
class VocalCenterFocusStage : AudioStage {

    private val vocalBandHp = Biquad64()
    private val vocalBandLp = Biquad64()
    private val sibilanceDetect = Biquad64()

    private var targetFocus: Double = 0.0
    private var focusAmount: Double = 0.0
    private var smoothCoef: Double = 0.0
    private var sibEnv: Double = 0.0
    private var attackCoef: Double = 0.0
    private var releaseCoef: Double = 0.0
    private var sampleRate: Int = 48_000
    private var running: Boolean = false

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
    }

    override fun processStereo(frame: DoubleArray) {
        if (targetFocus <= AMOUNT_OFF && focusAmount <= AMOUNT_OFF) {
            if (running) {
                running = false
                focusAmount = 0.0
                vocalBandHp.reset()
                vocalBandLp.reset()
                sibilanceDetect.reset()
                sibEnv = 0.0
            }
            return
        }
        if (!running) {
            running = true
            vocalBandHp.reset()
            vocalBandLp.reset()
            sibilanceDetect.reset()
            sibEnv = 0.0
        }
        focusAmount = targetFocus + (focusAmount - targetFocus) * smoothCoef

        var mid = (frame[0] + frame[1]) * 0.5
        val side = (frame[0] - frame[1]) * 0.5

        val core = vocalBandLp.processMono(vocalBandHp.processMono(mid))
        val harmonicCore = tanh(core * 1.45) - core * 0.72
        mid += harmonicCore * (focusAmount * 0.20)

        val sib = sibilanceDetect.processMono(mid)
        val sibAbs = abs(sib)
        sibEnv = if (sibAbs > sibEnv) {
            attackCoef * sibEnv + (1.0 - attackCoef) * sibAbs
        } else {
            releaseCoef * sibEnv + (1.0 - releaseCoef) * sibAbs
        }
        val excess = (sibEnv - SIBILANCE_THRESHOLD).coerceAtLeast(0.0)
        if (excess > 0.0) {
            val atten = (excess * 1.55 * focusAmount).coerceAtMost(0.42)
            mid -= sib * atten
        }

        frame[0] = mid + side
        frame[1] = mid - side
    }

    override fun reset() {
        vocalBandHp.reset()
        vocalBandLp.reset()
        sibilanceDetect.reset()
        sibEnv = 0.0
        focusAmount = 0.0
        running = false
    }

    private companion object {
        const val SIBILANCE_THRESHOLD = 0.14
    }
}
