package com.ajayrajesh.musify.audio.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Musify Neural Core v1.5 — Central Audio Diagnostics, Format Honesty & Model Runtime Manager.
 *
 * Strictly separates:
 *  - Source Format (codec & bitrate)
 *  - Decoded PCM Format (16-bit Int PCM vs 32-bit Float PCM)
 *  - Internal DSP Format (64-bit Float)
 *  - Actual Output Sink Format (16-bit PCM Media3 AudioSink; bit-exact bypass applies to
 *    16-bit Int input, while 32-bit Float input is dither-quantized to 16-bit PCM)
 *  - Honest Engine Status: reports `NEURAL_AND_DSP` ONLY while a verified LiteRT model is
 *    actively producing and blending audio chunks into live playback.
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
        val decodedBitDepth: String = "16-bit Int PCM",
        val bypassTransparencyNote: String = "Bit-exact on 16-bit PCM input",
        val processingFormat: String = "64-bit Float Internal DSP",
        val outputSinkFormat: String = "16-bit PCM (Media3 AudioSink)",
        val outputRoute: String = "Default Output",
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
                // Never claim NEURAL_AND_DSP until live chunks are actually blended into playback!
                engineStatus = computeHonestStatus()
            )
        }
    }

    /** Called by [MusifyMasterRack] ONLY when a verified LiteRT output chunk is blended into live audio. */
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

    /** True ONLY when a verified model is loaded AND actively contributing chunks within the last 1.5s. */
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
                bypassTransparencyNote = if (floatInput) {
                    "32-bit Float input quantized to 16-bit PCM sink"
                } else {
                    "Bit-exact pass-through on 16-bit Int PCM"
                },
                outputSinkFormat = "16-bit PCM (Media3 AudioSink)"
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
