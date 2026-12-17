package com.ajayrajesh.musify.audio.reconstruction

import com.ajayrajesh.musify.audio.engine.Biquad64
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Pure-Kotlin PCM Source Analyzer & Degradation Detector.
 *
 * Inspects decoded stereo PCM frames to measure:
 *  - Effective high-frequency bandwidth roll-off (detects 12–16 kHz lossy codec cutoffs)
 *  - Digital clipping ratio
 *  - Quiet-passage noise floor estimate
 *  - Dynamic crest factor (peak-to-RMS ratio)
 *  - Stereo L/R phase correlation
 *
 * Zero Android dependencies so it runs identically in JVM unit tests and on Android.
 */
class AudioDegradationAnalyzer(
    private val sampleRateHz: Int
) {
    private val midBp = Biquad64().apply { setBandPass(sampleRateHz, 1500.0, 0.85) }
    private val band10k = Biquad64().apply { setBandPass(sampleRateHz, 10_000.0, 1.8) }
    private val band14k = Biquad64().apply { setBandPass(sampleRateHz, 14_000.0, 2.0) }
    private val band17k = Biquad64().apply {
        val f = minOf(17_000.0, sampleRateHz * 0.42)
        setHighPass(sampleRateHz, f, 0.7071)
    }

    private var totalFrames: Long = 0L
    private var clippedSamples: Long = 0L
    private var sumFullSq: Double = 0.0
    private var sumMidSq: Double = 0.0
    private var sum10kSq: Double = 0.0
    private var sum14kSq: Double = 0.0
    private var sum17kSq: Double = 0.0
    private var sumLSq: Double = 0.0
    private var sumRSq: Double = 0.0
    private var sumLR: Double = 0.0
    private var maxPeak: Double = 0.0

    // Block noise-floor tracker (minimum non-silent 50 ms block RMS)
    private var blockSq: Double = 0.0
    private var blockCount: Int = 0
    private val blockSize = (sampleRateHz / 20).coerceAtLeast(256)
    private var minActiveBlockRms: Double = 1.0

    fun ingest(left: FloatArray, right: FloatArray, frameCount: Int = minOf(left.size, right.size)) {
        for (i in 0 until frameCount) {
            val l = left[i].toDouble()
            val r = right[i].toDouble()
            val mono = (l + r) * 0.5
            val absL = abs(l)
            val absR = abs(r)
            if (absL >= 0.992) clippedSamples++
            if (absR >= 0.992) clippedSamples++
            val pk = maxOf(absL, absR)
            if (pk > maxPeak) maxPeak = pk

            sumFullSq += mono * mono
            sumLSq += l * l
            sumRSq += r * r
            sumLR += l * r

            val m = midBp.processMono(mono)
            val h10 = band10k.processMono(mono)
            val h14 = band14k.processMono(mono)
            val h17 = band17k.processMono(mono)
            sumMidSq += m * m
            sum10kSq += h10 * h10
            sum14kSq += h14 * h14
            sum17kSq += h17 * h17

            blockSq += mono * mono
            if (++blockCount >= blockSize) {
                val bRms = sqrt(blockSq / blockCount.toDouble())
                if (bRms in 1e-5..minActiveBlockRms) {
                    minActiveBlockRms = bRms
                }
                blockSq = 0.0
                blockCount = 0
            }
            totalFrames++
        }
    }

    fun finish(): AudioDegradationReport {
        val n = totalFrames.coerceAtLeast(1L).toDouble()
        val rmsFull = sqrt(sumFullSq / n).coerceAtLeast(1e-7)
        val rmsMid = sqrt(sumMidSq / n).coerceAtLeast(1e-7)
        val rms10k = sqrt(sum10kSq / n)
        val rms14k = sqrt(sum14kSq / n)
        val rms17k = sqrt(sum17kSq / n)

        val ratio10k = rms10k / rmsMid
        val ratio14k = rms14k / rmsMid
        val ratio17k = rms17k / rmsMid

        // Estimate effective high-frequency cutoff from spectral shelf ratios
        val effectiveBwHz = when {
            ratio17k >= 0.035 -> minOf(20_000, sampleRateHz / 2)
            ratio14k >= 0.030 -> 16_500
            ratio10k >= 0.035 -> 13_500
            else -> 10_500
        }
        val rollOffRatio = (1.0 - (effectiveBwHz.toDouble() / 20_000.0)).coerceIn(0.0, 1.0).toFloat()
        val clipRatio = (clippedSamples.toDouble() / (n * 2.0)).toFloat().coerceIn(0f, 1f)
        val noiseDb = if (minActiveBlockRms < 0.99) {
            (20.0 * log10(minActiveBlockRms.coerceAtLeast(1e-6))).toFloat().coerceIn(-96f, -10f)
        } else -72f
        val crest = if (rmsFull > 1e-6) (maxPeak / rmsFull).toFloat().coerceIn(1f, 20f) else 4f
        val corrDen = sqrt((sumLSq * sumRSq).coerceAtLeast(1e-14))
        val corr = (sumLR / corrDen).toFloat().coerceIn(-1f, 1f)
        val rmsDb = (20.0 * log10(rmsFull)).toFloat().coerceIn(-80f, 0f)

        val severity = when {
            effectiveBwHz <= 11_500 || clipRatio > 0.008f -> DegradationSeverity.SEVERE
            effectiveBwHz <= 14_500 || clipRatio > 0.002f || (rmsDb > -8.5f && crest < 2.2f) -> DegradationSeverity.MODERATE
            effectiveBwHz <= 17_500 || clipRatio > 0.0005f -> DegradationSeverity.LIGHT
            else -> DegradationSeverity.CLEAN
        }

        val summary = buildString {
            append("${severity.label} • Est. BW ~${effectiveBwHz / 1000.0} kHz")
            if (clipRatio > 0.001f) append(" • Clipping ${(clipRatio * 100f).let { String.format("%.2f", it) }}%")
            append(" • Crest ${String.format("%.1f", crest)}")
        }

        return AudioDegradationReport(
            sampleRateHz = sampleRateHz,
            effectiveBandwidthHz = effectiveBwHz,
            highFreqRollOffRatio = rollOffRatio,
            clippingRatio = clipRatio,
            estimatedNoiseFloorDb = noiseDb,
            crestFactor = crest,
            stereoCorrelation = corr,
            rmsDb = rmsDb,
            severity = severity,
            summary = summary
        )
    }
}
