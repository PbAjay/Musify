package com.ajayrajesh.musify.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.os.Build
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.SpatialAudioMode

object MusifyAudioEnhancer {

    private var currentSessionId: Int = 0
    private var dynamicsProcessing: DynamicsProcessing? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null

    private var activeMode: SpatialAudioMode = SpatialAudioMode.ADAPTIVE_ATMOS
    private var lastSong: Song? = null
    private var headphonesConnected: Boolean = false

    fun attachToSession(context: package com.ajayrajesh.musify.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.os.Build
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.SpatialAudioMode

object MusifyAudioEnhancer {

    private var currentSessionId: Int = 0
    private var dynamicsProcessing: DynamicsProcessing? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null

    private var activeMode: SpatialAudioMode = SpatialAudioMode.FLAC_DAC_24BIT
    private var normalizeVolume: Boolean = true
    private var lastSong: Song? = null
    private var headphonesConnected: Boolean = false

    fun attachToSession(context: Context, audioSessionId: Int) {
        if (audioSessionId == 0) return
        if (currentSessionId == audioSessionId && (dynamicsProcessing != null || equalizer != null)) {
            refreshOutputDevice(context)
            applyCurrentCurve()
            return
        }

        releaseEffects()
        currentSessionId = audioSessionId
        refreshOutputDevice(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val config = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2,
                    true,
                    10,
                    true,
                    4,
                    true,
                    10,
                    true
                ).build()

                dynamicsProcessing = DynamicsProcessing(0, audioSessionId, config).apply {
                    enabled = true
                }
            }
        }

        runCatching {
            virtualizer = Virtualizer(0, audioSessionId).apply { enabled = true }
        }
        runCatching {
            bassBoost = BassBoost(0, audioSessionId).apply { enabled = true }
        }
        runCatching {
            loudnessEnhancer = LoudnessEnhancer(audioSessionId).apply {
                setTargetGain(if (normalizeVolume) 220 else 0)
                enabled = normalizeVolume
            }
        }

        if (dynamicsProcessing == null) {
            runCatching {
                equalizer = Equalizer(0, audioSessionId).apply { enabled = true }
            }
        }

        applyCurrentCurve()
    }

    fun setMode(context: Context, mode: SpatialAudioMode) {
        activeMode = mode
        refreshOutputDevice(context)
        applyCurrentCurve()
    }

    fun setNormalizeVolume(enabled: Boolean) {
        normalizeVolume = enabled
        runCatching {
            loudnessEnhancer?.setTargetGain(if (enabled) 220 else 0)
            loudnessEnhancer?.enabled = enabled
        }
    }

    fun adaptToTrack(context: Context, song: Song?) {
        lastSong = song
        refreshOutputDevice(context)
        applyCurrentCurve()
    }

    fun isHeadphonesActive(context: Context): Boolean {
        refreshOutputDevice(context)
        return headphonesConnected
    }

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

