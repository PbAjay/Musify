package com.ajayrajesh.musify.audio.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Musify Adaptive Codec Bandwidth & Harmonic Air Restorer (v3.0).
 *
 * YouTube audio is lossy (AAC / Opus): most streams are low-passed at 16 kHz or lower, so the
 * top octave is simply missing. This stage rebuilds it.
 *
 * v3.0 design (replaces the old "tanh + subtract" exciter, which mostly acted as a +4 dB treble
 * shelf and created no new bandwidth):
 *
 *  1. Spectral-cliff detector. A 1024-point FFT of the mid signal, evaluated every 2048 samples,
 *     looks for a sudden drop (>= ~22 dB, full effect at 42 dB) between two 2 kHz bands around
 *     11 / 14 / 16 kHz. Real codec cut-offs fall off a cliff; natural music rolls off gradually.
 *     The result ("need", 0..1) scales how much air is added, so full-band sources are left
 *     almost untouched.
 *  2. Envelope-normalised harmonic generator. A band below the cut-off (about 2.5-7.4 kHz) is
 *     divided by its own envelope, passed through a bounded waveshaper, multiplied by the
 *     envelope again and high-passed (4th order) so only the new harmonics above the cut-off
 *     remain. Harmonics therefore track the music level, with no dependence on how loud the
 *     source is. The generator band is limited to sample-rate / 6.5 so the 3rd harmonic never
 *     folds back below Nyquist (aliasing measured 31-43 dB below the wanted harmonics).
 *  3. Harshness guard: the added air backs off when the band envelope is hot (cymbal crashes).
 *
 * Tunable constants live in the companion object.
 */
class CodecRestorerStage : AudioStage {

    /** Finds the sharp spectral cliff that lossy codecs leave at their low-pass frequency. */
    private class BandwidthCliffDetector {
        private val ring = DoubleArray(FFT_SIZE)
        private val re = DoubleArray(FFT_SIZE)
        private val im = DoubleArray(FFT_SIZE)
        private val window = DoubleArray(FFT_SIZE) { i -> 0.5 - 0.5 * cos(2.0 * PI * i / FFT_SIZE) }

        // Per ladder step: belowLo, belowHi, aboveLo, aboveHi (FFT bin indices).
        private val bins = IntArray(LADDER_HZ.size * 4)
        private val valid = BooleanArray(LADDER_HZ.size)

        private var writePos = 0
        private var hopCount = 0

        /** Smoothed 0..1 "this source is band-limited" estimate. */
        var need: Double = 0.0
            private set

        fun configure(sampleRate: Int) {
            val sr = sampleRate.toDouble()
            for (s in LADDER_HZ.indices) {
                val cut = LADDER_HZ[s]
                val ok = cut + 2500.0 <= sr * 0.5 - 300.0
                valid[s] = ok
                if (ok) {
                    bins[s * 4] = binOf(cut - 2500.0, sr).coerceAtLeast(1)
                    bins[s * 4 + 1] = binOf(cut - 500.0, sr)
                    bins[s * 4 + 2] = binOf(cut + 500.0, sr)
                    bins[s * 4 + 3] = binOf(cut + 2500.0, sr).coerceAtMost(FFT_SIZE / 2 - 1)
                }
            }
        }

        private fun binOf(freqHz: Double, sr: Double): Int = (freqHz * FFT_SIZE / sr).toInt()

        fun reset() {
            ring.fill(0.0)
            writePos = 0
            hopCount = 0
            need = 0.0
        }

        fun feed(sample: Double) {
            ring[writePos] = sample
            writePos = (writePos + 1) and FFT_MASK
            hopCount++
            if (hopCount >= HOP) {
                hopCount = 0
                analyze()
            }
        }

        private fun analyze() {
            // writePos is the oldest sample in the ring, so this reads the block in time order.
            for (i in 0 until FFT_SIZE) {
                re[i] = ring[(writePos + i) and FFT_MASK] * window[i]
                im[i] = 0.0
            }
            fft()

            var raw = 0.0
            var judged = false
            for (s in LADDER_HZ.indices) {
                if (!valid[s]) continue
                val belowDb = bandPowerDb(bins[s * 4], bins[s * 4 + 1])
                val aboveDb = bandPowerDb(bins[s * 4 + 2], bins[s * 4 + 3])
                if (belowDb < -100.0) continue // silence: nothing to judge
                judged = true
                val cliffDb = belowDb - aboveDb
                val step = ((cliffDb - CLIFF_START_DB) / (CLIFF_FULL_DB - CLIFF_START_DB)).coerceIn(0.0, 1.0)
                if (step > raw) raw = step
            }
            if (judged) need += (raw - need) * NEED_SMOOTH
        }

