package com.ajayrajesh.musify.audio.engine

import kotlin.math.abs
import kotlin.math.exp

/**
 * Mid-channel vocal focus & dynamic de-esser (outside of EQ).
 * Brings lead vocals forward cleanly while taming harsh sibilance around 6.8 kHz.
 */
class VocalCenterFocusStage : AudioStage {

    private val vocalLift = Biquad64()
    private val sibilanceDetect = Biquad64()

    private var focusAmount: Double = 0.0
    private var sibEnv: Double = 0.0
    private var attackCoef: Double = 0.0
    private var releaseCoef: Double = 0.0
    private var sampleRate: Int = 48000

    fun setParams(focusAmount: Float) {
        val clamped = focusAmount.toDouble().coerceIn(0.0, 1.2)
        if (clamped != this.focusAmount) {
            this.focusAmount = clamped
            configure(sampleRate)
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        vocalLift.setPeaking(sampleRate, 2800.0, 1.15, focusAmount * 2.8)
        sibilanceDetect.setBandPass(sampleRate, 6800.0, 2.2)
        attackCoef = exp(-1.0 / (0.002 * sr))
        releaseCoef = exp(-1.0 / (0.040 * sr))
    }

    override fun processStereo(frame: DoubleArray) {
        if (focusAmount <= 0.001) return

        var mid = (frame[0] + frame[1]) * 0.5
        val side = (frame[0] - frame[1]) * 0.5

        mid = vocalLift.processMono(mid)

        // Dynamic de-esser on Mid channel
        val sib = sibilanceDetect.processMono(mid)
        val sibAbs = abs(sib)
        sibEnv = if (sibAbs > sibEnv) {
            attackCoef * sibEnv + (1.0 - attackCoef) * sibAbs
        } else {
            releaseCoef * sibEnv + (1.0 - releaseCoef) * sibAbs
        }
        val excess = (sibEnv - 0.14).coerceAtLeast(0.0)
        if (excess > 0.0) {
            val atten = (excess * 1.6 * focusAmount).coerceAtMost(0.45)
            mid -= sib * atten
        }

        frame[0] = mid + side
        frame[1] = mid - side
    }

    override fun reset() {
        vocalLift.reset()
        sibilanceDetect.reset()
        sibEnv = 0.0
    }
}