    private fun applyCurrentCurve() {
        val enabled = activeMode != SpatialAudioMode.OFF

        runCatching { dynamicsProcessing?.enabled = enabled }
        runCatching { virtualizer?.enabled = enabled }
        runCatching { bassBoost?.enabled = enabled }
        runCatching { equalizer?.enabled = enabled }
        runCatching {
            loudnessEnhancer?.setTargetGain(if (normalizeVolume && enabled) 220 else 0)
            loudnessEnhancer?.enabled = normalizeVolume && enabled
        }

        if (!enabled) return

        val gainsDb: FloatArray = when (activeMode) {
            SpatialAudioMode.FLAC_DAC_24BIT -> computeFlacDacCurve(lastSong, headphonesConnected)
            SpatialAudioMode.ADAPTIVE_ATMOS -> computeAdaptiveTrackCurve(lastSong, headphonesConnected)
            SpatialAudioMode.CONCERT_3D -> floatArrayOf(4.2f, 3.5f, 1.5f, -0.8f, 0.5f, 1.8f, 3.2f, 4.0f, 4.8f, 5.2f)
            SpatialAudioMode.DEEP_BASS -> floatArrayOf(6.5f, 5.5f, 3.2f, 0.4f, -0.5f, 1.0f, 2.2f, 2.8f, 3.4f, 3.8f)
            SpatialAudioMode.CRYSTAL_VOCAL -> floatArrayOf(2.0f, 1.5f, 0.0f, -1.2f, 1.2f, 3.0f, 4.5f, 4.8f, 4.2f, 4.6f)
            SpatialAudioMode.OFF -> FloatArray(10) { 0f }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dp = dynamicsProcessing
            if (dp != null) {
                runCatching {
                    val freqs = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
                    for (band in 0 until 10) {
                        dp.setPreEqBandAllChannelsTo(
                            band,
                            DynamicsProcessing.EqBand(true, freqs[band], gainsDb[band])
                        )
                    }

                    val mbcCutoffs = floatArrayOf(140f, 850f, 4200f, 18000f)
                    val isDacMode = activeMode == SpatialAudioMode.FLAC_DAC_24BIT
                    val mbcPreGains = when {
                        isDacMode && headphonesConnected -> floatArrayOf(2.8f, 1.2f, 2.4f, 3.4f)
                        isDacMode -> floatArrayOf(2.2f, 1.0f, 2.0f, 2.6f)
                        headphonesConnected -> floatArrayOf(2.4f, 1.0f, 2.0f, 2.8f)
                        else -> floatArrayOf(1.8f, 0.8f, 1.6f, 2.2f)
                    }
                    val ratio = if (isDacMode) 1.85f else 2.2f

                    for (b in 0 until 4) {
                        val mbcBand = DynamicsProcessing.MbcBand(
                            true,
                            mbcCutoffs[b],
                            if (isDacMode) 8f else 12f,
                            if (isDacMode) 80f else 95f,
                            ratio,
                            -21f,
                            6f,
                            -68f,
                            1.0f,
                            mbcPreGains[b],
                            0.7f
                        )
                        dp.setMbcBandAllChannelsTo(b, mbcBand)
                    }

                    dp.setLimiterAllChannelsTo(
                        DynamicsProcessing.Limiter(
                            true,
                            true,
                            0,
                            1.5f,
                            55f,
                            3.0f,
                            -0.4f,
                            0.0f
                        )
                    )
                }
            }
        }

        runCatching {
            val virt = virtualizer
            if (virt != null && virt.strengthSupported) {
                val strength: Short = when (activeMode) {
                    SpatialAudioMode.FLAC_DAC_24BIT -> if (headphonesConnected) 780 else 420
                    SpatialAudioMode.ADAPTIVE_ATMOS -> if (headphonesConnected) 820 else 480
                    SpatialAudioMode.CONCERT_3D -> if (headphonesConnected) 950 else 620
                    SpatialAudioMode.DEEP_BASS -> if (headphonesConnected) 680 else 400
                    SpatialAudioMode.CRYSTAL_VOCAL -> if (headphonesConnected) 740 else 450
                    SpatialAudioMode.OFF -> 0
                }
                virt.setStrength(strength)
            }
        }

        runCatching {
            val bb = bassBoost
            if (bb != null && bb.strengthSupported) {
                val punch: Short = when (activeMode) {
                    SpatialAudioMode.FLAC_DAC_24BIT -> if (headphonesConnected) 420 else 320
                    SpatialAudioMode.ADAPTIVE_ATMOS -> if (headphonesConnected) 460 else 360
                    SpatialAudioMode.CONCERT_3D -> 420
                    SpatialAudioMode.DEEP_BASS -> 760
                    SpatialAudioMode.CRYSTAL_VOCAL -> 240
                    SpatialAudioMode.OFF -> 0
                }
                bb.setStrength(punch)
            }
        }

        runCatching {
            val eq = equalizer
            if (eq != null) {
                val bands = eq.numberOfBands.toInt()
                val range = eq.bandLevelRange
                val maxMb = range[1].toInt()
                for (i in 0 until bands) {
                    val gainIdx = ((i.toFloat() / bands.coerceAtLeast(1)) * 9).toInt().coerceIn(0, 9)
                    val targetMb = (gainsDb[gainIdx] * 100f).toInt().coerceIn(-maxMb, maxMb)
                    eq.setBandLevel(i.toShort(), targetMb.toShort())
                }
            }
        }
    }

    private fun computeFlacDacCurve(song: Song?, onHeadphones: Boolean): FloatArray {
        val text = "${song?.title.orEmpty()} ${song?.artist.orEmpty()} ${song?.tags?.joinToString(" ").orEmpty()}".lowercase()
        val airLift = if (onHeadphones) 1.2f else 0.3f
        val isHeavyBeat = listOf("anirudh", "mass", "swag", "phonk", "rap", "hip hop", "remix", "edm", "kuthu").any { text.contains(it) }
        return if (isHeavyBeat) {
            floatArrayOf(5.2f, 4.4f, 1.8f, -1.2f, 0.5f, 2.0f, 3.4f, 4.2f, 4.8f + airLift, 5.4f + airLift)
        } else {
            floatArrayOf(4.0f, 3.2f, 1.2f, -1.0f, 1.0f, 2.4f, 3.6f, 4.3f, 5.0f + airLift, 5.6f + airLift)
        }
    }

