package com.ajayrajesh.musify.audio.studio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Clean-room Procedural HRTF Binaural + Bauer `bs2b`-style Headphone Crossfeed Engine.
 *
 * - Models natural interaural time difference (ITD) via Woodworth's spherical-head formula
 *   `ITD = (r / c) * (|theta| + sin(|theta|))` and frequency-dependent head-shadow ILD via
 *   one-pole acoustic diffraction low-pass filtering on the cross-ear path.
 * - Eliminates "inside-the-head" headphone fatigue by simulating studio monitors placed at
 *   virtual azimuth angles (`±30°` by default), with selectable `LOW` / `MEDIUM` / `HIGH`
 *   Bauer-style presets and stereo width control.
 * - Zero allocations in `processFrame()`, full `isFinite()` guards on every state variable.
 */
enum class CrossfeedLevel(
    val label: String,
    val cutoffHz: Double,
    val crossGainDb: Double,
    val delayMs: Double
) {
    OFF("Off", 0.0, -96.0, 0.0),
    LOW("Gentle (Studio)", 500.0, -6.0, 0.20),
    MEDIUM("Balanced (bs2b)", 700.0, -4.5, 0.30),
    HIGH("Warm (Close Monitor)", 1000.0, -3.0, 0.40)
}

class BinauralCrossfeedEngine {

    private var sampleRate: Int = 48_000
    private var level: CrossfeedLevel = CrossfeedLevel.OFF
    private var binauralVirtualMonitors: Boolean = false
    private var stereoWidth: Double = 1.0
    private var speakerAzimuthDeg: Double = 30.0

    // Circular delay lines for ITD / crossfeed delay (max ~2 ms @ 192 kHz = 384 samples -> 512 safe).
    private var delayBufL = DoubleArray(512)
    private var delayBufR = DoubleArray(512)
    private var writePos: Int = 0
    private var delaySamples: Double = 14.4

    // Acoustic head-shadow one-pole filters for cross-ear feed and direct-ear compensation.
    private var lpCrossL: Double = 0.0
    private var lpCrossR: Double = 0.0
    private var lpDirectL: Double = 0.0
    private var lpDirectR: Double = 0.0

    private var crossAlpha: Double = 0.1
    private var crossGain: Double = 0.0
    private var directGain: Double = 1.0
    private var directHighShelfBoost: Double = 0.0

    init {
        configure(48_000)
    }

    fun configure(newSampleRate: Int) {
        sampleRate = newSampleRate.coerceIn(8_000, 192_000)
        val needed = ((sampleRate * 0.004).toInt() + 16).coerceAtLeast(128)
        if (delayBufL.size < needed || delayBufR.size < needed) {
            // Reset writePos first and allocate matching sizes so processFrame never reads out of bounds.
            writePos = 0
            val newL = DoubleArray(needed)
            val newR = DoubleArray(needed)
            delayBufL = newL
            delayBufR = newR
        }
        recomputeParameters()
        reset()
    }

    fun updateSettings(
        crossfeedLevel: CrossfeedLevel = level,
        binauralEnabled: Boolean = binauralVirtualMonitors,
        width: Double = stereoWidth,
        azimuthDeg: Double = speakerAzimuthDeg
    ) {
        level = crossfeedLevel
        binauralVirtualMonitors = binauralEnabled
        stereoWidth = width.takeIf { it.isFinite() }?.coerceIn(0.0, 1.6) ?: 1.0
        speakerAzimuthDeg = azimuthDeg.takeIf { it.isFinite() }?.coerceIn(10.0, 75.0) ?: 30.0
        recomputeParameters()
    }

    fun isActive(): Boolean =
        level != CrossfeedLevel.OFF || binauralVirtualMonitors || abs(stereoWidth - 1.0) > 0.01

    fun currentLevel(): CrossfeedLevel = level

    fun reset() {
        delayBufL.fill(0.0)
        delayBufR.fill(0.0)
        writePos = 0
        lpCrossL = 0.0
        lpCrossR = 0.0
        lpDirectL = 0.0
        lpDirectR = 0.0
    }

