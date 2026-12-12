package com.ajayrajesh.musify.audio.engine

import com.ajayrajesh.musify.audio.DspParams

/**
 * Modular non-EQ audio rack that runs alongside Musify's 10-band EQ.
 *
 * Pre-EQ:  HiResPcmMasterStage (DC & sub-20 Hz rumble removal)
 * Post-EQ: SubBassHarmonicsStage -> CodecRestorerStage -> TransientPunchStage
 *          -> VocalCenterFocusStage -> SpatialDomeStage -> MultibandDynamicsStage
 * Output:  HiResPcmMasterStage (64-bit -> noise-shaped 16-bit PCM)
 *
 * Threading: [configure], [updateParams] and [reset] must be called from the same thread that
 * calls the process/quantize methods (the audio thread). Stages are order-independent with
 * respect to [configure] and [updateParams].
 */
class MusifyMasterRack {

    private val hiResMaster = HiResPcmMasterStage()
    private val subBass = SubBassHarmonicsStage()
    private val codecRestorer = CodecRestorerStage()
    private val transientPunch = TransientPunchStage()
    private val vocalFocus = VocalCenterFocusStage()
    private val spatialDome = SpatialDomeStage()
    private val multibandDynamics = MultibandDynamicsStage()

    private val stages: Array<AudioStage> = arrayOf(
        hiResMaster,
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
    }

    fun processPostEq(frame: DoubleArray) {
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
