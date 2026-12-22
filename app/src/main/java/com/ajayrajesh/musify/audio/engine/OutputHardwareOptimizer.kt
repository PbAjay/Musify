package com.ajayrajesh.musify.audio.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Automatic, zero-UI hardware output classification and acoustic tuning.
 * Detects connected output hardware via Android's AudioManager + AudioDeviceCallback
 * without requiring extra runtime permissions or Settings toggles.
 */
enum class OutputHardwareType(val displayLabel: String) {
    PHONE_SINGLE_SPEAKER("Phone Speaker (Mono)"),
    PHONE_DUAL_SPEAKER("Phone Speakers (Stereo)"),
    WIRED_EARPHONES("Wired Earphones"),
    USB_DAC_HEADSET("USB Hi-Res DAC"),
    TWS_EARBUDS("TWS Earbuds"),
    OVER_EAR_HEADPHONES("Over-Ear Headphones"),
    BLUETOOTH_SPEAKER("Bluetooth Speaker"),
    HOME_THEATER("Home Theater / Soundbar")
}

/**
 * Hardware-specific acoustic calibration applied automatically on top of the user's
 * selected SpatialAudioMode and EnhancerLevel.
 */
data class HardwareCalibration(
    val type: OutputHardwareType,
    val deviceName: String,
    val eqOffsetDb: FloatArray,
    val bassScale: Float,
    val exciterScale: Float,
    val transientScale: Float,
    val vocalScale: Float,
    val widthScale: Float,
    val ambienceScale: Float,
    val bassMonoHzOverride: Float,
    val compRatioScale: Float,
    val makeupOffsetDb: Float
) {
    // Data-class equality uses reference equality for arrays; compare the EQ offsets by content.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HardwareCalibration) return false
        return type == other.type &&
            deviceName == other.deviceName &&
            eqOffsetDb.contentEquals(other.eqOffsetDb) &&
            bassScale == other.bassScale &&
            exciterScale == other.exciterScale &&
            transientScale == other.transientScale &&
            vocalScale == other.vocalScale &&
            widthScale == other.widthScale &&
            ambienceScale == other.ambienceScale &&
            bassMonoHzOverride == other.bassMonoHzOverride &&
            compRatioScale == other.compRatioScale &&
            makeupOffsetDb == other.makeupOffsetDb
    }

    override fun hashCode(): Int {
        var result = type.hashCode()
        result = 31 * result + deviceName.hashCode()
        result = 31 * result + eqOffsetDb.contentHashCode()
        result = 31 * result + bassScale.hashCode()
        result = 31 * result + exciterScale.hashCode()
        result = 31 * result + transientScale.hashCode()
        result = 31 * result + vocalScale.hashCode()
        result = 31 * result + widthScale.hashCode()
        result = 31 * result + ambienceScale.hashCode()
        result = 31 * result + bassMonoHzOverride.hashCode()
        result = 31 * result + compRatioScale.hashCode()
        result = 31 * result + makeupOffsetDb.hashCode()
        return result
    }
}

object OutputHardwareOptimizer {

    private const val TYPE_MULTICHANNEL_GROUP_COMPAT = 32

    private const val REFRESH_DEBOUNCE_MS = 250L

    private var registeredManager: AudioManager? = null
    private var deviceCallback: AudioDeviceCallback? = null
    private var pendingRefresh: Runnable? = null
    private var lastDispatched: HardwareCalibration? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var lastDetected: HardwareCalibration =
        calibrationFor(OutputHardwareType.PHONE_DUAL_SPEAKER, "Phone Speaker")

    fun currentCalibration(): HardwareCalibration = lastDetected

