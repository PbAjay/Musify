package com.ajayrajesh.musify.audio.studio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tan

/**
 * Clean-room ITU-R BS.1770-4 Loudness Meter & ReplayGain 2.0 (`-18.0 LUFS` target) Engine.
 *
 * - Implements the exact two-stage K-weighting filter (acoustic head high-shelf + RLB high-pass)
 *   for arbitrary sample rates (44.1 kHz, 48 kHz, 96 kHz).
 * - Accumulates 400 ms gating blocks at 100 ms hops (`75%` overlap), keeping per-block energies
 *   so **Album Loudness** can be computed by gating the union of every track's blocks without
 *   decoding twice or naively averaging per-track LUFS values.
 * - Tracks 6-decimal sample peak for clipping-safe playback gain scaling.
 */
data class TrackLoudnessMeasurement(
    val integratedLufs: Double,
    val gainDb: Double,
    val samplePeak: Double,
    val blockEnergies: DoubleArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TrackLoudnessMeasurement) return false
        return integratedLufs == other.integratedLufs &&
            gainDb == other.gainDb &&
            samplePeak == other.samplePeak &&
            blockEnergies.contentEquals(other.blockEnergies)
    }

    override fun hashCode(): Int {
        var result = integratedLufs.hashCode()
        result = 31 * result + gainDb.hashCode()
        result = 31 * result + samplePeak.hashCode()
        result = 31 * result + blockEnergies.contentHashCode()
        return result
    }
}

data class AlbumLoudnessMeasurement(
    val integratedLufs: Double,
    val gainDb: Double,
    val albumPeak: Double
)

object ReplayGainLoudnessEngine {
    const val REPLAYGAIN_2_REFERENCE_LUFS = -18.0
    const val ABSOLUTE_GATE_LUFS = -70.0
    const val RELATIVE_GATE_OFFSET_DB = -10.0

    /**
     * Measures stereo interleaved float PCM (`[-1, 1]`) and returns ReplayGain 2.0 integrated
     * LUFS, target gain dB, sample peak, and raw 400 ms block energies for album gating.
     */
    fun measureStereo(interleavedPcm: FloatArray, sampleRate: Int): TrackLoudnessMeasurement? {
        val sr = sampleRate.coerceIn(8_000, 192_000)
        val totalFrames = interleavedPcm.size / 2
        val blockFrames = (sr * 400) / 1_000
        val hopFrames = (sr * 100) / 1_000
        if (totalFrames < blockFrames || hopFrames <= 0) return null

        val preFilter = buildKWeightShelf(sr)
        val rlbFilter = buildKWeightHighPass(sr)

        // Stream directly into 100 ms hop buckets (O(numHops) RAM instead of 4 * DoubleArray(totalFrames)).
        val numHops = totalFrames / hopFrames
        val numBlocks = ((totalFrames - blockFrames) / hopFrames) + 1
        val hopSumL = DoubleArray(numHops.coerceAtLeast(4))
        val hopSumR = DoubleArray(numHops.coerceAtLeast(4))
        var peak = 0.0

        var p1z1L = 0.0; var p1z2L = 0.0; var p1z1R = 0.0; var p1z2R = 0.0
        var p2z1L = 0.0; var p2z2L = 0.0; var p2z1R = 0.0; var p2z2R = 0.0

        val limitFrames = numHops * hopFrames
        var hopIdx = 0
        var inHop = 0
        var accL = 0.0
        var accR = 0.0
        for (i in 0 until limitFrames) {
            val rawL = interleavedPcm[i * 2].toDouble().let { if (it.isFinite()) it else 0.0 }
            val rawR = interleavedPcm[i * 2 + 1].toDouble().let { if (it.isFinite()) it else 0.0 }
            peak = max(peak, max(abs(rawL), abs(rawR)))

            // Stage 1: K-weighting high-shelf
            val s1L = preFilter.b0 * rawL + p1z1L
            p1z1L = preFilter.b1 * rawL - preFilter.a1 * s1L + p1z2L
            p1z2L = preFilter.b2 * rawL - preFilter.a2 * s1L

            val s1R = preFilter.b0 * rawR + p1z1R
            p1z1R = preFilter.b1 * rawR - preFilter.a1 * s1R + p1z2R
            p1z2R = preFilter.b2 * rawR - preFilter.a2 * s1R

            // Stage 2: RLB high-pass
            val s2L = rlbFilter.b0 * s1L + p2z1L
            p2z1L = rlbFilter.b1 * s1L - rlbFilter.a1 * s2L + p2z2L
            p2z2L = rlbFilter.b2 * s1L - rlbFilter.a2 * s2L

            val s2R = rlbFilter.b0 * s1R + p2z1R
            p2z1R = rlbFilter.b1 * s1R - rlbFilter.a1 * s2R + p2z2R
            p2z2R = rlbFilter.b2 * s1R - rlbFilter.a2 * s2R

            if (s2L.isFinite()) accL += s2L * s2L
            if (s2R.isFinite()) accR += s2R * s2R
            if (++inHop == hopFrames) {
                hopSumL[hopIdx] = accL
                hopSumR[hopIdx] = accR
                hopIdx++
                inHop = 0
                accL = 0.0
                accR = 0.0
            }
        }

        val blockEnergies = DoubleArray(numBlocks)
        val invBlock = 1.0 / (hopFrames * 4).toDouble()
        for (b in 0 until numBlocks) {
            if (b + 3 >= numHops) break
            val sumL = hopSumL[b] + hopSumL[b + 1] + hopSumL[b + 2] + hopSumL[b + 3]
            val sumR = hopSumR[b] + hopSumR[b + 1] + hopSumR[b + 2] + hopSumR[b + 3]
            // BS.1770 stereo channel weights are both 1.0.
            blockEnergies[b] = ((sumL + sumR) * invBlock).coerceAtLeast(0.0)
        }

        val integrated = computeGatedIntegratedLufs(blockEnergies) ?: return null
        val gainDb = (REPLAYGAIN_2_REFERENCE_LUFS - integrated).coerceIn(-24.0, 24.0)
        return TrackLoudnessMeasurement(
            integratedLufs = integrated,
            gainDb = gainDb,
            samplePeak = peak.coerceIn(0.0, 2.0),
            blockEnergies = blockEnergies
        )
    }

