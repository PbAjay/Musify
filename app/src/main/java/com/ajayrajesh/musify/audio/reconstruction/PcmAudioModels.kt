package com.ajayrajesh.musify.audio.reconstruction

/**
 * Shared PCM, stereo-aware STFT degradation, model-capability manifest, quality-policy,
 * final-PCM validation, and job-state models for Musify's Full-Track AI Audio Reconstruction
 * & Verified 24-bit / 44.1 kHz FLAC Export pipeline.
 */
data class PcmStereoChunk(
    val left: FloatArray,
    val right: FloatArray,
    val sampleRateHz: Int,
    val startFrameIndex: Long
) {
    val frameCount: Int get() = minOf(left.size, right.size)
}

data class AudioSourceMetadata(
    val sampleRateHz: Int = 44_100,
    val channels: Int = 2,
    val durationMs: Long = 0L,
    val sourceBitrateKbps: Int = 128,
    val sourceMime: String = "audio/mp4",
    val sourceCodecLabel: String = "Compressed Audio",
    val decodedPcmBits: Int = 16
)

/**
 * Explicit 5-level verification ladder for neural restoration models.
 * Distinguishes simply loading a file from proving it actually alters degraded audio cleanly.
 */
enum class ModelVerificationStage(val label: String) {
    NONE("No Model Loaded"),
    FILE_LOADED("File Loaded"),
    TENSOR_CONTRACT_VALID("Tensor Contract Valid"),
    DRY_RUN_PASSED("Dry-Run Inference Passed"),
    CAPABILITY_VALIDATED("Non-Identity Restoration Verified"),
    REFERENCE_TESTED("Reference-Audio Benchmarked")
}

data class ModelCapabilityManifest(
    val modelId: String = "",
    val modelVersion: String = "1.0.0",
    val architecture: String = "Unknown",
    val restorationTask: String = "compressed_music_restoration",
    val expectedSampleRateHz: Int = 44_100,
    val channelLayout: String = "stereo_interleaved_float32",
    val normalization: String = "peak_abs_1.0",
    val inputTensorShape: String = "",
    val outputTensorShape: String = "",
    val chunkFrames: Int = 0
)

data class InstalledModelInfo(
    val modelName: String = "",
    val filePath: String = "",
    val sha256: String = "",
    val chunkFrames: Int = 0,
    val fileSizeBytes: Long = 0L,
    val dryRunVerified: Boolean = false,
    val verificationStage: ModelVerificationStage = ModelVerificationStage.NONE,
    val capabilityRmsDeltaDb: Float = 0f,
    val manifest: ModelCapabilityManifest = ModelCapabilityManifest(),
    val installedAt: Long = 0L
)

data class RemoteServerInfo(
    val baseUrl: String = "",
    val modelName: String = "",
    val modelVersion: String = "",
    val adapterName: String = "",
    val preferredSampleRateHz: Int = 44_100,
    val supportedSampleRates: List<Int> = emptyList(),
    val maxChunkFrames: Int = 132_300,
    val authRequired: Boolean = false,
    val verifiedAtMs: Long = 0L
) {
    val exactModelIdentity: String get() = "$modelName@$modelVersion"
}

enum class DegradationSeverity(val label: String) {
    CLEAN("Clean Source"),
    LIGHT("Light Compression"),
    MODERATE("Moderate Degradation"),
    SEVERE("Heavy Compression / Bandwidth Loss")
}

data class AudioDegradationReport(
    val sampleRateHz: Int = 44_100,
    val effectiveBandwidthHz: Int = 16_000,
    val leftBandwidthHz: Int = 16_000,
    val rightBandwidthHz: Int = 16_000,
    val highFreqRollOffRatio: Float = 0f,
    val clippingRatio: Float = 0f,
    val consecutiveClipRuns: Int = 0,
    val estimatedNoiseFloorDb: Float = -72f,
    val spectralFlatness: Float = 0.08f,
    val spectralArtifactIndex: Float = 0f,
    val crestFactor: Float = 4.0f,
    val stereoCorrelation: Float = 0.7f,
    val rmsDb: Float = -16f,
    val severity: DegradationSeverity = DegradationSeverity.MODERATE,
    val summary: String = ""
)

