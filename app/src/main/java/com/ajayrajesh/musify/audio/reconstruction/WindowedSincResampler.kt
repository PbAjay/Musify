package com.ajayrajesh.musify.audio.reconstruction

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.sin

/**
 * Linear-Phase Kaiser-Windowed Sinc Polyphase Stereo Resampler.
 *
 * Replaces naive 2-point linear interpolation with a 32-tap Kaiser-windowed (beta = 6.5)
 * anti-aliased sinc kernel so 48 kHz -> 44.1 kHz (or 32/24/96 kHz -> 44.1 kHz) conversion
 * preserves high-frequency linearity without aliasing foldback.
 *
 * Bit-transparent pass-through when [inputSampleRateHz] == [outputSampleRateHz].
 */
class WindowedSincResampler(
    val inputSampleRateHz: Int,
    val outputSampleRateHz: Int = 44_100
) {
    private val step = inputSampleRateHz.toDouble() / outputSampleRateHz.toDouble()
    private val cutoffScale = minOf(1.0, outputSampleRateHz.toDouble() / inputSampleRateHz.toDouble()) * 0.94
    private val halfTaps = HALF_TAPS
    private val totalTaps = halfTaps * 2

    private val historyL = DoubleArray(totalTaps)
    private val historyR = DoubleArray(totalTaps)
    private var phasePos: Double = 0.0
    private var primed: Boolean = false

    fun processChunk(
        inLeft: FloatArray,
        inRight: FloatArray,
        frameCount: Int = minOf(inLeft.size, inRight.size)
    ): Pair<FloatArray, FloatArray> {
        if (frameCount <= 0) return FloatArray(0) to FloatArray(0)
        if (inputSampleRateHz == outputSampleRateHz) {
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
            phasePos = halfTaps.toDouble()
            primed = true
        }

        val maxOut = ceil(frameCount / step).toInt() + 16
        val outL = FloatArray(maxOut)
        val outR = FloatArray(maxOut)
        var outCount = 0

        val limitPos = (combinedLen - halfTaps).toDouble()
        while (phasePos < limitPos && outCount < maxOut) {
            val centerIdx = phasePos.toInt()
            val frac = phasePos - centerIdx.toDouble()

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
            outL[outCount] = (accL * invW).toFloat()
            outR[outCount] = (accR * invW).toFloat()
            outCount++
            phasePos += step
        }

        // Shift tail into overlap history and advance phase cursor cleanly for next chunk
        System.arraycopy(extL, combinedLen - totalTaps, historyL, 0, totalTaps)
        System.arraycopy(extR, combinedLen - totalTaps, historyR, 0, totalTaps)
        phasePos -= frameCount.toDouble()

        return outL.copyOf(outCount) to outR.copyOf(outCount)
    }

    fun reset() {
        historyL.fill(0.0)
        historyR.fill(0.0)
        phasePos = 0.0
        primed = false
    }

    private fun windowedSinc(x: Double, radius: Double, fc: Double): Double {
        if (x <= -radius || x >= radius) return 0.0
        val sincVal = if (kotlin.math.abs(x) < 1e-9) {
            fc
        } else {
            val pix = PI * x
            sin(pix * fc) / pix
        }
        val ratio = x / radius
        val win = besselI0(KAISER_BETA * kotlin.math.sqrt((1.0 - ratio * ratio).coerceAtLeast(0.0))) / KAISER_I0_BETA
        return sincVal * win
    }

    companion object {
        private const val HALF_TAPS = 16 // 32-tap linear-phase kernel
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
