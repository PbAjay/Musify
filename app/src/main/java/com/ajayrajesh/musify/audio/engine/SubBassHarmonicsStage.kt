package com.ajayrajesh.musify.audio.engine

import kotlin.math.tanh

/**
 * Psychoacoustic sub-bass enhancer (outside of EQ).
 * Generates warm upper-bass harmonics from deep sub frequencies so bass is clearly felt
 * on both TWS earbuds and phone speakers.
 */
class SubBassHarmonicsStage : AudioStage {

    private val subLp = Biquad64()
    private val harmonicBp = Biquad64()

    private var amount: Double = 0.0
    private var cutoffHz: Double = 100.0
    private var sampleRate: Int = 48000

    fun setParams(amount: Float, cutoffHz: Float) {
        this.amount = amount.toDouble().coerceIn(0.0, 1.3)
        val fc = cutoffHz.toDouble().coerceIn(60.0, 150.0)
        if (fc != this.cutoffHz) {
            this.cutoffHz = fc
            configure(sampleRate)
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate
        subLp.setLowPass(sampleRate, cutoffHz, 0.7071)
        harmonicBp.setBandPass(sampleRate, cutoffHz * 1.9, 0.85)
    }

    override fun processStereo(frame: DoubleArray) {
        if (amount <= 0.001) return

        val mono = (frame[0] + frame[1]) * 0.5
        val sub = subLp.processMono(mono)
        val sat = tanh(sub * 2.6) - sub
        val harmonics = harmonicBp.processMono(sat)

        val add = harmonics * amount * 0.42
        frame[0] += add
        frame[1] += add
    }

    override fun reset() {
        subLp.reset()
        harmonicBp.reset()
    }
}