    private fun computeAdaptiveTrackCurve(song: Song?, onHeadphones: Boolean): FloatArray {
        val text = "${song?.title.orEmpty()} ${song?.artist.orEmpty()} ${song?.tags?.joinToString(" ").orEmpty()}".lowercase()
        val hpAirBoost = if (onHeadphones) 1.0f else 0.0f

        return when {
            listOf("anirudh", "mass", "swag", "phonk", "rap", "hip hop", "remix", "edm", "workout", "party").any { text.contains(it) } -> {
                floatArrayOf(5.4f, 4.6f, 2.2f, -0.8f, 0.4f, 1.8f, 3.0f, 3.8f, 4.4f + hpAirBoost, 4.8f + hpAirBoost)
            }
            listOf("melody", "acoustic", "unplugged", "romantic", "love", "sad", "classical", "piano", "flute").any { text.contains(it) } -> {
                floatArrayOf(2.8f, 2.2f, 0.8f, -0.5f, 1.4f, 2.8f, 4.0f, 4.2f, 4.5f + hpAirBoost, 4.8f + hpAirBoost)
            }
            listOf("lofi", "lo-fi", "chill", "night", "drive", "synthwave").any { text.contains(it) } -> {
                floatArrayOf(4.5f, 3.8f, 2.0f, 0.5f, 0.2f, 1.5f, 2.4f, 2.8f, 3.5f + hpAirBoost, 4.0f + hpAirBoost)
            }
            else -> {
                floatArrayOf(4.2f, 3.4f, 1.4f, -0.6f, 0.8f, 2.2f, 3.4f, 3.9f, 4.3f + hpAirBoost, 4.7f + hpAirBoost)
            }
        }
    }

