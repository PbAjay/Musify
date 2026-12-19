package com.ajayrajesh.musify.audio.engine

import com.ajayrajesh.musify.audio.DspParams
import com.ajayrajesh.musify.audio.core.MusifyNeuralCore
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.SpatialAudioMode

/**
 * Musify Neural Sound Engine — Unified 64-Bit Master Rack (v1.5.0 Complete).
 *
 * Connected End-to-End Signal Flow:
 *   PCM Input -> HiRes DC Blocker -> AudioIntelligenceAnalyser (live PCM metrics)
 *   -> NeuralSoundController (single central decision plan)
 *   -> First AI Adaptive Restoration (coordinated budget)
 *   -> LookaheadAiChunkScheduler (off-callback LiteRT chunk inference & blending when loaded)
 *   -> Mode DSP Stage (Predictive Dynamic EQ for Musify AI, or Mode Stages for Vocal/Dome/Bass)
 *   -> Second AI Complementary Refinement (mode-locked bass guard + anti-stacking telemetry)
 *   -> QualitySafetyValidator (true-peak ceiling + phase correlation guard)
 *   -> 16-bit TPDF Noise-Shaped Output (honest Media3 AudioSink format).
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

    // Ownership-safe LiteRT chunk staging buffer (scheduler copies into its 10-slot free pool)
    private var stagingChunk = FloatArray(LiteRtAudioModelRuntime.DEFAULT_CHUNK_FRAMES * 2)
    private var chunkWriteOffset: Int = 0
    private var activeNeuralChunk: FloatArray? = null
    private var neuralReadOffset: Int = 0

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
        val nextRate = sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)
        // A track-rate transition invalidates filter history and queued neural chunks.
        if (nextRate != configuredSampleRate) reset()
        configuredSampleRate = nextRate
        analyser.configure(configuredSampleRate)
        for (stage in stages) {
            stage.configure(configuredSampleRate)
        }
        startNeuralSchedulerIfModelReady()
    }

    fun startNeuralSchedulerIfModelReady() {
        if (liteRtRuntime.isReadyForInference()) {
            val neededFloats = liteRtRuntime.modelChunkFrames * 2
            if (stagingChunk.size != neededFloats) {
                stagingChunk = FloatArray(neededFloats)
            }
            chunkWriteOffset = 0
            chunkScheduler.recycleChunk(activeNeuralChunk)
            activeNeuralChunk = null
            neuralReadOffset = 0
            chunkScheduler.start(configuredSampleRate, liteRtRuntime, chunkFloatSize = neededFloats)
        } else {
            chunkScheduler.stop()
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
            rawCal = activeCalibration,
            validatorTrim = validator.safetyTrimFactor,
            neuralModelActive = liteRtRuntime.isReadyForInference()
        )
        activePlan = plan

        if (plan.bypassAll) {
            firstAi.setMasterConfig(
                enabled = false,
                qualityTier = activeQualityTier,
                aiIntensity = 0f,
                bassBias = 0f,
                airBias = 0f,
                punchBias = 0f,
                vocalBias = 0f,
                widthBias = 1.0f,
                normalizeLoudness = false
            )
            secondAi.setMasterConfig(
                enabled = false,
                qualityTier = activeQualityTier,
                aiIntensity = 0f,
                bassBias = 0f,
                vocalBias = 0f,
                widthBias = 1.0f,
                spatialMode = SpatialAudioMode.OFF
            )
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

        // First AI & Second AI run under strict controller budgets so modes never get unwanted bass!
        val firstAiIntensity = when (effectiveMode) {
            SpatialAudioMode.MUSIFY_AI -> (activeIntensity * 0.45f).coerceIn(0.20f, 0.60f)
            else -> (activeIntensity * 0.55f).coerceIn(0.20f, 0.75f)
        }
        val secondAiIntensity = when (effectiveMode) {
            SpatialAudioMode.MUSIFY_AI -> (activeIntensity * 0.42f).coerceIn(0.18f, 0.55f)
            else -> (activeIntensity * 0.48f).coerceIn(0.18f, 0.65f)
        }
        val safeBassBias = if (effectiveMode == SpatialAudioMode.DEEP_BASS) plan.subBassDrive else 0f

        firstAi.setMasterConfig(
            enabled = true,
            qualityTier = activeQualityTier,
            aiIntensity = firstAiIntensity,
            bassBias = safeBassBias,
            airBias = plan.airRestoreDrive.coerceAtLeast(if (effectiveMode == SpatialAudioMode.MUSIFY_AI) 0.25f else 0f),
            punchBias = plan.transientPunchDrive.coerceAtLeast(if (effectiveMode == SpatialAudioMode.MUSIFY_AI) 0.20f else 0f),
            vocalBias = plan.vocalFocusDrive.coerceAtLeast(if (effectiveMode == SpatialAudioMode.MUSIFY_AI) 0.35f else 0f),
            widthBias = plan.stereoWidth,
            normalizeLoudness = activeNormalize
        )
        secondAi.setMasterConfig(
            enabled = true,
            qualityTier = activeQualityTier,
            aiIntensity = secondAiIntensity,
            bassBias = safeBassBias,
            vocalBias = plan.vocalFocusDrive.coerceAtLeast(if (effectiveMode == SpatialAudioMode.MUSIFY_AI) 0.35f else 0f),
            widthBias = plan.stereoWidth,
            spatialMode = effectiveMode
        )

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

        // 1. Live PCM Audio Intelligence Analyser -> updates central decision plan every ~20 ms
        if (analyser.ingestSample(frame[0], frame[1])) {
            recomputePlanAndApplyStages(enabled = true)
        }

        // 2. Coordinated First AI Restoration (feeds live telemetry to Second AI automatically)
        firstAi.processStereo(frame)

        // 3. Real Non-Blocking LiteRT Neural Chunk Handoff & Blending (active ONLY if model is loaded)
        val neuralBlend = activePlan.neuralBlendWeight.toDouble()
        if (neuralBlend > 0.01 && chunkScheduler.isRunning()) {
            processNeuralLookaheadHandoff(frame, neuralBlend)
        }

        // 4. Predictive Millisecond Dynamic EQ (for Musify AI Adaptive mode)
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

        // 5. Coordinated Second AI Complementary Refinement (mode-locked bass guard + anti-stacking)
        secondAi.processStereo(frame)

        // 6. Final Quality & Safety Validator (true-peak ceiling + phase correlation protection)
        validator.validateAndProtect(frame)
    }

    private fun processNeuralLookaheadHandoff(frame: DoubleArray, blendWeight: Double) {
        if (chunkWriteOffset + 1 < stagingChunk.size) {
            stagingChunk[chunkWriteOffset++] = frame[0].toFloat()
            stagingChunk[chunkWriteOffset++] = frame[1].toFloat()
        }
        if (chunkWriteOffset >= stagingChunk.size) {
            chunkScheduler.offerUpcomingChunkCopy(stagingChunk)
            chunkWriteOffset = 0
        }

        var readBuf = activeNeuralChunk
        if (readBuf == null || neuralReadOffset + 1 >= readBuf.size) {
            if (readBuf != null) {
                chunkScheduler.recycleChunk(readBuf)
            }
            readBuf = chunkScheduler.pollEnhancedChunk()
            activeNeuralChunk = readBuf
            neuralReadOffset = 0
            if (readBuf != null) {
                MusifyNeuralCore.recordNeuralChunkBlended()
            }
        }
        if (readBuf != null && neuralReadOffset + 1 < readBuf.size) {
            val nL = readBuf[neuralReadOffset++].toDouble()
            val nR = readBuf[neuralReadOffset++].toDouble()
            val w = blendWeight.coerceIn(0.0, 0.75)
            frame[0] = frame[0] * (1.0 - w) + nL * w
            frame[1] = frame[1] * (1.0 - w) + nR * w
        }
    }

    fun quantize16Bit(sample: Double, isRight: Boolean): Short {
        return hiResMaster.quantize16Bit(sample, isRight)
    }

    fun quantize24Bit(sample: Double, isRight: Boolean): Int {
        return hiResMaster.quantize24Bit(sample, isRight)
    }

    fun reset() {
        analyser.reset()
        validator.reset()
        chunkScheduler.recycleChunk(activeNeuralChunk)
        chunkScheduler.flushTimeline()
        chunkWriteOffset = 0
        activeNeuralChunk = null
        neuralReadOffset = 0
        for (stage in stages) {
            stage.reset()
        }
    }
}
