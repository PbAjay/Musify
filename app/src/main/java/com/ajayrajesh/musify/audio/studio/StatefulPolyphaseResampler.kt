package com.ajayrajesh.musify.audio.studio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Clean-room 64-tap Stateful Polyphase Windowed-Sinc Audio Resampler.
 *
 * - Converts between rational sample rates (e.g. `44.1 kHz <-> 48 kHz` -> exact ratio `160/147`)
 *   using a Kaiser-windowed sinc polyphase FIR bank (`beta = 7.5`, >75 dB stopband rejection).
 * - Preserves filter tail history across chunk boundaries so streaming chunks never crackle
 *   or pop at buffer edges.
 */
class StatefulPolyphaseResampler(
    val inputRateHz: Int,
    val outputRateHz: Int,
    val channels: Int = 2,
    private val tapsPerPhase: Int = DEFAULT_TAPS,
    private val kaiserBeta: Double = DEFAULT_KAISER_BETA
) {
    init {
        require(inputRateHz in 8_000..192_000) { "Unsupported inputRateHz: $inputRateHz" }
        require(outputRateHz in 8_000..192_000) { "Unsupported outputRateHz: $outputRateHz" }
        require(channels in 1..2) { "Unsupported channel count: $channels" }
        require(tapsPerPhase >= 8 && tapsPerPhase % 2 == 0) { "tapsPerPhase must be even and >= 8" }
    }

    val upFactor: Int
    val downFactor: Int
    private val isPassthrough: Boolean = (inputRateHz == outputRateHz)

    // Polyphase table: phase p in [0, upFactor) has `tapsPerPhase` normalized coefficients.
    private val phaseTaps: FloatArray

    // Persistent interleaved input history (kept across chunk boundaries).
    private var history: FloatArray
    private var historyFrames: Int = 0
    private var nextInputFrame: Int = 0
    private var phase: Int = 0

    init {
        val g = gcd(inputRateHz, outputRateHz)
        upFactor = outputRateHz / g
        downFactor = inputRateHz / g
        phaseTaps = if (isPassthrough) FloatArray(0) else buildPolyphaseTable(upFactor, downFactor, tapsPerPhase, kaiserBeta)
        val initialTail = tapsPerPhase - 1
        history = FloatArray(initialTail * channels)
        historyFrames = initialTail
        nextInputFrame = 0
        phase = 0
    }

    fun reset() {
        val initialTail = tapsPerPhase - 1
        history = FloatArray(initialTail * channels)
        historyFrames = initialTail
        nextInputFrame = 0
        phase = 0
    }

    /**
     * Resamples an interleaved PCM float chunk (`inputFrames * channels` floats) while preserving
     * exact phase and FIR tail state into the next call.
     */
    fun processChunk(input: FloatArray): FloatArray {
        if (input.isEmpty()) return FloatArray(0)
        if (isPassthrough) return input.copyOf()

        val inFrames = input.size / channels
        if (inFrames <= 0) return FloatArray(0)

        val totalFrames = historyFrames + inFrames
        val neededFloats = totalFrames * channels
        if (history.size < neededFloats) {
            history = history.copyOf(maxOf(neededFloats, history.size * 2))
        }
        input.copyInto(history, destinationOffset = historyFrames * channels, startIndex = 0, endIndex = inFrames * channels)
        historyFrames = totalFrames

        val maxStartFrame = historyFrames - tapsPerPhase
        if (maxStartFrame < nextInputFrame) {
            return FloatArray(0)
        }

        // Compute exact number of output frames producible from available input history.
        val estOutFrames = (((maxStartFrame - nextInputFrame).toLong() * upFactor + (upFactor - 1 - phase)) / downFactor + 1L)
            .toInt()
            .coerceAtLeast(1)
        val output = FloatArray(estOutFrames * channels)
        var outFramesWritten = 0

        while (nextInputFrame <= maxStartFrame) {
            if (outFramesWritten >= estOutFrames) break
            val tapOffset = phase * tapsPerPhase
            if (channels == 2) {
                var sumL = 0.0
                var sumR = 0.0
                val baseFrame = nextInputFrame
                for (t in 0 until tapsPerPhase) {
                    val h = phaseTaps[tapOffset + t].toDouble()
                    val idx = (baseFrame + t) * 2
                    val sL = history[idx].toDouble()
                    val sR = history[idx + 1].toDouble()
                    if (sL.isFinite()) sumL += sL * h
                    if (sR.isFinite()) sumR += sR * h
                }
                val outIdx = outFramesWritten * 2
                output[outIdx] = sumL.coerceIn(-1.0, 1.0).toFloat()
                output[outIdx + 1] = sumR.coerceIn(-1.0, 1.0).toFloat()
            } else {
                var sum = 0.0
                val baseFrame = nextInputFrame
                for (t in 0 until tapsPerPhase) {
                    val h = phaseTaps[tapOffset + t].toDouble()
                    val s = history[baseFrame + t].toDouble()
                    if (s.isFinite()) sum += s * h
                }
                output[outFramesWritten] = sum.coerceIn(-1.0, 1.0).toFloat()
            }
            outFramesWritten++

            val totalPhase = phase + downFactor
            nextInputFrame += totalPhase / upFactor
            phase = totalPhase % upFactor
        }

        // Slide remaining unread tail back to the start of `history`.
        val keepStart = nextInputFrame.coerceAtMost(historyFrames)
        val remainingFrames = historyFrames - keepStart
        if (keepStart > 0 && remainingFrames > 0) {
            history.copyInto(
                destination = history,
                destinationOffset = 0,
                startIndex = keepStart * channels,
                endIndex = historyFrames * channels
            )
        }
        historyFrames = remainingFrames
        nextInputFrame -= keepStart

        return if (outFramesWritten * channels == output.size) {
            output
        } else {
            output.copyOf(outFramesWritten * channels)
        }
    }

    companion object {
        const val DEFAULT_TAPS = 64
        const val DEFAULT_KAISER_BETA = 7.5

        private fun gcd(a: Int, b: Int): Int {
            var x = abs(a)
            var y = abs(b)
            while (y != 0) {
                val r = x % y
                x = y
                y = r
            }
            return x.coerceAtLeast(1)
        }

        private fun besselI0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            val halfX = x * 0.5
            var k = 1
            while (k <= 28) {
                term *= (halfX / k.toDouble()) * (halfX / k.toDouble())
                sum += term
                if (term < sum * 1e-12) break
                k++
            }
            return sum
        }

        private fun buildPolyphaseTable(up: Int, down: Int, taps: Int, beta: Double): FloatArray {
            val table = FloatArray(up * taps)
            // Cutoff relative to input sample rate (<= 0.45 of min(in, out) Nyquist to avoid aliasing).
            val cutoff = 0.45 * min(1.0, up.toDouble() / down.toDouble())
            val invI0Beta = 1.0 / besselI0(beta)
            val halfSpan = taps * 0.5

            for (p in 0 until up) {
                val frac = p.toDouble() / up.toDouble()
                var sum = 0.0
                val row = DoubleArray(taps)
                for (t in 0 until taps) {
                    // Distance from filter center in input sample units.
                    val x = (t - (halfSpan - 1.0)) - frac
                    val sinc = if (abs(x) < 1e-9) {
                        2.0 * cutoff
                    } else {
                        sin(2.0 * PI * cutoff * x) / (PI * x)
                    }
                    val normPos = (x / halfSpan).coerceIn(-1.0, 1.0)
                    val window = besselI0(beta * sqrt((1.0 - normPos * normPos).coerceAtLeast(0.0))) * invI0Beta
                    val coeff = sinc * window
                    row[t] = coeff
                    sum += coeff
                }
                val norm = if (abs(sum) > 1e-12) 1.0 / sum else 1.0
                val base = p * taps
                for (t in 0 until taps) {
                    table[base + t] = (row[t] * norm).toFloat()
                }
            }
            return table
        }
    }
}
