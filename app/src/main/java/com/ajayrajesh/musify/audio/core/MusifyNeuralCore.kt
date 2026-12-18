package com.ajayrajesh.musify.audio.core

import com.ajayrajesh.musify.audio.engine.NegotiatedOutputFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Musify Neural Core v1.5.0+37 — Central Audio Diagnostics & Output Verification Manager.
 *
 * Strictly separates:
 *  1. Source Quality (actual codec, bitrate & sample rate)
 *  2. Musify Processing (Adaptive DSP vs. verified Neural + DSP, 64-bit float internal)
 *  3. Requested Output Format vs. Negotiated Output Format vs. Confirmed AudioTrack Format
 *  4. Output Hardware Profile (one of the 8 adaptive profiles)
 *  5. Lossless 24-bit / 44.1 kHz FLAC background cache status (Lossless Streaming Quality only)
 */
@OptIn(UnstableApi::class)
object MusifyNeuralCore {

    enum class EngineModeStatus(val label: String) {
        BYPASS("Studio Quality (Direct Bypass)"),
        ADAPTIVE_DSP("Adaptive DSP Engine"),
        NEURAL_AND_DSP("Neural + DSP Engine")
    }

    data class AudioFormatDiagnostics(
        val sourceCodec: String = "Unknown",
        val sourceBitrateKbps: Int = 0,
        val sourceSampleRateHz: Int = 48_000,
        val sourceFormatNote: String = "Native Stream",
        val decodedSampleRateHz: Int = 48_000,
        val decodedChannels: Int = 2,
        val decodedBitDepth: String = "16-bit Int PCM",
        val bypassTransparencyNote: String = "Bit-exact on matching integer PCM input",
        val processingFormat: String = "64-bit Float Internal DSP",
        val requestedOutputFormat: String = "16-bit Int PCM (Native)",
        val outputSinkFormat: String = "16-bit Int PCM • 48 kHz",
        val outputSampleRateHz: Int = 48_000,
        val outputBitDepthLabel: String = "16-bit",
        val outputEncodingLabel: String = "16-bit Int PCM",
        val confirmedOutputFormat: String = "Awaiting AudioTrack init",
        val confirmedSampleRateHz: Int = 0,
        val confirmedChannels: Int = 0,
        val hasConfirmedAudioTrack: Boolean = false,
        val outputRoute: String = "Default Output",
        val hardwareProfileLabel: String = "Phone Speakers (Stereo)",
        val isBluetoothReencoded: Boolean = false,
        val resamplingActive: Boolean = false,
        val usedHighResFallback: Boolean = false,
        val usbMixerNote: String = "",
        val losslessModeActive: Boolean = false,
        val flacContainerActive: Boolean = false,
        val flacStatusLabel: String = "",
        val engineStatus: EngineModeStatus = EngineModeStatus.ADAPTIVE_DSP,
        val activeEngineSummary: String = "Adaptive DSP Engine",
        val neuralModelLabel: String = "No neural model loaded (LiteRT ready)",
        val neuralChunksBlended: Long = 0L,
        val avgProcessTimeUs: Long = 0L,
        val dspBudgetUtilizationPercent: Float = 0f,
        val underrunGuardsTriggered: Int = 0,
        val autoBypassActive: Boolean = false
    )

    interface OnDeviceModelRuntime {
        fun runtimeLabel(): String
        fun isReadyForInference(): Boolean = false
    }

    private val _diagnostics = MutableStateFlow(AudioFormatDiagnostics())
    val diagnostics: StateFlow<AudioFormatDiagnostics> = _diagnostics.asStateFlow()

    @Volatile
    var autoBypassActive: Boolean = false
        private set

    @Volatile
    var activeModelRuntime: OnDeviceModelRuntime? = null
        private set

    @Volatile
    private var lastNeuralBlendNs: Long = 0L

    @Volatile
    private var neuralChunksBlendedCount: Long = 0L

    @Volatile
    private var isBypassRequested: Boolean = false

    private var consecutiveSlowBuffers: Int = 0
    private var smoothedProcessUs: Double = 0.0
    private var lastPublishNs: Long = 0L

