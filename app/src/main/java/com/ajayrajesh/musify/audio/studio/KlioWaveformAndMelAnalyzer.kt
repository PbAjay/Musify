package com.ajayrajesh.musify.audio.studio

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Clean-room Klio-inspired Pure-Kotlin Waveform Envelope & Mel-Scale Perceptual Band Analyzer.
 *
 * - Extracts a normalized 64-bar RMS/peak waveform envelope from mono PCM samples (for sleek
 *   waveform overview bars without loading external native/Python libraries).
 * - Converts linear frequency bins or live spectrum bands into 12 perceptually spaced Mel
 *   energy bands (`mel = 2595 * log10(1 + f / 700)`), ready for on-device timbre/vibe profiling.
 */
data class WaveformEnvelope(
    val bars: FloatArray,
    val peakAmplitude: Float,
    val rmsAmplitude: Float
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WaveformEnvelope) return false
        return peakAmplitude == other.peakAmplitude &&
            rmsAmplitude == other.rmsAmplitude &&
            bars.contentEquals(other.bars)
    }

    override fun hashCode(): Int {
        var r = bars.contentHashCode()
        r = 31 * r + peakAmplitude.hashCode()
        r = 31 * r + rmsAmplitude.hashCode()
        return r
    }
}

object KlioWaveformAndMelAnalyzer {
    const val DEFAULT_WAVEFORM_BARS = 64
    const val MEL_BAND_COUNT = 12

    fun hzToMel(hz: Double): Double =
        2595.0 * (ln(1.0 + hz.coerceAtLeast(0.0) / 700.0) / ln(10.0))

    fun melToHz(mel: Double): Double =
        700.0 * (10.0.pow(mel / 2595.0) - 1.0)

    /** Extracts a normalized `[0f..1f]` waveform bar array from mono PCM samples. */
    fun extractWaveformEnvelope(
        monoSamples: FloatArray,
        barCount: Int = DEFAULT_WAVEFORM_BARS
    ): WaveformEnvelope {
        val count = barCount.coerceIn(8, 256)
        if (monoSamples.isEmpty()) {
            return WaveformEnvelope(FloatArray(count), 0f, 0f)
        }
        val raw = FloatArray(count)
        var globalPeak = 0.0
        var totalSq = 0.0
        val step = monoSamples.size.toDouble() / count.toDouble()

        for (b in 0 until count) {
            val start = (b * step).toInt().coerceIn(0, monoSamples.lastIndex)
            val end = (((b + 1) * step).toInt()).coerceIn(start + 1, monoSamples.size)
            var sumSq = 0.0
            var peak = 0.0
            for (i in start until end) {
                val s = monoSamples[i].toDouble().let { if (it.isFinite()) it else 0.0 }
                val a = abs(s)
                if (a > peak) peak = a
                sumSq += s * s
            }
            val segRms = sqrt(sumSq / (end - start).coerceAtLeast(1))
            val energy = (segRms * 0.65 + peak * 0.35)
            raw[b] = energy.toFloat()
            if (peak > globalPeak) globalPeak = peak
            totalSq += sumSq
        }

        val maxBar = raw.maxOrNull()?.coerceAtLeast(1e-5f) ?: 1f
        val normalized = FloatArray(count) { i -> (raw[i] / maxBar).coerceIn(0f, 1f) }
        val overallRms = sqrt(totalSq / monoSamples.size.toDouble()).toFloat().coerceIn(0f, 1f)
        return WaveformEnvelope(normalized, globalPeak.toFloat().coerceIn(0f, 1f), overallRms)
    }

    /**
     * Maps arbitrary spectrum bin magnitudes `[0..nBins-1]` spanning `0..sampleRate/2` Hz into
     * 12 triangular-filter Mel-scale perceptual bands normalized to `[0f..1f]`.
     */
    fun computeMelBands(
        magnitudes: FloatArray,
        sampleRateHz: Int,
        bandCount: Int = MEL_BAND_COUNT,
        minHz: Double = 60.0,
        maxHz: Double = 14_000.0
    ): FloatArray {
        val count = bandCount.coerceIn(4, 32)
        if (magnitudes.isEmpty() || sampleRateHz <= 0) return FloatArray(count)

        val nyquist = sampleRateHz * 0.5
        val hiHz = maxHz.coerceAtMost(nyquist)
        val loMel = hzToMel(minHz)
        val hiMel = hzToMel(hiHz)
        val edgesHz = DoubleArray(count + 2) { i ->
            melToHz(loMel + (hiMel - loMel) * (i.toDouble() / (count + 1).toDouble()))
        }

        val hzPerBin = nyquist / magnitudes.size.coerceAtLeast(1).toDouble()
        val melOut = FloatArray(count)
        var maxVal = 1e-6

        for (m in 0 until count) {
            val left = edgesHz[m]
            val center = edgesHz[m + 1]
            val right = edgesHz[m + 2]
            var acc = 0.0
            for (k in magnitudes.indices) {
                val freq = k * hzPerBin
                if (freq < left || freq > right) continue
                val w = if (freq <= center) {
                    (freq - left) / (center - left).coerceAtLeast(1e-6)
                } else {
                    (right - freq) / (right - center).coerceAtLeast(1e-6)
                }
                val mag = magnitudes[k].toDouble().let { if (it.isFinite() && it > 0.0) it else 0.0 }
                acc += mag * w
            }
            val logEnergy = ln(1.0 + acc)
            melOut[m] = logEnergy.toFloat()
            if (logEnergy > maxVal) maxVal = logEnergy
        }

        for (i in melOut.indices) {
            melOut[i] = (melOut[i] / maxVal.toFloat()).coerceIn(0f, 1f)
        }
        return melOut
    }
}
