package com.ajayrajesh.musify.audio.engine

import com.ajayrajesh.musify.audio.DspParams

/**
 * Musify Dual-AI Zero-EQ 64-Bit Master Audio Rack.
 *
 * Signal flow (strictly ZERO EQ, zero 8D/FX distortion):
 *   HiRes DC Blocker -> First AI Restoration Engine -> Second AI Harmonic Co-Processor
 *   -> Sub-Bass Harmonics -> Codec Air Restorer -> Transient Punch -> Zero-EQ Vocal Focus
 *   -> Spatial Dome -> Multiband Dynamics & Soft-Clip Limiter -> 16-bit TPDF Dither.
 */
class MusifyMasterRack {

    private val hiResMaster = HiResPcmMasterStage()
    val firstAi = MusifyAiRestorationEngine()
    val secondAi = MusifySecondAiHarmonizer()
    private val selectiveEq = SelectiveAdaptiveEqStage()
    private val subBass = SubBassHarmonicsStage()
    private val codecRestorer = CodecRestorerStage()
    private val transientPunch = TransientPunchStage()
    private val vocalFocus = VocalCenterFocusStage()
    private val spatialDome = SpatialDomeStage()
    private val multibandDynamics = MultibandDynamicsStage()

    init {
        firstAi.linkedSecondAi = secondAi
    }

    private val stages: Array<AudioStage> = arrayOf(
        hiResMaster,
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
        for (stage in stages) {
            stage.configure(sampleRate)
        }
    }

    fun updateParams(params: DspParams) {
        hiResMaster.setParams(enableNoiseShaping = params.noiseShaping)
        firstAi.setMasterConfig(
            enabled = params.enabled && params.aiIntensity > 0.01f,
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
            enabled = params.enabled && params.aiIntensity > 0.01f,
            qualityTier = params.qualityTier,
            aiIntensity = params.aiIntensity,
            bassBias = params.bassAmount,
            vocalBias = params.vocalFocus,
            widthBias = params.width
        )
        selectiveEq.setMode(params.spatialMode)
        subBass.setParams(params.bassAmount, params.bassCutoffHz)
        codecRestorer.setParams(params.exciterAmount, params.exciterCutoffHz, params.bitrateKbps)
        transientPunch.setParams(params.transientPunch)
        vocalFocus.setParams(params.vocalFocus)
        spatialDome.setParams(params.width, params.bassMonoHz, params.ambience)
        multibandDynamics.setParams(
            thresholdDb = params.compThresholdDb,
            ratio = params.compRatio,
            attackMs = params.compAttackMs,
            releaseMs = params.compReleaseMs,
            makeupDb = params.compMakeupDb
        )
    }

    fun processPreEq(frame: DoubleArray) {
        hiResMaster.processStereo(frame)
        firstAi.processStereo(frame)
        secondAi.processStereo(frame)
    }

    fun processPostEq(frame: DoubleArray) {
        selectiveEq.processStereo(frame)
        subBass.processStereo(frame)
        codecRestorer.processStereo(frame)
        transientPunch.processStereo(frame)
        vocalFocus.processStereo(frame)
        spatialDome.processStereo(frame)
        multibandDynamics.processStereo(frame)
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