    fun registerModelRuntime(runtime: OnDeviceModelRuntime?) {
        activeModelRuntime = runtime
        val ready = runtime?.isReadyForInference() == true
        if (!ready) {
            lastNeuralBlendNs = 0L
        }
        _diagnostics.update {
            it.copy(
                neuralModelLabel = if (ready) {
                    "${runtime!!.runtimeLabel()} (Loaded • Standby)"
                } else {
                    "No neural model loaded (LiteRT ready)"
                },
                engineStatus = computeHonestStatus()
            )
        }
    }

    fun recordNeuralChunkBlended() {
        lastNeuralBlendNs = System.nanoTime()
        neuralChunksBlendedCount++
        if (_diagnostics.value.engineStatus != EngineModeStatus.NEURAL_AND_DSP && !isBypassRequested) {
            _diagnostics.update {
                it.copy(
                    engineStatus = computeHonestStatus(),
                    neuralChunksBlended = neuralChunksBlendedCount,
                    neuralModelLabel = activeModelRuntime?.runtimeLabel()?.let { lbl -> "$lbl (Active)" }
                        ?: it.neuralModelLabel
                )
            }
        }
    }

    fun isNeuralModelActive(): Boolean = isNeuralModelActivelyProcessing()

    fun isNeuralModelLoaded(): Boolean = activeModelRuntime?.isReadyForInference() == true

    fun isNeuralModelActivelyProcessing(): Boolean {
        if (!isNeuralModelLoaded() || isBypassRequested) return false
        val last = lastNeuralBlendNs
        if (last == 0L) return false
        return (System.nanoTime() - last) <= 1_500_000_000L
    }

    private fun computeHonestStatus(): EngineModeStatus = when {
        isBypassRequested -> EngineModeStatus.BYPASS
        isNeuralModelActivelyProcessing() -> EngineModeStatus.NEURAL_AND_DSP
        else -> EngineModeStatus.ADAPTIVE_DSP
    }

    fun updateSourceFormat(
        codec: String,
        bitrateKbps: Int,
        isOfflineVault: Boolean,
        sampleRateHz: Int = 0
    ) {
        val cleanCodec = codec.trim().ifBlank { "Compressed Audio" }
        val isLosslessCodec = cleanCodec.contains("FLAC", ignoreCase = true) ||
            cleanCodec.contains("WAV", ignoreCase = true) ||
            cleanCodec.contains("ALAC", ignoreCase = true)
        val note = when {
            isLosslessCodec -> "FLAC Container (preserves reconstructed/source PCM; cannot recreate discarded master info)"
            isOfflineVault -> "Offline Vault ($cleanCodec)"
            else -> "Compressed Stream ($cleanCodec)"
        }
        _diagnostics.update {
            it.copy(
                sourceCodec = cleanCodec,
                sourceBitrateKbps = bitrateKbps.coerceAtLeast(0),
                sourceSampleRateHz = if (sampleRateHz > 0) sampleRateHz else it.sourceSampleRateHz,
                sourceFormatNote = note
            )
        }
    }

    fun updateDecodedFormat(
        sampleRateHz: Int,
        channels: Int,
        floatInput: Boolean,
        inputBitDepthLabel: String = if (floatInput) "32-bit Float PCM" else "16-bit Int PCM"
    ) {
        _diagnostics.update {
            it.copy(
                decodedSampleRateHz = sampleRateHz,
                decodedChannels = channels,
                decodedBitDepth = inputBitDepthLabel,
                bypassTransparencyNote = if (floatInput) {
                    "32-bit Float decoded PCM"
                } else {
                    "Bit-exact pass-through on matching integer PCM"
                }
            )
        }
    }

    fun updateNegotiatedOutput(format: NegotiatedOutputFormat) {
        val khz = if (format.sampleRateHz == 44_100) "44.1" else "${format.sampleRateHz / 1000}"
        _diagnostics.update {
            it.copy(
                requestedOutputFormat = format.requestedLabel,
                outputSinkFormat = "${format.bitDepthLabel} / $khz kHz • ${format.encodingLabel}",
                outputSampleRateHz = format.sampleRateHz,
                outputBitDepthLabel = format.bitDepthLabel,
                outputEncodingLabel = format.encodingLabel,
                outputRoute = format.routeLabel.ifBlank { format.routeType.displayLabel },
                hardwareProfileLabel = format.routeType.displayLabel,
                isBluetoothReencoded = format.isBluetoothReencoded,
                resamplingActive = format.resamplingActive,
                usedHighResFallback = format.usedFallback,
                usbMixerNote = format.usbMixerNote
            )
        }
    }

