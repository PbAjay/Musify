package com.ajayrajesh.musify.audio

import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import com.ajayrajesh.musify.audio.engine.Flac22Bit441kHzConverter
import com.ajayrajesh.musify.audio.engine.HardwareCalibration
import com.ajayrajesh.musify.audio.engine.OutputHardwareOptimizer
import com.ajayrajesh.musify.audio.engine.OutputHardwareType
import com.ajayrajesh.musify.model.AudioFxState
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.EnhancerLevel
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.SpatialAudioMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Musify Specialized Zero-EQ AI Studio Audio Enhancer.
 */
object MusifyAudioEnhancer {

    val processor = MusifyDspProcessor()
    val flac22Bit441kHzConverter = Flac22Bit441kHzConverter()

    private val _activeOutputLabel = MutableStateFlow(OutputHardwareOptimizer.currentCalibration().type.displayLabel)
    val activeOutputLabel: StateFlow<String> = _activeOutputLabel.asStateFlow()

    private var appContext: Context? = null
    private var currentSessionId: Int = 0
    private var loudnessEnhancer: LoudnessEnhancer? = null

    private var activeMode: SpatialAudioMode = SpatialAudioMode.FLAC_DAC_24BIT
    private var activeLevel: EnhancerLevel = EnhancerLevel.X10
    private var activeQuality: AudioQuality = AudioQuality.LOSSLESS_DAC
    private var activeFx: AudioFxState = AudioFxState()
    private var normalizeVolume: Boolean = true
    private var lastSong: Song? = null
    private var lastBitrateKbps: Int = 160
    private var hardwareCalibration: HardwareCalibration = OutputHardwareOptimizer.currentCalibration()
    private var chainSummary: String = "32-bit Float AI Zero-EQ Studio Engine Ready"

    private class StudioProfile(
        val aiDrive: Float,
        val bass: Float,
        val bassFc: Float,
        val airRestore: Float,
        val airFc: Float,
        val transientPunch: Float,
        val vocalFocus: Float,
        val width: Float,
        val ambience: Float,
        val thresholdDb: Float,
        val ratio: Float,
        val attackMs: Float,
        val releaseMs: Float,
        val makeupDb: Float,
        val bassMonoHz: Float = 110f
    )