        private fun bandPowerDb(lo: Int, hi: Int): Double {
            if (hi < lo) return -200.0
            var sum = 0.0
            for (k in lo..hi) sum += re[k] * re[k] + im[k] * im[k]
            val mean = sum / (hi - lo + 1)
            return 10.0 * log10(mean + 1e-20)
        }

        /** In-place iterative radix-2 FFT of [re] / [im] (size FFT_SIZE, a power of two). */
        private fun fft() {
            val n = FFT_SIZE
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
            var length = 2
            while (length <= n) {
                val half = length shr 1
                val ang = -2.0 * PI / length
                val wr = cos(ang)
                val wi = sin(ang)
                var start = 0
                while (start < n) {
                    var cr = 1.0
                    var ci = 0.0
                    for (k in 0 until half) {
                        val a = start + k
                        val b = a + half
                        val tr = re[b] * cr - im[b] * ci
                        val ti = re[b] * ci + im[b] * cr
                        re[b] = re[a] - tr
                        im[b] = im[a] - ti
                        re[a] += tr
                        im[a] += ti
                        val ncr = cr * wr - ci * wi
                        ci = cr * wi + ci * wr
                        cr = ncr
                    }
                    start += length
                }
                length = length shl 1
            }
        }

        companion object {
            const val FFT_SIZE = 1024
            const val FFT_MASK = FFT_SIZE - 1
            const val HOP = 2048
            const val CLIFF_START_DB = 22.0
            const val CLIFF_FULL_DB = 42.0
            const val NEED_SMOOTH = 0.12
            val LADDER_HZ = doubleArrayOf(11000.0, 14000.0, 16000.0)
        }
    }

    // Generator band (below the codec cut-off) and output high-pass (keeps only new harmonics).
    private val srcHp = Biquad64()
    private val srcLp = Biquad64()
    private val outHpA = Biquad64()
    private val outHpB = Biquad64()
    private val detector = BandwidthCliffDetector()

    private var targetAmount: Double = 0.0
    private var amount: Double = 0.0
    private var smoothCoef: Double = 0.0
    private var cutoffHz: Double = 7200.0
    private var lastBitrateKbps: Int = 160
    private var sampleRate: Int = 48_000
    private var running: Boolean = false

    private var bandEnv: Double = 0.0
    private var envAttCoef: Double = 0.0
    private var envRelCoef: Double = 0.0
    private var needApplied: Double = 0.0
    private var needCoef: Double = 0.0

    private var airEnergySq: Double = 0.0
    private var airSampleCount: Int = 0
    private var lastAirDb: Double = -60.0

