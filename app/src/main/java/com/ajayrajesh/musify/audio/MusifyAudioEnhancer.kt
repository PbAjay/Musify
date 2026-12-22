package com.ajayrajesh.musify.audio

import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.ajayrajesh.musify.audio.core.MusifyNeuralCore
import com.ajayrajesh.musify.audio.engine.HardwareCalibration
import com.ajayrajesh.musify.audio.engine.OutputFormatNegotiator
import com.ajayrajesh.musify.audio.engine.OutputHardwareOptimizer
import com.ajayrajesh.musify.audio.engine.OutputHardwareType
import com.ajayrajesh.musify.audio.studio.AutoEqProfile
import com.ajayrajesh.musify.audio.studio.AutoEqProfileCatalog
import com.ajayrajesh.musify.audio.studio.CrossfeedLevel
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.EnhancerLevel
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.SpatialAudioMode
import com.ajayrajesh.musify.player.AudioOffloadEligibility
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Public facade for the Musify High-Resolution Live Audio & Neural Sound Engine (v1.5.0+37).
 */
@OptIn(UnstableApi::class)
object MusifyAudioEnhancer {

    val processor = MusifyDspProcessor()
    val skipSilenceProcessor = SilenceSkippingAudioProcessor()

    private val _activeOutputLabel = MutableStateFlow(OutputHardwareOptimizer.currentCalibration().type.displayLabel)
    val activeOutputLabel: StateFlow<String> = _activeOutputLabel.asStateFlow()

    private var appContext: Context? = null
    private var currentSessionId: Int = 0
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var checkedBundledModel: Boolean = false

    private var activeMode: SpatialAudioMode = SpatialAudioMode.MUSIFY_AI
    private var activeLevel: EnhancerLevel = EnhancerLevel.X100
    private var activeQuality: AudioQuality = AudioQuality.LOSSLESS_DAC
    private var normalizeVolume: Boolean = true
    private var lastBitrateKbps: Int = 160
    private var hardwareCalibration: HardwareCalibration = OutputHardwareOptimizer.currentCalibration()
    private var chainSummary: String = "Adaptive DSP Engine"

    fun attachToSession(context: Context, audioSessionId: Int) {
        val appCtx = context.applicationContext
        appContext = appCtx
        processor.setAppContext(appCtx)

        if (!checkedBundledModel) {
            checkedBundledModel = true
            processor.tryInitializeLiteRtModel(appCtx)
        }

        OutputHardwareOptimizer.startMonitoring(appCtx) { cal ->
            hardwareCalibration = cal
            _activeOutputLabel.value = cal.type.displayLabel
            val negotiated = OutputFormatNegotiator.negotiate(
                context = appCtx,
                sourceSampleRateHz = MusifyNeuralCore.diagnostics.value.decodedSampleRateHz,
                channels = MusifyNeuralCore.diagnostics.value.decodedChannels,
                losslessMode = activeQuality == AudioQuality.LOSSLESS_DAC
            )
            MusifyNeuralCore.updateNegotiatedOutput(negotiated)
            pushDsp()
        }

        if (audioSessionId == 0) return
        if (currentSessionId == audioSessionId && loudnessEnhancer != null) {
            hardwareCalibration = OutputHardwareOptimizer.detectAndCalibrate(appCtx)
            _activeOutputLabel.value = hardwareCalibration.type.displayLabel
            pushDsp()
            return
        }

        synchronized(this) {
            releaseSessionEffectOnly()
            currentSessionId = audioSessionId
            hardwareCalibration = OutputHardwareOptimizer.detectAndCalibrate(appCtx)
            _activeOutputLabel.value = hardwareCalibration.type.displayLabel

            val is16BitSink = processor.currentOutputEncoding() == androidx.media3.common.C.ENCODING_PCM_16BIT
            val shouldEnableLoudness = is16BitSink && normalizeVolume && activeMode != SpatialAudioMode.OFF
            runCatching {
                loudnessEnhancer = LoudnessEnhancer(audioSessionId).apply {
                    setTargetGain(if (shouldEnableLoudness) 120 else 0)
                    enabled = shouldEnableLoudness
                }
            }
        }
        pushDsp()
    }

    /**
     * Records the confirmed AudioTrack format reported by Media3's AnalyticsListener.
     */
    fun onAudioTrackConfirmed(encoding: Int, sampleRateHz: Int, channels: Int) {
        MusifyNeuralCore.updateConfirmedAudioTrack(encoding, sampleRateHz, channels)
    }

