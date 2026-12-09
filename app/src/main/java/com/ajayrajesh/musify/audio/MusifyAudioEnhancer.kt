package com.ajayrajesh.musify.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import com.ajayrajesh.musify.model.EnhancerLevel
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.SpatialAudioMode
import kotlin.math.roundToInt

/**
 * Controls the Musify DSP. The heavy lifting (EQ, bass harmonics, exciter, stereo width,
 * compressor, limiter) happens in [MusifyDspProcessor], which sits inside ExoPlayer's audio
 * pipeline. Only the system loudness normaliser still uses an Android audio effect.
 */
object MusifyAudioEnhancer {

    /** The single DSP instance that [com.ajayrajesh.musify.player.MusifyPlaybackService] plugs into ExoPlayer. */
    val processor = MusifyDspProcessor()

    private var appContext: Context? = null
    private var currentSessionId: Int = 0
    private var loudnessEnhancer: LoudnessEnhancer? = null

    private var activeMode: SpatialAudioMode = SpatialAudioMode.FLAC_DAC_24BIT
    private var activeLevel: EnhancerLevel = EnhancerLevel.X10
    private var normalizeVolume: Boolean = true
    private var lastSong: Song? = null
    private var lastBitrateKbps: Int = 160
    private var headphonesConnected: Boolean = false
    private var chainSummary: String = "DSP ready"

    private class Profile(
        val eq: FloatArray,
        val bass: Float,
        val bassFc: Float,
        val exciter: Float,
        val exciterFc: Float,
        val width: Float,
        val ambience: Float,
        val thresholdDb: Float,
        val ratio: Float,
        val attackMs: Float,
        val releaseMs: Float,
        val makeupDb: Float,
        val bassMonoHz: Float = 120f
    )

    // Typical music energy per EQ band, used to keep loudness similar between modes.
    private val loudnessWeights = floatArrayOf(0.5f, 1f, 1.5f, 1.5f, 1.2f, 1f, 0.8f, 0.5f, 0.25f, 0.1f)

    fun attachToSession(context: Context, audioSessionId: Int) {
        appContext = context.applicationContext
        if (audioSessionId == 0) return
        if (currentSessionId == audioSessionId && loudnessEnhancer != null) {
            refreshOutputDevice(context)
            pushDsp()
            return
        }

        releaseEffects()
        currentSessionId = audioSessionId
        refreshOutputDevice(context)

        runCatching {
            loudnessEnhancer = LoudnessEnhancer(audioSessionId).apply {
                setTargetGain(if (normalizeVolume) 220 else 0)
                enabled = normalizeVolume && activeMode != SpatialAudioMode.OFF
            }
        }
        pushDsp()
    }

    fun setMode(context: Context, mode: SpatialAudioMode) {
        appContext = context.applicationContext
        activeMode = mode
        refreshOutputDevice(context)
        pushDsp()
    }

    fun setLevel(level: EnhancerLevel) {
        activeLevel = level
        pushDsp()
    }

    fun setNormalizeVolume(enabled: Boolean) {
        normalizeVolume = enabled
        applyLoudness()
    }

    fun adaptToTrack(context: Context, song: Song?, bitrateKbps: Int = 0) {
        appContext = context.applicationContext
        lastSong = song
        if (bitrateKbps > 0) lastBitrateKbps = bitrateKbps
        refreshOutputDevice(context)
        pushDsp()
    }

    fun isHeadphonesActive(context: Context): Boolean {
        refreshOutputDevice(context)
        return headphonesConnected
    }

    /** Short human readable summary of what the DSP is doing right now (shown in Settings). */
    fun describeActiveChain(): String = chainSummary

    fun getOutputDeviceLabel(context: Context): String {
        refreshOutputDevice(context)
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val hp = outputs.firstOrNull { dev ->
                dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
            when (hp?.type) {
                AudioDeviceInfo.TYPE_USB_HEADSET -> "USB-C DAC / Headset"
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headphones"
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET ->
                    hp.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth Audio"
                else -> "Phone Speaker"
            }
        }.getOrDefault("Phone Speaker")
    }

    private fun refreshOutputDevice(context: Context) {
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            headphonesConnected = outputs.any { dev ->
                dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        }
    }

    private fun applyLoudness() {
        val on = normalizeVolume && activeMode != SpatialAudioMode.OFF
        runCatching {
            loudnessEnhancer?.setTargetGain(if (on) 220 else 0)
            loudnessEnhancer?.enabled = on
        }
    }

