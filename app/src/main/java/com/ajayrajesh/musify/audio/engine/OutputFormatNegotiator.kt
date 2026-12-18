package com.ajayrajesh.musify.audio.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.media.AudioTrack
import android.os.Build
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Result of negotiating live PCM output capabilities with Android and the connected route.
 * Explicitly separates [requestedLabel] from the negotiated [encoding]/[sampleRateHz].
 */
@OptIn(UnstableApi::class)
data class NegotiatedOutputFormat(
    val sourceSampleRateHz: Int = 48_000,
    val sampleRateHz: Int = 48_000,
    val channels: Int = 2,
    val requestedLabel: String = "16-bit Int PCM (Native)",
    val encoding: Int = C.ENCODING_PCM_16BIT,
    val bitDepthLabel: String = "16-bit",
    val encodingLabel: String = "16-bit Int PCM",
    val routeType: OutputHardwareType = OutputHardwareType.PHONE_DUAL_SPEAKER,
    val routeLabel: String = "Phone Speakers (Stereo)",
    val androidDeviceType: Int = 0,
    val isBluetoothReencoded: Boolean = false,
    val isHighResActive: Boolean = false,
    val resamplingActive: Boolean = false,
    val usedFallback: Boolean = false,
    val usbMixerNote: String = ""
)

/**
 * Live High-Resolution PCM Output Negotiator for Musify.
 *
 * Strategy:
 *  - Native hardware sample rate first (avoids unnecessary resampling when supported);
 *    prefers 44,100 Hz when the endpoint does not list the source rate.
 *  - When [losslessMode] is enabled (`AudioQuality.LOSSLESS_DAC` -> "Lossless"):
 *    requests `ENCODING_PCM_24BIT_PACKED` (API 31+) -> falls back to `ENCODING_PCM_FLOAT` ->
 *    falls back to `ENCODING_PCM_16BIT`, checking both device encodings and
 *    `AudioTrack.getMinBufferSize(...) > 0`.
 *  - Deliberately keeps Android 14+ USB DACs in `MIXER_BEHAVIOR_DEFAULT` (enhanced mode)
 *    rather than `MIXER_BEHAVIOR_BIT_PERFECT`, because bit-perfect bypass disables software
 *    neural restoration and DSP processing.
 */
@OptIn(UnstableApi::class)
object OutputFormatNegotiator {

    const val PREFERRED_TARGET_RATE_HZ = 44_100

    private val rejected24BitDeviceTypes = ConcurrentHashMap.newKeySet<Int>()
    private val rejectedFloatDeviceTypes = ConcurrentHashMap.newKeySet<Int>()

    @Volatile
    private var lastNegotiated: NegotiatedOutputFormat = NegotiatedOutputFormat()

    fun currentNegotiated(): NegotiatedOutputFormat = lastNegotiated

    fun mark24BitRejected(androidDeviceType: Int) {
        rejected24BitDeviceTypes.add(androidDeviceType)
    }

    fun markFloatRejected(androidDeviceType: Int) {
        rejectedFloatDeviceTypes.add(androidDeviceType)
    }

    fun markHighResRejected(androidDeviceType: Int) {
        rejected24BitDeviceTypes.add(androidDeviceType)
        rejectedFloatDeviceTypes.add(androidDeviceType)
    }

    fun resetRejectionCache() {
        rejected24BitDeviceTypes.clear()
        rejectedFloatDeviceTypes.clear()
    }

    fun choosePreferredSampleRate(
        sourceSampleRateHz: Int,
        supportedRates: IntArray
    ): Int {
        val safeSource = sourceSampleRateHz.coerceAtLeast(8_000)
        if (supportedRates.isEmpty()) return safeSource
        if (supportedRates.contains(safeSource)) return safeSource
        if (supportedRates.contains(PREFERRED_TARGET_RATE_HZ)) return PREFERRED_TARGET_RATE_HZ
        val standard = supportedRates.filter { it in 44_100..48_000 }
        if (standard.isNotEmpty()) {
            return standard.minByOrNull { abs(it - safeSource) } ?: safeSource
        }
        return supportedRates.minByOrNull { abs(it - PREFERRED_TARGET_RATE_HZ) } ?: safeSource
    }

