package com.ajayrajesh.musify.audio.engine

import kotlin.math.tanh

/**
 * Restores upper-harmonic air and sheen lost during YouTube M4A / Opus compression.
 * Uses asymmetric soft harmonic synthesis above the codec's roll-off frequency.
 */
class CodecRestorerStage : AudioStage {

    private val highExtract = Biquad64()
    private val airPolish = Biquad64()

    private var amount: Double = 0.0
    private var cutoffHz: Double = 6500.0
    private var sampleRate: Int = 48000

    fun setParams(amount: Float, cutoffHz: Float, bitrateKbps: Int) {
        // Automatically compensate slightly more on lower-bitrate YouTube streams
        val bitrateBoost = when {
            bitrateKbps in 1..56 -> 1.35
            bitrateKbps in 57..96 -> 1.18
            bitrateKbps in 97..136 -> 1.05
            else -> 1.0
        }
        this.amount = (amount.toDouble() * bitrateBoost).coerceIn(0.0, 1.2)
        val adaptiveCutoff = when {
            bitrateKbps in 1..64 -> (cutoffHz.toDouble() - 1200.0).coerceAtLeast(3800.0)
            else -> cutoffHz.toDouble().coerceIn(4200.0, 11000.0)
        }
        if (adaptiveCutoff != this.cutoffHz) {
            this.cutoffHz = adaptiveCutoff
            configure(sampleRate)
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate
        highExtract.setHighPass(sampleRate, cutoffHz, 0.7071)
        airPolish.setHighPass(sampleRate, (cutoffHz * 1.15).coerceAtMost(sampleRate * 0.42), 0.7071)
    }

    override fun processStereo(frame: DoubleArray) {
        if (amount <= 0.001) return

        val hiL = highExtract.processL(frame[0])
        val hiR = highExtract.processR(frame[1])

        // Even + odd harmonic generation (warm studio air without harsh fizz)
        val genL = tanh(hiL * 2.4 + hiL * hiL * 0.35) - hiL
        val genR = tanh(hiR * 2.4 + hiR * hiR * 0.35) - hiR

        val cleanL = airPolish.processL(genL)
        val cleanR = airPolish.processR(genR)

        val mix = amount * 0.34
        frame[0] += cleanL * mix
        frame[1] += cleanR * mix
    }

    override fun reset() {
        highExtract.reset()
        airPolish.reset()
    }
}