    fun setParams(amount: Float, cutoffHz: Float, bitrateKbps: Int) {
        this.lastBitrateKbps = bitrateKbps.coerceAtLeast(16)
        val bitrateBoost = computeBitrateBoost(this.lastBitrateKbps)
        this.targetAmount = (amount.toDouble() * bitrateBoost).coerceIn(0.0, 1.35)
        val adaptiveCutoff = computeAdaptiveCutoff(cutoffHz.toDouble(), this.lastBitrateKbps)
        if (abs(adaptiveCutoff - this.cutoffHz) > 5.0) {
            this.cutoffHz = adaptiveCutoff
            rebuildFilters()
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        val sr = this.sampleRate.toDouble()
        smoothCoef = onePoleCoef(0.020, this.sampleRate)
        needCoef = onePoleCoef(0.050, this.sampleRate)
        envAttCoef = exp(-1.0 / (0.0015 * sr))
        envRelCoef = exp(-1.0 / (0.030 * sr))
        detector.configure(this.sampleRate)
        rebuildFilters()
    }

    override fun processStereo(frame: DoubleArray) {
        if (targetAmount <= AMOUNT_OFF && amount <= AMOUNT_OFF) {
            if (running) {
                resetInternal()
            }
            return
        }
        if (!running) {
            running = true
            srcHp.reset()
            srcLp.reset()
            outHpA.reset()
            outHpB.reset()
            bandEnv = 0.0
            airEnergySq = 0.0
            airSampleCount = 0
        }

        amount = targetAmount + (amount - targetAmount) * smoothCoef

        // 1. Is this source actually band-limited?
        detector.feed((frame[0] + frame[1]) * 0.5)
        val needNow = detector.need
        needApplied = needNow + (needApplied - needNow) * needCoef

        // 2. Band just below the cut-off, normalised by its own (stereo-linked) envelope.
        val bandL = srcLp.processL(srcHp.processL(frame[0]))
        val bandR = srcLp.processR(srcHp.processR(frame[1]))
        val peak = maxOf(abs(bandL), abs(bandR))
        bandEnv = if (peak > bandEnv) {
            envAttCoef * bandEnv + (1.0 - envAttCoef) * peak
        } else {
            envRelCoef * bandEnv + (1.0 - envRelCoef) * peak
        }
        val norm = 1.0 / (bandEnv + ENV_EPS)
        val xl = (bandL * norm).coerceIn(-NORM_LIMIT, NORM_LIMIT)
        val xr = (bandR * norm).coerceIn(-NORM_LIMIT, NORM_LIMIT)

        // 3. Generate harmonics, restore the envelope, keep only what lies above the cut-off.
        val airL = outHpB.processL(outHpA.processL(shape(xl) * bandEnv))
        val airR = outHpB.processR(outHpA.processR(shape(xr) * bandEnv))

        val guard = computeHarshnessGuard(bandEnv)
        val mix = amount * guard * (NEED_FLOOR + (1.0 - NEED_FLOOR) * needApplied) * MIX_GAIN
        val addL = airL * mix
        val addR = airR * mix
        frame[0] = clampOut(frame[0] + addL)
        frame[1] = clampOut(frame[1] + addR)

        airEnergySq += (addL * addL + addR * addR) * 0.5
        airSampleCount++
        val blockFrames = (sampleRate / 50).coerceAtLeast(64)
        if (airSampleCount >= blockFrames) {
            val rms = sqrt(airEnergySq / airSampleCount.toDouble()).coerceAtLeast(1e-7)
            lastAirDb = (20.0 * log10(rms)).coerceIn(-80.0, 0.0)
            airEnergySq = 0.0
            airSampleCount = 0
        }
    }

    override fun reset() {
        resetInternal()
        detector.reset()
        needApplied = 0.0
    }

    private fun resetInternal() {
        srcHp.reset()
        srcLp.reset()
        outHpA.reset()
        outHpB.reset()
        bandEnv = 0.0
        amount = 0.0
        running = false
        airEnergySq = 0.0
        airSampleCount = 0
        lastAirDb = -60.0
    }

    private fun rebuildFilters() {
        val sr = this.sampleRate
        val srD = sr.toDouble()
        val fc = this.cutoffHz.coerceIn(3500.0, (srD * 0.40).coerceAtLeast(4000.0))
        // Generator band stays below sr/6.5 so its 3rd harmonic cannot fold back under Nyquist.
        val top = minOf(srD / 6.5, fc * 1.1)
        val lo = minOf(maxOf(fc * 0.55, 2500.0), top * 0.6)
        val outHz = minOf(maxOf(fc * 1.5, 6000.0), srD * 0.40)
        srcHp.setHighPass(sr, lo, 0.7071)
        srcLp.setLowPass(sr, top, 0.7071)
        outHpA.setHighPass(sr, outHz, 0.7071)
        outHpB.setHighPass(sr, outHz, 0.7071)
    }

    private fun computeBitrateBoost(kbps: Int): Double = when {
        kbps <= 56 -> 1.32
        kbps <= 96 -> 1.16
        kbps <= 136 -> 1.05
        else -> 1.0
    }

    private fun computeAdaptiveCutoff(baseCutoff: Double, kbps: Int): Double {
        val offset = if (kbps <= 64) -1000.0 else 0.0
        return (baseCutoff + offset).coerceIn(4200.0, 11500.0)
    }

    private fun computeHarshnessGuard(env: Double): Double =
        (1.0 - ((env - 0.10).coerceAtLeast(0.0) * 2.2)).coerceIn(0.45, 1.0)

    /** Bounded waveshaper for a roughly unit-amplitude input: odd harmonics (tanh) + a little even. */
    private fun shape(x: Double): Double =
        tanh(2.2 * x) * 0.62 + 0.35 * (x * x - 0.5)

    private fun clampOut(v: Double): Double =
        if (v.isNaN() || v.isInfinite()) 0.0 else v.coerceIn(-1.05, 1.05)

    fun currentAirDb(): Double = lastAirDb

    fun activeCutoffHz(): Double = cutoffHz

    /** 0..1: how strongly the detector believes the current source is band-limited. */
    fun detectedBandwidthNeed(): Double = needApplied

    private companion object {
        /** Added air at Restore = 1.0 and need = 1.0 (calibrated: ~25 dB cliff left, mid band +0.3 dB). */
        const val MIX_GAIN = 0.30

        /** Share of the effect kept on sources that already have full bandwidth. */
        const val NEED_FLOOR = 0.25

        const val ENV_EPS = 2e-4
        const val NORM_LIMIT = 3.0
    }

}