    fun attachToSession(context: Context, audioSessionId: Int) {
        val appCtx = context.applicationContext
        appContext = appCtx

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
                setTargetGain(if (normalizeVolume) 180 else 0)
                enabled = normalizeVolume && activeMode != SpatialAudioMode.OFF
            }
        }
        sync22Bit441kHzGate()
        pushDsp()
    }

    fun setMode(context: Context, mode: SpatialAudioMode) {
        val appCtx = context.applicationContext
        appContext = appCtx
        activeMode = mode
        hardwareCalibration = OutputHardwareOptimizer.detectAndCalibrate(appCtx)
        _activeOutputLabel.value = hardwareCalibration.type.displayLabel
        sync22Bit441kHzGate()
        pushDsp()
    }

    fun setLevel(level: EnhancerLevel) {
        activeLevel = level
        sync22Bit441kHzGate()
        pushDsp()
    }

    fun setStreamQuality(quality: AudioQuality) {
        activeQuality = quality
        sync22Bit441kHzGate()
        pushDsp()
    }

    fun setLiveFx(fx: AudioFxState) {
        activeFx = fx
        pushDsp()
    }

    fun setNormalizeVolume(enabled: Boolean) {
        normalizeVolume = enabled
        pushDsp()
    }

    fun adaptToTrack(context: Context, song: Song?, bitrateKbps: Int = 0) {
        val appCtx = context.applicationContext
        appContext = appCtx
        lastSong = song
        if (bitrateKbps > 0) lastBitrateKbps = bitrateKbps
        hardwareCalibration = OutputHardwareOptimizer.detectAndCalibrate(appCtx)
        _activeOutputLabel.value = hardwareCalibration.type.displayLabel
        sync22Bit441kHzGate()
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

    fun buildOfflineMasteringParams(song: Song, sourceBitrateKbps: Int): DspParams {
        val base = studioProfileFor(SpatialAudioMode.FLAC_DAC_24BIT, song)
        return DspParams(
            enabled = true,
            eqDb = FloatArray(10),
            preGainDb = -0.8f,
            bassAmount = (base.bass * 1.15f).coerceIn(0.45f, 0.95f),
            bassCutoffHz = base.bassFc,
            exciterAmount = (base.airRestore * 1.20f).coerceIn(0.65f, 1.15f),
            exciterCutoffHz = base.airFc,
            transientPunch = (base.transientPunch * 1.15f).coerceIn(0.50f, 0.95f),
            vocalFocus = (base.vocalFocus * 1.10f).coerceIn(0.45f, 0.90f),
            width = base.width.coerceIn(1.22f, 1.52f),
            bassMonoHz = 105f,
            ambience = base.ambience.coerceIn(0.08f, 0.18f),
            compThresholdDb = -16f,
            compRatio = 1.85f,
            compAttackMs = 10f,
            compReleaseMs = 120f,
            compMakeupDb = 1.0f,
            bitrateKbps = sourceBitrateKbps.coerceAtLeast(64),
            noiseShaping = true,
            aiIntensity = 1.15f,
            normalizeLoudness = true
        )
    }

    fun describeActiveChain(): String {
        if (activeMode == SpatialAudioMode.OFF) return chainSummary
        val nm = processor.neuralMaster
        val dimTag = if (activeFx.orbital8D) " • ${activeFx.spatialDimension}D" else ""
        return "${nm.liveAiScene} (${nm.liveTierLabel}) • Sub ${nm.liveSubPct}% • Air ${nm.liveAirPct}% • Punch ${nm.livePunchPct}% • Stage ${nm.liveStagePct}%$dimTag"
    }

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

    private fun sync22Bit441kHzGate() {
        flac22Bit441kHzConverter.setLosslessGate(
            quality = activeQuality,
            enhancerLevel = activeLevel
        )
    }

    private fun applyLoudness() {
        val on = normalizeVolume && activeMode != SpatialAudioMode.OFF
        runCatching {
            loudnessEnhancer?.setTargetGain(if (on) 180 else 0)
            loudnessEnhancer?.enabled = on
        }
    }

    private fun pushDsp() {
        applyLoudness()
        val fx = activeFx
        val fxActive = fx.reverbMix > 0.01f || fx.orbital8D || fx.lofiWarmth > 0.01f

        if (activeMode == SpatialAudioMode.OFF && !fxActive) {
            processor.setParams(DspParams.BYPASS)
            chainSummary = "Studio Flat (32-bit Float Bypass) • ${hardwareCalibration.type.displayLabel}"
            return
        }

        val base = studioProfileFor(activeMode, lastSong)
        val cal = hardwareCalibration
        val i = if (activeMode == SpatialAudioMode.OFF) 0f else activeLevel.intensity

        // Zero-EQ physical & neural studio scaling
        val finalAiDrive = (base.aiDrive * i).coerceIn(0f, 1.65f)
        val finalWidth = (1f + (base.width - 1f) * i * cal.widthScale).coerceIn(0.85f, 2.15f)
        val finalAmbience = (base.ambience * i * cal.ambienceScale).coerceIn(0f, 0.65f)
        val finalBass = (base.bass * i * cal.bassScale).coerceIn(0f, 1.25f)
        val finalAir = (base.airRestore * i * cal.exciterScale).coerceIn(0f, 1.25f)
        val finalPunch = (base.transientPunch * i * cal.transientScale).coerceIn(0f, 1.25f)
        val finalVocal = (base.vocalFocus * i * cal.vocalScale).coerceIn(0f, 1.20f)
        val finalBassMonoHz = maxOf(base.bassMonoHz, cal.bassMonoHzOverride).coerceIn(70f, 180f)
        val finalRatio = (1f + (base.ratio - 1f) * i.coerceAtMost(1.3f) * cal.compRatioScale).coerceIn(1f, 4.5f)
        val finalMakeupDb = if (activeMode == SpatialAudioMode.OFF) 0f else (base.makeupDb * i.coerceAtMost(1.25f) + cal.makeupOffsetDb).coerceIn(-2f, 5f)

        val params = DspParams(
            enabled = activeMode != SpatialAudioMode.OFF || fxActive,
            eqDb = FloatArray(10), // Strictly Zero-EQ
            preGainDb = -1.0f, // Headroom for 64-bit harmonic synthesis
            bassAmount = finalBass,
            bassCutoffHz = base.bassFc,
            exciterAmount = finalAir,
            exciterCutoffHz = base.airFc,
            transientPunch = finalPunch,
            vocalFocus = finalVocal,
            width = finalWidth,
            bassMonoHz = finalBassMonoHz,
            ambience = finalAmbience,
            compThresholdDb = base.thresholdDb,
            compRatio = finalRatio,
            compAttackMs = base.attackMs,
            compReleaseMs = base.releaseMs,
            compMakeupDb = finalMakeupDb,
            bitrateKbps = lastBitrateKbps,
            noiseShaping = true,
            fxReverbMix = fx.reverbMix,
            fxOrbital8D = fx.orbital8D,
            fxOrbitalSpeakerFlow = fx.orbitalSpeakerFlow ||
                cal.type == OutputHardwareType.BLUETOOTH_SPEAKER ||
                cal.type == OutputHardwareType.HOME_THEATER,
            fxOrbitalSpeedHz = fx.orbitalSpeed,
            fxSpatialDimension = fx.spatialDimension,
            fxLofiWarmth = fx.lofiWarmth,
            aiIntensity = finalAiDrive,
            normalizeLoudness = normalizeVolume,
            qualityTier = activeQuality
        )
        processor.setParams(params)

        val fxTag = if (fxActive) " • FX: ${fx.preset.label}" else ""
        chainSummary = "AI Zero-EQ Studio • 32-bit Float • ${cal.type.displayLabel}$fxTag"
    }

    private fun studioProfileFor(mode: SpatialAudioMode, song: Song?): StudioProfile {
        return when (mode) {
            SpatialAudioMode.FLAC_DAC_24BIT -> StudioProfile(
                aiDrive = 1.15f,
                bass = 0.62f, bassFc = 92f,
                airRestore = 0.88f, airFc = 5800f,
                transientPunch = 0.72f, vocalFocus = 0.62f,
                width = 1.40f, ambience = 0.12f,
                thresholdDb = -16f, ratio = 1.85f, attackMs = 10f, releaseMs = 120f, makeupDb = 1.2f
            )
            SpatialAudioMode.ADAPTIVE_ATMOS -> {
                val text = "${song?.title.orEmpty()} ${song?.artist.orEmpty()}".lowercase()
                when {
                    listOf("phonk", "mass", "kuthu", "rap", "hip hop", "workout", "party").any { text.contains(it) } -> StudioProfile(
                        aiDrive = 1.25f,
                        bass = 0.84f, bassFc = 96f,
                        airRestore = 0.76f, airFc = 6000f,
                        transientPunch = 0.88f, vocalFocus = 0.48f,
                        width = 1.44f, ambience = 0.14f,
                        thresholdDb = -17f, ratio = 2.15f, attackMs = 12f, releaseMs = 130f, makeupDb = 1.5f
                    )
                    listOf("melody", "acoustic", "romantic", "sad", "piano", "flute", "lofi").any { text.contains(it) } -> StudioProfile(
                        aiDrive = 1.05f,
                        bass = 0.42f, bassFc = 88f,
                        airRestore = 0.85f, airFc = 6200f,
                        transientPunch = 0.48f, vocalFocus = 0.82f,
                        width = 1.52f, ambience = 0.22f,
                        thresholdDb = -15f, ratio = 1.55f, attackMs = 12f, releaseMs = 145f, makeupDb = 0.9f
                    )
                    else -> StudioProfile(
                        aiDrive = 1.20f,
                        bass = 0.68f, bassFc = 92f,
                        airRestore = 0.86f, airFc = 5800f,
                        transientPunch = 0.75f, vocalFocus = 0.65f,
                        width = 1.48f, ambience = 0.16f,
                        thresholdDb = -16f, ratio = 1.90f, attackMs = 10f, releaseMs = 125f, makeupDb = 1.2f
                    )
                }
            }
            SpatialAudioMode.CONCERT_3D -> StudioProfile(
                aiDrive = 1.15f,
                bass = 0.52f, bassFc = 95f,
                airRestore = 0.82f, airFc = 5600f,
                transientPunch = 0.58f, vocalFocus = 0.55f,
                width = 1.88f, ambience = 0.38f,
                thresholdDb = -15f, ratio = 1.60f, attackMs = 12f, releaseMs = 140f, makeupDb = 0.9f
            )
            SpatialAudioMode.DEEP_BASS -> StudioProfile(
                aiDrive = 1.30f,
                bass = 0.98f, bassFc = 98f,
                airRestore = 0.62f, airFc = 6200f,
                transientPunch = 0.85f, vocalFocus = 0.42f,
                width = 1.24f, ambience = 0.08f,
                thresholdDb = -17f, ratio = 2.40f, attackMs = 15f, releaseMs = 150f, makeupDb = 1.6f,
                bassMonoHz = 130f
            )
            SpatialAudioMode.CRYSTAL_VOCAL -> StudioProfile(
                aiDrive = 1.10f,
                bass = 0.35f, bassFc = 88f,
                airRestore = 0.92f, airFc = 6000f,
                transientPunch = 0.52f, vocalFocus = 0.96f,
                width = 1.36f, ambience = 0.14f,
                thresholdDb = -15f, ratio = 1.70f, attackMs = 10f, releaseMs = 120f, makeupDb = 1.0f
            )
            SpatialAudioMode.OFF -> StudioProfile(
                aiDrive = 0f,
                bass = 0f, bassFc = 95f,
                airRestore = 0f, airFc = 6200f,
                transientPunch = 0f, vocalFocus = 0f,
                width = 1f, ambience = 0f,
                thresholdDb = 0f, ratio = 1f, attackMs = 10f, releaseMs = 100f, makeupDb = 0f
            )
        }
    }
}