    /** Processes one stereo frame in-place (`frame[0]` = L, `frame[1]` = R). */
    fun processFrame(frame: DoubleArray) {
        if (frame.size < 2 || !isActive()) return
        var l = if (frame[0].isFinite()) frame[0] else 0.0
        var r = if (frame[1].isFinite()) frame[1] else 0.0

        // 1. Mid/Side stereo width adjustment (energy-safe).
        if (abs(stereoWidth - 1.0) > 0.01) {
            val mid = (l + r) * 0.5
            val side = (l - r) * 0.5 * stereoWidth
            l = mid + side
            r = mid - side
        }

        if (level == CrossfeedLevel.OFF && !binauralVirtualMonitors) {
            frame[0] = l
            frame[1] = r
            return
        }

        // 2. Write direct samples into circular ITD buffer using local snapshots.
        val bufL = delayBufL
        val bufR = delayBufR
        val size = minOf(bufL.size, bufR.size)
        if (size <= 0) return
        if (writePos >= size) writePos = 0
        bufL[writePos] = l
        bufR[writePos] = r

        val delayedL = readFractional(bufL, writePos, delaySamples, size)
        val delayedR = readFractional(bufR, writePos, delaySamples, size)

        writePos++
        if (writePos >= size) writePos = 0

        // 3. Apply head-shadow acoustic diffraction low-pass to contralateral ear feed.
        lpCrossL += (delayedL - lpCrossL) * crossAlpha
        lpCrossR += (delayedR - lpCrossR) * crossAlpha
        if (!lpCrossL.isFinite()) lpCrossL = 0.0
        if (!lpCrossR.isFinite()) lpCrossR = 0.0

        // 4. Subtle high-frequency compensation on direct path to preserve tonal brightness.
        lpDirectL += (l - lpDirectL) * crossAlpha
        lpDirectR += (r - lpDirectR) * crossAlpha
        if (!lpDirectL.isFinite()) lpDirectL = 0.0
        if (!lpDirectR.isFinite()) lpDirectR = 0.0

        val directL = l + (l - lpDirectL) * directHighShelfBoost
        val directR = r + (r - lpDirectR) * directHighShelfBoost

        val outL = directL * directGain + lpCrossR * crossGain
        val outR = directR * directGain + lpCrossL * crossGain

        frame[0] = if (outL.isFinite()) outL else l
        frame[1] = if (outR.isFinite()) outR else r
    }

    private fun readFractional(buf: DoubleArray, head: Int, delay: Double, size: Int): Double {
        val d = delay.coerceIn(0.0, (size - 2).toDouble())
        val intPart = d.toInt()
        val frac = d - intPart
        var i0 = head - intPart
        if (i0 < 0) i0 += size
        var i1 = i0 - 1
        if (i1 < 0) i1 += size
        return buf[i0] + (buf[i1] - buf[i0]) * frac
    }

    private fun recomputeParameters() {
        val effLevel = if (level != CrossfeedLevel.OFF) level else CrossfeedLevel.MEDIUM
        val azimuthRad = speakerAzimuthDeg * (PI / 180.0)
        val delaySec = if (binauralVirtualMonitors) {
            calculateWoodworthItdSeconds(azimuthRad)
        } else {
            effLevel.delayMs / 1000.0
        }
        delaySamples = (delaySec * sampleRate.toDouble()).coerceIn(1.0, (delayBufL.size - 2).toDouble())

        // Cutoff accounts for head-shadow diffraction when virtual monitors are active.
        val cutoff = if (binauralVirtualMonitors) {
            (1_200.0 - 450.0 * sin(azimuthRad)).coerceIn(500.0, 1_400.0)
        } else {
            effLevel.cutoffHz.coerceIn(300.0, 2_000.0)
        }
        crossAlpha = (1.0 - exp(-2.0 * PI * cutoff / sampleRate.toDouble())).coerceIn(0.001, 0.99)

        val shadowFactor = if (binauralVirtualMonitors) calculateHeadShadowGain(cutoff, azimuthRad) else 1.0
        val rawCross = 10.0.pow(effLevel.crossGainDb / 20.0) * shadowFactor
        crossGain = rawCross.coerceIn(0.0, 0.72)
        // Normalize low-frequency sum so enabling crossfeed doesn't inflate mono bass loudness.
        directGain = (1.0 / (1.0 + crossGain * 0.45)).coerceIn(0.65, 1.0)
        directHighShelfBoost = (crossGain * 0.22).coerceIn(0.0, 0.16)
    }

    companion object {
        private const val HEAD_RADIUS_METERS = 0.0875
        private const val SPEED_OF_SOUND_MPS = 343.0

        /**
         * Woodworth spherical-head interaural time difference (seconds) for an azimuth in radians
         * (`0` = dead center front, `+PI/2` = directly right).
         */
        fun calculateWoodworthItdSeconds(azimuthRad: Double): Double {
            if (!azimuthRad.isFinite()) return 0.0
            val absAz = abs(azimuthRad).coerceIn(0.0, PI)
            val coeff = HEAD_RADIUS_METERS / SPEED_OF_SOUND_MPS
            return if (absAz <= PI * 0.5) {
                coeff * (absAz + sin(absAz))
            } else {
                coeff * (PI - absAz + sin(absAz))
            }
        }

        /**
         * Frequency-dependent acoustic head-shadow attenuation factor in `[0.25, 1.0]` for the
         * far ear at a given frequency (Hz) and azimuth (radians).
         */
        fun calculateHeadShadowGain(frequencyHz: Double, azimuthRad: Double): Double {
            if (!frequencyHz.isFinite() || !azimuthRad.isFinite()) return 1.0
            val absAz = abs(azimuthRad).coerceIn(0.0, PI)
            if (absAz < 0.01) return 1.0
            val sinAz = sin(absAz.coerceAtMost(PI * 0.5))
            val normalizedFreq = (frequencyHz.coerceAtLeast(20.0) / 1_500.0)
            val atten = 1.0 / (1.0 + 0.55 * sinAz * normalizedFreq)
            return atten.coerceIn(0.25, 1.0)
        }
    }
}