    /**
     * Records the ACTUAL AudioTrack configuration reported by Media3's
     * `AnalyticsListener.onAudioTrackInitialized(...)` (separate from requested/negotiated).
     */
    fun updateConfirmedAudioTrack(encoding: Int, sampleRateHz: Int, channels: Int) {
        val khz = if (sampleRateHz == 44_100) "44.1" else "${sampleRateHz / 1000}"
        val encLabel = when (encoding) {
            C.ENCODING_PCM_24BIT -> "24-bit Packed PCM"
            C.ENCODING_PCM_FLOAT -> "32-bit Float PCM"
            C.ENCODING_PCM_16BIT -> "16-bit Int PCM"
            C.ENCODING_PCM_32BIT -> "32-bit Int PCM"
            else -> "PCM ($encoding)"
        }
        val chLabel = if (channels == 1) "Mono" else "Stereo"
        _diagnostics.update {
            it.copy(
                confirmedOutputFormat = "$encLabel • $khz kHz • $chLabel",
                confirmedSampleRateHz = sampleRateHz,
                confirmedChannels = channels,
                hasConfirmedAudioTrack = true
            )
        }
    }

    fun clearConfirmedAudioTrack() {
        _diagnostics.update {
            it.copy(
                confirmedOutputFormat = "Awaiting AudioTrack init",
                confirmedSampleRateHz = 0,
                confirmedChannels = 0,
                hasConfirmedAudioTrack = false
            )
        }
    }

    fun updateFlacPipelineStatus(
        losslessModeActive: Boolean,
        flacContainerActive: Boolean,
        statusLabel: String
    ) {
        _diagnostics.update {
            it.copy(
                losslessModeActive = losslessModeActive,
                flacContainerActive = flacContainerActive,
                flacStatusLabel = statusLabel
            )
        }
    }

    fun updateOutputAndSummary(
        outputRoute: String,
        summary: String,
        isBypass: Boolean = false
    ) {
        isBypassRequested = isBypass
        if (isBypass) {
            lastNeuralBlendNs = 0L
        }
        _diagnostics.update {
            it.copy(
                outputRoute = outputRoute.ifBlank { "Device Output" },
                engineStatus = computeHonestStatus(),
                activeEngineSummary = summary
            )
        }
    }

    fun clearAutoBypass() {
        consecutiveSlowBuffers = 0
        autoBypassActive = false
        _diagnostics.update { it.copy(autoBypassActive = false) }
    }

    fun recordBufferMetrics(
        processNs: Long,
        frameCount: Int,
        sampleRate: Int
    ) {
        if (frameCount <= 0 || sampleRate <= 0) return
        val processUs = processNs / 1000.0
        val budgetUs = (frameCount.toDouble() / sampleRate.toDouble()) * 1_000_000.0
        smoothedProcessUs = if (smoothedProcessUs == 0.0) processUs else (smoothedProcessUs * 0.85 + processUs * 0.15)
        val budgetPct = ((smoothedProcessUs / budgetUs.coerceAtLeast(1.0)) * 100.0).toFloat().coerceIn(0f, 100f)

        if (processUs > budgetUs * 0.85) {
            consecutiveSlowBuffers++
            if (consecutiveSlowBuffers >= 12 && !autoBypassActive) {
                autoBypassActive = true
                _diagnostics.update {
                    it.copy(
                        autoBypassActive = true,
                        underrunGuardsTriggered = it.underrunGuardsTriggered + 1
                    )
                }
            }
        } else if (consecutiveSlowBuffers > 0) {
            consecutiveSlowBuffers--
        }

        val now = System.nanoTime()
        if (now - lastPublishNs >= 250_000_000L) {
            lastPublishNs = now
            _diagnostics.update {
                it.copy(
                    engineStatus = computeHonestStatus(),
                    neuralChunksBlended = neuralChunksBlendedCount,
                    avgProcessTimeUs = smoothedProcessUs.toLong(),
                    dspBudgetUtilizationPercent = budgetPct,
                    autoBypassActive = autoBypassActive
                )
            }
        }
    }
}
