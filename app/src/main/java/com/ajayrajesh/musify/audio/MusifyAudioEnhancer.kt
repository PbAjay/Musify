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
 * Controls Musify's 10-band EQ + modular 7-stage non-EQ audio rack.
 */
object MusifyAudioEnhancer {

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
    private var chainSummary: String = "64-bit Modular DSP Ready"

    private class Profile(
        val eq: FloatArray,
        val bass: Float,
        val bassFc: Float,
        val exciter: Float,
        val exciterFc: Float,
        val transientPunch: Float,
        val vocalFocus: Float,
        val width: Float,
        val ambience: Float,
        val thresholdDb: Float,
        val ratio: Float,
        val attackMs: Float,
        val releaseMs: Float,
        val makeupDb: Float,
        val bassMonoHz: Float = 120f
    )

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
                AudioDeviceInfo.TYPE_USB_HEADSET -> "USB Hi-Res DAC"
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headphones"
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLE_HEADSET -> "TWS / Bluetooth"
                else -> "Phone Speaker"
            }
        }.getOrDefault("Phone Speaker")
    }

    fun releaseEffects() {
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        currentSessionId = 0
    }

    private fun applyLoudness() {
        val on = normalizeVolume && activeMode != SpatialAudioMode.OFF
        runCatching {
            loudnessEnhancer?.setTargetGain(if (on) 220 else 0)
            loudnessEnhancer?.enabled = on
        }
    }

    private fun pushDsp() {
        applyLoudness()
        if (activeMode == SpatialAudioMode.OFF) {
            processor.setParams(DspParams.BYPASS)
            chainSummary = "Studio Flat • All DSP stages bypassed"
            return
        }

        val base = profileFor(activeMode, lastSong)
        val i = activeLevel.intensity

        val scaledEq = FloatArray(10) { idx ->
            (base.eq[idx] * i).coerceIn(-12f, 12f)
        }
        val weightedSum = scaledEq.indices.sumOf { idx -> (scaledEq[idx] * loudnessWeights[idx]).toDouble() }.toFloat()
        val weightTotal = loudnessWeights.sum()
        val preGainDb = (-weightedSum / weightTotal * 0.65f).coerceIn(-6f, 2f)

        // Slightly gentler stereo width on phone speakers so mono/near-field stays punchy
        val widthFactor = if (headphonesConnected) 1.0f else 0.72f
        val finalWidth = 1f + (base.width - 1f) * i * widthFactor
        val finalAmbience = (base.ambience * i * widthFactor).coerceIn(0f, 0.70f)
        val finalBass = (base.bass * i).coerceIn(0f, 1.25f)
        val finalExciter = (base.exciter * i).coerceIn(0f, 1.15f)
        val finalPunch = (base.transientPunch * i).coerceIn(0f, 1.15f)
        val finalVocal = (base.vocalFocus * i).coerceIn(0f, 1.15f)

        val params = DspParams(
            enabled = true,
            eqDb = scaledEq,
            preGainDb = preGainDb,
            bassAmount = finalBass,
            bassCutoffHz = base.bassFc,
            exciterAmount = finalExciter,
            exciterCutoffHz = base.exciterFc,
            transientPunch = finalPunch,
            vocalFocus = finalVocal,
            width = finalWidth,
            bassMonoHz = base.bassMonoHz,
            ambience = finalAmbience,
            compThresholdDb = base.thresholdDb,
            compRatio = 1f + (base.ratio - 1f) * i.coerceAtMost(1.3f),
            compAttackMs = base.attackMs,
            compReleaseMs = base.releaseMs,
            compMakeupDb = (base.makeupDb * i.coerceAtMost(1.25f)).coerceIn(-4f, 6f),
            bitrateKbps = lastBitrateKbps,
            noiseShaping = true
        )
        processor.setParams(params)

        val punchPct = (finalPunch * 100f).roundToInt()
        val airPct = (finalExciter * 100f).roundToInt()
        val widthPct = (finalWidth * 100f).roundToInt()
        chainSummary = "${activeLevel.label} • Punch $punchPct% • Air $airPct% • Stage $widthPct% • 64-bit"
    }

    private fun profileFor(mode: SpatialAudioMode, song: Song?): Profile {
        return when (mode) {
            SpatialAudioMode.FLAC_DAC_24BIT -> flacProfile()
            SpatialAudioMode.ADAPTIVE_ATMOS -> adaptiveProfile(song)
            SpatialAudioMode.CONCERT_3D -> Profile(
                eq = floatArrayOf(2.2f, 2.0f, 0.6f, -1.2f, -1.6f, -0.2f, 1.2f, 2.4f, 3.4f, 4.0f),
                bass = 0.25f, bassFc = 100f,
                exciter = 0.48f, exciterFc = 5600f,
                transientPunch = 0.35f, vocalFocus = 0.30f,
                width = 1.85f, ambience = 0.34f,
                thresholdDb = -14f, ratio = 1.45f, attackMs = 12f, releaseMs = 140f, makeupDb = 0.6f
            )
            SpatialAudioMode.DEEP_BASS -> Profile(
                eq = floatArrayOf(3.8f, 5.2f, 3.8f, 1.2f, -0.8f, -0.4f, 0.3f, 0.8f, 1.2f, 1.4f),
                bass = 0.68f, bassFc = 96f,
                exciter = 0.22f, exciterFc = 6400f,
                transientPunch = 0.62f, vocalFocus = 0.20f,
                width = 1.10f, ambience = 0.04f,
                thresholdDb = -16f, ratio = 2.6f, attackMs = 18f, releaseMs = 160f, makeupDb = 1.8f,
                bassMonoHz = 135f
            )
            SpatialAudioMode.CRYSTAL_VOCAL -> Profile(
                eq = floatArrayOf(-0.6f, -0.2f, 0.2f, 0.6f, 1.4f, 2.4f, 3.2f, 2.8f, 2.2f, 2.6f),
                bass = 0.12f, bassFc = 90f,
                exciter = 0.42f, exciterFc = 6200f,
                transientPunch = 0.30f, vocalFocus = 0.78f,
                width = 1.28f, ambience = 0.10f,
                thresholdDb = -15f, ratio = 1.8f, attackMs = 10f, releaseMs = 120f, makeupDb = 0.8f
            )
            SpatialAudioMode.OFF -> Profile(
                eq = FloatArray(10),
                bass = 0f, bassFc = 100f,
                exciter = 0f, exciterFc = 6500f,
                transientPunch = 0f, vocalFocus = 0f,
                width = 1f, ambience = 0f,
                thresholdDb = 0f, ratio = 1f, attackMs = 10f, releaseMs = 100f, makeupDb = 0f
            )
        }
    }

    private fun flacProfile(): Profile = Profile(
        eq = floatArrayOf(1.6f, 2.0f, 0.8f, -0.4f, 0.0f, 0.5f, 1.2f, 2.0f, 2.8f, 3.4f),
        bass = 0.30f, bassFc = 95f,
        exciter = 0.52f, exciterFc = 6000f,
        transientPunch = 0.44f, vocalFocus = 0.42f,
        width = 1.32f, ambience = 0.08f,
        thresholdDb = -15f, ratio = 1.55f, attackMs = 12f, releaseMs = 130f, makeupDb = 0.9f
    )

    private fun adaptiveProfile(song: Song?): Profile {
        val text = "${song?.title.orEmpty()} ${song?.artist.orEmpty()} ${song?.tags?.joinToString(" ").orEmpty()}".lowercase()
        return when {
            listOf("phonk", "mass", "kuthu", "workout", "gym", "rap", "hip hop", "edm", "party").any { text.contains(it) } -> {
                Profile(
                    eq = floatArrayOf(3.2f, 4.4f, 3.0f, 0.8f, -0.6f, 0.2f, 1.0f, 1.8f, 2.2f, 2.5f),
                    bass = 0.58f, bassFc = 98f,
                    exciter = 0.40f, exciterFc = 6000f,
                    transientPunch = 0.68f, vocalFocus = 0.28f,
                    width = 1.35f, ambience = 0.10f,
                    thresholdDb = -16f, ratio = 2.2f, attackMs = 14f, releaseMs = 140f, makeupDb = 1.5f
                )
            }
            listOf("melody", "acoustic", "romantic", "sad", "piano", "flute", "classical", "lofi", "lo-fi").any { text.contains(it) } -> {
                Profile(
                    eq = floatArrayOf(0.8f, 1.2f, 0.6f, 0.4f, 1.0f, 1.8f, 2.4f, 2.2f, 2.6f, 3.0f),
                    bass = 0.20f, bassFc = 90f,
                    exciter = 0.48f, exciterFc = 6200f,
                    transientPunch = 0.28f, vocalFocus = 0.68f,
                    width = 1.45f, ambience = 0.18f,
                    thresholdDb = -14f, ratio = 1.5f, attackMs = 12f, releaseMs = 150f, makeupDb = 0.7f
                )
            }
            else -> flacProfile()
        }
    }

    private fun refreshOutputDevice(context: Context) {
        headphonesConnected = runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { dev ->
                dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        }.getOrDefault(false)
    }
}
