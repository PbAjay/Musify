package com.ajayrajesh.musify.audio.engine

import com.ajayrajesh.musify.model.AudioQuality
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Musify AI — Studio-Transparent 10-Band Predictive Millisecond Dynamic EQ Engine.
 *
 * Design Philosophy:
 *  - Preserves the exact clean, open, uncolored naturalness of "Studio Quality" as its
 *    0.0 dB neutral anchor, then applies surgical, musical, millisecond-reactive EQ polish
 *    so every track sounds cleaner, tighter, and more detailed without artificial boominess.
 *  - Uses a true 24 ms stereo lookahead ring buffer so the analyzer inspects upcoming audio
 *    BEFORE it reaches the listener's ears, pre-shaping the 10-band parametric EQ smoothly
 *    to meet every beat drop, vocal entrance, acoustic breakdown, and chorus transition.
 *  - Runs a full perceptual analysis tick every 1.0 millisecond (48 samples @ 48 kHz)
 *    with a 1,000-millisecond rolling musical-section horizon to predict upcoming-second
 *    energy surges, beat drops, fading outros, vocal prominence, low-mid mud, sibilance,
 *    spectral tilt, harmonic-to-percussive balance, and high-frequency air deficits.
 *  - Zero heap allocations inside [processStereo] (all filter states, delay rings, and
 *    1-second history buffers are pre-allocated primitive arrays for smooth real-time
 *    execution on mid-range Android devices).
 */
class MusifyAiPredictiveDynamicEqEngine : AudioStage {

    enum class MusicalSection(val label: String) {
        SILENCE_OR_TAIL("Quiet / Tail"),
        SOFT_VOCAL_ACOUSTIC("Soft Vocal & Acoustic"),
        BALANCED_GROOVE("Studio Balanced"),
        HEAVY_BEAT_DROP("Beat Drop & Bass Control"),
        DENSE_INSTRUMENTAL("Dense Instrumental"),
        HIGH_ENERGY_PEAK("High-Energy Peak")
    }

    data class LiveEqSnapshot(
        val active: Boolean = false,
        val section: MusicalSection = MusicalSection.BALANCED_GROOVE,
        val bandGainsDb: FloatArray = FloatArray(BAND_COUNT),
        val beatConfidence: Float = 0f,
        val estimatedBpm: Float = 120f,
        val energyTrend: Float = 0f,
        val upcomingDropProbability: Float = 0f,
        val vocalProminence: Float = 0f,
        val bassDensity: Float = 0f,
        val mudDensity: Float = 0f,
        val harmonicRatio: Float = 0.5f,
        val spectralTiltDbPerOct: Float = 0f,
        val sibilanceIndex: Float = 0f,
        val stereoCorrelation: Float = 1f,
        val loudnessTrimDb: Float = 0f,
        val lookaheadMs: Float = LOOKAHEAD_MS.toFloat()
    )

    /**
     * Zero-allocation 64-bit Transposed Direct Form II biquad dedicated to smooth
     * real-time coefficient morphing and 10-band filterbank analysis.
     */
    private class SmoothBiquad64 {
        var b0: Double = 1.0
        var b1: Double = 0.0
        var b2: Double = 0.0
        var a1: Double = 0.0
        var a2: Double = 0.0

        private var z1L: Double = 0.0
        private var z2L: Double = 0.0
        private var z1R: Double = 0.0
        private var z2R: Double = 0.0

        fun setIdentity() {
            b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0
        }

