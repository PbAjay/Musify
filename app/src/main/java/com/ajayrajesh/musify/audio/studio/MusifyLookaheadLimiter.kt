package com.ajayrajesh.musify.audio.studio

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * Clean-room 8 ms lookahead stereo-linked soft-knee brickwall limiter.
 *
 * - Both channels share a single gain value so the stereo image never shifts.
 * - Uses a pre-allocated ring buffer + primitive monotonic max-deque (zero GC on the hot path)
 *   so fast attack settles *before* a transient reaches the output.
 * - Default -1.0 dBFS ceiling with a 2.0 dB soft knee leaves headroom for inter-sample peaks
 *   while passing normalized audio below -2.0 dBFS at unity gain.
 * - Full non-finite (`NaN`/`Infinity`) guards prevent any filter fault from collapsing output.
 */
class MusifyLookaheadLimiter(
    thresholdDb: Double = DEFAULT_THRESHOLD_DB,
    kneeDb: Double = DEFAULT_KNEE_DB,
    attackMs: Double = DEFAULT_ATTACK_MS,
    releaseMs: Double = DEFAULT_RELEASE_MS,
    private val lookaheadMs: Double = DEFAULT_LOOKAHEAD_MS
) {
    private val thresholdDb: Double = thresholdDb.takeIf { it.isFinite() }?.coerceIn(-12.0, -0.1) ?: DEFAULT_THRESHOLD_DB
    private val kneeDb: Double = kneeDb.takeIf { it.isFinite() }?.coerceIn(0.0, 12.0) ?: DEFAULT_KNEE_DB
    private val attackMs: Double = attackMs.takeIf { it.isFinite() }?.coerceIn(0.1, 30.0) ?: DEFAULT_ATTACK_MS
    private val releaseMs: Double = releaseMs.takeIf { it.isFinite() }?.coerceIn(10.0, 1_000.0) ?: DEFAULT_RELEASE_MS

    private var sampleRate: Int = 48_000
    private var delayFrames: Int = 384
    private var delayL = DoubleArray(384)
    private var delayR = DoubleArray(384)
    private var writePos: Int = 0
    private var sampleIndex: Long = 0L

    // Primitive monotonic decreasing deque for O(1) sliding-window peak lookahead (zero allocations).
    private var dequeIdx = LongArray(385)
    private var dequeVal = DoubleArray(385)
    private var dequeHead: Int = 0
    private var dequeTail: Int = 0
    private var dequeCap: Int = 385

    private var attackCoeff: Double = 0.0
    private var releaseCoeff: Double = 0.0
    private var smoothedGainDb: Double = 0.0
    private val ceilingLinear: Double = 10.0.pow(this.thresholdDb / 20.0).coerceIn(0.1, 0.999)

    @Volatile
    var currentGainReductionDb: Float = 0f
    private var meterPublishCounter: Int = 0
        private set

    init {
        configure(48_000)
    }

    fun configure(newSampleRate: Int) {
        val sr = newSampleRate.coerceIn(8_000, 192_000)
        sampleRate = sr
        val safeLookahead = lookaheadMs.takeIf { it.isFinite() }?.coerceIn(0.5, 20.0) ?: DEFAULT_LOOKAHEAD_MS
        delayFrames = ceil(sr * safeLookahead / 1000.0).toInt().coerceIn(1, 4_096)
        delayL = DoubleArray(delayFrames)
        delayR = DoubleArray(delayFrames)
        dequeCap = delayFrames + 2
        dequeIdx = LongArray(dequeCap)
        dequeVal = DoubleArray(dequeCap)
        attackCoeff = smoothingCoeff(attackMs, sr)
        releaseCoeff = smoothingCoeff(releaseMs, sr)
        reset()
    }

    fun latencyFrames(): Int = delayFrames

    fun reset() {
        delayL.fill(0.0)
        delayR.fill(0.0)
        writePos = 0
        sampleIndex = 0L
        dequeHead = 0
        dequeTail = 0
        smoothedGainDb = 0.0
        currentGainReductionDb = 0f
    }

    /**
     * Processes one stereo frame in-place (`frame[0]` = L, `frame[1]` = R).
     */
    fun processFrame(frame: DoubleArray) {
        if (frame.size < 2) return
        val inL = if (frame[0].isFinite()) frame[0] else 0.0
        val inR = if (frame[1].isFinite()) frame[1] else 0.0

        val peak = max(abs(inL), abs(inR))
        pushWindowPeak(sampleIndex, peak)
        val windowPeak = currentWindowPeak(sampleIndex - delayFrames + 1L)
        sampleIndex++

        val outL = delayL[writePos]
        val outR = delayR[writePos]
        delayL[writePos] = inL
        delayR[writePos] = inR
        writePos++
        if (writePos >= delayFrames) writePos = 0

        val targetGainDb = computeTargetGainDb(windowPeak)
        val coeff = if (targetGainDb < smoothedGainDb) attackCoeff else releaseCoeff
        smoothedGainDb += (targetGainDb - smoothedGainDb) * coeff
        if (!smoothedGainDb.isFinite() || smoothedGainDb > 0.0) {
            smoothedGainDb = 0.0
        } else if (smoothedGainDb < -48.0) {
            smoothedGainDb = -48.0
        }

        val gainLinear = 10.0.pow(smoothedGainDb / 20.0)
        val safeGain = if (gainLinear.isFinite()) gainLinear.coerceIn(0.001, 1.0) else 1.0
        if ((++meterPublishCounter and 0xFF) == 0) {
            currentGainReductionDb = (-smoothedGainDb).toFloat().coerceIn(0f, 48f)
        }

        // Final brickwall guard against rare numerical overshoot.
        frame[0] = (outL * safeGain).coerceIn(-ceilingLinear, ceilingLinear)
        frame[1] = (outR * safeGain).coerceIn(-ceilingLinear, ceilingLinear)
    }

    internal fun computeTargetGainDb(peakLinear: Double): Double {
        if (!peakLinear.isFinite() || peakLinear <= 1e-9) return 0.0
        val levelDb = 20.0 * log10(peakLinear)
        val halfKnee = kneeDb * 0.5
        val kneeStart = thresholdDb - halfKnee
        val kneeEnd = thresholdDb + halfKnee
        return when {
            levelDb <= kneeStart -> 0.0
            kneeDb > 1e-6 && levelDb < kneeEnd -> {
                val excess = levelDb - kneeStart
                -(excess * excess) / (2.0 * kneeDb)
            }
            else -> thresholdDb - levelDb
        }
    }

    private fun pushWindowPeak(idx: Long, value: Double) {
        while (dequeHead != dequeTail) {
            val prevSlot = (dequeTail - 1 + dequeCap) % dequeCap
            if (dequeVal[prevSlot] <= value) {
                dequeTail = prevSlot
            } else {
                break
            }
        }
        dequeIdx[dequeTail] = idx
        dequeVal[dequeTail] = value
        dequeTail = (dequeTail + 1) % dequeCap
        if (dequeTail == dequeHead) {
            dequeHead = (dequeHead + 1) % dequeCap
        }
    }

    private fun currentWindowPeak(minValidIdx: Long): Double {
        while (dequeHead != dequeTail && dequeIdx[dequeHead] < minValidIdx) {
            dequeHead = (dequeHead + 1) % dequeCap
        }
        return if (dequeHead != dequeTail) dequeVal[dequeHead] else 0.0
    }

    private fun smoothingCoeff(ms: Double, sr: Int): Double {
        if (ms <= 0.0) return 1.0
        val samples = sr.toDouble() * (ms / 1000.0)
        return (1.0 - exp(-1.0 / samples.coerceAtLeast(1.0))).coerceIn(0.0, 1.0)
    }

    companion object {
        const val DEFAULT_THRESHOLD_DB = -1.0
        const val DEFAULT_KNEE_DB = 2.0
        const val DEFAULT_ATTACK_MS = 1.5
        const val DEFAULT_RELEASE_MS = 100.0
        const val DEFAULT_LOOKAHEAD_MS = 8.0
    }
}
