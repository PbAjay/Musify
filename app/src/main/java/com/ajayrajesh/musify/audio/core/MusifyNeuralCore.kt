package com.ajayrajesh.musify.audio.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Musify Neural Core v1.5 — Central Audio Diagnostics, Format Honesty & Model Runtime Manager.
 *
 * Strictly distinguishes:
 *  - Source Format (codec & bitrate of stream/file)
 *  - Decoded PCM Format (sample rate, channels, input PCM depth)
 *  - Internal DSP Format (64-bit floating-point adaptive DSP)
 *  - Actual Media3 Output Sink Format (16-bit PCM unless true 24-bit path is verified)
 *  - Honest Engine Status ("Studio Quality (Bypass)", "Adaptive DSP Engine", or "Neural + DSP Engine"
 *    ONLY when a verified LiteRT `.tflite` restoration model is loaded and active).
 */
object MusifyNeuralCore {

    enum class EngineModeStatus(val label: String) {
        BYPASS("Studio Quality (Direct Bypass)"),
        ADAPTIVE_DSP("Adaptive DSP Engine"),
        NEURAL_AND_DSP("Neural + DSP Engine")
    }

    data class AudioFormatDiagnostics(
        val sourceCodec: String = "Unknown",
        val sourceBitrateKbps: Int = 0,
        val sourceFormatNote: String = "Native Stream",
        val decodedSampleRateHz: Int = 48_000,
        val decodedChannels: Int = 2,
        val decodedBitDepth: String = "16-bit PCM",
        val processingFormat: String = "64-bit Float Internal DSP",
        val outputSinkFormat: String = "16-bit PCM (Media3 AudioSink)",
        val outputRoute: String = "Default Output",
        val engineStatus: EngineModeStatus = EngineModeStatus.ADAPTIVE_DSP,
        val activeEngineSummary: String = "Adaptive DSP Engine",
        val neuralModelLabel: String = "No neural model loaded (LiteRT ready)",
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

    private var consecutiveSlowBuffers: Int = 0
    private var smoothedProcessUs: Double = 0.0
    private var lastPublishNs: Long = 0L

    fun registerModelRuntime(runtime: OnDeviceModelRuntime?) {
        activeModelRuntime = runtime
        val ready = runtime?.isReadyForInference() == true
        _diagnostics.update {
            it.copy(
                neuralModelLabel = if (ready) runtime!!.runtimeLabel() else "No neural model loaded (LiteRT ready)",
                engineStatus = when {
                    it.engineStatus == EngineModeStatus.BYPASS -> EngineModeStatus.BYPASS
                    ready -> EngineModeStatus.NEURAL_AND_DSP
                    else -> EngineModeStatus.ADAPTIVE_DSP
                }
            )
        }
    }

    fun isNeuralModelActive(): Boolean = activeModelRuntime?.isReadyForInference() == true

    fun updateSourceFormat(
        codec: String,
        bitrateKbps: Int,
        isOfflineVault: Boolean
    ) {
        val cleanCodec = codec.trim().ifBlank { "Compressed Audio" }
        val isLosslessCodec = cleanCodec.contains("FLAC", ignoreCase = true) ||
            cleanCodec.contains("WAV", ignoreCase = true) ||
            cleanCodec.contains("ALAC", ignoreCase = true)
        val note = when {
            isLosslessCodec -> "Lossless Source (16-bit Media3 Sink)"
            isOfflineVault -> "Offline Vault ($cleanCodec)"
            else -> "Compressed Stream ($cleanCodec)"
        }
        _diagnostics.update {
            it.copy(
                sourceCodec = cleanCodec,
                sourceBitrateKbps = bitrateKbps.coerceAtLeast(0),
                sourceFormatNote = note
            )
        }
    }

    fun updateDecodedFormat(sampleRateHz: Int, channels: Int, floatInput: Boolean) {
        _diagnostics.update {
            it.copy(
                decodedSampleRateHz = sampleRateHz,
                decodedChannels = channels,
                decodedBitDepth = if (floatInput) "32-bit Float PCM" else "16-bit Int PCM",
                outputSinkFormat = "16-bit PCM (Media3 AudioSink)"
            )
        }
    }

    fun updateOutputAndSummary(
        outputRoute: String,
        summary: String,
        isBypass: Boolean = false
    ) {
        val status = when {
            isBypass -> EngineModeStatus.BYPASS
            isNeuralModelActive() -> EngineModeStatus.NEURAL_AND_DSP
            else -> EngineModeStatus.ADAPTIVE_DSP
        }
        _diagnostics.update {
            it.copy(
                outputRoute = outputRoute.ifBlank { "Device Output" },
                engineStatus = status,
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
                    avgProcessTimeUs = smoothedProcessUs.toLong(),
                    dspBudgetUtilizationPercent = budgetPct,
                    autoBypassActive = autoBypassActive
                )
            }
        }
    }
}
