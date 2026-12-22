package com.ajayrajesh.musify.audio.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tanh

/**
 * 3-band dynamic range controller (soft-knee) + transparent soft-knee peak ceiling.
 * Keeps bass tight, vocals steady, and highs controlled even at 1000x Lossless.
 *
 * Bands use a subtractive crossover (low = LP 220 Hz, high = HP 3.5 kHz, mid = input - low - high),
 * which reconstructs the input exactly whenever all band gains are 1.0.
 *
 * Attack/release are stored in milliseconds and converted to coefficients in [configure], so the
 * result is correct for the real sample rate no matter whether [setParams] or [configure] ran first.
 */
class MultibandDynamicsStage : AudioStage {

    private val lowLp = Biquad64()
    private val highHp = Biquad64()

    private var thresholdDb: Double = -14.0
    private var ratio: Double = 1.6
    private var makeupGain: Double = 1.0
    private var attackMs: Double = 10.0
    private var releaseMs: Double = 100.0
    private var attackCoef: Double = 0.0
    private var releaseCoef: Double = 0.0
    private var enabled: Boolean = true
    private var wasEnabled: Boolean = true

    /** Envelope (linear) under which every band is below its knee, so no log/pow is needed. */
    private var quietLinear: Double = 0.0

    private var envLow: Double = 0.0
    private var envMid: Double = 0.0
    private var envHigh: Double = 0.0
    private var sampleRate: Int = 48000

    fun setParams(
        thresholdDb: Float,
        ratio: Float,
        attackMs: Float,
        releaseMs: Float,
        makeupDb: Float
    ) {
        this.thresholdDb = thresholdDb.toDouble().coerceIn(-30.0, 0.0)
        this.ratio = ratio.toDouble().coerceIn(1.0, 6.0)
        this.makeupGain = 10.0.pow(makeupDb.toDouble().coerceIn(-6.0, 8.0) / 20.0)
        this.enabled = this.ratio > 1.02 || abs(makeupDb) > 0.05f
        this.attackMs = attackMs.toDouble().coerceIn(2.0, 80.0)
        this.releaseMs = releaseMs.toDouble().coerceIn(30.0, 500.0)

        // Lowest knee start across the three bands is (threshold - 1.5 dB - knee/2).
        quietLinear = 10.0.pow((this.thresholdDb - 1.5 - KNEE_DB * 0.5) / 20.0)
        updateTimeConstants()
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate
        lowLp.setLowPass(sampleRate, 220.0, 0.7071)
        highHp.setHighPass(sampleRate, 3500.0, 0.7071)
        updateTimeConstants()
    }

    private fun updateTimeConstants() {
        val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
        attackCoef = exp(-1.0 / ((attackMs / 1000.0) * sr))
        releaseCoef = exp(-1.0 / ((releaseMs / 1000.0) * sr))
    }

    override fun processStereo(frame: DoubleArray) {
        var l = frame[0]
        var r = frame[1]

        if (enabled) {
            if (!wasEnabled) {
                // Coming back from bypass: filters/envelopes are stale, start clean.
                lowLp.reset()
                highHp.reset()
                envLow = 0.0
                envMid = 0.0
                envHigh = 0.0
                wasEnabled = true
            }

            val lowL = lowLp.processL(l)
            val lowR = lowLp.processR(r)
            val highL = highHp.processL(l)
            val highR = highHp.processR(r)
            val midL = l - lowL - highL
            val midR = r - lowR - highR

            val peakLow = maxOf(abs(lowL), abs(lowR))
            val peakMid = maxOf(abs(midL), abs(midR))
            val peakHigh = maxOf(abs(highL), abs(highR))

            envLow = updateEnv(envLow, peakLow)
            envMid = updateEnv(envMid, peakMid)
            envHigh = updateEnv(envHigh, peakHigh)

            val gLow: Double
            val gMid: Double
            val gHigh: Double
            if (envLow <= quietLinear && envMid <= quietLinear && envHigh <= quietLinear) {
                gLow = 1.0
                gMid = 1.0
                gHigh = 1.0
            } else {
                gLow = computeGain(envLow, thresholdDb - 1.5, ratio)
                gMid = computeGain(envMid, thresholdDb, ratio)
                gHigh = computeGain(envHigh, thresholdDb + 1.0, (ratio * 0.9).coerceAtLeast(1.0))
            }

            l = (lowL * gLow + midL * gMid + highL * gHigh) * makeupGain
            r = (lowR * gLow + midR * gMid + highR * gHigh) * makeupGain
        } else {
            wasEnabled = false
        }

        // Soft-knee sample-peak ceiling (output never exceeds ~0.995 full scale)
        frame[0] = softLimit(l)
        frame[1] = softLimit(r)
    }

    private fun updateEnv(current: Double, peak: Double): Double {
        return if (peak > current) {
            attackCoef * current + (1.0 - attackCoef) * peak
        } else {
            releaseCoef * current + (1.0 - releaseCoef) * peak
        }
    }

    /** Linear gain for a band; quadratic soft knee of [KNEE_DB] centred on the threshold. */
    private fun computeGain(env: Double, threshDb: Double, bandRatio: Double): Double {
        if (!env.isFinite() || env <= 1e-6 || bandRatio <= 1.01) return 1.0
        val over = 20.0 * log10(env) - threshDb
        val slope = 1.0 - 1.0 / bandRatio
        val halfKnee = KNEE_DB * 0.5
        val reducedDb = when {
            over <= -halfKnee -> return 1.0
            over < halfKnee -> {
                val t = over + halfKnee
                slope * t * t / (2.0 * KNEE_DB)
            }
            else -> over * slope
        }
        return 10.0.pow(-reducedDb / 20.0)
    }

    private fun softLimit(x: Double): Double {
        if (!x.isFinite()) return 0.0
        val ax = abs(x)
        if (ax <= CEILING_KNEE) return x
        val sign = if (x >= 0.0) 1.0 else -1.0
        return sign * (CEILING_KNEE + CEILING_HEADROOM * tanh((ax - CEILING_KNEE) / CEILING_HEADROOM))
    }

    override fun reset() {
        lowLp.reset()
        highHp.reset()
        envLow = 0.0
        envMid = 0.0
        envHigh = 0.0
    }

    private companion object {
        const val KNEE_DB = 4.0
        const val CEILING_KNEE = 0.92
        const val CEILING_HEADROOM = 0.075
    }

}