    fun negotiate(
        context: Context?,
        sourceSampleRateHz: Int,
        channels: Int,
        losslessMode: Boolean
    ): NegotiatedOutputFormat {
        val safeSrcRate = sourceSampleRateHz.coerceAtLeast(8_000)
        val safeCh = channels.coerceIn(1, 2)
        val fallbackCal = OutputHardwareOptimizer.currentCalibration()
        val reqLabel = if (losslessMode) "24-bit Packed PCM (Target 44.1 kHz / Native)" else "16-bit Int PCM (Native)"

        if (context == null) {
            return NegotiatedOutputFormat(
                sourceSampleRateHz = safeSrcRate,
                sampleRateHz = safeSrcRate,
                channels = safeCh,
                requestedLabel = reqLabel,
                encoding = C.ENCODING_PCM_16BIT,
                bitDepthLabel = "16-bit",
                encodingLabel = "16-bit Int PCM",
                routeType = fallbackCal.type,
                routeLabel = fallbackCal.deviceName,
                usedFallback = losslessMode
            ).also { lastNegotiated = it }
        }

        val appCtx = context.applicationContext
        val cal = OutputHardwareOptimizer.detectAndCalibrate(appCtx)
        val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val activeDevice = am?.let { resolveActiveDevice(it) }
        val devType = activeDevice?.type ?: 0

        val isBt = isBluetoothDevice(devType, cal.type)
        val supportedRates = activeDevice?.sampleRates ?: IntArray(0)
        val targetRate = choosePreferredSampleRate(safeSrcRate, supportedRates)
        val deviceEncodings = activeDevice?.encodings ?: IntArray(0)
        val chMask = if (safeCh == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO

        val usbMixerNote = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            am != null &&
            activeDevice != null &&
            cal.type == OutputHardwareType.USB_DAC_HEADSET
        ) {
            inspectUsbMixerAttributes(am, activeDevice, targetRate)
        } else ""

        var chosenEnc = C.ENCODING_PCM_16BIT
        var bitLabel = "16-bit"
        var encLabel = "16-bit Int PCM"
        var usedFallback = false

        if (losslessMode) {
            // High-res PCM (24-bit Packed / 32-bit Float) is negotiated strictly on wired & USB DAC
            // routes. Bluetooth A2DP/BLE and built-in phone speakers use rock-solid 16-bit Int PCM
            // to avoid HAL AudioTrack stalls at 0:00 (internal DSP still runs at 64-bit float).
            val isWiredOrUsbRoute = cal.type == OutputHardwareType.USB_DAC_HEADSET ||
                cal.type == OutputHardwareType.WIRED_EARPHONES ||
                (cal.type == OutputHardwareType.OVER_EAR_HEADPHONES && !isBt)

            if (isWiredOrUsbRoute) {
                val canTry24 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    !rejected24BitDeviceTypes.contains(devType) &&
                    supports24BitPackedApi31(deviceEncodings, targetRate, chMask)

                if (canTry24) {
                    chosenEnc = C.ENCODING_PCM_24BIT
                    bitLabel = "24-bit"
                    encLabel = "24-bit Packed PCM"
                } else {
                    val canTryFloat = !rejectedFloatDeviceTypes.contains(devType) &&
                        (deviceEncodings.isEmpty() || deviceEncodings.contains(AudioFormat.ENCODING_PCM_FLOAT)) &&
                        safeMinBufferPositive(targetRate, chMask, AudioFormat.ENCODING_PCM_FLOAT)
                    if (canTryFloat) {
                        chosenEnc = C.ENCODING_PCM_FLOAT
                        bitLabel = "32-bit Float"
                        encLabel = "32-bit Float PCM"
                        usedFallback = true
                    } else {
                        usedFallback = true
                    }
                }
            } else {
                // Bluetooth / Speaker: stay on 16-bit Int PCM for 100% glitch-free AudioTrack playback
                chosenEnc = C.ENCODING_PCM_16BIT
                bitLabel = "16-bit"
                encLabel = if (isBt) "16-bit Int PCM (BT Audio)" else "16-bit Int PCM"
                usedFallback = true
            }
        }

        val result = NegotiatedOutputFormat(
            sourceSampleRateHz = safeSrcRate,
            sampleRateHz = targetRate,
            channels = safeCh,
            requestedLabel = reqLabel,
            encoding = chosenEnc,
            bitDepthLabel = bitLabel,
            encodingLabel = encLabel,
            routeType = cal.type,
            routeLabel = cal.deviceName,
            androidDeviceType = devType,
            isBluetoothReencoded = isBt,
            isHighResActive = chosenEnc == C.ENCODING_PCM_24BIT || chosenEnc == C.ENCODING_PCM_FLOAT,
            resamplingActive = targetRate != safeSrcRate,
            usedFallback = usedFallback,
            usbMixerNote = usbMixerNote
        )
        lastNegotiated = result
        return result
    }

