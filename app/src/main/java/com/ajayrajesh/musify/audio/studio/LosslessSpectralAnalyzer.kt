package com.ajayrajesh.musify.audio.studio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Clean-room Honest FFT Lossless & Bandwidth Spectral Analyzer.
 *
 * - Averages Hann-windowed 4096-point FFT frames across real decoded PCM audio.
 * - Reports estimated effective cutoff frequency (Hz), dynamic range (dB), confidence score,
 *   a 64-bin smoothed spectrum curve for UI display, and an honest verdict.
 * - Deliberately reports [SpectralVerdict.INCONCLUSIVE] on very quiet, solo-acoustic, or
 *   low-harmonic recordings rather than falsely accusing genuine lossless masters of being fake.
 */
enum class SpectralVerdict(val label: String) {
    TRUE_LOSSLESS("True Lossless Bandwidth"),
    HIGH_BITRATE_LOSSY("High-Bitrate Lossy (~19–20 kHz Shelf)"),
    STANDARD_LOSSY("Standard Lossy (~16–18.5 kHz Shelf)"),
    LOW_BITRATE_LOSSY("Low-Bitrate Lossy (<15.5 kHz)"),
    INCONCLUSIVE("Inconclusive (Soft / Low High-Freq Content)")
}

data class SpectralAnalysisReport(
    val sampleRateHz: Int,
    val estimatedCutoffHz: Int,
    val dynamicRangeDb: Double,
    val highBandEnergyDb: Double,
    val midBandEnergyDb: Double,
    val confidence: Float,
    val verdict: SpectralVerdict,
    val encoderHint: String,
    val spectrumCurveDb: FloatArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpectralAnalysisReport) return false
        return sampleRateHz == other.sampleRateHz &&
            estimatedCutoffHz == other.estimatedCutoffHz &&
            dynamicRangeDb == other.dynamicRangeDb &&
            verdict == other.verdict &&
            spectrumCurveDb.contentEquals(other.spectrumCurveDb)
    }

    override fun hashCode(): Int {
        var result = sampleRateHz
        result = 31 * result + estimatedCutoffHz
        result = 31 * result + verdict.hashCode()
        result = 31 * result + spectrumCurveDb.contentHashCode()
        return result
    }
}

object LosslessSpectralAnalyzer {
    const val FFT_SIZE = 4096
    const val CURVE_BINS = 64

    private val hannWindow = DoubleArray(FFT_SIZE) { n ->
        0.5 - 0.5 * cos(2.0 * PI * n.toDouble() / (FFT_SIZE - 1).toDouble())
    }