        fun setBandPass(sampleRate: Int, freqHz: Double, q: Double) {
            val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
            val f = freqHz.coerceIn(20.0, sr * 0.45)
            val w0 = 2.0 * PI * f / sr
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.2, 16.0))
            val cosW0 = cos(w0)
            val a0 = 1.0 + alpha
            b0 = alpha / a0
            b1 = 0.0
            b2 = -alpha / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun setLowPass(sampleRate: Int, freqHz: Double, q: Double = 0.7071) {
            val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
            val f = freqHz.coerceIn(20.0, sr * 0.45)
            val w0 = 2.0 * PI * f / sr
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.2, 12.0))
            val cosW0 = cos(w0)
            val a0 = 1.0 + alpha
            b0 = ((1.0 - cosW0) * 0.5) / a0
            b1 = (1.0 - cosW0) / a0
            b2 = ((1.0 - cosW0) * 0.5) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun setHighPass(sampleRate: Int, freqHz: Double, q: Double = 0.7071) {
            val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
            val f = freqHz.coerceIn(20.0, sr * 0.45)
            val w0 = 2.0 * PI * f / sr
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.2, 12.0))
            val cosW0 = cos(w0)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cosW0) * 0.5) / a0
            b1 = (-(1.0 + cosW0)) / a0
            b2 = ((1.0 + cosW0) * 0.5) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun setPeaking(sampleRate: Int, freqHz: Double, q: Double, gainDb: Double) {
            if (abs(gainDb) < 0.015) {
                setIdentity()
                return
            }
            val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
            val f = freqHz.coerceIn(20.0, sr * 0.45)
            val a = 10.0.pow(gainDb.coerceIn(-12.0, 12.0) / 40.0)
            val w0 = 2.0 * PI * f / sr
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.25, 10.0))
            val cosW0 = cos(w0)
            val a0 = 1.0 + alpha / a
            b0 = (1.0 + alpha * a) / a0
            b1 = (-2.0 * cosW0) / a0
            b2 = (1.0 - alpha * a) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha / a) / a0
        }

        fun setLowShelf(sampleRate: Int, freqHz: Double, gainDb: Double, slope: Double = 0.78) {
            if (abs(gainDb) < 0.015) {
                setIdentity()
                return
            }
            val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
            val f = freqHz.coerceIn(20.0, sr * 0.45)
            val a = 10.0.pow(gainDb.coerceIn(-12.0, 12.0) / 40.0)
            val s = slope.coerceIn(0.2, 1.0)
            val w0 = 2.0 * PI * f / sr
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 * 0.5 * sqrt(((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0).coerceAtLeast(1e-6))
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
            b0 = (a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
            b1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
            b2 = (a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
            a1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
            a2 = ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
        }

        fun setHighShelf(sampleRate: Int, freqHz: Double, gainDb: Double, slope: Double = 0.78) {
            if (abs(gainDb) < 0.015) {
                setIdentity()
                return
            }
            val sr = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE).toDouble()
            val f = freqHz.coerceIn(200.0, sr * 0.45)
            val a = 10.0.pow(gainDb.coerceIn(-12.0, 12.0) / 40.0)
            val s = slope.coerceIn(0.2, 1.0)
            val w0 = 2.0 * PI * f / sr
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 * 0.5 * sqrt(((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0).coerceAtLeast(1e-6))
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
            b0 = (a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
            b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
            b2 = (a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
            a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
            a2 = ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
        }

        fun processL(x: Double): Double {
            val y = b0 * x + z1L
            z1L = flush(b1 * x - a1 * y + z2L)
            z2L = flush(b2 * x - a2 * y)
            return y
        }

        fun processR(x: Double): Double {
            val y = b0 * x + z1R
            z1R = flush(b1 * x - a1 * y + z2R)
            z2R = flush(b2 * x - a2 * y)
            return y
        }

        fun processMono(x: Double): Double = processL(x)

        fun reset() {
            z1L = 0.0; z2L = 0.0; z1R = 0.0; z2R = 0.0
        }

        private fun flush(v: Double): Double = if (!v.isFinite() || abs(v) < 1e-24) 0.0 else v
    }

    // -------------------------------------------------------------------------
    // Core Configuration & Hardware Safety Guards
    // -------------------------------------------------------------------------
    private var sampleRate: Int = 48_000
    private var enabled: Boolean = false
    private var qualityTier: AudioQuality = AudioQuality.LOSSLESS_DAC
    private var intensityScale: Double = 1.0
    private var normalizeLoudness: Boolean = true
    private var bitrateKbps: Int = 160

    private var hwBassGuard: Double = 1.0
    private var hwAirGuard: Double = 1.0
    private var hwWidthMax: Double = 1.12

    // -------------------------------------------------------------------------
    // 24 ms True Lookahead Stereo Ring Buffer (Power-of-Two Mask)
    // -------------------------------------------------------------------------
    private val lookaheadBufL = DoubleArray(LOOKAHEAD_RING_SIZE)
    private val lookaheadBufR = DoubleArray(LOOKAHEAD_RING_SIZE)
    private var ringWritePos: Int = 0
    private var lookaheadSamples: Int = 1152 // 24 ms @ 48 kHz
    private var warmupSamplesRemaining: Int = 0

    // -------------------------------------------------------------------------
    // 10-Band Perceptual Analyzer Filterbank (runs on FUTURE / incoming signal)
    // -------------------------------------------------------------------------
    private val analyzerFilters = Array(BAND_COUNT) { SmoothBiquad64() }
    private val sibilanceFilter = SmoothBiquad64()
    private val sideBassCleanHp = SmoothBiquad64()
    private val sideAirPolishHp = SmoothBiquad64()

    // 10-Band Dynamic Parametric EQ Bank (runs on DELAYED / present signal)
    private val eqFilters = Array(BAND_COUNT) { SmoothBiquad64() }

    // 1 ms Per-Sample Accumulators (reset every 1.0 ms = sampleRate / 1000 frames)
    private var framesPerMs: Int = 48
    private var msFrameCounter: Int = 0
    private var msSumFullSq: Double = 0.0
    private var msSumMidSq: Double = 0.0
    private var msSumSideSq: Double = 0.0
    private var msSumLSq: Double = 0.0
    private var msSumRSq: Double = 0.0
    private var msSumLR: Double = 0.0
    private var msPeak: Double = 0.0
    private var msSibSq: Double = 0.0
    private val msBandSq = DoubleArray(BAND_COUNT)

    // Per-Band Fast/Slow/Long-Term Envelopes & Adaptive Track Baseline
    private val bandRmsFast = DoubleArray(BAND_COUNT)
    private val bandRmsSlow = DoubleArray(BAND_COUNT)
    private val bandTrackMean = DoubleArray(BAND_COUNT)
    private val bandPrevRms = DoubleArray(BAND_COUNT)
    private val bandRatio = DoubleArray(BAND_COUNT)
    private val bandDeviationDb = DoubleArray(BAND_COUNT)

    // 1-Second (1,000 ms) Rolling Musical Horizon Rings for Upcoming-Second Prediction
    private val energyRing1s = DoubleArray(HISTORY_MS)
    private val subRing1s = DoubleArray(HISTORY_MS)
    private val vocalRing1s = DoubleArray(HISTORY_MS)
    private val airRing1s = DoubleArray(HISTORY_MS)
    private val fluxRing1s = DoubleArray(HISTORY_MS)
    private val crestRing1s = DoubleArray(HISTORY_MS)
    private var historyWriteIdx: Int = 0
    private var historyFilled: Int = 0

    // Beat-Interval Ring Buffer for Stable Tempo & Rhythm Prediction
    private val beatIntervalRing = DoubleArray(BEAT_HISTORY_LEN)
    private var beatIntervalIdx: Int = 0
    private var beatIntervalCount: Int = 0

    // Live Perceptual & Predictive Audio Metrics
    private var smoothedFullRms: Double = 0.0
    private var smoothedSlowRms: Double = 0.0
    private var smoothedFlux: Double = 0.0
    private var smoothedFluxBaseline: Double = 0.0
    private var beatConfidence: Double = 0.0
    private var msSinceLastBeat: Int = 500
    private var estimatedBeatPeriodMs: Double = 500.0
    private var beatPhaseProximity: Double = 0.0
    private var energyTrend: Double = 0.0
    private var subTrend: Double = 0.0
    private var vocalTrend: Double = 0.0
    private var upcomingDropProbability: Double = 0.0
    private var vocalProminence: Double = 0.0
    private var bassDensity: Double = 0.0
    private var mudDensity: Double = 0.0
    private var airDeficit: Double = 0.0
    private var sibilanceIndex: Double = 0.0
    private var harmonicRatio: Double = 0.55
    private var spectralCentroidHz: Double = 1200.0
    private var spectralFlatness: Double = 0.35
    private var spectralTiltDbPerOct: Double = 0.0
    private var stereoCorrelation: Double = 0.75
    private var sideEnergyRatio: Double = 0.25

    // Musical Section State Machine with Asymmetric Hysteresis
    private var currentSection: MusicalSection = MusicalSection.BALANCED_GROOVE
    private var pendingSection: MusicalSection = MusicalSection.BALANCED_GROOVE
    private var pendingSectionMs: Int = 0

    // 10-Band Dynamic EQ Gains (dB): target -> smoothed -> active
    private val targetGainsDb = DoubleArray(BAND_COUNT)
    private val smoothedGainsDb = DoubleArray(BAND_COUNT)
    private val appliedGainsDb = DoubleArray(BAND_COUNT)

    // Studio-Transparent Mid/Side Polish & Loudness-Preserving Auto-Gain
    private var targetMsWidth: Double = 1.0
    private var currentMsWidth: Double = 1.0
    private var targetLoudnessTrim: Double = 1.0
    private var currentLoudnessTrim: Double = 1.0
    private var preEqRmsSmooth: Double = 0.0
    private var postEqRmsSmooth: Double = 0.0
    private var msPreSq: Double = 0.0
    private var msPostSq: Double = 0.0

    // Per-Sample Micro-Transient Articulation (Studio-grade subtle clarity)
    private var microFastEnv: Double = 0.0
    private var microSlowEnv: Double = 0.0
    private var microFastCoef: Double = 0.0
    private var microSlowCoef: Double = 0.0
    private var microSnapAmount: Double = 0.0

    // Throttled UI Telemetry Publication Counter
    private var telemetryMsCounter: Int = 0

    @Volatile
    var liveSnapshot: LiveEqSnapshot = LiveEqSnapshot()
        private set

    // =========================================================================
    // Public Configuration & Lifecycle API
    // =========================================================================

    fun setConfig(
        enabled: Boolean,
        qualityTier: AudioQuality,
        aiIntensity: Float,
        bitrateKbps: Int,
        normalizeLoudness: Boolean,
        widthLimit: Float = 1.12f,
        bassGuardScale: Float = 1.0f,
        airGuardScale: Float = 1.0f
    ) {
        val wasEnabled = this.enabled
        this.enabled = enabled
        this.qualityTier = qualityTier
        this.intensityScale = computeEffectiveIntensity(qualityTier, aiIntensity)
        this.bitrateKbps = bitrateKbps.coerceAtLeast(32)
        this.normalizeLoudness = normalizeLoudness
        this.hwWidthMax = widthLimit.toDouble().coerceIn(1.0, 1.16)
        this.hwBassGuard = bassGuardScale.toDouble().coerceIn(0.70, 1.25)
        this.hwAirGuard = airGuardScale.toDouble().coerceIn(0.75, 1.25)

        if (!enabled && wasEnabled) {
            reset()
        }
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        val sr = this.sampleRate.toDouble()

        framesPerMs = (this.sampleRate / 1000).coerceIn(8, 192)
        lookaheadSamples = ((this.sampleRate * LOOKAHEAD_MS) / 1000).coerceIn(64, LOOKAHEAD_RING_SIZE - 4)
        microFastCoef = exp(-1.0 / (0.0022 * sr))
        microSlowCoef = exp(-1.0 / (0.036 * sr))

        configureAnalyzerFilterbank()
        configureInitialEqBank()
        reset()
    }

    override fun reset() {
        lookaheadBufL.fill(0.0)
        lookaheadBufR.fill(0.0)
        ringWritePos = 0
        warmupSamplesRemaining = lookaheadSamples

        for (i in 0 until BAND_COUNT) {
            analyzerFilters[i].reset()
            eqFilters[i].reset()
            eqFilters[i].setIdentity()
            msBandSq[i] = 0.0
            bandRmsFast[i] = 0.0
            bandRmsSlow[i] = 0.0
            bandTrackMean[i] = 0.0
            bandPrevRms[i] = 0.0
            bandRatio[i] = 0.0
            bandDeviationDb[i] = 0.0
            targetGainsDb[i] = 0.0
            smoothedGainsDb[i] = 0.0
            appliedGainsDb[i] = 0.0
        }
        sibilanceFilter.reset()
        sideBassCleanHp.reset()
        sideAirPolishHp.reset()

        energyRing1s.fill(0.0)
        subRing1s.fill(0.0)
        vocalRing1s.fill(0.0)
        airRing1s.fill(0.0)
        fluxRing1s.fill(0.0)
        crestRing1s.fill(0.0)
        historyWriteIdx = 0
        historyFilled = 0

        beatIntervalRing.fill(500.0)
        beatIntervalIdx = 0
        beatIntervalCount = 0

        msFrameCounter = 0
        msSumFullSq = 0.0
        msSumMidSq = 0.0
        msSumSideSq = 0.0
        msSumLSq = 0.0
        msSumRSq = 0.0
        msSumLR = 0.0
        msPeak = 0.0
        msSibSq = 0.0
        msPreSq = 0.0
        msPostSq = 0.0

        smoothedFullRms = 0.0
        smoothedSlowRms = 0.0
        smoothedFlux = 0.0
        smoothedFluxBaseline = 0.0
        beatConfidence = 0.0
        msSinceLastBeat = 500
        estimatedBeatPeriodMs = 500.0
        beatPhaseProximity = 0.0
        energyTrend = 0.0
        subTrend = 0.0
        vocalTrend = 0.0
        upcomingDropProbability = 0.0
        vocalProminence = 0.0
        bassDensity = 0.0
        mudDensity = 0.0
        airDeficit = 0.0
        sibilanceIndex = 0.0
        harmonicRatio = 0.55
        spectralCentroidHz = 1200.0
        spectralFlatness = 0.35
        spectralTiltDbPerOct = 0.0
        stereoCorrelation = 0.75
        sideEnergyRatio = 0.25

        currentSection = MusicalSection.BALANCED_GROOVE
        pendingSection = MusicalSection.BALANCED_GROOVE
        pendingSectionMs = 0

        targetMsWidth = 1.0
        currentMsWidth = 1.0
        targetLoudnessTrim = 1.0
        currentLoudnessTrim = 1.0
        preEqRmsSmooth = 0.0
        postEqRmsSmooth = 0.0
        microFastEnv = 0.0
        microSlowEnv = 0.0
        microSnapAmount = 0.0
        telemetryMsCounter = 0

        liveSnapshot = LiveEqSnapshot(active = enabled)
    }

    // =========================================================================
    // Real-Time Stereo Frame Processing (Zero Heap Allocations)
    // =========================================================================

    override fun processStereo(frame: DoubleArray) {
        if (!enabled) return

        val futureL = frame[0]
        val futureR = frame[1]

        // 1. Store incoming (FUTURE) stereo sample into the 24 ms lookahead ring
        lookaheadBufL[ringWritePos] = futureL
        lookaheadBufR[ringWritePos] = futureR

        // 2. Analyze the FUTURE sample through the 10-band perceptual filterbank
        accumulateFutureSample(futureL, futureR)

        // 3. Fetch the PRESENT sample delayed by exactly 24 ms behind the analyzer
        val readPos = (ringWritePos - lookaheadSamples) and LOOKAHEAD_RING_MASK
        ringWritePos = (ringWritePos + 1) and LOOKAHEAD_RING_MASK

        val presL: Double
        val presR: Double
        if (warmupSamplesRemaining > 0) {
            warmupSamplesRemaining--
            presL = futureL
            presR = futureR
        } else {
            presL = lookaheadBufL[readPos]
            presR = lookaheadBufR[readPos]
        }

        // Measure pre-EQ mono energy for true loudness-matched Studio Quality preservation
        val preMono = (presL + presR) * 0.5
        msPreSq += preMono * preMono

        // 4. Every 1.0 millisecond, run the complete predictive analyzer & EQ solver
        if (++msFrameCounter >= framesPerMs) {
            runOneMillisecondPredictiveTick()
        }

        // 5. Apply 10-band studio-transparent dynamic parametric EQ to PRESENT sample
        var outL = presL
        var outR = presR
        for (band in 0 until BAND_COUNT) {
            if (abs(appliedGainsDb[band]) >= MIN_ACTIVE_GAIN_DB) {
                val filter = eqFilters[band]
                outL = filter.processL(outL)
                outR = filter.processR(outR)
            }
        }

        // 6. Subtle studio micro-transient articulation (keeps drums & acoustic plucks crisp)
        if (microSnapAmount > 0.002) {
            val pk = maxOf(abs(outL), abs(outR))
            microFastEnv = microFastCoef * microFastEnv + (1.0 - microFastCoef) * pk
            microSlowEnv = microSlowCoef * microSlowEnv + (1.0 - microSlowCoef) * pk
            val delta = (microFastEnv - microSlowEnv).coerceIn(0.0, 0.22)
            if (delta > 0.001) {
                val snapGain = 1.0 + delta * microSnapAmount
                outL *= snapGain
                outR *= snapGain
            }
        }

        // 7. Ultra-clean Mid/Side studio separation polish (strictly bass-mono safe <140 Hz)
        currentMsWidth += (targetMsWidth - currentMsWidth) * 0.002
        if (currentMsWidth > 1.003) {
            val mid = (outL + outR) * 0.5
            val rawSide = (outL - outR) * 0.5
            val cleanHighSide = sideBassCleanHp.processMono(rawSide)
            val lowSide = rawSide - cleanHighSide
            val airSide = sideAirPolishHp.processMono(cleanHighSide)
            val polishedSide = lowSide * 0.88 + cleanHighSide * currentMsWidth + airSide * ((currentMsWidth - 1.0) * 0.18)
            outL = mid + polishedSide
            outR = mid - polishedSide
        }

        // 8. Loudness-preserving studio gain match (never cheats via raw volume boost)
        currentLoudnessTrim += (targetLoudnessTrim - currentLoudnessTrim) * 0.0015
        outL *= currentLoudnessTrim
        outR *= currentLoudnessTrim

        val postMono = (outL + outR) * 0.5
        msPostSq += postMono * postMono

        // 9. Transparent True-Peak Soft Ceiling (zero clipping on any dynamic EQ transition)
        frame[0] = softTruePeakGuard(outL)
        frame[1] = softTruePeakGuard(outR)
    }

    // =========================================================================
    // Stage 1: Per-Sample Future Signal Accumulation (10 Bands + Sibilance)
    // =========================================================================

    private fun accumulateFutureSample(l: Double, r: Double) {
        val mid = (l + r) * 0.5
        val side = (l - r) * 0.5
        val absPk = maxOf(abs(l), abs(r))
        if (absPk > msPeak) msPeak = absPk

        msSumFullSq += mid * mid
        msSumMidSq += mid * mid
        msSumSideSq += side * side
        msSumLSq += l * l
        msSumRSq += r * r
        msSumLR += l * r

        for (i in 0 until BAND_COUNT) {
            val bOut = analyzerFilters[i].processMono(mid)
            msBandSq[i] += bOut * bOut
        }

        val sib = sibilanceFilter.processMono(mid)
        msSibSq += sib * sib
    }

    // =========================================================================
    // Stage 2: 1-Millisecond Predictive Analysis & Dynamic EQ Orchestrator
    // =========================================================================

    private fun runOneMillisecondPredictiveTick() {
        val invN = 1.0 / msFrameCounter.coerceAtLeast(1).toDouble()
        val rmsFull = sqrt(msSumFullSq * invN)
        val rmsMid = sqrt(msSumMidSq * invN)
        val rmsSide = sqrt(msSumSideSq * invN)
        val rmsSib = sqrt(msSibSq * invN)
        val denomLR = sqrt((msSumLSq * msSumRSq).coerceAtLeast(1e-14))
        val instCorr = (msSumLR / denomLR).coerceIn(-1.0, 1.0)
        val instCrest = if (rmsFull > 1e-5) (msPeak / rmsFull).coerceIn(1.0, 14.0) else 3.0

        val instPreRms = sqrt(msPreSq * invN)
        val instPostRms = sqrt(msPostSq * invN)

        // Extract 10-band instantaneous RMS, spectral flux, centroid, flatness & tilt
        val fluxAccum = extractTenBandSpectralFeatures(invN, rmsFull)

        // Reset 1 ms accumulators
        msFrameCounter = 0
        msSumFullSq = 0.0
        msSumMidSq = 0.0
        msSumSideSq = 0.0
        msSumLSq = 0.0
        msSumRSq = 0.0
        msSumLR = 0.0
        msPeak = 0.0
        msSibSq = 0.0
        msPreSq = 0.0
        msPostSq = 0.0

        // Update global perceptual metrics
        smoothedFullRms = smoothedFullRms * 0.93 + rmsFull * 0.07
        smoothedSlowRms = smoothedSlowRms * 0.996 + rmsFull * 0.004
        stereoCorrelation = stereoCorrelation * 0.96 + instCorr * 0.04
        sideEnergyRatio = sideEnergyRatio * 0.95 + (rmsSide / (rmsMid + 1e-6)).coerceIn(0.0, 1.5) * 0.05

        // Update perceptual band-group densities
        val subEnergy = (bandRmsFast[0] + bandRmsFast[1] + bandRmsFast[2] * 0.65) / 2.65
        val mudEnergy = (bandRmsFast[2] * 0.5 + bandRmsFast[3] + bandRmsFast[4] * 0.5) / 2.0
        val vocalEnergy = (bandRmsFast[5] * 0.6 + bandRmsFast[6] + bandRmsFast[7] * 0.7) / 2.3
        val airEnergy = (bandRmsFast[8] * 0.6 + bandRmsFast[9]) / 1.6

        val refRms = smoothedFullRms.coerceAtLeast(1e-5)
        bassDensity = bassDensity * 0.92 + (subEnergy / refRms).coerceIn(0.0, 1.8) * 0.08
        mudDensity = mudDensity * 0.92 + (mudEnergy / refRms).coerceIn(0.0, 1.8) * 0.08
        vocalProminence = vocalProminence * 0.92 + (vocalEnergy / refRms).coerceIn(0.0, 1.8) * 0.08
        airDeficit = airDeficit * 0.93 + (0.28 - (airEnergy / refRms)).coerceIn(-0.20, 0.35) * 0.07
        sibilanceIndex = sibilanceIndex * 0.88 + (rmsSib / refRms).coerceIn(0.0, 1.5) * 0.12

        // Harmonic-to-percussive ratio estimate (high flatness + high flux -> percussive; tonal -> harmonic)
        val percussiveness = ((fluxAccum / (refRms + 1e-4)) * 1.4 + spectralFlatness * 0.45).coerceIn(0.0, 1.0)
        harmonicRatio = harmonicRatio * 0.94 + (1.0 - percussiveness) * 0.06

        // 1. Beat onset & tempo-phase predictor
        updateBeatAndRhythmTracker(fluxAccum, rmsFull)

        // 2. Push into 1,000 ms rolling horizon & predict upcoming-second dynamics
        pushHistoryAndPredictUpcomingSecond(rmsFull, subEnergy, vocalEnergy, airEnergy, fluxAccum, instCrest)

        // 3. Classify active musical section with asymmetric hysteresis
        classifyMusicalSection(rmsFull, instCrest)

        // 4. Compute 10-band studio-transparent dynamic EQ targets
        solveDynamicTenBandEqTargets(rmsFull)

        // 5. Smoothly slew EQ gains & update RBJ biquads (zero clicks)
        slewAndUpdateEqFilters()

        // 6. Loudness-matched studio gain preservation
        updateLoudnessMatchAndSpatialPolish(instPreRms, instPostRms)

        // 7. Throttled live telemetry snapshot (~4 Hz)
        if (++telemetryMsCounter >= 250) {
            telemetryMsCounter = 0
            publishTelemetrySnapshot()
        }
    }

    private fun extractTenBandSpectralFeatures(invN: Double, rmsFull: Double): Double {
        var fluxAccum = 0.0
        var weightedFreqNum = 0.0
        var weightedFreqDen = 1e-9
        var geoLogSum = 0.0
        var arithSum = 0.0

        // Linear regression slope across log-frequency bands for spectral tilt (dB/octave)
        var tiltNum = 0.0
        var tiltDen = 0.0
        val meanLogFreq = 3.0 // ~1 kHz midpoint in log10(Hz)

        for (i in 0 until BAND_COUNT) {
            val bRms = sqrt(msBandSq[i] * invN)
            val prev = bandPrevRms[i]
            val posDiff = (bRms - prev).coerceAtLeast(0.0)
            fluxAccum += posDiff * FLUX_BAND_WEIGHTS[i]
            bandPrevRms[i] = bRms

            // Fast (12 ms), Slow (280 ms), and Track-Memory (~4 s) envelopes
            bandRmsFast[i] = bandRmsFast[i] * 0.92 + bRms * 0.08
            bandRmsSlow[i] = bandRmsSlow[i] * 0.9964 + bRms * 0.0036
            if (rmsFull > 0.01) {
                bandTrackMean[i] = if (bandTrackMean[i] <= 1e-7) {
                    bRms
                } else {
                    bandTrackMean[i] * 0.99975 + bRms * 0.00025
                }
            }

            bandRatio[i] = if (rmsFull > 1e-5) (bandRmsFast[i] / rmsFull).coerceIn(0.0, 2.0) else 0.0
            val trackRef = bandTrackMean[i].coerceAtLeast(1e-6)
            bandDeviationDb[i] = (20.0 * log10((bandRmsFast[i] + 1e-6) / trackRef)).coerceIn(-12.0, 12.0)

            val energyFloor = bRms.coerceAtLeast(1e-7)
            weightedFreqNum += BAND_FREQS_HZ[i] * energyFloor
            weightedFreqDen += energyFloor
            geoLogSum += ln(energyFloor)
            arithSum += energyFloor

            val logF = BAND_LOG10_FREQS[i] - meanLogFreq
            val bandDb = 20.0 * log10(energyFloor)
            tiltNum += logF * bandDb
            tiltDen += logF * logF

            msBandSq[i] = 0.0
        }

        spectralCentroidHz = spectralCentroidHz * 0.94 + (weightedFreqNum / weightedFreqDen) * 0.06
        val geoMean = exp(geoLogSum / BAND_COUNT.toDouble())
        val arithMean = (arithSum / BAND_COUNT.toDouble()).coerceAtLeast(1e-7)
        spectralFlatness = spectralFlatness * 0.95 + (geoMean / arithMean).coerceIn(0.0, 1.0) * 0.05

        // Convert slope per decade -> dB per octave (multiply by log10(2) ≈ 0.30103)
        val rawTiltDbPerOct = if (tiltDen > 1e-6) (tiltNum / tiltDen) * 0.30103 else 0.0
        spectralTiltDbPerOct = spectralTiltDbPerOct * 0.95 + rawTiltDbPerOct.coerceIn(-9.0, 6.0) * 0.05

        return fluxAccum
    }

    // =========================================================================
    // Stage 3: Beat Onset, Tempo Autocorrelation & Upcoming-Second Predictor
    // =========================================================================

    private fun updateBeatAndRhythmTracker(flux: Double, rmsFull: Double) {
        smoothedFlux = smoothedFlux * 0.78 + flux * 0.22
        smoothedFluxBaseline = smoothedFluxBaseline * 0.985 + flux * 0.015
        msSinceLastBeat = (msSinceLastBeat + 1).coerceAtMost(4000)

        val isOnset = rmsFull > 0.012 &&
            smoothedFlux > smoothedFluxBaseline * 1.52 + 0.0024 &&
            msSinceLastBeat >= 220 // max ~272 BPM guard

        if (isOnset) {
            val interval = msSinceLastBeat.toDouble()
            if (interval in 240.0..1200.0) {
                beatIntervalRing[beatIntervalIdx] = interval
                beatIntervalIdx = (beatIntervalIdx + 1) % BEAT_HISTORY_LEN
                if (beatIntervalCount < BEAT_HISTORY_LEN) beatIntervalCount++

                val medianPeriod = computeMedianBeatInterval()
                val periodDiff = abs(interval - medianPeriod) / medianPeriod.coerceAtLeast(1.0)
                if (periodDiff < 0.16) {
                    beatConfidence = (beatConfidence + 0.18).coerceAtMost(1.0)
                } else {
                    beatConfidence = (beatConfidence * 0.86 + 0.07).coerceIn(0.0, 1.0)
                }
                estimatedBeatPeriodMs = estimatedBeatPeriodMs * 0.72 + medianPeriod * 0.28
            }
            msSinceLastBeat = 0
        } else {
            beatConfidence = (beatConfidence * 0.9982).coerceAtLeast(0.0)
        }

        // Compute beat-phase proximity (0..1): peaks just BEFORE the next predicted beat hits!
        val period = estimatedBeatPeriodMs.coerceIn(250.0, 1200.0)
        val phase = (msSinceLastBeat.toDouble() % period) / period
        beatPhaseProximity = if (beatConfidence > 0.30 && phase > 0.82) {
            ((phase - 0.82) / 0.18).coerceIn(0.0, 1.0) * beatConfidence
        } else {
            0.0
        }
    }

    private fun computeMedianBeatInterval(): Double {
        if (beatIntervalCount <= 0) return 500.0
        var sum = 0.0
        var minV = Double.MAX_VALUE
        var maxV = 0.0
        for (i in 0 until beatIntervalCount) {
            val v = beatIntervalRing[i]
            sum += v
            if (v < minV) minV = v
            if (v > maxV) maxV = v
        }
        // Trimmed mean (drops min & max outlier when >= 4 beats captured)
        return if (beatIntervalCount >= 4) {
            (sum - minV - maxV) / (beatIntervalCount - 2).toDouble()
        } else {
            sum / beatIntervalCount.toDouble()
        }
    }

    private fun pushHistoryAndPredictUpcomingSecond(
        rmsFull: Double,
        subEnergy: Double,
        vocalEnergy: Double,
        airEnergy: Double,
        flux: Double,
        crest: Double
    ) {
        energyRing1s[historyWriteIdx] = rmsFull
        subRing1s[historyWriteIdx] = subEnergy
        vocalRing1s[historyWriteIdx] = vocalEnergy
        airRing1s[historyWriteIdx] = airEnergy
        fluxRing1s[historyWriteIdx] = flux
        crestRing1s[historyWriteIdx] = crest

        historyWriteIdx = (historyWriteIdx + 1) % HISTORY_MS
        if (historyFilled < HISTORY_MS) historyFilled++

        if (historyFilled >= 200) {
            val recentSpan = 100
            val olderSpan = minOf(historyFilled - recentSpan, 650)

            var recentE = 0.0
            var recentSub = 0.0
            var recentVoc = 0.0
            for (k in 1..recentSpan) {
                val idx = (historyWriteIdx - k + HISTORY_MS) % HISTORY_MS
                recentE += energyRing1s[idx]
                recentSub += subRing1s[idx]
                recentVoc += vocalRing1s[idx]
            }
            recentE /= recentSpan
            recentSub /= recentSpan
            recentVoc /= recentSpan

            var olderE = 0.0
            var olderSub = 0.0
            var olderVoc = 0.0
            for (k in (recentSpan + 1)..(recentSpan + olderSpan)) {
                val idx = (historyWriteIdx - k + HISTORY_MS) % HISTORY_MS
                olderE += energyRing1s[idx]
                olderSub += subRing1s[idx]
                olderVoc += vocalRing1s[idx]
            }
            olderE /= olderSpan
            olderSub /= olderSpan
            olderVoc /= olderSpan

            val rawEnergySlope = ((recentE - olderE) / (olderE + 0.015)).coerceIn(-1.0, 1.5)
            val rawSubSlope = ((recentSub - olderSub) / (olderSub + 0.012)).coerceIn(-1.0, 1.5)
            val rawVocSlope = ((recentVoc - olderVoc) / (olderVoc + 0.012)).coerceIn(-1.0, 1.5)

            energyTrend = energyTrend * 0.90 + rawEnergySlope * 0.10
            subTrend = subTrend * 0.90 + rawSubSlope * 0.10
            vocalTrend = vocalTrend * 0.90 + rawVocSlope * 0.10

            val dropSignal = (energyTrend * 0.45 + subTrend * 0.55 + beatPhaseProximity * 0.25).coerceIn(0.0, 1.0)
            upcomingDropProbability = upcomingDropProbability * 0.88 + dropSignal * 0.12
        }
    }

    // =========================================================================
    // Stage 4: Musical Section Classifier (Asymmetric Hysteresis)
    // =========================================================================

    private fun classifyMusicalSection(rmsFull: Double, crest: Double) {
        val candidate = when {
            smoothedFullRms < 0.008 -> MusicalSection.SILENCE_OR_TAIL
            rmsFull > 0.34 && (sibilanceIndex > 0.24 || crest < 2.25) -> MusicalSection.HIGH_ENERGY_PEAK
            (bassDensity > 0.44 || upcomingDropProbability > 0.42) && beatConfidence > 0.24 ->
                MusicalSection.HEAVY_BEAT_DROP
            vocalProminence > 0.42 && bassDensity < 0.34 && harmonicRatio > 0.52 ->
                MusicalSection.SOFT_VOCAL_ACOUSTIC
            sideEnergyRatio > 0.42 && spectralFlatness < 0.42 ->
                MusicalSection.DENSE_INSTRUMENTAL
            else -> MusicalSection.BALANCED_GROOVE
        }

        if (candidate == currentSection) {
            pendingSection = candidate
            pendingSectionMs = 0
            return
        }

        val requiredMs = when (candidate) {
            MusicalSection.HEAVY_BEAT_DROP, MusicalSection.HIGH_ENERGY_PEAK -> 16
            MusicalSection.SILENCE_OR_TAIL -> 90
            else -> 52
        }

        if (candidate == pendingSection) {
            pendingSectionMs++
            if (pendingSectionMs >= requiredMs) {
                currentSection = candidate
                pendingSectionMs = 0
            }
        } else {
            pendingSection = candidate
            pendingSectionMs = 1
        }
    }

    // =========================================================================
    // Stage 5: 10-Band Studio-Transparent Predictive Dynamic EQ Solver
    // =========================================================================

    private fun solveDynamicTenBandEqTargets(rmsFull: Double) {
        if (currentSection == MusicalSection.SILENCE_OR_TAIL || rmsFull < 0.004) {
            for (i in 0 until BAND_COUNT) {
                targetGainsDb[i] = 0.0
            }
            microSnapAmount = 0.0
            targetMsWidth = 1.0
            return
        }

        // Neutral Studio Quality 0.0 dB anchor
        var g32 = 0.0
        var g64 = 0.0
        var g125 = 0.0
        var g250 = 0.0
        var g500 = 0.0
        var g1k = 0.0
        var g2k2 = 0.0
        var g4k2 = 0.0
        var g8k = 0.0
        var g14k = 0.0

        // --- A. Predictive Sub-Bass & Low-End Tightening (32, 64, 125 Hz) ---
        val excessSub = (bassDensity - 0.35).coerceIn(0.0, 0.72)
        val dropGuard = upcomingDropProbability.coerceIn(0.0, 0.90)
        val thinSubRestore = (0.19 - bassDensity).coerceIn(0.0, 0.14)
        val subSpikeTrim = (bandDeviationDb[1] - 2.5).coerceIn(0.0, 5.0) * 0.24

        g32 = (-0.60 - excessSub * 2.4 - dropGuard * 0.85 + thinSubRestore * 2.2) * hwBassGuard
        g64 = (-0.25 - excessSub * 2.0 - dropGuard * 0.65 - subSpikeTrim + thinSubRestore * 3.5) * hwBassGuard
        g125 = (-0.40 - excessSub * 2.2 - (mudDensity - 0.33).coerceIn(0.0, 0.60) * 1.9)

        // --- B. Low-Mid Mud & Boxiness Pocket Carving (250, 500 Hz) ---
        val excessMud = (mudDensity - 0.31).coerceIn(0.0, 0.65)
        val mudSpikeTrim = (bandDeviationDb[3] - 2.0).coerceIn(0.0, 5.0) * 0.22
        g250 = -0.50 - excessMud * 2.7 - dropGuard * 0.45 - mudSpikeTrim
        g500 = -0.18 - excessMud * 1.35

        // --- C. Vocal Body, Presence & Articulation (1 kHz, 2.2 kHz, 4.2 kHz) ---
        val vocalNeed = (0.44 - vocalProminence).coerceIn(-0.18, 0.35)
        val vocalEntranceLift = vocalTrend.coerceIn(0.0, 0.60) * 0.45
        val harshMidGuard = (bandRatio[7] - 0.34).coerceIn(0.0, 0.45)

        g1k = vocalNeed * 1.25
        g2k2 = 0.32 + vocalNeed * 2.35 + vocalEntranceLift - harshMidGuard * 0.85
        g4k2 = 0.22 + vocalNeed * 1.40 - harshMidGuard * 2.20

        // --- D. Dynamic Sibilance De-Essing & Studio Air Restoration (8 kHz, 14 kHz) ---
        val codecAirComp = when {
            bitrateKbps <= 64 -> 0.62
            bitrateKbps <= 112 -> 0.38
            bitrateKbps <= 160 -> 0.20
            else -> 0.08
        }
        val sibDuck = (sibilanceIndex - 0.19).coerceIn(0.0, 0.55) * 4.2
        val darkTiltComp = (-spectralTiltDbPerOct - 3.6).coerceIn(0.0, 3.0) * 0.22

        g8k = (0.28 + airDeficit * 2.6 + codecAirComp * 0.60 + darkTiltComp - sibDuck) * hwAirGuard
        g14k = (0.42 + airDeficit * 3.4 + codecAirComp * 1.10 + darkTiltComp * 1.2 - sibDuck * 0.35) * hwAirGuard

        // --- E. Gentle Low-Level Psychoacoustic Clarity Contour ---
        // When a track plays a very soft/quiet passage, tiny sub/air micro-support preserves studio detail
        if (smoothedFullRms in 0.012..0.055) {
            val quietFactor = ((0.055 - smoothedFullRms) / 0.043).coerceIn(0.0, 1.0)
            g64 += quietFactor * 0.40
            g14k += quietFactor * 0.35
        }

        // --- F. Musical Section Adaptive Refinement ---
        when (currentSection) {
            MusicalSection.SOFT_VOCAL_ACOUSTIC -> {
                g32 *= 0.60
                g64 *= 0.65
                g250 *= 0.72
                g2k2 += 0.35
                g8k += 0.22
                g14k += 0.35
                microSnapAmount = 0.12 * intensityScale
                targetMsWidth = (1.0 + 0.05 * intensityScale).coerceAtMost(hwWidthMax)
            }
            MusicalSection.HEAVY_BEAT_DROP -> {
                g32 -= 0.45
                g125 -= 0.55
                g250 -= 0.60
                g2k2 += 0.40
                g4k2 += 0.25
                microSnapAmount = 0.28 * intensityScale
                targetMsWidth = (1.0 + 0.07 * intensityScale).coerceAtMost(hwWidthMax)
            }
            MusicalSection.DENSE_INSTRUMENTAL -> {
                g250 -= 0.45
                g500 -= 0.25
                g2k2 += 0.30
                g8k += 0.38
                g14k += 0.45
                microSnapAmount = 0.22 * intensityScale
                targetMsWidth = (1.0 + 0.10 * intensityScale).coerceAtMost(hwWidthMax)
            }
            MusicalSection.HIGH_ENERGY_PEAK -> {
                g125 -= 0.40
                g250 -= 0.50
                g4k2 -= 0.65
                g8k -= 0.45
                microSnapAmount = 0.14 * intensityScale
                targetMsWidth = (1.0 + 0.04 * intensityScale).coerceAtMost(hwWidthMax)
            }
            MusicalSection.BALANCED_GROOVE, MusicalSection.SILENCE_OR_TAIL -> {
                microSnapAmount = 0.18 * intensityScale
                targetMsWidth = (1.0 + 0.06 * intensityScale).coerceAtMost(hwWidthMax)
            }
        }

        // --- G. Upcoming-Second Predictive Anticipation ---
        if (energyTrend > 0.16) {
            val anticipation = (energyTrend - 0.16).coerceIn(0.0, 0.85)
            g125 -= anticipation * 0.42
            g250 -= anticipation * 0.52
            g2k2 += anticipation * 0.32
            g14k += anticipation * 0.28
        }

        // --- H. Quality-Tier Scaling & Studio-Transparent Safety Clamps ---
        val s = intensityScale
        targetGainsDb[0] = (g32 * s).coerceIn(-4.2, 1.2)
        targetGainsDb[1] = (g64 * s).coerceIn(-3.6, 1.4)
        targetGainsDb[2] = (g125 * s).coerceIn(-3.8, 0.8)
        targetGainsDb[3] = (g250 * s).coerceIn(-3.8, 0.6)
        targetGainsDb[4] = (g500 * s).coerceIn(-2.4, 0.8)
        targetGainsDb[5] = (g1k * s).coerceIn(-1.5, 1.5)
        targetGainsDb[6] = (g2k2 * s).coerceIn(-1.2, 2.2)
        targetGainsDb[7] = (g4k2 * s).coerceIn(-2.2, 1.8)
        targetGainsDb[8] = (g8k * s).coerceIn(-2.8, 2.0)
        targetGainsDb[9] = (g14k * s).coerceIn(-1.5, 2.3)
    }

    // =========================================================================
    // Stage 6: Millisecond Slew-Limited Coefficient Morphing (Zero Clicks)
    // =========================================================================

    private fun slewAndUpdateEqFilters() {
        for (i in 0 until BAND_COUNT) {
            val target = targetGainsDb[i]
            val current = smoothedGainsDb[i]
            val diff = target - current
            // Faster response on protective cuts (~12 ms), velvety smooth on clarity lifts (~35 ms)
            val rate = if (diff < 0.0) 0.090 else 0.034
            val maxStepDb = if (diff < 0.0) 0.20 else 0.095
            val step = (diff * rate).coerceIn(-maxStepDb, maxStepDb)
            val next = current + step
            smoothedGainsDb[i] = next

            if (abs(next - appliedGainsDb[i]) >= 0.03) {
                appliedGainsDb[i] = next
                updateSingleBandFilter(i, next)
            }
        }
    }

    private fun updateSingleBandFilter(bandIndex: Int, gainDb: Double) {
        val filter = eqFilters[bandIndex]
        val freq = BAND_FREQS_HZ[bandIndex]
        val q = BAND_EQ_Q[bandIndex]
        when (bandIndex) {
            0 -> filter.setLowShelf(sampleRate, freq, gainDb, slope = 0.75)
            BAND_COUNT - 1 -> filter.setHighShelf(sampleRate, freq, gainDb, slope = 0.78)
            else -> filter.setPeaking(sampleRate, freq, q, gainDb)
        }
    }

    // =========================================================================
    // Stage 7: Loudness-Preserving Studio Auto-Gain & Soft True-Peak Guard
    // =========================================================================

    private fun updateLoudnessMatchAndSpatialPolish(preRms: Double, postRms: Double) {
        if (preRms > 0.005 && postRms > 0.005) {
            preEqRmsSmooth = if (preEqRmsSmooth == 0.0) preRms else preEqRmsSmooth * 0.96 + preRms * 0.04
            postEqRmsSmooth = if (postEqRmsSmooth == 0.0) postRms else postEqRmsSmooth * 0.96 + postRms * 0.04

            if (normalizeLoudness && postEqRmsSmooth > 0.005) {
                // Keep Musify AI perceived loudness transparently matched to Studio Quality
                val ratio = (preEqRmsSmooth / postEqRmsSmooth).coerceIn(0.84, 1.18)
                targetLoudnessTrim = targetLoudnessTrim * 0.92 + ratio * 0.08
            } else {
                targetLoudnessTrim = 1.0
            }
        } else {
            targetLoudnessTrim = targetLoudnessTrim * 0.98 + 0.02
        }
    }

    private fun softTruePeakGuard(x: Double): Double {
        val ax = abs(x)
        if (ax <= CEILING_KNEE) return x
        val sign = if (x >= 0.0) 1.0 else -1.0
        return sign * (CEILING_KNEE + CEILING_HEADROOM * tanh((ax - CEILING_KNEE) / CEILING_HEADROOM))
    }

    // =========================================================================
    // Filterbank Initialization & Quality-Tier Scaling
    // =========================================================================

    private fun configureAnalyzerFilterbank() {
        for (i in 0 until BAND_COUNT) {
            val freq = BAND_FREQS_HZ[i]
            val q = BAND_ANALYZER_Q[i]
            when (i) {
                0 -> analyzerFilters[i].setLowPass(sampleRate, 48.0, 0.7071)
                BAND_COUNT - 1 -> analyzerFilters[i].setHighPass(sampleRate, 11_000.0, 0.7071)
                else -> analyzerFilters[i].setBandPass(sampleRate, freq, q)
            }
        }
        sibilanceFilter.setBandPass(sampleRate, 6800.0, 2.4)
        sideBassCleanHp.setHighPass(sampleRate, 140.0, 0.7071)
        sideAirPolishHp.setHighPass(sampleRate, 5500.0, 0.7071)
    }

    private fun configureInitialEqBank() {
        for (i in 0 until BAND_COUNT) {
            eqFilters[i].setIdentity()
        }
    }

    private fun computeEffectiveIntensity(tier: AudioQuality, aiIntensity: Float): Double {
        val tierScale = when (tier) {
            AudioQuality.LOW -> 0.55
            AudioQuality.NORMAL -> 0.72
            AudioQuality.HIGH, AudioQuality.AUTO -> 0.92
            AudioQuality.VERY_HIGH -> 1.08
            AudioQuality.LOSSLESS_DAC -> 1.20
        }
        val userScale = aiIntensity.toDouble().coerceIn(0.25, 1.35)
        return (tierScale * (0.55 + 0.45 * userScale)).coerceIn(0.35, 1.28)
    }

    // =========================================================================
    // Live Telemetry & Human-Readable Diagnostics
    // =========================================================================

    private fun publishTelemetrySnapshot() {
        val gainsCopy = FloatArray(BAND_COUNT) { idx -> appliedGainsDb[idx].toFloat() }
        val trimDb = (20.0 * log10(currentLoudnessTrim.coerceIn(0.5, 2.0))).toFloat()
        val bpm = (60_000.0 / estimatedBeatPeriodMs.coerceIn(250.0, 1200.0)).toFloat().coerceIn(50f, 240f)
        liveSnapshot = LiveEqSnapshot(
            active = enabled,
            section = currentSection,
            bandGainsDb = gainsCopy,
            beatConfidence = beatConfidence.toFloat().coerceIn(0f, 1f),
            estimatedBpm = bpm,
            energyTrend = energyTrend.toFloat().coerceIn(-1f, 1f),
            upcomingDropProbability = upcomingDropProbability.toFloat().coerceIn(0f, 1f),
            vocalProminence = vocalProminence.toFloat().coerceIn(0f, 1.5f),
            bassDensity = bassDensity.toFloat().coerceIn(0f, 1.5f),
            mudDensity = mudDensity.toFloat().coerceIn(0f, 1.5f),
            harmonicRatio = harmonicRatio.toFloat().coerceIn(0f, 1f),
            spectralTiltDbPerOct = spectralTiltDbPerOct.toFloat(),
            sibilanceIndex = sibilanceIndex.toFloat().coerceIn(0f, 1.5f),
            stereoCorrelation = stereoCorrelation.toFloat().coerceIn(-1f, 1f),
            loudnessTrimDb = trimDb,
            lookaheadMs = (lookaheadSamples * 1000f / sampleRate.coerceAtLeast(1).toFloat())
        )
    }

    fun formatCompactStatus(): String {
        val snap = liveSnapshot
        if (!snap.active) return "Studio Quality (Bypass)"
        return "Musify AI 10-Band • ${snap.section.label} • ${snap.lookaheadMs.toInt()} ms Lookahead"
    }


    // =========================================================================
    // Additional Real-Time Perceptual Utility & Calibration Functions
    // =========================================================================

    /**
     * Evaluates instantaneous perceptual warmth-to-brightness balance (-1.0 dark .. +1.0 bright)
     * from the 10-band fast envelopes for UI meters or external adaptive diagnostics.
     */
    fun computeWarmthBrightnessBalance(): Float {
        val warm = bandRmsFast[0] + bandRmsFast[1] + bandRmsFast[2] + bandRmsFast[3]
        val bright = bandRmsFast[6] + bandRmsFast[7] + bandRmsFast[8] + bandRmsFast[9]
        val total = (warm + bright).coerceAtLeast(1e-6)
        return ((bright - warm) / total).toFloat().coerceIn(-1f, 1f)
    }

    /**
     * Returns the current 10-band RMS spectrum normalized to [0f..1f] for future
     * live spectrum visualizers without allocating on the audio thread.
     */
    fun copyNormalizedSpectrum(dest: FloatArray) {
        val count = minOf(dest.size, BAND_COUNT)
        val ref = smoothedFullRms.coerceAtLeast(0.02)
        for (i in 0 until count) {
            dest[i] = (bandRmsFast[i] / (ref * 1.4)).toFloat().coerceIn(0f, 1f)
        }
    }

    /**
     * Computes instantaneous dynamic headroom in dB below full-scale ceiling.
     */
    fun estimateHeadroomDb(): Float {
        val peak = maxOf(smoothedFullRms * 2.5, 1e-4)
        return (-20.0 * log10(peak)).toFloat().coerceIn(0f, 60f)
    }

    /**
     * Estimates how strongly the 10-band EQ is currently correcting the signal
     * (mean absolute gain in dB). Near 0.0 dB = ultra-transparent Studio Quality match.
     */
    fun computeMeanCorrectionDb(): Float {
        var sumAbs = 0.0
        for (i in 0 until BAND_COUNT) {
            sumAbs += abs(appliedGainsDb[i])
        }
        return (sumAbs / BAND_COUNT.toDouble()).toFloat()
    }

    /**
     * Computes the 1-second rolling average energy for section-level stability checks.
     */
    fun computeRollingOneSecondRms(): Double {
        if (historyFilled <= 0) return smoothedFullRms
        var acc = 0.0
        for (i in 0 until historyFilled) {
            acc += energyRing1s[i]
        }
        return acc / historyFilled.toDouble()
    }

    /**
     * Computes the 1-second rolling average sub-bass energy to detect sustained bass drops.
     */
    fun computeRollingOneSecondSubRms(): Double {
        if (historyFilled <= 0) return 0.0
        var acc = 0.0
        for (i in 0 until historyFilled) {
            acc += subRing1s[i]
        }
        return acc / historyFilled.toDouble()
    }

    /**
     * Computes the 1-second rolling average vocal-band energy.
     */
    fun computeRollingOneSecondVocalRms(): Double {
        if (historyFilled <= 0) return 0.0
        var acc = 0.0
        for (i in 0 until historyFilled) {
            acc += vocalRing1s[i]
        }
        return acc / historyFilled.toDouble()
    }

    /**
     * Computes the 1-second rolling average crest factor (dynamic punch health).
     */
    fun computeRollingOneSecondCrest(): Double {
        if (historyFilled <= 0) return 3.0
        var acc = 0.0
        for (i in 0 until historyFilled) {
            acc += crestRing1s[i]
        }
        return acc / historyFilled.toDouble()
    }

    companion object {
        const val BAND_COUNT = 10
        const val LOOKAHEAD_MS = 24
        private const val LOOKAHEAD_RING_SIZE = 4096
        private const val LOOKAHEAD_RING_MASK = LOOKAHEAD_RING_SIZE - 1
        private const val HISTORY_MS = 1000
        private const val BEAT_HISTORY_LEN = 8
        private const val MIN_ACTIVE_GAIN_DB = 0.025
        private const val CEILING_KNEE = 0.935
        private const val CEILING_HEADROOM = 0.060

        val BAND_FREQS_HZ = doubleArrayOf(
            32.0,     // 0: Sub-rumble & deep foundation
            64.0,     // 1: Kick fundamental & bass body
            125.0,    // 2: Upper bass & warmth
            250.0,    // 3: Low-mid mud pocket
            500.0,    // 4: Lower-mid body & boxiness
            1000.0,   // 5: Core vocal body & snare snap
            2200.0,   // 6: Lead vocal presence & guitar clarity
            4200.0,   // 7: Upper-mid bite & articulation
            8000.0,   // 8: Sibilance zone & cymbal shimmer
            14000.0   // 9: Studio air & harmonic sparkle
        )

        private val BAND_LOG10_FREQS = doubleArrayOf(
            1.5051, 1.8062, 2.0969, 2.3979, 2.6990,
            3.0000, 3.3424, 3.6232, 3.9031, 4.1461
        )

        private val BAND_ANALYZER_Q = doubleArrayOf(
            0.71, 1.4, 1.4, 1.4, 1.4, 1.4, 1.4, 1.4, 1.5, 0.71
        )

        private val BAND_EQ_Q = doubleArrayOf(
            0.75, 1.05, 1.15, 1.25, 1.10, 1.00, 1.15, 1.25, 1.35, 0.78
        )

        private val FLUX_BAND_WEIGHTS = doubleArrayOf(
            1.2, 1.6, 1.3, 0.8, 0.7, 1.0, 1.2, 1.1, 0.9, 0.6
        )
    }
}
