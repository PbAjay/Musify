package com.ajayrajesh.musify.audio.engine

import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.SpatialAudioMode
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Musify Second-Stage Coordinated Harmonic, Transient & Stereo Refinement Stage.
 *
 * Works strictly in complement to [MusifyAiRestorationEngine] via [AiSpectralTelemetry]:
 *  - Detects what First Stage already enhanced ([firstAiSubDrive], [firstAiAirDrive],
 *    [firstAiPunchDrive]) and reduces its own drive automatically to prevent double-stacking.
 *  - Enforces [spatialMode] directly: Crystal Vocals, 3D Atmos Dome, and Studio Quality
 *    strictly lock low-end harmonic warmth to `0.0`.
 *  - Reports honest processing tiers (no artificial 1x–10000x quality multiplier claims).
 */
class MusifySecondAiHarmonizer : AudioStage {

    data class AiSpectralTelemetry(
        val subRatio: Double = 0.35,
        val airRatio: Double = 0.20,
        val vocalRatio: Double = 0.45,
        val crestFactor: Double = 3.5,
        val stereoCorrelation: Double = 0.65,
        val rmsLevel: Double = 0.18,
        val firstAiSubDrive: Double = 0.0,
        val firstAiAirDrive: Double = 0.0,
        val firstAiPunchDrive: Double = 0.0
    )

    private var sampleRate: Int = 48_000
    private var enabled: Boolean = false
    private var spatialMode: SpatialAudioMode = SpatialAudioMode.OFF
    private var qualityTier: AudioQuality = AudioQuality.LOSSLESS_DAC
    private var aiIntensity: Double = 1.0
    private var bassBias: Double = 0.0
    private var vocalBias: Double = 0.50
    private var widthBias: Double = 1.05

    private val bodyLp = Biquad64()
    private val bodyHp = Biquad64()
    private val airHp = Biquad64()
    private val airCleanHp = Biquad64()
    private val sideBassHp = Biquad64()

    private var fastEnv: Double = 0.0
    private var slowEnv: Double = 0.0
    private var fastCoef: Double = 0.0
    private var slowCoef: Double = 0.0

    private var warmHarmonicWeight: Double = 0.0
    private var airHarmonicWeight: Double = 0.0
    private var microAttackWeight: Double = 0.0
    private var depthWidthWeight: Double = 1.0
    private var smoothCoef: Double = 0.0

    private var targetWarm: Double = 0.0
    private var targetAir: Double = 0.0
    private var targetAttack: Double = 0.0
    private var targetWidth: Double = 1.0

    @Volatile
    var liveCoProcessorBadge: String = "Refinement Standby"
        private set

    fun setMasterConfig(
        enabled: Boolean,
        qualityTier: AudioQuality,
        aiIntensity: Float,
        bassBias: Float = 0.0f,
        vocalBias: Float = 0.50f,
        widthBias: Float = 1.05f,
        spatialMode: SpatialAudioMode = SpatialAudioMode.MUSIFY_AI
    ) {
        this.enabled = enabled && spatialMode != SpatialAudioMode.OFF
        this.spatialMode = spatialMode
        this.qualityTier = qualityTier
        this.aiIntensity = aiIntensity.toDouble().coerceIn(0.0, 1.5)
        // Mode-enforced bass protection: Crystal Vocal, 3D Atmos Dome & Studio Quality NEVER add bass warmth
        val bassAllowed = spatialMode == SpatialAudioMode.DEEP_BASS || spatialMode == SpatialAudioMode.MUSIFY_AI
        this.bassBias = if (bassAllowed) bassBias.toDouble().coerceIn(0.0, 1.2) else 0.0
        this.vocalBias = vocalBias.toDouble().coerceIn(0.0, 1.3)
        this.widthBias = widthBias.toDouble().coerceIn(0.85, 1.8)

        if (!this.enabled || this.aiIntensity <= 0.01) {
            targetWarm = 0.0
            targetAir = 0.0
            targetAttack = 0.0
            targetWidth = 1.0
            liveCoProcessorBadge = "Studio Quality (Bypass)"
        }
    }