    private fun pushDsp() {
        appContext?.let { refreshOutputDevice(it) }
        applyLoudness()

        if (activeMode == SpatialAudioMode.OFF) {
            chainSummary = "DSP bypassed • original stream, untouched"
            processor.setParams(DspParams.BYPASS)
            return
        }

        val params = buildParams()
        processor.setParams(params)

        val bassDb = maxOf(params.eqDb[0], params.eqDb[1], params.eqDb[2])
        val trebleDb = maxOf(params.eqDb[7], params.eqDb[8], params.eqDb[9])
        chainSummary = "Level ${activeLevel.label} • Bass ${signed(bassDb)} dB • Treble ${signed(trebleDb)} dB • " +
            "Stereo ${(params.width * 100f).roundToInt()}% • Exciter ${(params.exciterAmount * 100f).roundToInt()}%"
    }

    private fun signed(v: Float): String {
        val r = (v * 10f).roundToInt() / 10f
        return if (r > 0f) "+$r" else "$r"
    }

    private fun buildParams(): DspParams {
        val profile = profileFor(activeMode, lastSong)
        val hp = headphonesConnected
        val i = activeLevel.intensity

        // A phone speaker cannot reproduce sub-bass, so shift that energy into audible harmonics instead.
        val eq = FloatArray(10) { idx ->
            var g = profile.eq[idx] * i
            if (!hp) {
                g *= when (idx) {
                    0, 1 -> 0.35f
                    2 -> 0.8f
                    else -> 1f
                }
            }
            g.coerceIn(-12f, 12f)
        }

        var weighted = 0f
        var weightSum = 0f
        for (k in 0 until 10) {
            weighted += eq[k] * loudnessWeights[k]
            weightSum += loudnessWeights[k]
        }
        val preGain = (-0.9f * (weighted / weightSum)).coerceIn(-7f, 3.5f)

        // Low bitrate streams lost their highs; restore more of them. 160 kbps needs only a touch.
        val restore = ((192f - lastBitrateKbps) / 150f).coerceIn(0f, 1f)
        val capped = minOf(i, 1.2f)

        val bass = (profile.bass * i * (if (hp) 1f else 1.5f)).coerceIn(0f, 1.5f)
        val exciter = (profile.exciter * i + restore * 0.35f * (0.4f + 0.6f * minOf(i, 1f))).coerceIn(0f, 1.6f)
        val width = (1f + (profile.width - 1f) * i * (if (hp) 1f else 0.6f)).coerceIn(1f, 2.2f)
        val ambience = (profile.ambience * i * (if (hp) 1f else 0.5f)).coerceIn(0f, 0.6f)
        val ratio = 1f + (profile.ratio - 1f) * capped
        val makeup = profile.makeupDb * capped

        return DspParams(
            enabled = true,
            eqDb = eq,
            preGainDb = preGain,
            bassAmount = bass,
            bassCutoffHz = profile.bassFc,
            exciterAmount = exciter,
            exciterCutoffHz = profile.exciterFc,
            width = width,
            bassMonoHz = profile.bassMonoHz,
            ambience = ambience,
            compThresholdDb = profile.thresholdDb,
            compRatio = ratio,
            compAttackMs = profile.attackMs,
            compReleaseMs = profile.releaseMs,
            compMakeupDb = makeup
        )
    }

    private fun profileFor(mode: SpatialAudioMode, song: Song?): Profile {
        return when (mode) {
            SpatialAudioMode.FLAC_DAC_24BIT -> flacProfile(song)
            SpatialAudioMode.ADAPTIVE_ATMOS -> adaptiveProfile(song)
            SpatialAudioMode.CONCERT_3D -> Profile(
                eq = floatArrayOf(2.5f, 2.2f, 0.8f, -1.5f, -2.0f, -0.4f, 1.2f, 2.6f, 3.8f, 4.4f),
                bass = 0.2f, bassFc = 100f,
                exciter = 0.45f, exciterFc = 5000f,
                width = 1.85f, ambience = 0.30f,
                thresholdDb = -14f, ratio = 1.3f, attackMs = 12f, releaseMs = 140f, makeupDb = 0f
            )
            SpatialAudioMode.DEEP_BASS -> Profile(
                eq = floatArrayOf(4.0f, 6.0f, 4.5f, 1.5f, -1.0f, -0.5f, 0.2f, 0.8f, 1.2f, 1.5f),
                bass = 0.55f, bassFc = 95f,
                exciter = 0.15f, exciterFc = 6000f,
                width = 1.0f, ambience = 0f,
                thresholdDb = -16f, ratio = 3.2f, attackMs = 25f, releaseMs = 180f, makeupDb = 2.5f,
                bassMonoHz = 160f
            )
            SpatialAudioMode.CRYSTAL_VOCAL -> Profile(
                eq = floatArrayOf(-1.8f, -1.6f, -1.0f, -1.4f, 0.4f, 2.4f, 4.4f, 4.0f, 3.6f, 3.2f),
                bass = 0f, bassFc = 100f,
                exciter = 0.65f, exciterFc = 4000f,
                width = 1.25f, ambience = 0.06f,
                thresholdDb = -14f, ratio = 2.0f, attackMs = 8f, releaseMs = 120f, makeupDb = 2.5f
            )
            SpatialAudioMode.OFF -> Profile(
                eq = FloatArray(10), bass = 0f, bassFc = 100f, exciter = 0f, exciterFc = 6000f,
                width = 1f, ambience = 0f, thresholdDb = 0f, ratio = 1f, attackMs = 10f, releaseMs = 100f, makeupDb = 0f
            )
        }
    }

