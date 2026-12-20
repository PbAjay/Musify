package com.ajayrajesh.musify.audio.studio

import com.ajayrajesh.musify.audio.engine.Biquad64
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Clean-room Spotify Pedalboard-inspired Modular Studio FX Chain + Levyra Night Listening Mode
 * + Nuclear Exponential Fetch Backoff for Musify v1.7.0.
 *
 * - Runs in 64-bit floating-point with pre-allocated delay buffers (0 allocations on audio thread)
 *   and 0% idle CPU when all FX toggles are off.
 * - Includes:
 *   1. **Noise Gate** (`NoiseGate.h` concept): smooth attack/release envelope attenuator.
 *   2. **Warm Soft-Clipper / Tube Saturation** (`Clipping.h` concept): smooth `tanh` harmonic warmth.
 *   3. **Stereo Chorus** (`Chorus.h` concept): quadrature LFO modulated short stereo delay lines.
 *   4. **Night Listening Mode** (Levyra `NightListeningCard` concept): gentle low-ceiling dynamics
 *      compression + warm 6.5 kHz high-shelf roll-off for fatigue-free late-night playback.
 */
class PedalboardStudioFxChain {
    private var sampleRate: Int = 48_000
    private val nightWarmShelf = Biquad64()

    @Volatile var nightListeningEnabled: Boolean = false
    @Volatile var noiseGateEnabled: Boolean = false
    @Volatile var tubeWarmthAmount: Float = 0f   // 0..1
    @Volatile var stereoChorusMix: Float = 0f    // 0..1

    // Noise gate envelope state
    private var gateEnv: Double = 0.0
    private var gateGain: Double = 1.0

    // Night mode soft dynamic leveler state
    private var nightEnv: Double = 0.0

    // Pre-allocated stereo chorus delay lines (max ~40 ms at 48 kHz = 2048 samples)
    private val delayMask = 2047
    private val delayL = DoubleArray(delayMask + 1)
    private val delayR = DoubleArray(delayMask + 1)
    private var delayWritePos: Int = 0
    private var lfoPhase: Double = 0.0

    fun configure(sampleRateHz: Int) {
        sampleRate = sampleRateHz.coerceIn(8_000, 192_000)
        nightWarmShelf.setHighShelf(sampleRate, freqHz = 6_200.0, gainDb = -3.6, slope = 0.75)
        reset()
    }

    fun isAnyEffectActive(): Boolean =
        nightListeningEnabled || noiseGateEnabled || tubeWarmthAmount > 0.01f || stereoChorusMix > 0.01f

    fun processFrame(frame: DoubleArray) {
        if (!isAnyEffectActive()) return
        var l = if (frame[0].isFinite()) frame[0] else 0.0
        var r = if (frame[1].isFinite()) frame[1] else 0.0

        // 1. Noise Gate (threshold ~ -52 dBFS = 0.0025 linear)
        if (noiseGateEnabled) {
            val peak = maxOf(abs(l), abs(r))
            val envCoef = if (peak > gateEnv) 0.15 else 0.002
            gateEnv += (peak - gateEnv) * envCoef
            val targetGate = if (gateEnv >= 0.0025) 1.0 else (gateEnv / 0.0025).coerceIn(0.0, 1.0)
            gateGain += (targetGate - gateGain) * 0.01
            l *= gateGain
            r *= gateGain
        }

        // 2. Warm Tube Soft-Clipper (`tanh` saturation)
        val warmth = tubeWarmthAmount.coerceIn(0f, 1f).toDouble()
        if (warmth > 0.01) {
            val drive = 1.0 + warmth * 2.2
            val norm = 1.0 / tanh(drive)
            val satL = tanh(l * drive) * norm
            val satR = tanh(r * drive) * norm
            l = l + (satL - l) * warmth
            r = r + (satR - r) * warmth
        }

        // 3. Stereo Chorus (dual quadrature LFO modulated short delay)
        val chorus = stereoChorusMix.coerceIn(0f, 0.75f).toDouble()
        if (chorus > 0.01) {
            delayL[delayWritePos] = l
            delayR[delayWritePos] = r
            val lfoStep = (2.0 * PI * 0.65) / sampleRate.toDouble()
            lfoPhase += lfoStep
            if (lfoPhase > 2.0 * PI) lfoPhase -= 2.0 * PI

            val baseDelaySamples = (sampleRate * 0.012).coerceAtMost(900.0)
            val depthSamples = (sampleRate * 0.0035).coerceAtMost(240.0)
            val tapL = readLinear(delayL, baseDelaySamples + sin(lfoPhase) * depthSamples)
            val tapR = readLinear(delayR, baseDelaySamples + sin(lfoPhase + PI * 0.5) * depthSamples)
            delayWritePos = (delayWritePos + 1) and delayMask

            l = l * (1.0 - chorus * 0.45) + tapL * chorus * 0.55
            r = r * (1.0 - chorus * 0.45) + tapR * chorus * 0.55
        }

        // 4. Levyra Night Listening Mode (warm shelf + gentle soft-knee bedtime ceiling at -8 dBFS)
        if (nightListeningEnabled) {
            l = nightWarmShelf.processL(l)
            r = nightWarmShelf.processR(r)
            val peak = maxOf(abs(l), abs(r))
            val atk = 1.0 - exp(-1.0 / (0.008 * sampleRate))
            val rel = 1.0 - exp(-1.0 / (0.180 * sampleRate))
            nightEnv += (peak - nightEnv) * if (peak > nightEnv) atk else rel
            val ceiling = 0.42
            val level = maxOf(nightEnv, peak)
            val gain = if (level > ceiling) {
                (ceiling + (level - ceiling) * 0.25) / level.coerceAtLeast(1e-9)
            } else {
                0.85
            }
            l *= gain
            r *= gain
        }

        frame[0] = if (l.isFinite()) l.coerceIn(-1.0, 1.0) else 0.0
        frame[1] = if (r.isFinite()) r.coerceIn(-1.0, 1.0) else 0.0
    }

    private fun readLinear(buf: DoubleArray, delaySamples: Double): Double {
        val d = delaySamples.coerceIn(1.0, (delayMask - 2).toDouble())
        val intPart = d.toInt()
        val frac = d - intPart
        val idx0 = (delayWritePos - intPart) and delayMask
        val idx1 = (idx0 - 1) and delayMask
        return buf[idx0] * (1.0 - frac) + buf[idx1] * frac
    }

    fun reset() {
        nightWarmShelf.reset()
        gateEnv = 0.0
        gateGain = 1.0
        nightEnv = 0.0
        delayL.fill(0.0)
        delayR.fill(0.0)
        delayWritePos = 0
        lfoPhase = 0.0
    }
}

/**
 * Clean-room Exponential Fetch Backoff Controller (inspired by Nuclear's `FetchBackoff.ts`).
 */
class ExponentialFetchBackoff(
    private val baseDelayMs: Long = 500L,
    private val maxDelayMs: Long = 16_000L,
    private val maxRetries: Int = 5
) {
    private var retries = 0

    fun canRetry(): Boolean = retries < maxRetries

    fun nextDelayMs(): Long {
        if (retries >= maxRetries) return maxDelayMs
        val raw = (baseDelayMs * 2.0.pow(retries.toDouble())).toLong()
        retries++
        return raw.coerceIn(baseDelayMs, maxDelayMs)
    }

    fun reset() {
        retries = 0
    }
}