    /**
     * Called by MusifyPlaybackService if Android's AudioTrack rejects 24-bit packed or float PCM.
     * Remembers the rejected device type, negotiates the next fallback encoding, and returns `true`
     * if playback should reload with the fallback format.
     */
    fun onAudioSinkErrorFallback(): Boolean {
        val prevEncoding = processor.currentOutputEncoding()
        val cur = OutputFormatNegotiator.currentNegotiated()
        when (prevEncoding) {
            C.ENCODING_PCM_24BIT -> OutputFormatNegotiator.mark24BitRejected(cur.androidDeviceType)
            C.ENCODING_PCM_FLOAT -> OutputFormatNegotiator.markFloatRejected(cur.androidDeviceType)
            else -> return false
        }
        val next = OutputFormatNegotiator.negotiate(
            context = appContext,
            sourceSampleRateHz = cur.sourceSampleRateHz,
            channels = cur.channels,
            losslessMode = activeQuality == AudioQuality.LOSSLESS_DAC
        )
        MusifyNeuralCore.updateNegotiatedOutput(next)
        return next.encoding != prevEncoding
    }

    /**
     * Emergency fallback invoked when ExoPlayer reports an AudioTrack / AudioSink error via
     * onPlayerError. Forces 16-bit Int PCM for the current device route so playback never loops.
     */
    fun forceFallbackTo16BitPcm(): Boolean {
        val prevEncoding = processor.currentOutputEncoding()
        if (prevEncoding == C.ENCODING_PCM_16BIT) return false
        val cur = OutputFormatNegotiator.currentNegotiated()
        OutputFormatNegotiator.markHighResRejected(cur.androidDeviceType)
        val next = OutputFormatNegotiator.negotiate(
            context = appContext,
            sourceSampleRateHz = cur.sourceSampleRateHz,
            channels = cur.channels,
            losslessMode = false
        )
        MusifyNeuralCore.updateNegotiatedOutput(next)
        return true
    }

    fun setMode(context: Context, mode: SpatialAudioMode) {
        val appCtx = context.applicationContext
        appContext = appCtx
        processor.setAppContext(appCtx)
        activeMode = mode
        hardwareCalibration = OutputHardwareOptimizer.detectAndCalibrate(appCtx)
        _activeOutputLabel.value = hardwareCalibration.type.displayLabel
        pushDsp()
    }

    fun setLevel(level: EnhancerLevel) {
        activeLevel = level
        pushDsp()
    }

    fun setStreamQuality(quality: AudioQuality) {
        activeQuality = quality
        appContext?.let { ctx ->
            val negotiated = OutputFormatNegotiator.negotiate(
                context = ctx,
                sourceSampleRateHz = MusifyNeuralCore.diagnostics.value.decodedSampleRateHz,
                channels = MusifyNeuralCore.diagnostics.value.decodedChannels,
                losslessMode = quality == AudioQuality.LOSSLESS_DAC
            )
            MusifyNeuralCore.updateNegotiatedOutput(negotiated)
        }
        pushDsp()
    }

    fun isLosslessQualityActive(): Boolean = activeQuality == AudioQuality.LOSSLESS_DAC

    // --- Phase 2 Studio DSP Engine v2 public controls ---
    fun setAutoEqProfile(profile: AutoEqProfile?) {
        processor.setAutoEqProfile(profile)
        pushDsp()
    }

    fun setAutoEqProfileById(profileId: String?) {
        setAutoEqProfile(AutoEqProfileCatalog.findById(profileId))
    }

    fun activeAutoEqProfileName(): String? = processor.activeAutoEqProfileName

    fun setHeadphoneCrossfeed(
        level: CrossfeedLevel,
        binauralVirtualMonitors: Boolean = false,
        stereoWidth: Double = 1.0
    ) {
        processor.setHeadphoneCrossfeed(level, binauralVirtualMonitors, stereoWidth)
        pushDsp()
    }

    fun activeCrossfeedLevel(): CrossfeedLevel = processor.activeCrossfeedLevel

    fun setLookaheadLimiterEnabled(enabled: Boolean) {
        processor.setLookaheadLimiterEnabled(enabled)
    }

    fun liveLimiterGainReductionDb(): Float = processor.liveLimiterGainReductionDb

    @Volatile
    private var skipSilenceEnabled: Boolean = false

    fun setSkipSilenceEnabled(enabled: Boolean) {
        skipSilenceEnabled = enabled
        skipSilenceProcessor.setEnabled(enabled)
    }

    fun isSkipSilenceEnabled(): Boolean = skipSilenceEnabled

    fun setNightListeningEnabled(enabled: Boolean) {
        processor.pedalboardFx.nightListeningEnabled = enabled
    }

    fun setPedalboardNoiseGateEnabled(enabled: Boolean) {
        processor.pedalboardFx.noiseGateEnabled = enabled
    }

    fun setPedalboardTubeWarmth(amount: Float) {
        processor.pedalboardFx.tubeWarmthAmount = amount.coerceIn(0f, 1f)
    }

    fun setPedalboardStereoChorus(mix: Float) {
        processor.pedalboardFx.stereoChorusMix = mix.coerceIn(0f, 0.75f)
    }