    private fun songText(song: Song?): String =
        "${song?.title.orEmpty()} ${song?.artist.orEmpty()} ${song?.tags?.joinToString(" ").orEmpty()}".lowercase()

    /** Clean, open "reference" sound: a gentle smile curve, lots of air, almost no compression. */
    private fun flacProfile(song: Song?): Profile {
        val text = songText(song)
        val heavy = listOf("anirudh", "mass", "swag", "phonk", "rap", "hip hop", "remix", "edm", "kuthu").any { text.contains(it) }
        val eq = floatArrayOf(2.0f, 1.8f, 0.8f, -0.4f, -0.3f, 0.0f, 0.6f, 1.4f, 2.6f, 3.6f)
        if (heavy) {
            eq[0] += 1.5f
            eq[1] += 1.2f
        }
        if (headphonesConnected) eq[9] += 0.8f
        return Profile(
            eq = eq,
            bass = 0.15f, bassFc = 100f,
            exciter = 0.35f, exciterFc = 6000f,
            width = 1.18f, ambience = 0f,
            thresholdDb = -14f, ratio = 1.2f, attackMs = 10f, releaseMs = 120f, makeupDb = 0f
        )
    }

    /** Picks a different sound for each kind of track. */
    private fun adaptiveProfile(song: Song?): Profile {
        val text = songText(song)
        return when {
            listOf("anirudh", "mass", "swag", "phonk", "rap", "hip hop", "remix", "edm", "workout", "party").any { text.contains(it) } ->
                Profile(
                    eq = floatArrayOf(4.0f, 4.4f, 2.4f, -0.4f, 0.0f, 1.2f, 2.2f, 2.8f, 3.2f, 3.4f),
                    bass = 0.3f, bassFc = 100f, exciter = 0.3f, exciterFc = 6000f,
                    width = 1.30f, ambience = 0.08f,
                    thresholdDb = -15f, ratio = 1.8f, attackMs = 12f, releaseMs = 140f, makeupDb = 1f
                )
            listOf("melody", "acoustic", "unplugged", "romantic", "love", "sad", "classical", "piano", "flute").any { text.contains(it) } ->
                Profile(
                    eq = floatArrayOf(1.2f, 1.2f, 0.6f, -0.4f, 0.6f, 2.0f, 3.0f, 3.2f, 3.2f, 3.4f),
                    bass = 0.1f, bassFc = 100f, exciter = 0.4f, exciterFc = 5000f,
                    width = 1.25f, ambience = 0.10f,
                    thresholdDb = -16f, ratio = 1.4f, attackMs = 10f, releaseMs = 150f, makeupDb = 0.5f
                )
            listOf("lofi", "lo-fi", "chill", "night", "drive", "synthwave").any { text.contains(it) } ->
                Profile(
                    eq = floatArrayOf(3.0f, 2.8f, 1.8f, 0.6f, 0.0f, 0.6f, 1.2f, 1.4f, 1.8f, 2.2f),
                    bass = 0.25f, bassFc = 100f, exciter = 0.2f, exciterFc = 6000f,
                    width = 1.20f, ambience = 0.12f,
                    thresholdDb = -15f, ratio = 1.6f, attackMs = 14f, releaseMs = 160f, makeupDb = 0.5f
                )
            else ->
                Profile(
                    eq = floatArrayOf(2.8f, 2.6f, 1.2f, -0.4f, 0.4f, 1.4f, 2.4f, 2.8f, 3.0f, 3.4f),
                    bass = 0.2f, bassFc = 100f, exciter = 0.3f, exciterFc = 6000f,
                    width = 1.25f, ambience = 0.06f,
                    thresholdDb = -15f, ratio = 1.5f, attackMs = 12f, releaseMs = 140f, makeupDb = 0.5f
                )
        }
    }

    fun releaseEffects() {
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        currentSessionId = 0
    }
}
