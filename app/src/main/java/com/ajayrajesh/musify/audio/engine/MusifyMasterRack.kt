package com.ajayrajesh.musify.audio.engine

import com.ajayrajesh.musify.audio.DspParams
import com.ajayrajesh.musify.audio.core.MusifyNeuralCore
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.SpatialAudioMode

/**
 * Musify Neural Sound Engine — Unified 64-Bit Master Rack (v1.5.0).
 *
 * Signal Flow:
 *   PCM Input -> HiRes DC Blocker -> AudioIntelligenceAnalyser (live PCM metrics)
 *   -> NeuralSoundController (single central decision plan, zero conflicting parallel routes)
 *   -> Coordinated DSP Stages (+ optional off-callback LiteRT chunk inference when model loaded)
 *   -> QualitySafetyValidator (true-peak ceiling, phase & clipping guard)
 *   -> 16-bit TPDF Noise-Shaped Quantization (honest Media3 AudioSink format).
 */
class MusifyMasterRack {

    private val hiResMaster = HiResPcmMasterStage()
    val analyser = AudioIntelligenceAnalyser()
    val controller = NeuralSoundController()
    val validator = QualitySafetyValidator()
    val liteRtRuntime = LiteRtAudioModelRuntime()
    val chunkScheduler = LookaheadAiChunkScheduler()

    val predictiveAiEq = MusifyAiPredictiveDynamicEqEngine()
    val firstAi = MusifyAiRestorationEngine()
    val secondAi = MusifySecondAiHarmonizer()
    private val selectiveEq = SelectiveAdaptiveEqStage()
    private val subBass = SubBassHarmonicsStage()
    private val codecRestorer = CodecRestorerStage()
    private val transientPunch = TransientPunchStage()
    private val vocalFocus = VocalCenterFocusStage()
    private val spatialDome = SpatialDomeStage()
    private val multibandDynamics = MultibandDynamicsStage()

    @Volatile
    private var activeSpatialMode: SpatialAudioMode = SpatialAudioMode.OFF
    private var activeQualityTier: AudioQuality = AudioQuality.LOSSLESS_DAC
    private var activeIntensity: Float = 1.0f
    private var activeNormalize: Boolean = true
    private var activeBitrateKbps: Int = 160
    private var activeCalibration: HardwareCalibration = OutputHardwareOptimizer.currentCalibration()
    private var activePlan: EnhancementDecisionPlan = EnhancementDecisionPlan(bypassAll = true)
    private var configuredSampleRate: Int = 48_000

    init {
        firstAi.linkedSecondAi = secondAi
    }

    private val stages: Array<AudioStage> = arrayOf(
        hiResMaster,
        predictiveAiEq,
        firstAi,
        secondAi,
        selectiveEq,
        subBass,
        codecRestorer,
        transientPunch,
        vocalFocus,
        spatialDome,
        multibandDynamics
    )

    fun configure(sampleRate: Int) {
        configuredSampleRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        analyser.configure(configuredSampleRate)
        for (stage in stages) {
            stage.configure(configuredSampleRate)
        }
        if (liteRtRuntime.isReadyForInference()) {
            chunkScheduler.start(configuredSampleRate, liteRtRuntime)
        }
    }

    fun updateParams(params: DspParams, calibration: HardwareCalibration = OutputHardwareOptimizer.currentCalibration()) {
        val prevMode = activeSpatialMode
        activeSpatialMode = params.spatialMode
        activeQualityTier = params.qualityTier
        activeIntensity = params.aiIntensity.coerceIn(0f, 1.35f)
        activeNormalize = params.normalizeLoudness
        activeBitrateKbps = params.bitrateKbps.coerceAtLeast(32)
        activeCalibration = calibration
        analyser.setSourceBitrate(activeBitrateKbps)

        if (prevMode != activeSpatialMode) {
            reset()
        }

        hiResMaster.setParams(enableNoiseShaping = params.noiseShaping)
        recomputePlanAndApplyStages(params.enabled)
    }