    fun evaluateOffloadEligibility(
        speed: Float = 1f,
        pitch: Float = 1f,
        crossfadeEnabled: Boolean = false,
        liveMeterActive: Boolean = false
    ): AudioOffloadEligibility = AudioOffloadEligibility(
        dspOrEqActive = (activeMode != SpatialAudioMode.OFF) || (processor.activeAutoEqProfileName != null),
        crossfeedActive = processor.activeCrossfeedLevel != CrossfeedLevel.OFF,
        skipSilenceEnabled = skipSilenceEnabled,
        speed = speed,
        pitch = pitch,
        crossfadeEnabled = crossfadeEnabled,
        liveMeterActive = liveMeterActive
    )


    fun pcmCrossfadeFadeIn(durationMs: Long = 2_500L) {
        processor.pcmCrossfade.startFadeIn(durationMs)
    }

    fun pcmCrossfadeFadeOut(durationMs: Long = 2_500L) {
        processor.pcmCrossfade.startFadeOut(durationMs)
    }


    fun setNormalizeVolume(enabled: Boolean) {
        normalizeVolume = enabled
        pushDsp()
    }

    fun adaptToTrack(context: Context, song: Song?, bitrateKbps: Int = 0) {
        val appCtx = context.applicationContext
        appContext = appCtx
        processor.setAppContext(appCtx)
        if (bitrateKbps > 0) lastBitrateKbps = bitrateKbps
        hardwareCalibration = OutputHardwareOptimizer.detectAndCalibrate(appCtx)
        _activeOutputLabel.value = hardwareCalibration.type.displayLabel
        processor.notifyTrackChanged()
        pushDsp()
    }

    fun isHeadphonesActive(context: Context): Boolean {
        hardwareCalibration = OutputHardwareOptimizer.detectAndCalibrate(context.applicationContext)
        _activeOutputLabel.value = hardwareCalibration.type.displayLabel
        return hardwareCalibration.type == OutputHardwareType.WIRED_EARPHONES ||
            hardwareCalibration.type == OutputHardwareType.USB_DAC_HEADSET ||
            hardwareCalibration.type == OutputHardwareType.TWS_EARBUDS ||
            hardwareCalibration.type == OutputHardwareType.OVER_EAR_HEADPHONES
    }

    fun describeActiveChain(): String = chainSummary

    fun getOutputDeviceLabel(context: Context): String {
        hardwareCalibration = OutputHardwareOptimizer.detectAndCalibrate(context.applicationContext)
        _activeOutputLabel.value = hardwareCalibration.type.displayLabel
        return hardwareCalibration.type.displayLabel
    }

    fun releaseEffects() {
        OutputHardwareOptimizer.stopMonitoring()
        releaseSessionEffectOnly()
    }

    private fun releaseSessionEffectOnly() {
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        currentSessionId = 0
    }

    private fun applyLoudness() {
        val is16BitSink = processor.currentOutputEncoding() == C.ENCODING_PCM_16BIT
        val on = normalizeVolume && activeMode != SpatialAudioMode.OFF && is16BitSink
        runCatching {
            loudnessEnhancer?.setTargetGain(if (on) 120 else 0)
            loudnessEnhancer?.enabled = on
        }
    }

    private fun pushDsp() {
        applyLoudness()
        val cal = hardwareCalibration

        if (activeMode == SpatialAudioMode.OFF) {
            processor.setParams(DspParams.BYPASS, cal)
            chainSummary = "Studio Quality • Direct Pass-Through"
            MusifyNeuralCore.updateOutputAndSummary(cal.type.displayLabel, chainSummary, isBypass = true)
            return
        }

        val params = DspParams(
            enabled = true,
            eqDb = FloatArray(10),
            preGainDb = 0.0f,
            bassAmount = 0f,
            bassCutoffHz = 82f,
            exciterAmount = 0f,
            exciterCutoffHz = 7800f,
            transientPunch = 0f,
            vocalFocus = 0f,
            width = 1.0f,
            bassMonoHz = cal.bassMonoHzOverride,
            ambience = 0f,
            compThresholdDb = -5.0f,
            compRatio = 1.0f,
            compAttackMs = 24f,
            compReleaseMs = 155f,
            compMakeupDb = 0f,
            bitrateKbps = lastBitrateKbps,
            noiseShaping = true,
            aiIntensity = activeLevel.intensity,
            normalizeLoudness = normalizeVolume,
            qualityTier = activeQuality,
            spatialMode = activeMode
        )
        processor.setParams(params, cal)

        val engineTag = if (MusifyNeuralCore.isNeuralModelActive()) "Neural + DSP Engine" else "Adaptive DSP Engine"
        chainSummary = "$engineTag • ${activeMode.shortBadge} • ${cal.type.displayLabel}"
        MusifyNeuralCore.updateOutputAndSummary(cal.type.displayLabel, chainSummary, isBypass = false)
    }
}
