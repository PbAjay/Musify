package com.ajayrajesh.musify.audio.reconstruction

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Linear-Phase Kaiser-Windowed Sinc Polyphase Stereo Resampler with End-of-Stream [flush].
 *
 * - Uses a 32-tap Kaiser-windowed (`beta = 6.5`) anti-aliased sinc kernel.
 * - Bit-transparent pass-through when [inputSampleRateHz] == [outputSampleRateHz].
 * - Call [flush] after the final input chunk to drain the remaining filter delay tail so
 *   total output frame count matches `round(totalInputFrames * outputSampleRateHz / inputSampleRateHz)`.
 */
class WindowedSincResampler(
    val inputSampleRateHz: Int,
    val outputSampleRateHz: Int = 44_100
) {
    init {
        require(inputSampleRateHz > 0 && outputSampleRateHz > 0) {
            "Sample rates must be positive (in=$inputSampleRateHz, out=$outputSampleRateHz)"
        }
    }

    private val step = inputSampleRateHz.toDouble() / outputSampleRateHz.toDouble()
    private val cutoffScale = minOf(1.0, outputSampleRateHz.toDouble() / inputSampleRateHz.toDouble()) * 0.94
    private val halfTaps = HALF_TAPS
    private val totalTaps = halfTaps * 2

    private val historyL = DoubleArray(totalTaps)
    private val historyR = DoubleArray(totalTaps)
    private var phasePos: Double = 0.0
    private var primed: Boolean = false

    var totalInputFrames: Long = 0L
        private set

    var totalOutputFrames: Long = 0L
        private set

    fun expectedTotalOutputFrames(): Long =
        ((totalInputFrames.toDouble() * outputSampleRateHz.toDouble()) / inputSampleRateHz.toDouble()).roundToLong()

    fun processChunk(
        inLeft: FloatArray,
        inRight: FloatArray,
        frameCount: Int = minOf(inLeft.size, inRight.size)
    ): Pair<FloatArray, FloatArray> {
        if (frameCount <= 0) return FloatArray(0) to FloatArray(0)
        totalInputFrames += frameCount.toLong()

        if (inputSampleRateHz == outputSampleRateHz) {
            totalOutputFrames += frameCount.toLong()
            return inLeft.copyOf(frameCount) to inRight.copyOf(frameCount)
        }

        val combinedLen = totalTaps + frameCount
        val extL = DoubleArray(combinedLen)
        val extR = DoubleArray(combinedLen)
        System.arraycopy(historyL, 0, extL, 0, totalTaps)
        System.arraycopy(historyR, 0, extR, 0, totalTaps)
        for (i in 0 until frameCount) {
            extL[totalTaps + i] = inLeft[i].toDouble()
            extR[totalTaps + i] = inRight[i].toDouble()
        }

        if (!primed) {
            // Start aligned to first real input sample (at index `totalTaps`)
            phasePos = totalTaps.toDouble()
            primed = true
        }

        val maxOut = ceil(frameCount / step).toInt() + 16
        val outL = FloatArray(maxOut)
        val outR = FloatArray(maxOut)
        var outCount = 0

        val limitPos = (combinedLen - halfTaps).toDouble()
        while (phasePos < limitPos && outCount < maxOut) {
            val (sL, sR) = evaluateAt(extL, extR, combinedLen, phasePos)
            outL[outCount] = sL
            outR[outCount] = sR
            outCount++
            phasePos += step
        }

        System.arraycopy(extL, combinedLen - totalTaps, historyL, 0, totalTaps)
        System.arraycopy(extR, combinedLen - totalTaps, historyR, 0, totalTaps)
        phasePos -= frameCount.toDouble()
        totalOutputFrames += outCount.toLong()

        return outL.copyOf(outCount) to outR.copyOf(outCount)
    }

    /**
     * Drains the remaining filter tail at end-of-stream so exact output frame count and
     * duration are preserved without truncating the last samples.
     */
    fun flush(): Pair<FloatArray, FloatArray> {
        if (!primed || inputSampleRateHz == outputSampleRateHz || totalInputFrames == 0L) {
            return FloatArray(0) to FloatArray(0)
        }
        val targetTotal = expectedTotalOutputFrames()
        val remainingNeeded = (targetTotal - totalOutputFrames).coerceAtLeast(0L).toInt()
        if (remainingNeeded == 0) return FloatArray(0) to FloatArray(0)

        // Pad history with `halfTaps` zeros to cleanly evaluate tail samples
        val combinedLen = totalTaps + halfTaps
        val extL = DoubleArray(combinedLen)
        val extR = DoubleArray(combinedLen)
        System.arraycopy(historyL, 0, extL, 0, totalTaps)
        System.arraycopy(historyR, 0, extR, 0, totalTaps)

        val outL = FloatArray(remainingNeeded)
        val outR = FloatArray(remainingNeeded)
        var count = 0
        while (count < remainingNeeded) {
            val (sL, sR) = evaluateAt(extL, extR, combinedLen, phasePos)
            outL[count] = sL
            outR[count] = sR
            count++
            phasePos += step
        }
        totalOutputFrames += count.toLong()
        primed = false
        return outL to outR
    }

    private fun evaluateAt(
        extL: DoubleArray,
        extR: DoubleArray,
        combinedLen: Int,
        pos: Double
    ): Pair<Float, Float> {
        val centerIdx = pos.toInt()
        val frac = pos - centerIdx.toDouble()
        var accL = 0.0
        var accR = 0.0
        var weightSum = 0.0

        for (k in -halfTaps + 1..halfTaps) {
            val idx = centerIdx + k
            if (idx in 0 until combinedLen) {
                val dist = k.toDouble() - frac
                val w = windowedSinc(dist, halfTaps.toDouble(), cutoffScale)
                accL += extL[idx] * w
                accR += extR[idx] * w
                weightSum += w
            }
        }
        val invW = if (weightSum > 1e-9) 1.0 / weightSum else 1.0
        return (accL * invW).toFloat() to (accR * invW).toFloat()
    }

    fun reset() {
        historyL.fill(0.0)
        historyR.fill(0.0)
        phasePos = 0.0
        primed = false
        totalInputFrames = 0L
        totalOutputFrames = 0L
    }

    private fun windowedSinc(x: Double, radius: Double, fc: Double): Double {
        if (x <= -radius || x >= radius) return 0.0
        val sincVal = if (abs(x) < 1e-9) {
            fc
        } else {
            val pix = PI * x
            sin(pix * fc) / pix
        }
        val ratio = x / radius
        val win = besselI0(KAISER_BETA * sqrt((1.0 - ratio * ratio).coerceAtLeast(0.0))) / KAISER_I0_BETA
        return sincVal * win
    }

    companion object {
        private const val HALF_TAPS = 16
        private const val KAISER_BETA = 6.5
        private val KAISER_I0_BETA = besselI0(KAISER_BETA)

        private fun besselI0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            val halfX = x * 0.5
            for (k in 1..20) {
                term *= (halfX / k.toDouble())
                val sq = term * term
                sum += sq
                if (sq < 1e-14 * sum) break
            }
            return sum
        }
    }
}
