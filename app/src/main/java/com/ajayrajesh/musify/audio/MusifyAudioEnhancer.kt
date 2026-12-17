package com.ajayrajesh.musify.audio

import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import com.ajayrajesh.musify.audio.core.MusifyNeuralCore
import com.ajayrajesh.musify.audio.engine.HardwareCalibration
import com.ajayrajesh.musify.audio.engine.OutputHardwareOptimizer
import com.ajayrajesh.musify.audio.engine.OutputHardwareType
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.EnhancerLevel
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.SpatialAudioMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Public facade for the unified Musify Neural Sound Engine (v1.5.0).
 *
 * - Decisions are driven by real-time PCM analysis inside [MusifyMasterRack], never by
 *   guessing genre from song titles.
 * - Studio Quality (`SpatialAudioMode.OFF`) is a 100% untouched digital bypass.
 * - Reports honest engine mode ("Adaptive DSP Engine" until a verified LiteRT `.tflite`
 *   restoration model is loaded, then "Neural + DSP Engine").
 */
object MusifyAudioEnhancer {

    val processor = MusifyDspProcessor()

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

        if (!checkedBundledModel) {
            checkedBundledModel = true
            // Option A: load real LiteRT restoration model ONLY if a verified .tflite asset is bundled
            processor.tryInitializeLiteRtModel(appCtx)
        }

        OutputHardwareOptimizer.startMonitoring(appCtx) { cal ->
            hardwareCalibration = cal
            _activeOutputLabel.value = cal.type.displayLabel
            pushDsp()
        }

        if (audioSessionId == 0) return
        if (currentSessionId == audioSessionId && loudnessEnhancer != null) {
            hardwareCalibration = OutputHardwareOptimizer.detectAndCalibrate(appCtx)
            _activeOutputLabel.value = hardwareCalibration.type.displayLabel
            pushDsp()
            return
        }

        releaseSessionEffectOnly()
        currentSessionId = audioSessionId
        hardwareCalibration = OutputHardwareOptimizer.detectAndCalibrate(appCtx)
        _activeOutputLabel.value = hardwareCalibration.type.displayLabel

        runCatching {
            loudnessEnhancer = LoudnessEnhancer(audioSessionId).apply {
                setTargetGain(if (normalizeVolume && activeMode != SpatialAudioMode.OFF) 120 else 0)
                enabled = normalizeVolume && activeMode != SpatialAudioMode.OFF
            }
        }
        pushDsp()
    }

    fun setMode(context: Context, mode: SpatialAudioMode) {
        val appCtx = context.applicationContext
        appContext = appCtx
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
        pushDsp()
    }

    fun setNormalizeVolume(enabled: Boolean) {
        normalizeVolume = enabled
        pushDsp()
    }

    fun adaptToTrack(context: Context, song: Song?, bitrateKbps: Int = 0) {
        val appCtx = context.applicationContext
        appContext = appCtx
        if (bitrateKbps > 0) lastBitrateKbps = bitrateKbps
        hardwareCalibration = OutputHardwareOptimizer.detectAndCalibrate(appCtx)
        _activeOutputLabel.value = hardwareCalibration.type.displayLabel
        // Reset per-track analysis baseline cleanly on new song so previous track state never leaks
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
        // Studio Quality (OFF) guarantees 100% untouched audio — Android LoudnessEnhancer disabled too!
        val on = normalizeVolume && activeMode != SpatialAudioMode.OFF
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
            chainSummary = "Studio Quality • Original Track Audio"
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
