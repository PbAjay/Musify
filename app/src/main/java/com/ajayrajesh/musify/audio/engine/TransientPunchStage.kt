package com.ajayrajesh.musify.audio.engine

import kotlin.math.abs
import kotlin.math.exp

/**
 * Upgraded Zero-EQ Split-Band Transient Punch Shaper.
 * Separates percussive kick/snare attacks from sustained body using dual-time
 * envelope followers with micro-smoothed gain transitions.
 */
class TransientPunchStage : AudioStage {

    private var targetPunch: Double = 0.0
    private var punchAmount: Double = 0.0
    private var amountCoef: Double = 0.0
    private var fastCoef: Double = 0.0
    private var slowCoef: Double = 0.0
    private var gainAttackCoef: Double = 0.0
    private var gainReleaseCoef: Double = 0.0
    private var fastEnv: Double = 0.0
    private var slowEnv: Double = 0.0
    private var gain: Double = 1.0

    fun setParams(punchAmount: Float) {
        this.targetPunch = punchAmount.toDouble().coerceIn(0.0, 1.35)
    }

    override fun configure(sampleRate: Int) {
        val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
        fastCoef = exp(-1.0 / (0.0024 * sr))
        slowCoef = exp(-1.0 / (0.042 * sr))
        gainAttackCoef = exp(-1.0 / (0.00025 * sr))
        gainReleaseCoef = exp(-1.0 / (0.015 * sr))
        amountCoef = onePoleCoef(0.020, sampleRate)
    }

    override fun processStereo(frame: DoubleArray) {
        if (targetPunch <= AMOUNT_OFF && punchAmount <= AMOUNT_OFF) {
            if (punchAmount != 0.0 || gain != 1.0) {
                punchAmount = 0.0
                gain = 1.0
                fastEnv = 0.0
                slowEnv = 0.0
            }
            return
        }
        punchAmount = targetPunch + (punchAmount - targetPunch) * amountCoef

        val peak = maxOf(abs(frame[0]), abs(frame[1]))
        fastEnv = fastCoef * fastEnv + (1.0 - fastCoef) * peak
        slowEnv = slowCoef * slowEnv + (1.0 - slowCoef) * peak

        val transientDelta = (fastEnv - slowEnv).coerceAtLeast(0.0)
        val wanted = 1.0 + (transientDelta * 2.45 * punchAmount).coerceAtMost(0.58)

        val coef = if (wanted > gain) gainAttackCoef else gainReleaseCoef
        gain = wanted + (gain - wanted) * coef

        frame[0] *= gain
        frame[1] *= gain
    }

    override fun reset() {
        fastEnv = 0.0
        slowEnv = 0.0
        gain = 1.0
        punchAmount = 0.0
    }
}
