package com.ajayrajesh.musify.audio.reconstruction

/**
 * Shared PCM, degradation, quality-policy, validation, and job-state models for
 * Musify's Full-Track AI Audio Reconstruction & 24-bit / 44.1 kHz FLAC Export pipeline.
 *
 * Strictly separates:
 *  - Original source quality ([AudioSourceMetadata])
 *  - Reconstructed signal quality ([AudioQualityValidationReport])
 *  - Final lossless file encoding verification ([FlacVerificationResult])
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

enum class DegradationSeverity(val label: String) {
    CLEAN("Clean Source"),
    LIGHT("Light Compression"),
    MODERATE("Moderate Degradation"),
    SEVERE("Heavy Compression / Bandwidth Loss")
}

data class AudioDegradationReport(
    val sampleRateHz: Int = 44_100,
    val effectiveBandwidthHz: Int = 16_000,
    val highFreqRollOffRatio: Float = 0f,
    val clippingRatio: Float = 0f,
    val estimatedNoiseFloorDb: Float = -65f,
    val crestFactor: Float = 4.0f,
    val stereoCorrelation: Float = 0.7f,
    val rmsDb: Float = -16f,
    val severity: DegradationSeverity = DegradationSeverity.MODERATE,
    val summary: String = ""
)

/**
 * Five genuinely distinct full-track reconstruction quality levels.
 * Each level defines its own computational budget, restoration stages,
 * overlap ratio, validation strictness, and FLAC export policy.
 */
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
        subtitle = "Lightweight analysis, gentle artifact cleanup, minimal CPU use",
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
        subtitle = "Balanced compression restoration & natural vocal/instrument polish",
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
        subtitle = "Advanced restoration, spectral bandwidth extension & transient recovery",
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
        subtitle = "Multi-stage adaptive reconstruction with deep vocal & stereo preservation",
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
        subtitle = "Maximum suitable reconstruction + verified 24-bit / 44.1 kHz FLAC",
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
    val honestBackendUsed: String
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
