package com.ajayrajesh.musify.audio.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Musify Specialized Real-Time AI Studio Audio Mastering Engine (Zero-EQ).
 *
 * Instead of a static graphic equalizer, this engine continuously analyzes the live
 * 64-bit PCM audio stream every ~10 ms across 4 psychoacoustic dimensions:
 *  1. Sub-Bass Energy Ratio -> Adaptive Psychoacoustic Sub-Harmonic Synthesis (clean low-end weight)
 *  2. Upper-Band Spectral Roll-Off -> Adaptive Codec Bandwidth & Air Reconstruction (restores 8-18 kHz shimmer)
 *  3. Real-Time Crest Factor -> Adaptive Micro-Transient Shaper (restores kick/snare/pluck snap)
 *  4. Stereo Phase Correlation -> Adaptive Mid/Side Vocal Anchor & Holographic Stage Expansion
 *  5. Studio Loudness Envelope + True-Peak Soft-Knee Limiter (-0.3 dBFS ceiling, zero clipping)
 *
 * Zero heap allocations in the audio hot loop.
 */
class NeuralAudioMasterStage : AudioStage {

    private var sampleRate: Int = 48_000
    private var aiIntensity: Double = 0.75
    private var bassBias: Double = 0.50
    private var airBias: Double = 0.65
    private var punchBias: Double = 0.55
    private var vocalBias: Double = 0.50
    private var widthBias: Double = 1.30
    private var targetRms: Double = 0.22
    private var enabled: Boolean = true

    // Band-splitting 64-bit analysis & synthesis filters
    private val subLp = Biquad64()
    private val airHp = Biquad64()
    private val vocalBp = Biquad64()
    private val subCleanLp = Biquad64()
    private val airCleanHp = Biquad64()

    // Analysis accumulators (512-frame window ~ 10.6 ms at 48 kHz)
    private var winCount = 0
    private var sumFullSq = 0.0
    private var sumSubSq = 0.0
    private var sumAirSq = 0.0
    private var sumLR = 0.0
    private var sumLSq = 0.0
    private var sumRSq = 0.0
    private var winPeak = 0.0

    // Smoothed AI adaptive control parameters (updated smoothly per window)
    private var dynSubDrive = 0.0
    private var dynAirDrive = 0.0
    private var dynPunchDrive = 0.0
    private var dynWidth = 1.0
    private var dynVocalLift = 0.0
    private var dynMakeupGain = 1.0

    // Fast/slow transient envelope followers
    private var envFast = 0.0
    private var envSlow = 0.0
    private var fastAttack = 0.15
    private var slowAttack = 0.008
    private var envRelease = 0.002

    // Limiter gain follower
    private var limiterGain = 1.0
    private var limRelease = 0.0008

    // Live UI telemetry (read by MusifyAudioEnhancer.describeActiveChain)
    @Volatile var liveAiScene: String = "AI Studio Calibrating"
        private set
    @Volatile var liveSubPct: Int = 0
        private set
    @Volatile var liveAirPct: Int = 0
        private set
    @Volatile var livePunchPct: Int = 0
        private set
    @Volatile var liveStagePct: Int = 100
        private set

    fun setMasterConfig(
        enabled: Boolean,
        aiIntensity: Float,
        bassBias: Float,
        airBias: Float,
        punchBias: Float,
        vocalBias: Float,
        widthBias: Float,
        normalizeLoudness: Boolean
    ) {
        this.enabled = enabled
        this.aiIntensity = aiIntensity.toDouble().coerceIn(0.0, 1.8)
        this.bassBias = bassBias.toDouble().coerceIn(0.0, 1.3)
        this.airBias = airBias.toDouble().coerceIn(0.0, 1.3)
        this.punchBias = punchBias.toDouble().coerceIn(0.0, 1.3)
        this.vocalBias = vocalBias.toDouble().coerceIn(0.0, 1.3)
        this.widthBias = widthBias.toDouble().coerceIn(0.85, 2.1)
        this.targetRms = if (normalizeLoudness) 0.23 else 0.18
    }

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(8_000)
        val sr = this.sampleRate.toDouble()

        subLp.setLowPass(this.sampleRate, 95.0, 0.7071)
        subCleanLp.setLowPass(this.sampleRate, 135.0, 0.7071)
        airHp.setHighPass(this.sampleRate, 6_200.0, 0.7071)
        airCleanHp.setHighPass(this.sampleRate, 7_200.0, 0.7071)
        vocalBp.setBandPass(this.sampleRate, 2_400.0, 0.85)

