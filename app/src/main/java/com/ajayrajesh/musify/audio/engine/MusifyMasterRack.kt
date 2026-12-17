package com.ajayrajesh.musify.audio.engine

import com.ajayrajesh.musify.audio.DspParams
import com.ajayrajesh.musify.model.SpatialAudioMode

/**
 * Musify 64-Bit Master Audio Rack.
 *
 * - MUSIFY_AI (Adaptive): Routes through the dedicated Studio-Transparent 10-Band
 *   Predictive Millisecond Dynamic EQ Engine ([predictiveAiEq]) with 24 ms lookahead
 *   and zero heavy color-stacking, preserving Studio Quality clarity while adapting
 *   every millisecond to each section of the song.
 * - CRYSTAL_VOCAL / CONCERT_3D / DEEP_BASS: Preserves each mode's dedicated Zero-EQ
 *   & selective control stages untouched.
 * - OFF (Studio Quality): Full bypass.
 *
 * Live FX (reverb, 8D-128D orbit, speaker flow, lo-fi warmth) run last in every mode via
 * [liveFx], and also run when the spatial mode is OFF (see [isFxActive]).
 */
class MusifyMasterRack {

    private val hiResMaster = HiResPcmMasterStage()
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
    private val liveFx = LiveAudioFxStage()

    @Volatile
    private var activeSpatialMode: SpatialAudioMode = SpatialAudioMode.OFF

    @Volatile
    private var fxActive: Boolean = false

    /** True while any live FX (reverb, 8D orbit, lo-fi warmth) is switched on. */
    val isFxActive: Boolean get() = fxActive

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
        multibandDynamics,
        liveFx
    )

    /** Everything except the FX stage: FX orbit/reverb state must survive spatial-mode switches. */
    private val modeStages: Array<AudioStage> = stages.filter { it !== liveFx }.toTypedArray()

    fun configure(sampleRate: Int) {
        for (stage in stages) {
            stage.configure(sampleRate)
        }
    }

    fun updateParams(params: DspParams) {
        val prevMode = activeSpatialMode
        activeSpatialMode = params.spatialMode
        if (prevMode != activeSpatialMode) {
            // Clear stale filter states on mode transitions so no EQ leaks across modes
            for (stage in modeStages) stage.reset()
        }

        val isMusifyAi = params.enabled && params.spatialMode == SpatialAudioMode.MUSIFY_AI
        hiResMaster.setParams(enableNoiseShaping = params.noiseShaping)

        predictiveAiEq.setConfig(
            enabled = isMusifyAi,
            qualityTier = params.qualityTier,
            aiIntensity = params.aiIntensity,
            bitrateKbps = params.bitrateKbps,
            normalizeLoudness = params.normalizeLoudness,
            widthLimit = params.width.coerceIn(1.0f, 1.16f),
            bassGuardScale = 1.0f,
            airGuardScale = 1.0f
        )

        val legacyActive = params.enabled && !isMusifyAi && params.spatialMode != SpatialAudioMode.OFF
        firstAi.setMasterConfig(
            enabled = legacyActive && params.aiIntensity > 0.01f,
            qualityTier = params.qualityTier,
            aiIntensity = params.aiIntensity,
            bassBias = params.bassAmount,
            airBias = params.exciterAmount,
            punchBias = params.transientPunch,
            vocalBias = params.vocalFocus,
            widthBias = params.width,
            normalizeLoudness = params.normalizeLoudness
        )
        secondAi.setMasterConfig(
            enabled = legacyActive && params.aiIntensity > 0.01f,
            qualityTier = params.qualityTier,
            aiIntensity = params.aiIntensity,
            bassBias = params.bassAmount,
            vocalBias = params.vocalFocus,
            widthBias = params.width
        )
        selectiveEq.setMode(if (isMusifyAi) SpatialAudioMode.OFF else params.spatialMode)
        subBass.setParams(if (legacyActive) params.bassAmount else 0f, params.bassCutoffHz)
        codecRestorer.setParams(if (legacyActive) params.exciterAmount else 0f, params.exciterCutoffHz, params.bitrateKbps)
        transientPunch.setParams(if (legacyActive) params.transientPunch else 0f)
        vocalFocus.setParams(if (legacyActive) params.vocalFocus else 0f)
        spatialDome.setParams(
            if (legacyActive) params.width else 1.0f,
            params.bassMonoHz,
            if (legacyActive) params.ambience else 0f
        )
        multibandDynamics.setParams(
            thresholdDb = params.compThresholdDb,
            ratio = if (legacyActive) params.compRatio else 1.0f,
            attackMs = params.compAttackMs,
            releaseMs = params.compReleaseMs,
            makeupDb = if (legacyActive) params.compMakeupDb else 0f
        )

        fxActive = params.enabled &&
            (params.fxReverbMix > 0.002f || params.fxOrbital8D || params.fxLofiWarmth > 0.002f)
        liveFx.setFx(
            reverbMix = if (fxActive) params.fxReverbMix else 0f,
            orbital8D = fxActive && params.fxOrbital8D,
            lofiWarmth = if (fxActive) params.fxLofiWarmth else 0f,
            speakerFlow = params.fxOrbitalSpeakerFlow,
            orbitRateHz = params.fxOrbitalSpeedHz,
            spatialDimension = params.fxSpatialDimension
        )
    }

    fun processPreEq(frame: DoubleArray) {
        hiResMaster.processStereo(frame)
        if (activeSpatialMode == SpatialAudioMode.MUSIFY_AI) {
            predictiveAiEq.processStereo(frame)
            return
        }
        firstAi.processStereo(frame)
        secondAi.processStereo(frame)
    }

    fun processPostEq(frame: DoubleArray) {
        if (activeSpatialMode != SpatialAudioMode.MUSIFY_AI) {
            selectiveEq.processStereo(frame)
            subBass.processStereo(frame)
            codecRestorer.processStereo(frame)
            transientPunch.processStereo(frame)
            vocalFocus.processStereo(frame)
            spatialDome.processStereo(frame)
            multibandDynamics.processStereo(frame)
        }
        if (fxActive) {
            liveFx.processStereo(frame)
        }
    }

    fun quantize16Bit(sample: Double, isRight: Boolean): Short {
        return hiResMaster.quantize16Bit(sample, isRight)
    }

    fun reset() {
        for (stage in stages) {
            stage.reset()
        }
    }
}
