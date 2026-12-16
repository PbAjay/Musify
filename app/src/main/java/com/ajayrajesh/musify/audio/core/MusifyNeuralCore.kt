package com.ajayrajesh.musify.audio.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.log10

/**
 * Musify Neural Core v1.0 — Central Audio Intelligence & Diagnostics Orchestrator.
 *
 * Sits cleanly above Musify's 64-bit Zero-EQ Dual-AI DSP rack without duplicating
 * playback pipelines:
 *  1. Honest Format Inspector: strictly separates Source Format, Decoded PCM,
 *     DSP Processing Format, and Media3 Output Format (16-bit PCM sink).
 *  2. Real-Time DSP Budget Guard: tracks per-buffer DSP time (us) & DSP budget
 *     utilization % (NOT device-wide CPU %), auto-engaging safe bypass on consecutive overruns.
 *  3. Loudness-Matched A/B Compare: measures smoothed Wet vs Dry RMS in the DSP processor
 *     and trims Original Audio to match Enhanced perceived loudness (clamped ±3.2 dB)
 *     so A/B listening tests aren't fooled by simple volume differences.
 *  4. Worker-Thread ML Model Adapter: ready for quantized LiteRT (.tflite) analyzers.
 */
object MusifyNeuralCore {

    data class AudioFormatDiagnostics(
        val sourceCodec: String = "Unknown",
        val sourceBitrateKbps: Int = 0,
        val sourceFormatNote: String = "Native Stream",
        val decodedSampleRateHz: Int = 48_000,
        val decodedChannels: Int = 2,
        val decodedBitDepth: String = "16-bit PCM",
        val processingFormat: String = "64-bit Float Internal • Zero-EQ",
        val outputSinkFormat: String = "16-bit PCM (Media3 AudioSink)",
        val outputRoute: String = "Default Output",
        val activeEngineSummary: String = "Musify Dual-AI",
        val abCompareOriginal: Boolean = false,
        val abGainMatchDb: Float = 0f,
        val avgProcessTimeUs: Long = 0L,
        val dspBudgetUtilizationPercent: Float = 0f,
        val underrunGuardsTriggered: Int = 0,
        val autoBypassActive: Boolean = false
    )

    /**
     * Optional background-thread ML inference runtime interface (e.g., Google LiteRT).
     * Never invoked inside Media3's real-time audio buffer callback.
     */
    fun interface OnDeviceModelRuntime {
        fun runtimeLabel(): String
    }

    private val _diagnostics = MutableStateFlow(AudioFormatDiagnostics())
    val diagnostics: StateFlow<AudioFormatDiagnostics> = _diagnostics.asStateFlow()

    @Volatile
    var abCompareOriginal: Boolean = false
        private set

    @Volatile
    var autoBypassActive: Boolean = false
        private set

    @Volatile
    var activeModelRuntime: OnDeviceModelRuntime? = null

    private var consecutiveSlowBuffers: Int = 0
    private var smoothedProcessUs: Double = 0.0
    private var lastPublishNs: Long = 0L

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
            isLosslessCodec -> "Native Lossless"
            isOfflineVault -> "Offline Cached ($cleanCodec)"
            else -> "Compressed Stream (Zero-EQ DSP)"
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

    fun updateOutputAndSummary(outputRoute: String, summary: String) {
        _diagnostics.update {
            it.copy(
                outputRoute = outputRoute.ifBlank { "Device Output" },
                activeEngineSummary = summary
            )
        }
    }

    fun setAbCompareOriginal(compareOriginal: Boolean) {
        abCompareOriginal = compareOriginal
        _diagnostics.update { it.copy(abCompareOriginal = compareOriginal) }
    }

    fun clearAutoBypass() {
        consecutiveSlowBuffers = 0
        autoBypassActive = false
        _diagnostics.update { it.copy(autoBypassActive = false) }
    }

    /**
     * Lock-free telemetry recorder called from MusifyDspProcessor after each audio buffer.
     * Throttles StateFlow updates to ~4 Hz so it adds near-zero allocation overhead.
     */
    fun recordBufferMetrics(
        processNs: Long,
        frameCount: Int,
        sampleRate: Int,
        abGainMatchLinear: Double = 1.0
    ) {
        if (frameCount <= 0 || sampleRate <= 0) return
        val processUs = processNs / 1000.0
        val budgetUs = (frameCount.toDouble() / sampleRate.toDouble()) * 1_000_000.0
        smoothedProcessUs = if (smoothedProcessUs == 0.0) processUs else (smoothedProcessUs * 0.85 + processUs * 0.15)
        val budgetPct = ((smoothedProcessUs / budgetUs.coerceAtLeast(1.0)) * 100.0).toFloat().coerceIn(0f, 100f)
        val matchDb = (20.0 * log10(abGainMatchLinear.coerceIn(0.5, 2.0))).toFloat()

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
                    abGainMatchDb = matchDb,
                    autoBypassActive = autoBypassActive
                )
            }
        }
    }
}
