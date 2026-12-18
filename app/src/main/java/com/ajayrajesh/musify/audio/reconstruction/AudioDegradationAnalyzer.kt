package com.ajayrajesh.musify.audio.reconstruction

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin Stereo-Aware STFT (2048-point Radix-2 Hann-Windowed FFT) Audio Source Analyzer
 * & Degradation Detector.
 *
 * Runs independent Left and Right channel STFTs so wide or out-of-phase stereo material
 * NEVER suffers mono-sum phase cancellation when estimating acoustic bandwidth.
 * Separates quiet tonal musical passages from broadband background noise via Wiener spectral flatness.
 */
class AudioDegradationAnalyzer(
    private val sampleRateHz: Int
) {
    private val halfBins = FFT_SIZE / 2
    private val hannWindow = DoubleArray(FFT_SIZE) { i ->
        0.5 * (1.0 - cos(2.0 * PI * i.toDouble() / (FFT_SIZE - 1).toDouble()))
    }
    private val ringL = DoubleArray(FFT_SIZE)
    private val ringR = DoubleArray(FFT_SIZE)
    private var stftFill: Int = 0
    private val fftRe = DoubleArray(FFT_SIZE)
    private val fftIm = DoubleArray(FFT_SIZE)
    private val framePowL = DoubleArray(halfBins + 1)
    private val framePowR = DoubleArray(halfBins + 1)

    private val avgPowerSpecL = DoubleArray(halfBins + 1)
    private val avgPowerSpecR = DoubleArray(halfBins + 1)
    private var stftFrameCount: Long = 0L
    private var sumFlatness: Double = 0.0
    private var sumSpectralHoleRatio: Double = 0.0
    private var minNoiseBlockRms: Double = Double.MAX_VALUE
    private var noiseBlockCount: Int = 0

    private var totalFrames: Long = 0L
    private var clippedSamples: Long = 0L
    private var consecutiveClipRuns: Int = 0
    private var currentClipRunL: Int = 0
    private var currentClipRunR: Int = 0

    private var sumStereoEnergy: Double = 0.0
    private var sumLSq: Double = 0.0
    private var sumRSq: Double = 0.0
    private var sumLR: Double = 0.0
    private var maxPeak: Double = 0.0

    fun ingest(left: FloatArray, right: FloatArray, frameCount: Int = minOf(left.size, right.size)) {
        for (i in 0 until frameCount) {
            val l = left[i].toDouble()
            val r = right[i].toDouble()
            val absL = abs(l)
            val absR = abs(r)

            if (absL >= CLIP_THRESHOLD) {
                clippedSamples++
                currentClipRunL++
                if (currentClipRunL == 3) consecutiveClipRuns++
            } else {
                currentClipRunL = 0
            }
            if (absR >= CLIP_THRESHOLD) {
                clippedSamples++
                currentClipRunR++
                if (currentClipRunR == 3) consecutiveClipRuns++
            } else {
                currentClipRunR = 0
            }

            val pk = maxOf(absL, absR)
            if (pk > maxPeak) maxPeak = pk

            // Stereo-aware energy (never cancels to 0 when L == -R!)
            sumStereoEnergy += (l * l + r * r) * 0.5
            sumLSq += l * l
            sumRSq += r * r
            sumLR += l * r

            ringL[stftFill] = l
            ringR[stftFill] = r
            stftFill++
            if (stftFill == FFT_SIZE) {
                analyzeStereoStftFrame()
                System.arraycopy(ringL, HOP_SIZE, ringL, 0, FFT_SIZE - HOP_SIZE)
                System.arraycopy(ringR, HOP_SIZE, ringR, 0, FFT_SIZE - HOP_SIZE)
                stftFill = FFT_SIZE - HOP_SIZE
            }
            totalFrames++
        }
    }

    private fun computeChannelPower(ring: DoubleArray, outPow: DoubleArray): Double {
        var sq = 0.0
        for (i in 0 until FFT_SIZE) {
            val s = ring[i]
            sq += s * s
            fftRe[i] = s * hannWindow[i]
            fftIm[i] = 0.0
        }
        val rms = sqrt(sq / FFT_SIZE.toDouble())
        if (rms < 1e-6) {
            outPow.fill(0.0)
            return rms
        }
        fftRadix2(fftRe, fftIm)
        for (k in 0..halfBins) {
            outPow[k] = fftRe[k] * fftRe[k] + fftIm[k] * fftIm[k]
        }
        return rms
    }

    private fun analyzeStereoStftFrame() {
        val rmsL = computeChannelPower(ringL, framePowL)
        val rmsR = computeChannelPower(ringR, framePowR)
        val blockRms = sqrt((rmsL * rmsL + rmsR * rmsR) * 0.5)
        if (blockRms < 1e-6) return

        var logSum = 0.0
        var arithSum = 0.0
        val loBin = ((200.0 * FFT_SIZE) / sampleRateHz).toInt().coerceIn(1, halfBins)
        val hiBin = ((14_000.0 * FFT_SIZE) / sampleRateHz).toInt().coerceIn(loBin, halfBins)
        val bandBins = (hiBin - loBin + 1).coerceAtLeast(1)

        var upperTotal = 0
        var upperHoles = 0
        val upperLo = ((6_000.0 * FFT_SIZE) / sampleRateHz).toInt().coerceIn(1, halfBins)
        val upperHi = ((14_000.0 * FFT_SIZE) / sampleRateHz).toInt().coerceIn(upperLo, halfBins)

        var framePeakPow = 1e-18
        for (k in 0..halfBins) {
            val pL = framePowL[k]
            val pR = framePowR[k]
            avgPowerSpecL[k] += pL
            avgPowerSpecR[k] += pR
            // Per-bin stereo envelope (immune to L/R out-of-phase cancellation!)
            val pMax = maxOf(pL, pR)
            if (pMax > framePeakPow) framePeakPow = pMax
            if (k in loBin..hiBin) {
                val safeP = pMax.coerceAtLeast(1e-18)
                logSum += ln(safeP)
                arithSum += safeP
            }
        }

        val holeThresh = framePeakPow * 1e-7
        for (k in upperLo..upperHi) {
            val pMax = maxOf(framePowL[k], framePowR[k])
            upperTotal++
            if (pMax < holeThresh) upperHoles++
        }

        val geoMean = exp(logSum / bandBins.toDouble())
        val arithMean = (arithSum / bandBins.toDouble()).coerceAtLeast(1e-18)
        val flatness = (geoMean / arithMean).coerceIn(0.0, 1.0)
        sumFlatness += flatness
        sumSpectralHoleRatio += if (upperTotal > 0) upperHoles.toDouble() / upperTotal.toDouble() else 0.0

        // Only count spectrally flat blocks (flatness >= 0.25) as background noise floor
        if (flatness >= 0.25 && blockRms < minNoiseBlockRms) {
            minNoiseBlockRms = blockRms
            noiseBlockCount++
        }
        stftFrameCount++
    }

    private fun estimateBandwidthForSpectrum(spec: DoubleArray): Int {
        val binHz = sampleRateHz.toDouble() / FFT_SIZE.toDouble()
        val coreLo = (300.0 / binHz).toInt().coerceIn(1, halfBins)
        val coreHi = (4_000.0 / binHz).toInt().coerceIn(coreLo, halfBins)
        var coreSum = 0.0
        for (k in coreLo..coreHi) coreSum += spec[k]
        val coreMean = (coreSum / (coreHi - coreLo + 1).coerceAtLeast(1)).coerceAtLeast(1e-16)

        val subBandBins = (500.0 / binHz).toInt().coerceAtLeast(4)
        val minScanBin = (4_000.0 / binHz).toInt().coerceIn(subBandBins, halfBins)
        var topBin = halfBins
        while (topBin >= minScanBin) {
            val lo = (topBin - subBandBins).coerceAtLeast(1)
            var sum = 0.0
            for (k in lo..topBin) sum += spec[k]
            val meanPow = sum / (topBin - lo + 1).toDouble()
            if (meanPow >= coreMean * 1e-4) {
                return (topBin * binHz).toInt().coerceIn(4_000, sampleRateHz / 2)
            }
            topBin -= (subBandBins / 2).coerceAtLeast(1)
        }
        return 8_000
    }

    fun finish(): AudioDegradationReport {
        val n = totalFrames.coerceAtLeast(1L).toDouble()
        val rmsFull = sqrt(sumStereoEnergy / n).coerceAtLeast(1e-7)
        val rmsDb = (20.0 * log10(rmsFull)).toFloat().coerceIn(-80f, 0f)
        val crest = if (rmsFull > 1e-6) (maxPeak / rmsFull).toFloat().coerceIn(1f, 20f) else 4f
        val corrDen = sqrt((sumLSq * sumRSq).coerceAtLeast(1e-14))
        val corr = (sumLR / corrDen).toFloat().coerceIn(-1f, 1f)
        val clipRatio = (clippedSamples.toDouble() / (n * 2.0)).toFloat().coerceIn(0f, 1f)

        val frames = stftFrameCount.coerceAtLeast(1L).toDouble()
        for (k in 0..halfBins) {
            avgPowerSpecL[k] /= frames
            avgPowerSpecR[k] /= frames
        }

        val bwL = estimateBandwidthForSpectrum(avgPowerSpecL)
        val bwR = estimateBandwidthForSpectrum(avgPowerSpecR)
        val effectiveBwHz = maxOf(bwL, bwR)

        val rollOffRatio = (1.0 - (effectiveBwHz.toDouble() / 20_000.0)).coerceIn(0.0, 1.0).toFloat()
        val meanFlatness = (sumFlatness / frames).toFloat().coerceIn(0f, 1f)
        val artifactIndex = (sumSpectralHoleRatio / frames).toFloat().coerceIn(0f, 1f)
        val noiseDb = if (noiseBlockCount > 0 && minNoiseBlockRms < 1.0) {
            (20.0 * log10(minNoiseBlockRms.coerceAtLeast(1e-6))).toFloat().coerceIn(-96f, -15f)
        } else {
            -78f
        }

        val severity = when {
            effectiveBwHz <= 12_000 || clipRatio > 0.008f || consecutiveClipRuns >= 25 -> DegradationSeverity.SEVERE
            effectiveBwHz <= 15_000 || clipRatio > 0.002f || (rmsDb > -8.5f && crest < 2.2f) -> DegradationSeverity.MODERATE
            effectiveBwHz <= 17_500 || clipRatio > 0.0005f -> DegradationSeverity.LIGHT
            else -> DegradationSeverity.CLEAN
        }

        val summary = buildString {
            append("${severity.label} • Stereo Acoustic BW ~${String.format(Locale.US, "%.1f", effectiveBwHz / 1000.0)} kHz")
            if (clipRatio > 0.001f) append(" • Clips ${String.format(Locale.US, "%.2f", clipRatio * 100f)}%")
            append(" • Noise ${String.format(Locale.US, "%.0f", noiseDb)} dB • Crest ${String.format(Locale.US, "%.1f", crest)}")
        }

        return AudioDegradationReport(
            sampleRateHz = sampleRateHz,
            effectiveBandwidthHz = effectiveBwHz,
            leftBandwidthHz = bwL,
            rightBandwidthHz = bwR,
            highFreqRollOffRatio = rollOffRatio,
            clippingRatio = clipRatio,
            consecutiveClipRuns = consecutiveClipRuns,
            estimatedNoiseFloorDb = noiseDb,
            spectralFlatness = meanFlatness,
            spectralArtifactIndex = artifactIndex,
            crestFactor = crest,
            stereoCorrelation = corr,
            rmsDb = rmsDb,
            severity = severity,
            summary = summary
        )
    }

    private fun fftRadix2(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len.toDouble()
            val wLenRe = cos(ang)
            val wLenIm = sin(ang)
            val half = len shr 1
            var i = 0
            while (i < n) {
                var wRe = 1.0
                var wIm = 0.0
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nxtRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nxtRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    private companion object {
        const val FFT_SIZE = 2048
        const val HOP_SIZE = 1024
        const val CLIP_THRESHOLD = 0.992
    }
}
