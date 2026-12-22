package com.ajayrajesh.musify.audio.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Musify Zero-EQ Time-Domain Transient & Punch Shaper (v3.0).
 *
 * Sharpens drum attacks, acoustic plucks and other percussive transients with a dual
 * fast/slow envelope follower.
 *
 * v3.0 change: the detector now compares the two envelopes as a RATIO (in dB) instead of as a
 * linear difference. A linear difference made the effect depend on track loudness (a quiet
 * master got ~0.2 dB of punch, a loud one ~3 dB for the same drum hit). The ratio makes the
 * boost level-independent, so the Punch control behaves the same on every YouTube source.
 *
 * - No boost on steady tones (fast envelope == slow envelope).
 * - Gated below about -62 dBFS so the noise floor and fade tails are never pumped.
 * - Gain rises in ~0.3 ms and relaxes in ~40 ms, so there are no clicks.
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
    private var sampleRate: Int = 48_000
    private var lastGainDb: Double = 0.0

    fun setParams(punchAmount: Float) {
        this.targetPunch = punchAmount.toDouble().coerceIn(0.0, 1.35)
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        val sr = this.sampleRate.toDouble()
        fastCoef = exp(-1.0 / (0.0016 * sr))
        slowCoef = exp(-1.0 / (0.040 * sr))
        gainAttackCoef = exp(-1.0 / (0.0003 * sr))
        gainReleaseCoef = exp(-1.0 / (0.040 * sr))
        amountCoef = onePoleCoef(0.020, this.sampleRate)
    }

    override fun processStereo(frame: DoubleArray) {
        if (targetPunch <= AMOUNT_OFF && punchAmount <= AMOUNT_OFF) {
            if (punchAmount != 0.0 || gain != 1.0) {
                resetInternal()
            }
            return
        }

        punchAmount = targetPunch + (punchAmount - targetPunch) * amountCoef

        val peak = maxOf(if (frame[0].isFinite()) abs(frame[0]) else 0.0, if (frame[1].isFinite()) abs(frame[1]) else 0.0)
        fastEnv = fastCoef * fastEnv + (1.0 - fastCoef) * peak
        slowEnv = slowCoef * slowEnv + (1.0 - slowCoef) * peak

        val wantedGain = computeWantedPunchGain(fastEnv, slowEnv, punchAmount)
        val coef = if (wantedGain > gain) gainAttackCoef else gainReleaseCoef
        gain = wantedGain + (gain - wantedGain) * coef
        lastGainDb = if (gain > 1.0005) (ln(gain) * NEPER_TO_DB).coerceIn(0.0, MAX_BOOST_DB) else 0.0

        frame[0] = sanitize(frame[0] * gain)
        frame[1] = sanitize(frame[1] * gain)
    }

    override fun reset() {
        resetInternal()
    }

    private fun resetInternal() {
        fastEnv = 0.0
        slowEnv = 0.0
        gain = 1.0
        punchAmount = 0.0
        lastGainDb = 0.0
    }

    /**
     * Target linear gain. Cheap path first: no logarithm unless the fast envelope is clearly
     * above the slow one, which is only true during actual transients.
     */
    private fun computeWantedPunchGain(fast: Double, slow: Double, amt: Double): Double {
        if (slow < NOISE_GATE || fast < slow * THRESHOLD_RATIO) return 1.0
        val aboveDb = (ln(fast / slow) * NEPER_TO_DB) - THRESHOLD_DB
        if (aboveDb <= 0.0) return 1.0
        val boostDb = (aboveDb * 0.55 * amt).coerceAtMost(MAX_BOOST_DB * amt.coerceAtMost(1.0))
        return exp(boostDb * DB_TO_NEPER)
    }

    private fun sanitize(v: Double): Double =
        if (v.isNaN() || v.isInfinite()) 0.0 else v.coerceIn(-1.05, 1.05)

    fun currentPunchGainDb(): Double = lastGainDb

    private companion object {
        /** Natural-log ratio to dB (20 / ln 10) and back. */
        const val NEPER_TO_DB = 8.685889638065035
        const val DB_TO_NEPER = 0.1151292546497023

        /** Fast envelope must sit this far above the slow one before any boost starts. */
        const val THRESHOLD_DB = 1.5
        const val THRESHOLD_RATIO = 1.1885022274370185 // 10^(1.5 / 20)

        /** Slow envelope below this (about -62 dBFS) is treated as silence. */
        const val NOISE_GATE = 7.9e-4

        /** Peak boost at Punch = 1.0. */
        const val MAX_BOOST_DB = 4.5
    }

}
