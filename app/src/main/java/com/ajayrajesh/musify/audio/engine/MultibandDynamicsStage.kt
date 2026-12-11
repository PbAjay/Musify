package com.ajayrajesh.musify.audio.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tanh

/**
 * 3-band dynamic range controller + transparent soft-knee peak limiter.
 * Keeps bass tight, vocals steady, and highs controlled even at 1000x Lossless.
 */
class MultibandDynamicsStage : AudioStage {

    private val lowLp = Biquad64()
    private val highHp = Biquad64()

    private var thresholdDb: Double = -14.0
    private var ratio: Double = 1.6
    private var makeupGain: Double = 1.0
    private var attackCoef: Double = 0.0
    private var releaseCoef: Double = 0.0
    private var enabled: Boolean = true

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

        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val atkSec = (attackMs.toDouble().coerceIn(2.0, 80.0)) / 1000.0
        val relSec = (releaseMs.toDouble().coerceIn(30.0, 500.0)) / 1000.0
        attackCoef = exp(-1.0 / (atkSec * sr))
        releaseCoef = exp(-1.0 / (relSec * sr))
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate
        lowLp.setLowPass(sampleRate, 220.0, 0.7071)
        highHp.setHighPass(sampleRate, 3500.0, 0.7071)
    }

    override fun processStereo(frame: DoubleArray) {
        var l = frame[0]
        var r = frame[1]

        if (enabled) {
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

            val gLow = computeGain(envLow, thresholdDb - 1.5, ratio)
            val gMid = computeGain(envMid, thresholdDb, ratio)
            val gHigh = computeGain(envHigh, thresholdDb + 1.0, (ratio * 0.9).coerceAtLeast(1.0))

            l = (lowL * gLow + midL * gMid + highL * gHigh) * makeupGain
            r = (lowR * gLow + midR * gMid + highR * gHigh) * makeupGain
        }

        // Soft-knee true-peak ceiling limiter (prevents clipping above 0.92)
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

    private fun computeGain(env: Double, threshDb: Double, bandRatio: Double): Double {
        if (env <= 1e-6 || bandRatio <= 1.01) return 1.0
        val envDb = 20.0 * log10(env)
        if (envDb <= threshDb) return 1.0
        val over = envDb - threshDb
        val reducedDb = over * (1.0 - 1.0 / bandRatio)
        return 10.0.pow(-reducedDb / 20.0)
    }

    private fun softLimit(x: Double): Double {
        val ax = abs(x)
        if (ax <= 0.92) return x
        val sign = if (x >= 0.0) 1.0 else -1.0
        return sign * (0.92 + 0.075 * tanh((ax - 0.92) / 0.075))
    }

    override fun reset() {
        lowLp.reset()
        highHp.reset()
        envLow = 0.0
        envMid = 0.0
        envHigh = 0.0
    }
}