    /**
     * Complementary refinement calculation driven by First Stage telemetry.
     * Automatically scales back any feature First Stage already enhanced so two stages
     * never stack excessive bass, brightness, or transients on top of each other.
     */
    fun syncFromFirstAi(telemetry: AiSpectralTelemetry) {
        if (!enabled || aiIntensity <= 0.01 || spatialMode == SpatialAudioMode.OFF) {
            targetWarm = 0.0
            targetAir = 0.0
            targetAttack = 0.0
            targetWidth = 1.0
            liveCoProcessorBadge = "Studio Quality (Bypass)"
            return
        }

        // Quiet-passage guard: never boost background noise floor
        if (telemetry.rmsLevel < 0.008) {
            targetWarm = 0.0
            targetAir = 0.0
            targetAttack = 0.0
            targetWidth = 1.0
            return
        }

        val tierScale = when (qualityTier) {
            AudioQuality.LOW -> 0.45
            AudioQuality.NORMAL -> 0.65
            AudioQuality.HIGH, AudioQuality.AUTO -> 0.85
            AudioQuality.VERY_HIGH -> 1.00
            AudioQuality.LOSSLESS_DAC -> 1.12
        }
        val drive = (aiIntensity * tierScale).coerceIn(0.0, 1.25)

        // 1. Strict mode-locked low-end warmth (0.0 on Crystal Vocals, 3D Dome, Studio Quality, or bass-heavy tracks)
        val modeAllowsBass = spatialMode == SpatialAudioMode.DEEP_BASS
        val subComplementaryFactor = (1.0 - telemetry.firstAiSubDrive * 0.85).coerceIn(0.0, 1.0)
        val bodyNeed = (0.34 - telemetry.subRatio).coerceIn(0.0, 0.22)
        targetWarm = if (!modeAllowsBass || bassBias <= 0.12) {
            0.0
        } else {
            (bodyNeed * bassBias * 0.60 * subComplementaryFactor * drive).coerceIn(0.0, 0.22)
        }

        // 2. Complementary upper-harmonic air (backs off on already-bright audio or when First Stage added air)
        val airComplementaryFactor = (1.0 - telemetry.firstAiAirDrive * 0.70).coerceIn(0.15, 1.0)
        val airNeed = (0.26 - telemetry.airRatio).coerceIn(0.0, 0.24)
        val vocalAirScale = if (vocalBias >= 0.70) 1.15 else 1.0
        targetAir = (airNeed * 0.72 * vocalAirScale * airComplementaryFactor * drive).coerceIn(0.0, 0.24)

        // 3. Complementary micro-transient refinement (backs off when First Stage already snapped transients)
        val punchComplementaryFactor = (1.0 - telemetry.firstAiPunchDrive * 0.75).coerceIn(0.15, 1.0)
        val flatness = ((4.1 - telemetry.crestFactor) / 3.0).coerceIn(0.0, 1.0)
        targetAttack = (flatness * 0.22 * punchComplementaryFactor * drive).coerceIn(0.0, 0.24)

        // 4. Phase-safe stereo coherence (never over-widens already wide recordings)
        val narrowNeed = ((telemetry.stereoCorrelation - 0.58) * 0.30).coerceIn(0.0, 0.16)
        val widthIntent = (widthBias - 1.0).coerceIn(0.0, 0.50)
        targetWidth = if (telemetry.stereoCorrelation < 0.25) {
            1.0
        } else {
            (1.0 + (widthIntent * 0.18 + narrowNeed * 0.45) * drive).coerceIn(1.0, 1.22)
        }

        val tierName = when (qualityTier) {
            AudioQuality.LOW -> "Subtle"
            AudioQuality.NORMAL -> "Balanced"
            AudioQuality.HIGH, AudioQuality.AUTO -> "Detailed"
            AudioQuality.VERY_HIGH -> "Studio Pro"
            AudioQuality.LOSSLESS_DAC -> "Reference"
        }
        liveCoProcessorBadge = "Refinement Active ($tierName)"
    }

