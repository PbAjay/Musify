package com.ajayrajesh.musify.audio.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Upgraded Zero-EQ Adaptive Bandwidth & Harmonic Air Restorer.
 * Synthesizes clean studio shimmer above codec roll-off with an automatic
 * high-frequency harshness guard so cymbals and vocals stay silky on TWS.
 */
class CodecRestorerStage : AudioStage {

    private val highExtract = Biquad64()
    private val airPolish = Biquad64()

    private var targetAmount: Double = 0.0
    private var amount: Double = 0.0
    private var smoothCoef: Double = 0.0
    private var cutoffHz: Double = 7200.0
    private var sampleRate: Int = 48_000
    private var running: Boolean = false

    private var hiEnv: Double = 0.0
    private var hiAttCoef: Double = 0.0
    private var hiRelCoef: Double = 0.0

    fun setParams(amount: Float, cutoffHz: Float, bitrateKbps: Int) {
        val bitrateBoost = when {
            bitrateKbps in 1..56 -> 1.32
            bitrateKbps in 57..96 -> 1.16
            bitrateKbps in 97..136 -> 1.05
            else -> 1.0
        }
        this.targetAmount = (amount.toDouble() * bitrateBoost).coerceIn(0.0, 1.35)
        val adaptiveCutoff = when {
            bitrateKbps in 1..64 -> (cutoffHz.toDouble() - 1000.0).coerceAtLeast(4200.0)
            else -> cutoffHz.toDouble().coerceIn(4800.0, 11500.0)
        }
        if (adaptiveCutoff != this.cutoffHz) {
            this.cutoffHz = adaptiveCutoff
            configure(sampleRate)
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        val sr = this.sampleRate.toDouble()
        smoothCoef = onePoleCoef(0.020, this.sampleRate)
        highExtract.setHighPass(this.sampleRate, cutoffHz, 0.7071)
        airPolish.setHighPass(this.sampleRate, (cutoffHz * 1.15).coerceAtMost(this.sampleRate * 0.42), 0.7071)
        hiAttCoef = exp(-1.0 / (0.002 * sr))
        hiRelCoef = exp(-1.0 / (0.045 * sr))
    }

    override fun processStereo(frame: DoubleArray) {
        if (targetAmount <= AMOUNT_OFF && amount <= AMOUNT_OFF) {
            if (running) {
                running = false
                amount = 0.0
                hiEnv = 0.0
                highExtract.reset()
                airPolish.reset()
            }
            return
        }
        if (!running) {
            running = true
            highExtract.reset()
            airPolish.reset()
            hiEnv = 0.0
        }
        amount = targetAmount + (amount - targetAmount) * smoothCoef

        val hiL = highExtract.processL(frame[0])
        val hiR = highExtract.processR(frame[1])

        val hiPeak = maxOf(abs(hiL), abs(hiR))
        hiEnv = if (hiPeak > hiEnv) {
            hiAttCoef * hiEnv + (1.0 - hiAttCoef) * hiPeak
        } else {
            hiRelCoef * hiEnv + (1.0 - hiRelCoef) * hiPeak
        }
        val guard = (1.0 - ((hiEnv - 0.14).coerceAtLeast(0.0) * 2.2)).coerceIn(0.45, 1.0)

        val genL = tanh(hiL * 2.3 + hiL * hiL * 0.28) - hiL * 0.72
        val genR = tanh(hiR * 2.3 + hiR * hiR * 0.28) - hiR * 0.72

        val cleanL = airPolish.processL(genL)
        val cleanR = airPolish.processR(genR)

        val mix = amount * guard * 0.34
        frame[0] += cleanL * mix
        frame[1] += cleanR * mix
    }

    override fun reset() {
        highExtract.reset()
        airPolish.reset()
        hiEnv = 0.0
        amount = 0.0
        running = false
    }
}