    /**
     * Analyzes mono or interleaved stereo PCM (`[-1, 1]`) and produces an honest spectral report.
     */
    fun analyzePcm(
        pcm: FloatArray,
        sampleRateHz: Int,
        channels: Int = 2
    ): SpectralAnalysisReport {
        val sr = sampleRateHz.coerceIn(8_000, 192_000)
        val ch = channels.coerceIn(1, 2)
        val totalFrames = pcm.size / ch
        val nyquist = sr / 2

        if (totalFrames < FFT_SIZE) {
            return SpectralAnalysisReport(
                sampleRateHz = sr,
                estimatedCutoffHz = 0,
                dynamicRangeDb = 0.0,
                highBandEnergyDb = -120.0,
                midBandEnergyDb = -120.0,
                confidence = 0f,
                verdict = SpectralVerdict.INCONCLUSIVE,
                encoderHint = "Track segment too short for spectral analysis",
                spectrumCurveDb = FloatArray(CURVE_BINS) { -120f }
            )
        }

        // Convert to mono and measure overall RMS + peak for dynamic range (crest factor).
        val mono = DoubleArray(totalFrames)
        var peak = 0.0
        var sumSq = 0.0
        for (i in 0 until totalFrames) {
            val s = if (ch == 2) {
                val l = pcm[i * 2].toDouble().let { if (it.isFinite()) it else 0.0 }
                val r = pcm[i * 2 + 1].toDouble().let { if (it.isFinite()) it else 0.0 }
                peak = max(peak, max(abs(l), abs(r)))
                (l + r) * 0.5
            } else {
                val m = pcm[i].toDouble().let { if (it.isFinite()) it else 0.0 }
                peak = max(peak, abs(m))
                m
            }
            mono[i] = s
            sumSq += s * s
        }
        val overallRms = sqrt(sumSq / totalFrames.toDouble())
        val dynamicRangeDb = if (overallRms > 1e-6 && peak > 1e-6) {
            (20.0 * log10(peak / overallRms)).coerceIn(0.0, 40.0)
        } else {
            0.0
        }

        // Average power spectrum across up to 48 evenly distributed 4096-sample frames.
        val halfBins = FFT_SIZE / 2
        val avgPower = DoubleArray(halfBins + 1)
        val re = DoubleArray(FFT_SIZE)
        val im = DoubleArray(FFT_SIZE)
        val maxFrames = min(48, max(1, (totalFrames - FFT_SIZE) / (FFT_SIZE / 2) + 1))
        val stride = if (maxFrames > 1) (totalFrames - FFT_SIZE) / (maxFrames - 1) else 0
        val scale = 2.0 / (FFT_SIZE.toDouble() * 0.5)

        var framesUsed = 0
        for (f in 0 until maxFrames) {
            val start = f * stride
            if (start + FFT_SIZE > totalFrames) break
            for (k in 0 until FFT_SIZE) {
                re[k] = mono[start + k] * hannWindow[k]
                im[k] = 0.0
            }
            LiveSpectrumAnalyzer.radix2FftInPlace(re, im)
            for (k in 0..halfBins) {
                val mag = sqrt(re[k] * re[k] + im[k] * im[k]) * scale
                avgPower[k] += mag * mag
            }
            framesUsed++
        }

        val meanPower = DoubleArray(halfBins + 1)
        val invCount = 1.0 / framesUsed.coerceAtLeast(1).toDouble()
        for (k in 0..halfBins) {
            meanPower[k] = avgPower[k] * invCount
        }

        val binHz = sr.toDouble() / FFT_SIZE.toDouble()
        // True linear-domain RMS band power converted to dB (avoids sparse-bin dB dilution).
        fun bandAvgDb(loHz: Double, hiHz: Double): Double {
            val b0 = (loHz / binHz).toInt().coerceIn(1, halfBins)
            val b1 = (hiHz / binHz).toInt().coerceIn(b0, halfBins)
            var powerSum = 0.0
            for (k in b0..b1) powerSum += meanPower[k]
            val avgBinPower = powerSum / (b1 - b0 + 1).toDouble()
            return 10.0 * log10(max(avgBinPower, 1e-12))
        }

        val midBandDb = bandAvgDb(1_000.0, min(6_000.0, nyquist * 0.8))
        val upperMidDb = bandAvgDb(8_000.0, min(14_000.0, nyquist * 0.9))
        val highBandDb = if (nyquist >= 20_500) bandAvgDb(20_200.0, min(21_800.0, nyquist - 200.0)) else -120.0

        // Downsample spectrum into 64 display bins spanning 0 Hz .. min(nyquist, 24000 Hz).
        val displayMaxHz = min(nyquist.toDouble(), 24_000.0)
        val curve = FloatArray(CURVE_BINS)
        for (c in 0 until CURVE_BINS) {
            val lo = (c.toDouble() / CURVE_BINS) * displayMaxHz
            val hi = ((c + 1).toDouble() / CURVE_BINS) * displayMaxHz
            curve[c] = bandAvgDb(max(20.0, lo), max(lo + binHz, hi)).toFloat().coerceIn(-120f, 0f)
        }

        // If the recording itself is near-silent or has almost no upper-mid harmonic content, stay honest.
        if (overallRms < 0.002 || midBandDb < -65.0 || (midBandDb - upperMidDb) > 45.0) {
            return SpectralAnalysisReport(
                sampleRateHz = sr,
                estimatedCutoffHz = 0,
                dynamicRangeDb = dynamicRangeDb,
                highBandEnergyDb = highBandDb,
                midBandEnergyDb = midBandDb,
                confidence = 0.15f,
                verdict = SpectralVerdict.INCONCLUSIVE,
                encoderHint = "Insufficient high-frequency musical energy to classify reliably",
                spectrumCurveDb = curve
            )
        }

        // Walk downward from just below Nyquist in 400 Hz bands to locate the real spectral shelf.
        val floorThresholdDb = max(-92.0, midBandDb - 44.0)
        var detectedCutoffHz = 0
        var freq = min(nyquist - 200, 22_000)
        while (freq >= 4_000) {
            val energy = bandAvgDb((freq - 400).toDouble(), freq.toDouble())
            if (energy > floorThresholdDb) {
                detectedCutoffHz = freq
                break
            }
            freq -= 400
        }

        // Check sharpness of drop above detected cutoff (brickwall lossy shelf vs gradual natural roll-off).
        val aboveShelfDb = if (detectedCutoffHz in 10_000..(nyquist - 1_200)) {
            bandAvgDb((detectedCutoffHz + 300).toDouble(), min(nyquist - 200.0, detectedCutoffHz + 1_800.0))
        } else {
            highBandDb
        }
        val belowShelfDb = if (detectedCutoffHz >= 5_000) {
            bandAvgDb((detectedCutoffHz - 1_500).toDouble(), detectedCutoffHz.toDouble())
        } else {
            midBandDb
        }
        val shelfDropDb = belowShelfDb - aboveShelfDb

        val (verdict, hint, confidence) = when {
            detectedCutoffHz >= 20_500 -> Triple(
                SpectralVerdict.TRUE_LOSSLESS,
                "Full-band energy extends to ~${detectedCutoffHz / 1000.0} kHz (True Lossless / Hi-Res)",
                ((highBandDb - floorThresholdDb) / 25.0).toFloat().coerceIn(0.65f, 0.98f)
            )
            detectedCutoffHz in 18_500..20_499 -> {
                if (shelfDropDb >= 12.0) {
                    Triple(
                        SpectralVerdict.HIGH_BITRATE_LOSSY,
                        "Sharp shelf near ${detectedCutoffHz} Hz (typical of AAC 256k / MP3 320k)",
                        (shelfDropDb / 28.0).toFloat().coerceIn(0.55f, 0.92f)
                    )
                } else {
                    Triple(
                        SpectralVerdict.INCONCLUSIVE,
                        "Gradual natural roll-off near ${detectedCutoffHz} Hz (no brickwall encoder cliff)",
                        0.35f
                    )
                }
            }
            detectedCutoffHz in 15_500..18_499 -> {
                if (shelfDropDb >= 10.0) {
                    Triple(
                        SpectralVerdict.STANDARD_LOSSY,
                        "Shelf near ${detectedCutoffHz} Hz (typical of MP3 128–192k / standard stream)",
                        (shelfDropDb / 26.0).toFloat().coerceIn(0.60f, 0.94f)
                    )
                } else {
                    Triple(
                        SpectralVerdict.INCONCLUSIVE,
                        "Warm/dark master with gentle roll-off near ${detectedCutoffHz} Hz",
                        0.35f
                    )
                }
            }
            detectedCutoffHz > 0 -> Triple(
                SpectralVerdict.LOW_BITRATE_LOSSY,
                "Bandwidth capped near ${detectedCutoffHz} Hz (low-bitrate or bandwidth-limited source)",
                (shelfDropDb / 24.0).toFloat().coerceIn(0.55f, 0.95f)
            )
            else -> Triple(
                SpectralVerdict.INCONCLUSIVE,
                "Signal too soft to determine spectral cutoff",
                0.15f
            )
        }

        return SpectralAnalysisReport(
            sampleRateHz = sr,
            estimatedCutoffHz = detectedCutoffHz,
            dynamicRangeDb = dynamicRangeDb,
            highBandEnergyDb = highBandDb,
            midBandEnergyDb = midBandDb,
            confidence = confidence,
            verdict = verdict,
            encoderHint = hint,
            spectrumCurveDb = curve
        )
    }
}