    private fun recomputePlanAndApplyStages(enabled: Boolean) {
        val effectiveMode = if (enabled) activeSpatialMode else SpatialAudioMode.OFF
        val plan = controller.decide(
            mode = effectiveMode,
            qualityTier = activeQualityTier,
            intensity = activeIntensity,
            analysis = analyser.latest,
            cal = activeCalibration,
            validatorTrim = validator.safetyTrimFactor,
            neuralModelActive = MusifyNeuralCore.isNeuralModelActive()
        )
        activePlan = plan

        if (plan.bypassAll) {
            predictiveAiEq.setConfig(
                enabled = false,
                qualityTier = activeQualityTier,
                aiIntensity = 0f,
                bitrateKbps = activeBitrateKbps,
                normalizeLoudness = false
            )
            selectiveEq.setMode(SpatialAudioMode.OFF)
            subBass.setParams(0f, 82f)
            codecRestorer.setParams(0f, 7800f, activeBitrateKbps)
            transientPunch.setParams(0f)
            vocalFocus.setParams(0f)
            spatialDome.setParams(1.0f, 110f, 0f)
            multibandDynamics.setParams(-5f, 1.0f, 24f, 150f, 0f)
            return
        }

        predictiveAiEq.setConfig(
            enabled = plan.usePredictiveDynamicEq,
            qualityTier = activeQualityTier,
            aiIntensity = activeIntensity,
            bitrateKbps = activeBitrateKbps,
            normalizeLoudness = activeNormalize,
            widthLimit = plan.stereoWidth,
            bassGuardScale = activeCalibration.bassScale,
            airGuardScale = activeCalibration.exciterScale
        )

        selectiveEq.setMode(if (plan.usePredictiveDynamicEq) SpatialAudioMode.OFF else effectiveMode)
        subBass.setParams(plan.subBassDrive, plan.subBassCutoffHz)
        codecRestorer.setParams(plan.airRestoreDrive, plan.airCutoffHz, activeBitrateKbps)
        transientPunch.setParams(plan.transientPunchDrive)
        vocalFocus.setParams(plan.vocalFocusDrive)
        spatialDome.setParams(plan.stereoWidth, plan.bassMonoHz, plan.domeAmbience)
        multibandDynamics.setParams(
            thresholdDb = plan.compThresholdDb,
            ratio = plan.compRatio,
            attackMs = 24f,
            releaseMs = 155f,
            makeupDb = plan.compMakeupDb
        )
    }

    fun processPreEq(frame: DoubleArray) {
        if (activePlan.bypassAll) return
        hiResMaster.processStereo(frame)

        // Feed real PCM sample into unified analyser; refresh controller plan every ~20 ms window
        if (analyser.ingestSample(frame[0], frame[1])) {
            recomputePlanAndApplyStages(enabled = true)
        }

        if (activePlan.usePredictiveDynamicEq) {
            predictiveAiEq.processStereo(frame)
        }
    }

    fun processPostEq(frame: DoubleArray) {
        if (activePlan.bypassAll) return
        if (!activePlan.usePredictiveDynamicEq) {
            selectiveEq.processStereo(frame)
            subBass.processStereo(frame)
            codecRestorer.processStereo(frame)
            transientPunch.processStereo(frame)
            vocalFocus.processStereo(frame)
            spatialDome.processStereo(frame)
            multibandDynamics.processStereo(frame)
        }
        // Final Quality & Safety Validator (true-peak ceiling + phase correlation guard)
        validator.validateAndProtect(frame)
    }

    fun quantize16Bit(sample: Double, isRight: Boolean): Short {
        return hiResMaster.quantize16Bit(sample, isRight)
    }

    fun reset() {
        analyser.reset()
        validator.reset()
        chunkScheduler.flushTimeline()
        for (stage in stages) {
            stage.reset()
        }
    }
}
