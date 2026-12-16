package com.ajayrajesh.musify.audio.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Upgraded Zero-EQ Psychoacoustic Sub-Bass Harmonic Engine.
 * - Sub-26 Hz rumble filter protects TWS drivers from wasted excursion.
 * - Generates clean 2nd + soft 3rd upper-bass harmonics from deep sub frequencies.
 * - Envelope-tracked punch keeps bass tight and snappy without muddying vocals.
 */
class SubBassHarmonicsStage : AudioStage {

    private val rumbleHp = Biquad64()
    private val subLp = Biquad64()
    private val harmonicBp = Biquad64()

    private var targetAmount: Double = 0.0
    private var amount: Double = 0.0
    private var smoothCoef: Double = 0.0
    private var cutoffHz: Double = 88.0
    private var sampleRate: Int = 48_000
    private var running: Boolean = false

    private var subEnv: Double = 0.0
    private var envAttackCoef: Double = 0.0
    private var envReleaseCoef: Double = 0.0

    fun setParams(amount: Float, cutoffHz: Float) {
        this.targetAmount = amount.toDouble().coerceIn(0.0, 1.45)
        val fc = cutoffHz.toDouble().coerceIn(55.0, 145.0)
        if (fc != this.cutoffHz) {
            this.cutoffHz = fc
            configure(sampleRate)
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        val sr = this.sampleRate.toDouble()
        smoothCoef = onePoleCoef(0.020, this.sampleRate)
        rumbleHp.setHighPass(this.sampleRate, 26.0, 0.7071)
        subLp.setLowPass(this.sampleRate, cutoffHz, 0.7071)
        harmonicBp.setBandPass(this.sampleRate, cutoffHz * 1.85, 0.90)
        envAttackCoef = exp(-1.0 / (0.005 * sr))
        envReleaseCoef = exp(-1.0 / (0.070 * sr))
    }

    override fun processStereo(frame: DoubleArray) {
        if (targetAmount <= AMOUNT_OFF && amount <= AMOUNT_OFF) {
            if (running) {
                running = false
                amount = 0.0
                subEnv = 0.0
                rumbleHp.reset()
                subLp.reset()
                harmonicBp.reset()
            }
            return
        }
        if (!running) {
            running = true
            rumbleHp.reset()
            subLp.reset()
            harmonicBp.reset()
            subEnv = 0.0
        }
        amount = targetAmount + (amount - targetAmount) * smoothCoef

        val mono = rumbleHp.processMono((frame[0] + frame[1]) * 0.5)
        val sub = subLp.processMono(mono)
        val absSub = abs(sub)
        subEnv = if (absSub > subEnv) {
            envAttackCoef * subEnv + (1.0 - envAttackCoef) * absSub
        } else {
            envReleaseCoef * subEnv + (1.0 - envReleaseCoef) * absSub
        }

        val dynScale = (0.75 + subEnv * 1.35).coerceIn(0.75, 1.35)
        val sat = tanh(sub * 2.4 + sub * sub * 0.30) - sub * 0.85
        val harmonics = harmonicBp.processMono(sat)

        val add = harmonics * amount * dynScale * 0.44
        frame[0] += add
        frame[1] += add
    }

    override fun reset() {
        rumbleHp.reset()
        subLp.reset()
        harmonicBp.reset()
        subEnv = 0.0
        amount = 0.0
        running = false
    }
}
