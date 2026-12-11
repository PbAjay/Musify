package com.ajayrajesh.musify.audio.engine

import kotlin.math.abs
import kotlin.math.exp

/**
 * Time-domain transient shaper (outside of EQ).
 * Enhances attack clarity on drums, plucks, and vocals using dual envelope followers.
 */
class TransientPunchStage : AudioStage {

    private var punchAmount: Double = 0.0
    private var fastCoef: Double = 0.0
    private var slowCoef: Double = 0.0
    private var fastEnv: Double = 0.0
    private var slowEnv: Double = 0.0

    fun setParams(punchAmount: Float) {
        this.punchAmount = punchAmount.toDouble().coerceIn(0.0, 1.2)
    }

    override fun configure(sampleRate: Int) {
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        fastCoef = exp(-1.0 / (0.003 * sr)) // 3 ms attack tracker
        slowCoef = exp(-1.0 / (0.045 * sr)) // 45 ms body tracker
    }

    override fun processStereo(frame: DoubleArray) {
        if (punchAmount <= 0.001) return

        val peak = maxOf(abs(frame[0]), abs(frame[1]))
        fastEnv = fastCoef * fastEnv + (1.0 - fastCoef) * peak
        slowEnv = slowCoef * slowEnv + (1.0 - slowCoef) * peak

        val transientDelta = (fastEnv - slowEnv).coerceAtLeast(0.0)
        val boost = 1.0 + (transientDelta * 2.8 * punchAmount).coerceAtMost(0.65)

        frame[0] *= boost
        frame[1] *= boost
    }

    override fun reset() {
        fastEnv = 0.0
        slowEnv = 0.0
    }
}
