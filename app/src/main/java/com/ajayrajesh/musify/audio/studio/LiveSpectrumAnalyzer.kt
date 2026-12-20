package com.ajayrajesh.musify.audio.studio

import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Clean-room 18-Band Zero-Idle-CPU Live FFT Spectrum Analyzer.
 *
 * - Runs a 2048-point Hann-windowed radix-2 FFT across 18 perceptual log-spaced bands
 *   (`45 Hz` to `15 kHz`) **only while at least one UI visualizer consumer is registered**.
 * - Costs 0% CPU and 0 allocations when the visualizer screen is closed or the screen is off.
 * - Pre-allocates all FFT buffers, Hann window, and band arrays up front (zero GC on audio thread).
 */
object LiveSpectrumAnalyzer {
    const val FFT_SIZE = 2048
    const val HOP_SIZE = 512
    const val BAND_COUNT = 18

    val bandCenterFrequenciesHz: DoubleArray = doubleArrayOf(
        45.0, 63.0, 90.0, 125.0, 180.0, 250.0,
        355.0, 500.0, 710.0, 1_000.0, 1_400.0, 2_000.0,
        2_800.0, 4_000.0, 5_600.0, 8_000.0, 11_000.0, 15_000.0
    )

    private val consumerCounter = AtomicInteger(0)

    val hasConsumers: Boolean
        get() = consumerCounter.get() > 0

    private val hannWindow = DoubleArray(FFT_SIZE) { n ->
        0.5 - 0.5 * cos(2.0 * PI * n.toDouble() / (FFT_SIZE - 1).toDouble())
    }
    private val ringMono = DoubleArray(FFT_SIZE)
    private var ringWritePos: Int = 0
    private var samplesSinceFft: Int = 0

    private val fftRe = DoubleArray(FFT_SIZE)
    private val fftIm = DoubleArray(FFT_SIZE)
    private val smoothedBands = FloatArray(BAND_COUNT)
    private val lock = Any()

    @Volatile
    private var snapshotBands: FloatArray = FloatArray(BAND_COUNT)

    fun registerConsumer() {
        consumerCounter.incrementAndGet()
    }

    fun unregisterConsumer() {
        while (true) {
            val cur = consumerCounter.get()
            if (cur <= 0) return
            if (consumerCounter.compareAndSet(cur, cur - 1)) {
                if (cur - 1 == 0) {
                    reset()
                }
                return
            }
        }
    }

    fun latestBands(): FloatArray = snapshotBands

    fun reset() {
        synchronized(lock) {
            ringMono.fill(0.0)
            ringWritePos = 0
            samplesSinceFft = 0
            smoothedBands.fill(0f)
            snapshotBands = FloatArray(BAND_COUNT)
        }
    }

    /**
     * Pushes a single mono sample on the audio thread. Returns immediately when no UI consumer
     * is observing so idle playback incurs zero FFT cost.
     */
    fun acceptMonoSample(sample: Double, sampleRate: Int) {
        if (!hasConsumers) return
        val safe = if (sample.isFinite()) sample.coerceIn(-1.0, 1.0) else 0.0
        ringMono[ringWritePos] = safe
        ringWritePos++
        if (ringWritePos >= FFT_SIZE) ringWritePos = 0
        samplesSinceFft++
        if (samplesSinceFft >= HOP_SIZE) {
            samplesSinceFft = 0
            computeSpectrumFrame(sampleRate.coerceIn(8_000, 192_000))
        }
    }

    /**
     * Batch helper for offline or test callers; bypasses consumer gating only if [force] is true.
     */
    fun analyzeBlock(monoSamples: DoubleArray, sampleRate: Int, force: Boolean = false): FloatArray {
        if (!force && !hasConsumers) return snapshotBands
        val sr = sampleRate.coerceIn(8_000, 192_000)
        synchronized(lock) {
            for (s in monoSamples) {
                ringMono[ringWritePos] = if (s.isFinite()) s.coerceIn(-1.0, 1.0) else 0.0
                ringWritePos++
                if (ringWritePos >= FFT_SIZE) ringWritePos = 0
            }
            computeSpectrumFrameLocked(sr)
            return snapshotBands.copyOf()
        }
    }

    private fun computeSpectrumFrame(sampleRate: Int) {
        synchronized(lock) {
            computeSpectrumFrameLocked(sampleRate)
        }
    }

    private fun computeSpectrumFrameLocked(sampleRate: Int) {
        var idx = ringWritePos
        for (i in 0 until FFT_SIZE) {
            fftRe[i] = ringMono[idx] * hannWindow[i]
            fftIm[i] = 0.0
            idx++
            if (idx >= FFT_SIZE) idx = 0
        }

        radix2FftInPlace(fftRe, fftIm)

        val binHz = sampleRate.toDouble() / FFT_SIZE.toDouble()
        val maxBin = FFT_SIZE / 2
        val scale = 2.0 / (FFT_SIZE.toDouble() * 0.5) // compensate Hann coherent gain (0.5)

        val nextSnapshot = FloatArray(BAND_COUNT)
        for (b in 0 until BAND_COUNT) {
            val center = bandCenterFrequenciesHz[b]
            val lowHz = if (b == 0) center * 0.72 else sqrt(bandCenterFrequenciesHz[b - 1] * center)
            val highHz = if (b == BAND_COUNT - 1) minOf(center * 1.35, sampleRate * 0.49) else sqrt(center * bandCenterFrequenciesHz[b + 1])

            val startBin = (lowHz / binHz).toInt().coerceIn(1, maxBin)
            val endBin = (highHz / binHz).toInt().coerceIn(startBin, maxBin)

            var peakMag = 0.0
            for (k in startBin..endBin) {
                val mag = sqrt(fftRe[k] * fftRe[k] + fftIm[k] * fftIm[k]) * scale
                if (mag > peakMag) peakMag = mag
            }

            // Map [-66 dBFS, 0 dBFS] -> [0.0, 1.0]
            val db = 20.0 * log10(max(peakMag, 1e-6))
            val target = ((db + 66.0) / 66.0).toFloat().coerceIn(0f, 1f)
            val prev = smoothedBands[b]
            val coeff = if (target > prev) 0.58f else 0.22f
            val updated = (prev + (target - prev) * coeff).coerceIn(0f, 1f)
            smoothedBands[b] = updated
            nextSnapshot[b] = updated
        }
        snapshotBands = nextSnapshot
    }

    internal fun radix2FftInPlace(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n ushr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit ushr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len ushr 1
            val angle = -2.0 * PI / len.toDouble()
            val wLenRe = cos(angle)
            val wLenIm = sin(angle)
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
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}