    /**
     * Starts listening for output-device changes. [onHardwareChanged] is invoked immediately with
     * the current hardware, then only when the detected hardware actually changes. Bursts of
     * add/remove events (typical while a Bluetooth device connects) are coalesced into one update.
     */
    fun startMonitoring(context: Context, onHardwareChanged: (HardwareCalibration) -> Unit) {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return

        val initial: HardwareCalibration
        synchronized(this) {
            stopMonitoring()
            initial = detectAndCalibrate(appCtx)
            lastDispatched = initial
        }
        // Dispatch outside monitor lock to prevent lock-ordering deadlocks if callback calls back into optimizer.
        onHardwareChanged(initial)

        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                scheduleRefresh(appCtx, onHardwareChanged)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                scheduleRefresh(appCtx, onHardwareChanged)
            }
        }
        runCatching {
            am.registerAudioDeviceCallback(cb, mainHandler)
            registeredManager = am
            deviceCallback = cb
        }
    }

    @Synchronized
    fun stopMonitoring() {
        pendingRefresh?.let { mainHandler.removeCallbacks(it) }
        pendingRefresh = null
        val am = registeredManager
        val cb = deviceCallback
        if (am != null && cb != null) {
            runCatching { am.unregisterAudioDeviceCallback(cb) }
        }
        registeredManager = null
        deviceCallback = null
    }

    private fun scheduleRefresh(ctx: Context, onHardwareChanged: (HardwareCalibration) -> Unit) {
        pendingRefresh?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            pendingRefresh = null
            val updated = detectAndCalibrate(ctx)
            if (updated != lastDispatched) {
                lastDispatched = updated
                onHardwareChanged(updated)
            }
        }
        pendingRefresh = task
        mainHandler.postDelayed(task, REFRESH_DEBOUNCE_MS)
    }

    fun detectAndCalibrate(context: Context): HardwareCalibration {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return lastDetected

        val activeDevice = resolveActiveMediaOutputDevice(am)
        val rawName = activeDevice?.productName?.toString()?.trim().orEmpty()
        val type = classifyDevice(activeDevice, rawName)
        val labelName = rawName.takeIf { it.isNotBlank() && !it.equals(Build.MODEL, ignoreCase = true) }
            ?: type.displayLabel

        val cal = calibrationFor(type, labelName)
        lastDetected = cal
        return cal
    }

    /**
     * Uses Android 13+'s exact active media route API when available, falling back to
     * priority-ordered connected output enumeration on Android 8–12.
     */
    private fun resolveActiveMediaOutputDevice(am: AudioManager): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val routed = runCatching { am.getAudioDevicesForAttributes(attrs) }.getOrNull()
            if (!routed.isNullOrEmpty()) {
                return routed.first()
            }
        }

        val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
            ?: return null
        if (outputs.isEmpty()) return null

        return outputs.maxByOrNull { priorityOf(it) }
    }

    private fun priorityOf(dev: AudioDeviceInfo): Int {
        val t = dev.type
        if (t == TYPE_MULTICHANNEL_GROUP_COMPAT) return 100
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (t) {
                AudioDeviceInfo.TYPE_HDMI_EARC -> return 98
                AudioDeviceInfo.TYPE_BLE_HEADSET -> return 88
                AudioDeviceInfo.TYPE_BLE_SPEAKER -> return 86
            }
        }
        return when (t) {
            AudioDeviceInfo.TYPE_HDMI_ARC,
            AudioDeviceInfo.TYPE_HDMI,
            AudioDeviceInfo.TYPE_LINE_DIGITAL,
            AudioDeviceInfo.TYPE_IP -> 95
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE -> 90
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> 89
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 85
            AudioDeviceInfo.TYPE_AUX_LINE,
            AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> 80
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 20
            else -> 10
        }
    }

    private fun classifyDevice(dev: AudioDeviceInfo?, productName: String): OutputHardwareType {
        if (dev == null) return detectBuiltInSpeakerType(null)

        val t = dev.type
        val name = productName.lowercase()
        val maxChannels = dev.channelCounts.maxOrNull() ?: 2

        // 1. Dedicated multichannel / HDMI / optical / cast Home Theater outputs
        if (t == TYPE_MULTICHANNEL_GROUP_COMPAT || maxChannels > 2) {
            return OutputHardwareType.HOME_THEATER
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && t == AudioDeviceInfo.TYPE_HDMI_EARC) {
            return OutputHardwareType.HOME_THEATER
        }
        when (t) {
            AudioDeviceInfo.TYPE_HDMI,
            AudioDeviceInfo.TYPE_HDMI_ARC,
            AudioDeviceInfo.TYPE_LINE_DIGITAL,
            AudioDeviceInfo.TYPE_IP,
            AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> return OutputHardwareType.HOME_THEATER

            AudioDeviceInfo.TYPE_AUX_LINE,
            AudioDeviceInfo.TYPE_LINE_ANALOG -> {
                return if (matchesAny(name, HOME_THEATER_KEYWORDS)) {
                    OutputHardwareType.HOME_THEATER
                } else {
                    OutputHardwareType.BLUETOOTH_SPEAKER
                }
            }

            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE -> {
                return if (matchesAny(name, HOME_THEATER_KEYWORDS)) {
                    OutputHardwareType.HOME_THEATER
                } else {
                    OutputHardwareType.USB_DAC_HEADSET
                }
            }

            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> {
                return if (matchesAny(name, OVER_EAR_KEYWORDS)) {
                    OutputHardwareType.OVER_EAR_HEADPHONES
                } else {
                    OutputHardwareType.WIRED_EARPHONES
                }
            }
        }

        // 2. LE Audio Bluetooth speaker / headset (Android 12+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (t == AudioDeviceInfo.TYPE_BLE_SPEAKER) {
                return if (matchesAny(name, HOME_THEATER_KEYWORDS)) {
                    OutputHardwareType.HOME_THEATER
                } else {
                    OutputHardwareType.BLUETOOTH_SPEAKER
                }
            }
            if (t == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                return if (matchesAny(name, OVER_EAR_KEYWORDS)) {
                    OutputHardwareType.OVER_EAR_HEADPHONES
                } else {
                    OutputHardwareType.TWS_EARBUDS
                }
            }
        }

        // 3. Classic Bluetooth A2DP: separate Home Theater, BT Speaker, Over-Ear, and TWS via productName
        if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
            return when {
                matchesAny(name, HOME_THEATER_KEYWORDS) -> OutputHardwareType.HOME_THEATER
                matchesAny(name, EARBUD_KEYWORDS) && !matchesAny(name, OVER_EAR_KEYWORDS) -> OutputHardwareType.TWS_EARBUDS
                matchesAny(name, SPEAKER_KEYWORDS) -> OutputHardwareType.BLUETOOTH_SPEAKER
                matchesAny(name, OVER_EAR_KEYWORDS) -> OutputHardwareType.OVER_EAR_HEADPHONES
                else -> OutputHardwareType.TWS_EARBUDS
            }
        }

        // 4. Built-in phone speaker (Single Mono vs Dual Stereo)
        return detectBuiltInSpeakerType(dev)
    }

    private fun detectBuiltInSpeakerType(dev: AudioDeviceInfo?): OutputHardwareType {
        val counts = dev?.channelCounts
        if (counts != null && counts.isNotEmpty() && (counts.maxOrNull() ?: 2) <= 1) {
            return OutputHardwareType.PHONE_SINGLE_SPEAKER
        }

        // Many budget/entry phones report 2 logical channels in Android HAL despite 1 physical bottom speaker
        val model = "${Build.MANUFACTURER} ${Build.MODEL} ${Build.DEVICE}".lowercase()
        if (matchesAny(model, KNOWN_SINGLE_SPEAKER_MODELS)) {
            return OutputHardwareType.PHONE_SINGLE_SPEAKER
        }
        return OutputHardwareType.PHONE_DUAL_SPEAKER
    }


    /**
     * Source-adaptive hardware tuning: treats all 8 profiles as starting points rather than
     * permanent blind EQ boosts. For example, TWS earbuds dial back bassScale on tracks
     * that already carry heavy low-end energy, and reduce exciter/width/ambience when bright or wide.
     */
    fun adaptCalibrationToAnalysis(
        base: HardwareCalibration,
        analysis: UnifiedAudioAnalysis
    ): HardwareCalibration {
        val bassFactor = when {
            analysis.bassDensity >= 0.48 -> 0.58f
            analysis.bassDensity >= 0.36 -> 0.78f
            analysis.isQuietPassage -> 0.72f
            else -> 1.0f
        }
        val exciterFactor = when {
            analysis.sibilanceRatio > 0.22 -> 0.52f
            analysis.highFreqAirRatio > 0.32 -> 0.65f
            analysis.isQuietPassage -> 0.65f
            else -> 1.0f
        }
        val widthFactor = when {
            analysis.stereoCorrelation < 0.20 || analysis.sideEnergyRatio > 0.50 -> 0.55f
            base.type == OutputHardwareType.PHONE_SINGLE_SPEAKER -> 0.60f
            base.type == OutputHardwareType.HOME_THEATER -> 0.85f
            else -> 1.0f
        }
        val ambienceFactor = when {
            base.type == OutputHardwareType.HOME_THEATER ||
                base.type == OutputHardwareType.PHONE_SINGLE_SPEAKER -> 0.0f
            analysis.sideEnergyRatio > 0.48 || analysis.isQuietPassage -> 0.45f
            else -> 1.0f
        }
        val transientFactor = if (analysis.isQuietPassage) 0.68f else 1.0f

        return base.copy(
            bassScale = (base.bassScale * bassFactor).coerceIn(0.35f, 1.25f),
            exciterScale = (base.exciterScale * exciterFactor).coerceIn(0.35f, 1.25f),
            widthScale = (base.widthScale * widthFactor).coerceIn(0.35f, 1.30f),
            ambienceScale = (base.ambienceScale * ambienceFactor).coerceIn(0.0f, 1.15f),
            transientScale = (base.transientScale * transientFactor).coerceIn(0.50f, 1.25f)
        )
    }

    private fun matchesAny(text: String, keywords: List<String>): Boolean {
        if (text.isBlank()) return false
        return keywords.any { containsKeyword(text, it) }
    }

    /**
     * Keyword match that respects word starts, so "sb-" doesn't hit "usb-c" and "tv" doesn't hit
     * "estv". Very short alphabetic keywords ("tv", "car", "avr", "tws") and ratings like "5.1" must
     * also end on a word boundary so "car" doesn't hit "carbon".
     */
    private fun containsKeyword(text: String, keyword: String): Boolean {
        val strictEnd = (keyword.length <= 3 && keyword.all { it.isLetter() }) || keyword.contains('.')
        var from = 0
        while (true) {
            val idx = text.indexOf(keyword, from)
            if (idx < 0) return false
            val startOk = idx == 0 || !text[idx - 1].isLetterOrDigit()
            val endIdx = idx + keyword.length
            val endOk = !strictEnd || endIdx >= text.length || !text[endIdx].isLetterOrDigit()
            if (startOk && endOk) return true
            from = idx + 1
        }
    }

    private fun calibrationFor(type: OutputHardwareType, deviceName: String): HardwareCalibration {
        return when (type) {
            OutputHardwareType.PHONE_SINGLE_SPEAKER -> HardwareCalibration(
                type = type,
                deviceName = deviceName,
                eqOffsetDb = floatArrayOf(-3.5f, -1.5f, 1.4f, 1.2f, 0.8f, 1.4f, 1.8f, 1.2f, 0.6f, 0.0f),
                bassScale = 1.15f,
                exciterScale = 0.85f,
                transientScale = 1.20f,
                vocalScale = 1.25f,
                widthScale = 0.55f,
                ambienceScale = 0.0f,
                bassMonoHzOverride = 180f,
                compRatioScale = 1.18f,
                makeupOffsetDb = 1.0f
            )

            OutputHardwareType.PHONE_DUAL_SPEAKER -> HardwareCalibration(
                type = type,
                deviceName = deviceName,
                eqOffsetDb = floatArrayOf(-2.0f, -0.5f, 1.2f, 0.8f, 0.4f, 0.9f, 1.2f, 1.0f, 0.8f, 0.4f),
                bassScale = 1.10f,
                exciterScale = 0.95f,
                transientScale = 1.15f,
                vocalScale = 1.12f,
                widthScale = 0.82f,
                ambienceScale = 0.25f,
                bassMonoHzOverride = 150f,
                compRatioScale = 1.12f,
                makeupOffsetDb = 0.6f
            )

            OutputHardwareType.WIRED_EARPHONES -> HardwareCalibration(
                type = type,
                deviceName = deviceName,
                eqOffsetDb = floatArrayOf(0.5f, 0.6f, 0.2f, 0.0f, 0.0f, 0.2f, 0.4f, 0.3f, 0.4f, 0.5f),
                bassScale = 1.0f,
                exciterScale = 0.88f,
                transientScale = 1.05f,
                vocalScale = 1.0f,
                widthScale = 1.05f,
                ambienceScale = 0.90f,
                bassMonoHzOverride = 100f,
                compRatioScale = 0.95f,
                makeupOffsetDb = 0.0f
            )

            OutputHardwareType.USB_DAC_HEADSET -> HardwareCalibration(
                type = type,
                deviceName = deviceName,
                eqOffsetDb = floatArrayOf(0.4f, 0.4f, 0.0f, 0.0f, 0.0f, 0.0f, 0.2f, 0.3f, 0.5f, 0.8f),
                bassScale = 0.92f,
                exciterScale = 0.82f,
                transientScale = 1.08f,
                vocalScale = 0.95f,
                widthScale = 1.10f,
                ambienceScale = 0.85f,
                bassMonoHzOverride = 85f,
                compRatioScale = 0.88f,
                makeupOffsetDb = -0.3f
            )

            OutputHardwareType.TWS_EARBUDS -> HardwareCalibration(
                type = type,
                deviceName = deviceName,
                eqOffsetDb = floatArrayOf(0.8f, 0.6f, 0.0f, -0.3f, 0.2f, 0.5f, 0.6f, 0.2f, 0.9f, 1.2f),
                bassScale = 1.02f,
                exciterScale = 1.18f,
                transientScale = 1.08f,
                vocalScale = 1.10f,
                widthScale = 1.12f,
                ambienceScale = 1.05f,
                bassMonoHzOverride = 110f,
                compRatioScale = 1.0f,
                makeupOffsetDb = 0.2f
            )

            OutputHardwareType.OVER_EAR_HEADPHONES -> HardwareCalibration(
                type = type,
                deviceName = deviceName,
                eqOffsetDb = floatArrayOf(1.2f, 0.9f, 0.2f, -0.2f, 0.0f, 0.3f, 0.6f, 0.8f, 1.0f, 1.1f),
                bassScale = 0.95f,
                exciterScale = 1.05f,
                transientScale = 1.05f,
                vocalScale = 0.98f,
                widthScale = 1.22f,
                ambienceScale = 1.15f,
                bassMonoHzOverride = 80f,
                compRatioScale = 0.92f,
                makeupOffsetDb = 0.0f
            )

            OutputHardwareType.BLUETOOTH_SPEAKER -> HardwareCalibration(
                type = type,
                deviceName = deviceName,
                eqOffsetDb = floatArrayOf(-0.8f, 0.8f, 1.2f, 0.4f, 0.2f, 0.8f, 1.0f, 0.8f, 0.9f, 0.6f),
                bassScale = 1.12f,
                exciterScale = 1.12f,
                transientScale = 1.22f,
                vocalScale = 1.08f,
                widthScale = 0.88f,
                ambienceScale = 0.20f,
                bassMonoHzOverride = 140f,
                compRatioScale = 1.15f,
                makeupOffsetDb = 0.5f
            )

            OutputHardwareType.HOME_THEATER -> HardwareCalibration(
                type = type,
                deviceName = deviceName,
                eqOffsetDb = floatArrayOf(1.0f, 0.8f, 0.2f, -0.4f, 0.0f, 0.4f, 0.6f, 0.5f, 0.6f, 0.8f),
                bassScale = 0.80f,
                exciterScale = 0.95f,
                transientScale = 1.12f,
                vocalScale = 1.05f,
                widthScale = 0.95f,
                ambienceScale = 0.0f,
                bassMonoHzOverride = 65f,
                compRatioScale = 0.82f,
                makeupOffsetDb = -0.5f
            )
        }
    }

    private val HOME_THEATER_KEYWORDS = listOf(
        "home theater", "home theatre", "soundbar", "sound bar", "avr", "receiver",
        "atmos", "dolby", "cinema", "bravia", "ht-", "hw-q", "hw-b", "hw-s", "sb-",
        "sonos arc", "sonos beam", "bose smart", "denon", "yamaha", "marantz",
        "onkyo", "pioneer", "klipsch", "polk", "jbl bar", "zeb-juke", "aavante",
        "tv", "subwoofer", "5.1", "7.1", "2.1"
    )

    private val SPEAKER_KEYWORDS = listOf(
        "speaker", "boombox", "partybox", "charge", "flip", "xtreme", "clip", "go 3", "go 4",
        "soundlink", "megaboom", "wonderboom", "stone", "marshall", "stanmore", "acton",
        "woburn", "tribit", "anker soundcore motion", "srs-xb", "srs-xg", "ult field",
        "echo", "nest audio", "homepod", "car", "auto", "sync", "uconnect", "mycar"
    )

    private val EARBUD_KEYWORDS = listOf(
        "buds", "earbuds", "airpods", "tws", "neckband", "earphone", "pods", "linkbuds",
        "freebuds", "nord buds", "echo buds"
    )

    private val OVER_EAR_KEYWORDS = listOf(
        "wh-", "xm3", "xm4", "xm5", "ult wear", "ch720", "ch520", "quietcomfort", "qc35", "qc45",
        "qc ultra", "nc700", "airpods max", "momentum", "hd 4", "hd 5", "hd 6", "px7", "px8",
        "bathys", "rockerz 4", "rockerz 5", "rockerz 6", "major iv", "major v", "monitor",
        "tune 7", "live 6", "live 7", "tour one", "space q45", "life q", "headphone", "studio pro",
        "solo 3", "solo 4", "crusher", "hesh", "ath-m"
    )

    private val KNOWN_SINGLE_SPEAKER_MODELS = listOf(
        "sm-a06", "sm-a05", "sm-a04", "sm-a14", "sm-a15", "sm-a16", "sm-m05", "sm-m14", "sm-f05",
        "galaxy a06", "galaxy a05", "galaxy a04", "galaxy a14", "galaxy a15", "galaxy a16",
        "redmi a2", "redmi a3", "redmi 12c", "redmi 13c", "redmi 14c", "poco c51", "poco c55", "poco c65",
        "narzo n53", "realme c51", "realme c53", "realme c55", "realme c61", "moto g04", "moto e13", "moto e14"
    )
}