    /**
     * Exact ITU-R BS.1770-4 dual-stage gated integrated loudness from 400 ms block energies.
     */
    fun computeGatedIntegratedLufs(blockEnergies: DoubleArray): Double? {
        if (blockEnergies.isEmpty()) return null
        val absThresholdEnergy = lufsToEnergy(ABSOLUTE_GATE_LUFS)

        var absSum = 0.0
        var absCount = 0
        for (e in blockEnergies) {
            if (e.isFinite() && e > absThresholdEnergy) {
                absSum += e
                absCount++
            }
        }
        if (absCount == 0) return null

        val ungatedMean = absSum / absCount.toDouble()
        val relativeThresholdLufs = energyToLufs(ungatedMean) + RELATIVE_GATE_OFFSET_DB
        val relThresholdEnergy = lufsToEnergy(relativeThresholdLufs)

        var relSum = 0.0
        var relCount = 0
        for (e in blockEnergies) {
            if (e.isFinite() && e > absThresholdEnergy && e > relThresholdEnergy) {
                relSum += e
                relCount++
            }
        }
        if (relCount == 0) return null
        return energyToLufs(relSum / relCount.toDouble())
    }

    /**
     * Computes true ReplayGain 2.0 album loudness by gating the union of every track's blocks.
     */
    fun measureAlbum(tracks: List<TrackLoudnessMeasurement>): AlbumLoudnessMeasurement? {
        if (tracks.isEmpty()) return null
        var totalBlocks = 0
        var maxPeak = 0.0
        for (t in tracks) {
            totalBlocks += t.blockEnergies.size
            maxPeak = max(maxPeak, t.samplePeak)
        }
        if (totalBlocks == 0) return null
        val allBlocks = DoubleArray(totalBlocks)
        var offset = 0
        for (t in tracks) {
            t.blockEnergies.copyInto(allBlocks, offset)
            offset += t.blockEnergies.size
        }
        val integrated = computeGatedIntegratedLufs(allBlocks) ?: return null
        return AlbumLoudnessMeasurement(
            integratedLufs = integrated,
            gainDb = (REPLAYGAIN_2_REFERENCE_LUFS - integrated).coerceIn(-24.0, 24.0),
            albumPeak = maxPeak
        )
    }

    /**
     * Converts ReplayGain dB into a clipping-safe linear playback multiplier.
     */
    fun computeSafeLinearGain(
        gainDb: Double,
        samplePeak: Double,
        preampDb: Double = 0.0,
        preventClipping: Boolean = true
    ): Double {
        val totalDb = ((if (gainDb.isFinite()) gainDb else 0.0) + (if (preampDb.isFinite()) preampDb else 0.0))
            .coerceIn(-24.0, 18.0)
        var linear = 10.0.pow(totalDb / 20.0)
        if (preventClipping && samplePeak.isFinite() && samplePeak > 1e-6) {
            val maxSafe = 0.99 / samplePeak
            if (linear > maxSafe) {
                linear = maxSafe
            }
        }
        return linear.coerceIn(0.0625, 4.0)
    }

    internal fun energyToLufs(energy: Double): Double =
        -0.691 + 10.0 * log10(energy.coerceAtLeast(1e-12))

    internal fun lufsToEnergy(lufs: Double): Double =
        10.0.pow((lufs + 0.691) / 10.0)

    private data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double
    )

    // Exact bilinear design matching ITU-R BS.1770-4 Stage 1 acoustic head shelf (+4 dB @ 1681.97 Hz)
    private fun buildKWeightShelf(sampleRate: Int): BiquadCoeffs {
        val db = 3.999843853973347
        val f0 = 1681.974450955533
        val q = 0.7071752369554196
        val k = tan(PI * f0 / sampleRate.toDouble())
        val vh = 10.0.pow(db / 20.0)
        val vb = vh.pow(0.4996667741545416)
        val a0 = 1.0 + k / q + k * k
        return BiquadCoeffs(
            b0 = (vh + vb * k / q + k * k) / a0,
            b1 = 2.0 * (k * k - vh) / a0,
            b2 = (vh - vb * k / q + k * k) / a0,
            a1 = 2.0 * (k * k - 1.0) / a0,
            a2 = (1.0 - k / q + k * k) / a0
        )
    }

    // Exact bilinear design matching ITU-R BS.1770-4 Stage 2 RLB high-pass (38.135 Hz)
    private fun buildKWeightHighPass(sampleRate: Int): BiquadCoeffs {
        val f0 = 38.13547087602444
        val q = 0.5003270373238773
        val k = tan(PI * f0 / sampleRate.toDouble())
        val a0 = 1.0 + k / q + k * k
        return BiquadCoeffs(
            b0 = 1.0 / a0,
            b1 = -2.0 / a0,
            b2 = 1.0 / a0,
            a1 = 2.0 * (k * k - 1.0) / a0,
            a2 = (1.0 - k / q + k * k) / a0
        )
    }
}