    private fun resolveActiveDevice(am: AudioManager): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val routed = runCatching { am.getAudioDevicesForAttributes(attrs) }.getOrNull()
            if (!routed.isNullOrEmpty()) return routed.first()
        }
        val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() ?: return null
        if (outputs.isEmpty()) return null
        return outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        } ?: outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
        } ?: outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        } ?: outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        } ?: outputs.first()
    }

    private fun isBluetoothDevice(devType: Int, hwType: OutputHardwareType): Boolean {
        if (devType == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (devType == AudioDeviceInfo.TYPE_BLE_HEADSET || devType == AudioDeviceInfo.TYPE_BLE_SPEAKER) {
                return true
            }
        }
        return hwType == OutputHardwareType.TWS_EARBUDS || hwType == OutputHardwareType.BLUETOOTH_SPEAKER
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun supports24BitPackedApi31(
        deviceEncodings: IntArray,
        sampleRateHz: Int,
        channelMask: Int
    ): Boolean {
        val advertised = deviceEncodings.isEmpty() || deviceEncodings.contains(AudioFormat.ENCODING_PCM_24BIT_PACKED)
        if (!advertised) return false
        return safeMinBufferPositive(sampleRateHz, channelMask, AudioFormat.ENCODING_PCM_24BIT_PACKED)
    }

    private fun safeMinBufferPositive(sampleRateHz: Int, channelMask: Int, encoding: Int): Boolean {
        return runCatching {
            AudioTrack.getMinBufferSize(sampleRateHz, channelMask, encoding) > 0
        }.getOrDefault(false)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun inspectUsbMixerAttributes(
        am: AudioManager,
        device: AudioDeviceInfo,
        targetRateHz: Int
    ): String {
        return runCatching {
            val attrs = am.getSupportedMixerAttributes(device)
            val has24Default = attrs.any { attr ->
                attr.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_DEFAULT &&
                    attr.format.encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED &&
                    attr.format.sampleRate == targetRateHz
            }
            val hasBitPerfect = attrs.any { attr ->
                attr.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
            }
            when {
                has24Default -> "USB DAC mixer lists 24-bit/${targetRateHz / 1000.0} kHz enhanced PCM"
                hasBitPerfect -> "USB DAC supports bit-perfect (kept in enhanced mode for Neural/DSP)"
                attrs.isNotEmpty() -> "USB DAC mixer active (${attrs.size} profiles listed)"
                else -> ""
            }
        }.getOrDefault("")
    }

    fun formatEncodingShort(encoding: Int): String = when (encoding) {
        C.ENCODING_PCM_24BIT -> "24-bit Packed PCM"
        C.ENCODING_PCM_FLOAT -> "32-bit Float PCM"
        C.ENCODING_PCM_16BIT -> "16-bit Int PCM"
        C.ENCODING_PCM_32BIT -> "32-bit Int PCM"
        else -> "PCM ($encoding)"
    }
}