enum class ReconstructionQualityLevel(
    val label: String,
    val subtitle: String,
    val tierRank: Int,
    val artifactReductionStrength: Float,
    val bandwidthExtensionStrength: Float,
    val transientRestoreStrength: Float,
    val vocalClarityStrength: Float,
    val stereoCoherenceStrength: Float,
    val multiStagePasses: Int,
    val allowNeuralBackend: Boolean,
    val preferRemoteForHeavyModels: Boolean,
    val encodeFlac24Bit441kHz: Boolean
) {
    LOW(
        label = "Low",
        subtitle = "Lightweight DSP cleanup, minimal CPU • 24-bit/44.1 kHz FLAC export",
        tierRank = 1,
        artifactReductionStrength = 0.25f,
        bandwidthExtensionStrength = 0.0f,
        transientRestoreStrength = 0.15f,
        vocalClarityStrength = 0.10f,
        stereoCoherenceStrength = 0.0f,
        multiStagePasses = 1,
        allowNeuralBackend = false,
        preferRemoteForHeavyModels = false,
        encodeFlac24Bit441kHz = true
    ),
    MEDIUM(
        label = "Medium",
        subtitle = "Balanced restoration (+ lightweight neural when installed) • 24-bit FLAC",
        tierRank = 2,
        artifactReductionStrength = 0.45f,
        bandwidthExtensionStrength = 0.28f,
        transientRestoreStrength = 0.30f,
        vocalClarityStrength = 0.25f,
        stereoCoherenceStrength = 0.15f,
        multiStagePasses = 1,
        allowNeuralBackend = true,
        preferRemoteForHeavyModels = false,
        encodeFlac24Bit441kHz = true
    ),
    HIGH(
        label = "High",
        subtitle = "Advanced restoration, bandwidth extension & transient recovery • 24-bit FLAC",
        tierRank = 3,
        artifactReductionStrength = 0.65f,
        bandwidthExtensionStrength = 0.52f,
        transientRestoreStrength = 0.48f,
        vocalClarityStrength = 0.42f,
        stereoCoherenceStrength = 0.28f,
        multiStagePasses = 1,
        allowNeuralBackend = true,
        preferRemoteForHeavyModels = false,
        encodeFlac24Bit441kHz = true
    ),
    VERY_HIGH(
        label = "Very High",
        subtitle = "Multi-stage neural + adaptive reconstruction & deep validation • 24-bit FLAC",
        tierRank = 4,
        artifactReductionStrength = 0.82f,
        bandwidthExtensionStrength = 0.72f,
        transientRestoreStrength = 0.62f,
        vocalClarityStrength = 0.58f,
        stereoCoherenceStrength = 0.38f,
        multiStagePasses = 2,
        allowNeuralBackend = true,
        preferRemoteForHeavyModels = true,
        encodeFlac24Bit441kHz = true
    ),
    BEST_AVAILABLE_LOSSLESS(
        label = "Best Available / Lossless",
        subtitle = "Maximum suitable neural/adaptive reconstruction • Verified 24-bit / 44.1 kHz FLAC",
        tierRank = 5,
        artifactReductionStrength = 0.95f,
        bandwidthExtensionStrength = 0.85f,
        transientRestoreStrength = 0.72f,
        vocalClarityStrength = 0.68f,
        stereoCoherenceStrength = 0.45f,
        multiStagePasses = 2,
        allowNeuralBackend = true,
        preferRemoteForHeavyModels = true,
        encodeFlac24Bit441kHz = true
    )
}

data class ReconstructionPlan(
    val level: ReconstructionQualityLevel,
    val effectiveArtifactStrength: Float,
    val effectiveBandwidthStrength: Float,
    val effectiveTransientStrength: Float,
    val effectiveVocalStrength: Float,
    val effectiveStereoStrength: Float,
    val passes: Int,
    val useNeuralBackend: Boolean,
    val cleanSourceConservativeBypass: Boolean,
    val targetSampleRateHz: Int = 44_100,
    val targetBitDepth: Int = 24,
    val backendDescription: String = ""
)

data class FlacVerificationResult(
    val validFlacHeader: Boolean,
    val sampleRateHz: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val decodedFrames: Long,
    val expectedFrames: Long,
    val headerMd5Hex: String,
    val decodedPcmMd5Hex: String,
    val bitExactMatch: Boolean,
    val errorDetail: String = ""
)

/**
 * Post-resampling and post-24-bit-dither validation metrics measured on the exact final
 * PCM samples written into the FLAC encoder, INCLUDING direct loudness delta vs original source.
 */
data class FinalRenderedValidation(
    val finalSampleRateHz: Int = 44_100,
    val finalBitDepth: Int = 24,
    val finalFrameCount: Long = 0L,
    val finalDurationSec: Float = 0f,
    val finalRmsDb: Float = -60f,
    val finalLoudnessDeltaDb: Float = 0f,
    val finalPeak: Float = 0f,
    val finalClippedSamples: Long = 0L,
    val finalStereoCorrelation: Float = 1f,
    val passed: Boolean = true,
    val warnings: List<String> = emptyList()
)

data class AudioQualityValidationReport(
    val originalRmsDb: Float,
    val reconstructedRmsDb: Float,
    val loudnessDeltaDb: Float,
    val originalPeak: Float,
    val reconstructedPeak: Float,
    val clippingSamplesDetected: Long,
    val originalStereoCorrelation: Float,
    val reconstructedStereoCorrelation: Float,
    val highFreqDeltaDb: Float,
    val passed: Boolean,
    val warnings: List<String>,
    val honestBackendUsed: String,
    val neuralChunksVerified: Int = 0,
    val totalChunksProcessed: Int = 0,
    val finalRenderedValidation: FinalRenderedValidation? = null
)

enum class ReconstructionStatus {
    IDLE,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class ReconstructionJobState(
    val status: ReconstructionStatus = ReconstructionStatus.IDLE,
    val songId: String = "",
    val songTitle: String = "",
    val level: ReconstructionQualityLevel = ReconstructionQualityLevel.BEST_AVAILABLE_LOSSLESS,
    val stageLabel: String = "",
    val progress: Float = 0f,
    val outputFlacPath: String = "",
    val outputFileSizeBytes: Long = 0L,
    val degradationReport: AudioDegradationReport? = null,
    val validationReport: AudioQualityValidationReport? = null,
    val flacVerification: FlacVerificationResult? = null,
    val errorMessage: String? = null
)