    fun releaseEffects() {
        runCatching { dynamicsProcessing?.release() }
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        runCatching { loudnessEnhancer?.release() }
        dynamicsProcessing = null
        equalizer = null
        bassBoost = null
        virtualizer = null
        loudnessEnhancer = null
        currentSessionId = 0
    }
}
, audioSessionId: Int) {
        if (audioSessionId == 0) return
        if (currentSessionId == audioSessionId && (dynamicsProcessing != null || equalizer != null)) {
            refreshOutputDevice(context)
            applyCurrentCurve()
            return
        }

        releaseEffects()
        currentSessionId = audioSessionId
        refreshOutputDevice(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val config = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2,
                    true,
                    10,
                    true,
                    4,
                    true,
                    10,
                    true
                ).build()

                dynamicsProcessing = DynamicsProcessing(0, audioSessionId, config).apply {
                    enabled = true
                }
            }
        }

        runCatching {
            virtualizer = Virtualizer(0, audioSessionId).apply {
                enabled = true
            }
        }
        runCatching {
            bassBoost = BassBoost(0, audioSessionId).apply {
                enabled = true
            }
        }

        if (dynamicsProcessing == null) {
            runCatching {
                equalizer = Equalizer(0, audioSessionId).apply {
                    enabled = true
                }
            }
        }

        applyCurrentCurve()
    }

    fun setMode(context: Context, mode: SpatialAudioMode) {
        activeMode = mode
        refreshOutputDevice(context)
        applyCurrentCurve()
    }

    fun adaptToTrack(context: Context, song: Song?) {
        lastSong = song
        refreshOutputDevice(context)
        applyCurrentCurve()
    }

    fun isHeadphonesActive(context: Context): Boolean {
        refreshOutputDevice(context)
        return headphonesConnected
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

    private fun applyCurrentCurve() {
        val enabled = activeMode != SpatialAudioMode.OFF

        runCatching { dynamicsProcessing?.enabled = enabled }
        runCatching { virtualizer?.enabled = enabled }
        runCatching { bassBoost?.enabled = enabled }
        runCatching { equalizer?.enabled = enabled }

        if (!enabled) return

        val gainsDb: FloatArray = when (activeMode) {
            SpatialAudioMode.ADAPTIVE_ATMOS -> computeAdaptiveTrackCurve(lastSong, headphonesConnected)
            SpatialAudioMode.CONCERT_3D -> floatArrayOf(4.2f, 3.5f, 1.5f, -0.8f, 0.5f, 1.8f, 3.2f, 4.0f, 4.8f, 5.2f)
            SpatialAudioMode.DEEP_BASS -> floatArrayOf(6.5f, 5.5f, 3.2f, 0.4f, -0.5f, 1.0f, 2.2f, 2.8f, 3.4f, 3.8f)
            SpatialAudioMode.CRYSTAL_VOCAL -> floatArrayOf(2.0f, 1.5f, 0.0f, -1.2f, 1.2f, 3.0f, 4.5f, 4.8f, 4.2f, 4.6f)
            SpatialAudioMode.OFF -> FloatArray(10) { 0f }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dp = dynamicsProcessing
            if (dp != null) {
                runCatching {
                    val freqs = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
                    for (band in 0 until 10) {
                        dp.setPreEqBandAllChannelsTo(
                            band,
                            DynamicsProcessing.EqBand(true, freqs[band], gainsDb[band])
                        )
                    }

                    val mbcCutoffs = floatArrayOf(140f, 850f, 4200f, 18000f)
                    val mbcPreGains = if (headphonesConnected) {
                        floatArrayOf(2.4f, 1.0f, 2.0f, 2.8f)
                    } else {
                        floatArrayOf(1.8f, 0.8f, 1.6f, 2.2f)
                    }
                    for (b in 0 until 4) {
                        val mbcBand = DynamicsProcessing.MbcBand(
                            true,
                            mbcCutoffs[b],
                            12f,
                            95f,
                            2.2f,
                            -22f,
                            6f,
                            -65f,
                            1.0f,
                            mbcPreGains[b],
                            0.6f
                        )
                        dp.setMbcBandAllChannelsTo(b, mbcBand)
                    }

                    dp.setLimiterAllChannelsTo(
                        DynamicsProcessing.Limiter(
                            true,
                            true,
                            0,
                            2.0f,
                            60f,
                            3.0f,
                            -0.6f,
                            0.0f
                        )
                    )
                }
            }
        }

        runCatching {
            val virt = virtualizer
            if (virt != null && virt.strengthSupported) {
                val strength: Short = when (activeMode) {
                    SpatialAudioMode.ADAPTIVE_ATMOS -> if (headphonesConnected) 820 else 480
                    SpatialAudioMode.CONCERT_3D -> if (headphonesConnected) 950 else 620
                    SpatialAudioMode.DEEP_BASS -> if (headphonesConnected) 680 else 400
                    SpatialAudioMode.CRYSTAL_VOCAL -> if (headphonesConnected) 740 else 450
                    SpatialAudioMode.OFF -> 0
                }
                virt.setStrength(strength)
            }
        }

        runCatching {
            val bb = bassBoost
            if (bb != null && bb.strengthSupported) {
                val punch: Short = when (activeMode) {
                    SpatialAudioMode.ADAPTIVE_ATMOS -> if (headphonesConnected) 460 else 360
                    SpatialAudioMode.CONCERT_3D -> 420
                    SpatialAudioMode.DEEP_BASS -> 760
                    SpatialAudioMode.CRYSTAL_VOCAL -> 240
                    SpatialAudioMode.OFF -> 0
                }
                bb.setStrength(punch)
            }
        }

        runCatching {
            val eq = equalizer
            if (eq != null) {
                val bands = eq.numberOfBands.toInt()
                val range = eq.bandLevelRange
                val maxMb = range[1].toInt()
                for (i in 0 until bands) {
                    val gainIdx = ((i.toFloat() / bands.coerceAtLeast(1)) * 9).toInt().coerceIn(0, 9)
                    val targetMb = (gainsDb[gainIdx] * 100f).toInt().coerceIn(-maxMb, maxMb)
                    eq.setBandLevel(i.toShort(), targetMb.toShort())
                }
            }
        }
    }

    private fun computeAdaptiveTrackCurve(song: Song?, onHeadphones: Boolean): FloatArray {
        val text = "${song?.title.orEmpty()} ${song?.artist.orEmpty()}${song?.tags?.joinToString(" ").orEmpty()}".lowercase()
        val hpAirBoost = if (onHeadphones) 1.0f else 0.0f

        return when {
            listOf("anirudh", "mass", "swag", "phonk", "rap", "hip hop", "remix", "edm", "workout", "party").any { text.contains(it) } -> {
                floatArrayOf(5.4f, 4.6f, 2.2f, -0.8f, 0.4f, 1.8f, 3.0f, 3.8f, 4.4f + hpAirBoost, 4.8f + hpAirBoost)
            }
            listOf("melody", "acoustic", "unplugged", "romantic", "love", "sad", "classical", "piano", "flute").any { text.contains(it) } -> {
                floatArrayOf(2.8f, 2.2f, 0.8f, -0.5f, 1.4f, 2.8f, 4.0f, 4.2f, 4.5f + hpAirBoost, 4.8f + hpAirBoost)
            }
            listOf("lofi", "lo-fi", "chill", "night", "drive", "synthwave").any { text.contains(it) } -> {
                floatArrayOf(4.5f, 3.8f, 2.0f, 0.5f, 0.2f, 1.5f, 2.4f, 2.8f, 3.5f + hpAirBoost, 4.0f + hpAirBoost)
            }
            else -> {
                floatArrayOf(4.2f, 3.4f, 1.4f, -0.6f, 0.8f, 2.2f, 3.4f, 3.9f, 4.3f + hpAirBoost, 4.7f + hpAirBoost)
            }
        }
    }

    fun releaseEffects() {
        runCatching { dynamicsProcessing?.release() }
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        dynamicsProcessing = null
        equalizer = null
        bassBoost = null
        virtualizer = null
        currentSessionId = 0
    }
}