    fun currentTargetWarmth(): Double = targetWarm

    override fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        val sr = this.sampleRate.toDouble()
        bodyLp.setLowPass(this.sampleRate, 185.0, 0.7071)
        bodyHp.setHighPass(this.sampleRate, 32.0, 0.7071)
        airHp.setHighPass(this.sampleRate, 8200.0, 0.7071)
        airCleanHp.setHighPass(this.sampleRate, 9200.0, 0.7071)
        sideBassHp.setHighPass(this.sampleRate, 125.0, 0.7071)
        fastCoef = exp(-1.0 / (0.0018 * sr))
        slowCoef = exp(-1.0 / (0.032 * sr))
        smoothCoef = onePoleCoef(0.025, this.sampleRate)
    }

    override fun processStereo(frame: DoubleArray) {
        if (!enabled || aiIntensity <= 0.01 || spatialMode == SpatialAudioMode.OFF) return

        warmHarmonicWeight = targetWarm + (warmHarmonicWeight - targetWarm) * smoothCoef
        airHarmonicWeight = targetAir + (airHarmonicWeight - targetAir) * smoothCoef
        microAttackWeight = targetAttack + (microAttackWeight - targetAttack) * smoothCoef
        depthWidthWeight = targetWidth + (depthWidthWeight - targetWidth) * smoothCoef

        var l = frame[0]
        var r = frame[1]

        if (warmHarmonicWeight > 0.002) {
            val mono = (l + r) * 0.5
            val body = bodyLp.processMono(bodyHp.processMono(mono))
            val h = tanh(body * 2.0) - body * 0.78
            val add = h * warmHarmonicWeight * 0.30
            l += add
            r += add
        }

        if (microAttackWeight > 0.002) {
            val peak = maxOf(abs(l), abs(r))
            fastEnv = fastCoef * fastEnv + (1.0 - fastCoef) * peak
            slowEnv = slowCoef * slowEnv + (1.0 - slowCoef) * peak
            val snap = (fastEnv - slowEnv).coerceIn(0.0, 0.24)
            val boost = 1.0 + snap * microAttackWeight * 1.05
            l *= boost
            r *= boost
        }

        if (airHarmonicWeight > 0.002) {
            val hiL = airHp.processL(l)
            val hiR = airHp.processR(r)
            val genL = airCleanHp.processL(tanh(hiL * 2.1 + hiL * hiL * 0.20) - hiL * 0.62)
            val genR = airCleanHp.processR(tanh(hiR * 2.1 + hiR * hiR * 0.20) - hiR * 0.62)
            val airAmt = airHarmonicWeight * 0.26
            l += genL * airAmt
            r += genR * airAmt
        }

        if (depthWidthWeight > 1.005) {
            val mid = (l + r) * 0.5
            val rawSide = (l - r) * 0.5
            val cleanSide = sideBassHp.processMono(rawSide)
            val lowSide = rawSide - cleanSide
            val outSide = lowSide * 0.72 + cleanSide * depthWidthWeight
            l = mid + outSide
            r = mid - outSide
        }

        frame[0] = softGuard(l)
        frame[1] = softGuard(r)
    }

    private fun softGuard(x: Double): Double {
        if (x.isNaN() || x.isInfinite()) return 0.0
        val ax = abs(x)
        if (ax <= 0.94) return x
        val sign = if (x >= 0.0) 1.0 else -1.0
        return sign * (0.94 + 0.055 * tanh((ax - 0.94) / 0.055))
    }

    override fun reset() {
        bodyLp.reset()
        bodyHp.reset()
        airHp.reset()
        airCleanHp.reset()
        sideBassHp.reset()
        fastEnv = 0.0
        slowEnv = 0.0
        warmHarmonicWeight = 0.0
        airHarmonicWeight = 0.0
        microAttackWeight = 0.0
        depthWidthWeight = 1.0
    }
}