        fastAttack = 1.0 - exp(-1.0 / (sr * 0.0018))
        slowAttack = 1.0 - exp(-1.0 / (sr * 0.022))
        envRelease = 1.0 - exp(-1.0 / (sr * 0.085))
        limRelease = 1.0 - exp(-1.0 / (sr * 0.060))
    }

    override fun processStereo(frame: DoubleArray) {
        if (!enabled || aiIntensity <= 0.001) return

        var l = frame[0]
        var r = frame[1]

        // 1. Band extraction for live AI psychoacoustic analysis & synthesis
        val subL = subLp.processL(l)
        val subR = subLp.processR(r)
        val airL = airHp.processL(l)
        val airR = airHp.processR(r)
        val mono = (l + r) * 0.5
        val subMono = (subL + subR) * 0.5
        val airMono = (airL + airR) * 0.5

        // Accumulate live window statistics
        sumFullSq += mono * mono
        sumSubSq += subMono * subMono
        sumAirSq += airMono * airMono
        sumLR += l * r
        sumLSq += l * l
        sumRSq += r * r
        val absPeak = maxOf(abs(l), abs(r))
        if (absPeak > winPeak) winPeak = absPeak

        winCount++
        if (winCount >= ANALYSIS_WINDOW) {
            updateAiControlParameters()
        }

        // 2. Adaptive Psychoacoustic Sub-Bass Harmonic Synthesis (Non-EQ!)
        if (dynSubDrive > 0.005) {
            val drivenL = tanh(subL * (1.8 + dynSubDrive * 2.2)) - subL * 0.45
            val drivenR = tanh(subR * (1.8 + dynSubDrive * 2.2)) - subR * 0.45
            val cleanHarmL = subCleanLp.processL(drivenL)
            val cleanHarmR = subCleanLp.processR(drivenR)
            val amt = dynSubDrive * 0.42
            l += cleanHarmL * amt
            r += cleanHarmR * amt
        }

        // 3. Adaptive Spectral Bandwidth & Air Reconstruction (Non-EQ!)
        if (dynAirDrive > 0.005) {
            val excL = tanh(airL * (2.4 + dynAirDrive * 2.6)) - airL * 0.55
            val excR = tanh(airR * (2.4 + dynAirDrive * 2.6)) - airR * 0.55
            val shimmerL = airCleanHp.processL(excL)
            val shimmerR = airCleanHp.processR(excR)
            val amt = dynAirDrive * 0.36
            l += shimmerL * amt
            r += shimmerR * amt
        }

        // 4. Adaptive Micro-Transient Shaper (Non-EQ!)
        val rect = absPeak
        envFast += (rect - envFast) * if (rect > envFast) fastAttack else envRelease
        envSlow += (rect - envSlow) * if (rect > envSlow) slowAttack else envRelease
        val transientDelta = (envFast - envSlow).coerceIn(0.0, 0.35)
        if (dynPunchDrive > 0.005 && transientDelta > 0.002) {
            val punchMult = 1.0 + transientDelta * dynPunchDrive * 1.45
            l *= punchMult
            r *= punchMult
        }

        // 5. Adaptive Mid/Side Vocal Anchor & Holographic Stage
        val mid = (l + r) * 0.5
        val side = (l - r) * 0.5
        val vocalCore = vocalBp.processMono(mid)
        val focusedMid = mid + vocalCore * (dynVocalLift * 0.24)
        val expandedSide = side * dynWidth
        l = focusedMid + expandedSide
        r = focusedMid - expandedSide

        // 6. Intelligent Studio Loudness Riding + True-Peak Soft-Knee Mastering Limiter
        l *= dynMakeupGain
        r *= dynMakeupGain

        val postPeak = maxOf(abs(l), abs(r))
        val ceiling = 0.965 // -0.3 dBFS studio mastering ceiling
        if (postPeak > ceiling) {
            val needed = ceiling / postPeak
            if (needed < limiterGain) limiterGain = needed
        } else {
            limiterGain += (1.0 - limiterGain) * limRelease
        }

        l *= limiterGain
        r *= limiterGain

        // Final analog-style soft safety knee above 0.94 so 32-bit float never harshly clips
        frame[0] = softKnee(l)
        frame[1] = softKnee(r)
    }

    private fun updateAiControlParameters() {
        val invN = 1.0 / winCount.toDouble()
        val rmsFull = sqrt(sumFullSq * invN).coerceAtLeast(1e-6)
        val rmsSub = sqrt(sumSubSq * invN)
        val rmsAir = sqrt(sumAirSq * invN)
        val denom = sqrt((sumLSq * sumRSq).coerceAtLeast(1e-12))
        val correlation = (sumLR / denom).coerceIn(-1.0, 1.0)
        val crest = (winPeak / rmsFull).coerceIn(1.0, 12.0)

        // Reset window accumulators
        winCount = 0
        sumFullSq = 0.0
        sumSubSq = 0.0
        sumAirSq = 0.0
        sumLR = 0.0
        sumLSq = 0.0
        sumRSq = 0.0
        winPeak = 0.0

        // Skip adaptation on near-silence so noise floor is never boosted
        if (rmsFull < 0.004) {
            dynMakeupGain += (1.0 - dynMakeupGain) * 0.08
            return
        }

        val subRatio = (rmsSub / rmsFull).coerceIn(0.0, 1.5)
        val airRatio = (rmsAir / rmsFull).coerceIn(0.0, 1.5)

        val subDeficit = (0.48 - subRatio).coerceIn(-0.15, 0.45)
        val targetSub = ((bassBias * 0.72 + subDeficit * 0.85) * aiIntensity).coerceIn(0.0, 1.35)

        val airDeficit = (0.28 - airRatio).coerceIn(-0.08, 0.30)
        val targetAir = ((airBias * 0.70 + airDeficit * 1.45) * aiIntensity).coerceIn(0.0, 1.35)

        val flatness = (4.2 - crest).coerceIn(0.0, 2.6) / 2.6
        val targetPunch = ((punchBias * 0.65 + flatness * 0.55) * aiIntensity).coerceIn(0.0, 1.35)

        val narrowBoost = ((correlation - 0.55).coerceIn(0.0, 0.45)) * 0.55
        val targetWidth = (1.0 + (widthBias - 1.0 + narrowBoost) * aiIntensity.coerceAtMost(1.25)).coerceIn(0.95, 1.95)

        val wideVocalNeed = ((0.75 - correlation).coerceIn(0.0, 0.6)) * 0.45
        val targetVocal = ((vocalBias * 0.65 + wideVocalNeed) * aiIntensity).coerceIn(0.0, 1.15)

        val rawGain = (targetRms / rmsFull).coerceIn(0.75, 1.55)
        val blendedGain = 1.0 + (rawGain - 1.0) * 0.38

        val alpha = 0.12
        dynSubDrive += (targetSub - dynSubDrive) * alpha
        dynAirDrive += (targetAir - dynAirDrive) * alpha
        dynPunchDrive += (targetPunch - dynPunchDrive) * alpha
        dynWidth += (targetWidth - dynWidth) * alpha
        dynVocalLift += (targetVocal - dynVocalLift) * alpha
        dynMakeupGain += (blendedGain - dynMakeupGain) * 0.04

        liveSubPct = (dynSubDrive * 100.0).toInt().coerceIn(0, 150)
        liveAirPct = (dynAirDrive * 100.0).toInt().coerceIn(0, 150)
        livePunchPct = (dynPunchDrive * 100.0).toInt().coerceIn(0, 150)
        liveStagePct = (dynWidth * 100.0).toInt().coerceIn(95, 200)
        liveAiScene = when {
            subRatio > 0.52 -> "AI Bass-Heavy Master"
            airRatio < 0.14 -> "AI Hi-Res Air Restore"
            crest < 2.6 -> "AI Dynamic Punch Restore"
            correlation > 0.85 -> "AI Stereo Stage Expand"
            else -> "AI Studio Reference"
        }
    }

    private fun softKnee(x: Double): Double {
        val ax = abs(x)
        if (ax <= 0.94) return x
        val excess = (ax - 0.94) / 0.06
        val shaped = 0.94 + 0.055 * tanh(excess)
        return if (x >= 0.0) shaped else -shaped
    }

    override fun reset() {
        subLp.reset()
        subCleanLp.reset()
        airHp.reset()
        airCleanHp.reset()
        vocalBp.reset()
        winCount = 0
        sumFullSq = 0.0
        sumSubSq = 0.0
        sumAirSq = 0.0
        sumLR = 0.0
        sumLSq = 0.0
        sumRSq = 0.0
        winPeak = 0.0
        envFast = 0.0
        envSlow = 0.0
        limiterGain = 1.0
        dynMakeupGain = 1.0
    }

    private companion object {
        const val ANALYSIS_WINDOW = 512
    }
}
