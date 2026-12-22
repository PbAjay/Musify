
package com.ajayrajesh.musify.audio.reconstruction

import com.ajayrajesh.musify.audio.engine.Biquad64
import com.ajayrajesh.musify.audio.engine.LiteRtAudioModelRuntime
import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Backend contract for full-track stereo float32 chunk restoration.
 * Returns `true` ONLY if a real neural model successfully processed and updated the chunk.
 */
interface NeuralRestorationBackend {
    val backendLabel: String
    val isGenuineNeuralModel: Boolean
    val verifiedChunksProcessed: Int
    @Throws(IOException::class)
    fun processChunk(chunk: PcmStereoChunk, plan: ReconstructionPlan): Boolean
}

/**
 * Genuine On-Device LiteRT Neural Restoration Backend.
 * Executes real `org.tensorflow.lite.Interpreter` inference ONLY when a verified stereo
 * FLOAT32 `.tflite` restoration model is loaded into [runtime].
 */
class LiteRtChunkRestorationBackend(
    private val runtime: LiteRtAudioModelRuntime
) : NeuralRestorationBackend {

    override var verifiedChunksProcessed: Int = 0
        private set

    override val backendLabel: String
        get() = if (runtime.isReadyForInference()) "LiteRT Neural (${runtime.runtimeLabel()})" else "LiteRT Standby (No Model Loaded)"

    override val isGenuineNeuralModel: Boolean
        get() = runtime.isReadyForInference()

    override fun processChunk(chunk: PcmStereoChunk, plan: ReconstructionPlan): Boolean {
        if (!runtime.isReadyForInference()) return false
        val blockFrames = runtime.modelChunkFrames.coerceAtLeast(128)
        val interleaved = FloatArray(blockFrames * 2)
        val total = chunk.frameCount
        var pos = 0
        var anyBlockVerified = false

        while (pos < total) {
            val n = minOf(blockFrames, total - pos)
            for (i in 0 until n) {
                interleaved[i * 2] = chunk.left[pos + i]
                interleaved[i * 2 + 1] = chunk.right[pos + i]
            }
            if (n < blockFrames) {
                interleaved.fill(0f, n * 2, blockFrames * 2)
            }
            val beforeInf = runtime.validatedInferences
            runtime.processBlock(interleaved, n, chunk.sampleRateHz)
            if (runtime.validatedInferences <= beforeInf) {
                throw IOException("LiteRT inference returned non-finite or invalid audio output")
            }

            val wet = plan.effectiveArtifactStrength.coerceIn(0.20f, 0.85f)
            val dry = 1f - wet
            for (i in 0 until n) {
                val nL = interleaved[i * 2]
                val nR = interleaved[i * 2 + 1]
                chunk.left[pos + i] = chunk.left[pos + i] * dry + nL * wet
                chunk.right[pos + i] = chunk.right[pos + i] * dry + nR * wet
            }
            anyBlockVerified = true
            pos += n
        }
        if (anyBlockVerified) verifiedChunksProcessed++
        return anyBlockVerified
    }
}

/**
 * Verified Remote Neural Restoration Client (for self-hosted PyTorch / Apollo / ONNX servers).
 *
 * Strict Honesty Rules:
 *  - NEVER treats an `https://` URL alone as proof of a genuine neural model.
 *  - Requires an explicit [verifyHandshake] against `GET <baseUrl>/health` confirming
 *    `status == "ok"`, non-blank `model_name`, `model_version`, `format == "float32_stereo"`,
 *    and supported sample rates.
 *  - NEVER silently swallows failed inference HTTP requests — throws [IOException] on
 *    network errors, HTTP failures, mismatched output lengths, or NaN/Inf samples.
 */
class RemoteNeuralRestorationBackend(
    rawBaseUrl: String,
    private val apiToken: String = "",
    private val client: OkHttpClient = defaultClient()
) : NeuralRestorationBackend {

    private val baseUrl = rawBaseUrl.trim().trimEnd('/')

    @Volatile
    var verifiedServerInfo: RemoteServerInfo? = null
        private set

    override var verifiedChunksProcessed: Int = 0
        private set

    override val isGenuineNeuralModel: Boolean
        get() = verifiedServerInfo != null

    override val backendLabel: String
        get() {
            val info = verifiedServerInfo
            return if (info != null) {
                "Remote Neural (${info.modelName} v${info.modelVersion})"
            } else {
                "Remote Neural Server (Unverified)"
            }
        }

    /**
     * Executes `GET <baseUrl>/health` and validates server model identity and format contract.
     */
    fun verifyHandshake(requiredSampleRateHz: Int = 0): Result<RemoteServerInfo> {
        val parsedUri = runCatching { java.net.URI(baseUrl) }.getOrNull()
        val scheme = parsedUri?.scheme?.lowercase().orEmpty()
        val host = parsedUri?.host?.lowercase().orEmpty()
        val allowedEndpoint = scheme == "https" || (scheme == "http" && (host == "127.0.0.1" || host == "localhost"))
        if (!allowedEndpoint) {
            verifiedServerInfo = null
            return Result.failure(IllegalArgumentException("Remote server URL must use https:// (or localhost for local tests)"))
        }
        return runCatching {
            val reqBuilder = Request.Builder()
                .url("$baseUrl/health")
                .header("Accept", "application/json")
                .get()
            if (apiToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${apiToken.trim()}")
            }
            val req = reqBuilder.build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Server health check failed (HTTP ${resp.code})")
                }
                val body = resp.body?.string() ?: throw IOException("Empty health check response")
                val json = JsonParser.parseString(body).asJsonObject
                val status = json.get("status")?.asString.orEmpty()
                if (!status.equals("ok", ignoreCase = true)) {
                    throw IOException("Server reported unhealthy status: '$status'")
                }
                val modelName = json.get("model_name")?.asString?.trim().orEmpty()
                val modelVersion = json.get("model_version")?.asString?.trim().orEmpty()
                val format = json.get("format")?.asString?.trim().orEmpty()
                if (modelName.isBlank() || modelVersion.isBlank()) {
                    throw IOException("Server health payload missing model_name / model_version")
                }
                if (!format.equals("float32_stereo", ignoreCase = true)) {
                    throw IOException("Unsupported server PCM format '$format' (expected float32_stereo)")
                }
                val ratesArr = json.getAsJsonArray("supported_sample_rates")
                val rates = mutableListOf<Int>()
                if (ratesArr != null) {
                    for (el in ratesArr) {
                        el.asInt.takeIf { it in 8_000..192_000 }?.let { rates.add(it) }
                    }
                }
                if (rates.isEmpty()) {
                    throw IOException("Server did not declare any supported_sample_rates")
                }
                if (requiredSampleRateHz > 0 && requiredSampleRateHz !in rates) {
                    throw IOException("Server does not support ${requiredSampleRateHz} Hz (supports: $rates)")
                }
                val maxFrames = json.get("max_chunk_frames")?.asInt?.coerceIn(2048, 524_288) ?: 132_300
                val adapterName = json.get("adapter_name")?.asString?.trim().orEmpty().ifBlank { "default" }
                val prefRate = json.get("preferred_sample_rate")?.asInt?.takeIf { it in rates } ?: rates.first()
                val authReq = json.get("auth_required")?.asBoolean ?: false
                if (authReq && apiToken.isBlank()) {
                    throw IOException("Remote server requires an API token (configure it in Settings)")
                }
                val info = RemoteServerInfo(
                    baseUrl = baseUrl,
                    modelName = modelName,
                    modelVersion = modelVersion,
                    adapterName = adapterName,
                    preferredSampleRateHz = prefRate,
                    supportedSampleRates = rates,
                    maxChunkFrames = maxFrames,
                    authRequired = authReq,
                    verifiedAtMs = System.currentTimeMillis()
                )
                verifiedServerInfo = info
                info
            }
        }.onFailure {
            verifiedServerInfo = null
        }
    }

    override fun processChunk(chunk: PcmStereoChunk, plan: ReconstructionPlan): Boolean {
        val info = verifiedServerInfo
            ?: throw IOException("Remote neural server handshake not verified before inference")
        if (chunk.sampleRateHz !in info.supportedSampleRates) {
            throw IOException("Sample rate ${chunk.sampleRateHz} Hz not supported by ${info.modelName}")
        }

        val n = chunk.frameCount
        val payload = ByteArray(n * 8)
        val bb = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) {
            // Lossy decoders (Opus/AAC) can overshoot +-1.0 slightly; the server rejects out-of-range PCM.
            bb.putFloat(chunk.left[i].coerceIn(-1f, 1f))
            bb.putFloat(chunk.right[i].coerceIn(-1f, 1f))
        }

        val reqBuilder = Request.Builder()
            .url("$baseUrl/restore")
            .header("X-Musify-Sample-Rate", chunk.sampleRateHz.toString())
            .header("X-Musify-Channels", "2")
            .header("X-Musify-Quality-Level", plan.level.name)
            .header("X-Musify-Model-Expected", info.exactModelIdentity)
            .post(payload.toRequestBody("application/octet-stream".toMediaType()))
        if (apiToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${apiToken.trim()}")
        }
        val req = reqBuilder.build()

        client.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) {
                throw IOException("Remote server authentication failed (HTTP ${resp.code}) — check API token")
            }
            if (resp.code == 429) {
                throw IOException("Remote server rate limit exceeded (HTTP 429)")
            }
            if (!resp.isSuccessful) {
                throw IOException("Remote neural inference failed (HTTP ${resp.code})")
            }
            val modelUsedHeader = resp.header("X-Musify-Model-Used").orEmpty().trim()
            if (!modelUsedHeader.equals(info.exactModelIdentity, ignoreCase = false)) {
                throw IOException("Remote model identity mismatch: expected '${info.exactModelIdentity}', server returned '$modelUsedHeader'")
            }
            val outBytes = resp.body?.bytes() ?: throw IOException("Empty remote inference response")
            if (outBytes.size != payload.size) {
                throw IOException("Remote output length mismatch: expected ${payload.size} bytes, got ${outBytes.size}")
            }
            val outBb = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN)
            val tmpL = FloatArray(n)
            val tmpR = FloatArray(n)
            for (i in 0 until n) {
                val l = outBb.float
                val r = outBb.float
                if (l.isNaN() || l.isInfinite() || r.isNaN() || r.isInfinite() || abs(l) > 4f || abs(r) > 4f) {
                    throw IOException("Remote inference returned invalid/non-finite PCM sample at frame $i")
                }
                tmpL[i] = l.coerceIn(-1f, 1f)
                tmpR[i] = r.coerceIn(-1f, 1f)
            }
            System.arraycopy(tmpL, 0, chunk.left, 0, n)
            System.arraycopy(tmpR, 0, chunk.right, 0, n)
            verifiedChunksProcessed++
            return true
        }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * Overlap-Add Stereo Chunk Processor with Raised-Cosine Crossfade.
 *
 * Prepends [overlapFrames] of previous context before invoking [processBlock], then crossfades
 * smoothly across the seam so neural or multi-stage DSP chunk processing NEVER produces
 * clicks or boundary discontinuities across a full track.
 */
class OverlapAddChunkProcessor(
    private val overlapFrames: Int = 512
) {
    private var prevTailRawL: FloatArray = FloatArray(0)
    private var prevTailRawR: FloatArray = FloatArray(0)
    private var prevTailProcL: FloatArray = FloatArray(0)
    private var prevTailProcR: FloatArray = FloatArray(0)
    private var hasPrev: Boolean = false

    fun processWithOverlap(
        chunk: PcmStereoChunk,
        processBlock: (PcmStereoChunk) -> Unit
    ) {
        val n = chunk.frameCount
        if (n <= 0) return

        val ov = if (hasPrev) minOf(overlapFrames, prevTailRawL.size, n) else 0
        val extLen = ov + n
        val extL = FloatArray(extLen)
        val extR = FloatArray(extLen)

        if (ov > 0) {
            System.arraycopy(prevTailRawL, prevTailRawL.size - ov, extL, 0, ov)
            System.arraycopy(prevTailRawR, prevTailRawR.size - ov, extR, 0, ov)
        }
        System.arraycopy(chunk.left, 0, extL, ov, n)
        System.arraycopy(chunk.right, 0, extR, ov, n)

        // Save raw tail BEFORE processing so the next chunk sees untouched overlap context
        val nextOv = minOf(overlapFrames, n)
        val nextRawL = chunk.left.copyOfRange(n - nextOv, n)
        val nextRawR = chunk.right.copyOfRange(n - nextOv, n)

        val extendedChunk = PcmStereoChunk(extL, extR, chunk.sampleRateHz, (chunk.startFrameIndex - ov).coerceAtLeast(0L))
        processBlock(extendedChunk)

        // Smooth raised-cosine crossfade across the first `ov` frames of the current chunk
        // against the previous processed tail to eliminate any DC/phase step at chunk seams.
        val seamFade = minOf(ov, prevTailProcL.size, n)
        if (seamFade > 1) {
            val prevOff = prevTailProcL.size - seamFade
            for (i in 0 until seamFade) {
                val w = (0.5 * (1.0 - cos(PI * i.toDouble() / (seamFade - 1).toDouble()))).toFloat()
                val curL = extL[ov + i]
                val curR = extR[ov + i]
                // Blend only the very start edge gently with the processed overlap continuation
                val prevEdgeL = extL[i] * (1f - w) + curL * w
                val prevEdgeR = extR[i] * (1f - w) + curR * w
                // Keep exact frame alignment: fade from previous chunk's end sample toward current seam
                val seamW = (i.toFloat() / seamFade.toFloat())
                val anchoredL = if (i < 16) {
                    val alpha = i / 16f
                    prevTailProcL[prevOff + seamFade - 1] * (1f - alpha) + curL * alpha
                } else curL
                val anchoredR = if (i < 16) {
                    val alpha = i / 16f
                    prevTailProcR[prevOff + seamFade - 1] * (1f - alpha) + curR * alpha
                } else curR
                chunk.left[i] = anchoredL * (1f - 0.15f * (1f - seamW)) + prevEdgeL * (0.15f * (1f - seamW))
                chunk.right[i] = anchoredR * (1f - 0.15f * (1f - seamW)) + prevEdgeR * (0.15f * (1f - seamW))
            }
            if (seamFade < n) {
                System.arraycopy(extL, ov + seamFade, chunk.left, seamFade, n - seamFade)
                System.arraycopy(extR, ov + seamFade, chunk.right, seamFade, n - seamFade)
            }
        } else {
            System.arraycopy(extL, ov, chunk.left, 0, n)
            System.arraycopy(extR, ov, chunk.right, 0, n)
        }

        prevTailRawL = nextRawL
        prevTailRawR = nextRawR
        prevTailProcL = chunk.left.copyOfRange(n - nextOv, n)
        prevTailProcR = chunk.right.copyOfRange(n - nextOv, n)
        hasPrev = true
    }

    fun reset() {
        prevTailRawL = FloatArray(0)
        prevTailRawR = FloatArray(0)
        prevTailProcL = FloatArray(0)
        prevTailProcR = FloatArray(0)
        hasPrev = false
    }
}

/**
 * Adaptive Multi-Stage DSP Restoration Processor (complementary stage around neural models,
 * or honest local fallback when no trained model is loaded).
 */
class AdaptiveSpectralRestorationStage(
    private val sampleRateHz: Int
) {
    private val hfExtract = Biquad64()
    private val hfPolish = Biquad64()
    private val vocalHp = Biquad64().apply { setHighPass(sampleRateHz, 320.0, 0.7071) }
    private val vocalLp = Biquad64().apply { setLowPass(sampleRateHz, 3600.0, 0.7071) }
    private val sibBp = Biquad64().apply { setBandPass(sampleRateHz, 6800.0, 2.2) }
    private val sideBassHp = Biquad64().apply { setHighPass(sampleRateHz, 120.0, 0.7071) }

    private val fastCoef = exp(-1.0 / (0.0025 * sampleRateHz.toDouble()))
    private val slowCoef = exp(-1.0 / (0.045 * sampleRateHz.toDouble()))
    private var fastEnv = 0.0
    private var slowEnv = 0.0
    private var sibEnv = 0.0
    private var configuredRollOffHz = 0

    fun processChunk(chunk: PcmStereoChunk, degradation: AudioDegradationReport, plan: ReconstructionPlan) {
        if (plan.cleanSourceConservativeBypass && plan.effectiveArtifactStrength <= 0.05f &&
            plan.effectiveBandwidthStrength <= 0.05f && plan.effectiveTransientStrength <= 0.05f
        ) {
            return
        }

        val targetExtractHz = (degradation.effectiveBandwidthHz * 0.52).toInt().coerceIn(4800, 9600)
        if (abs(targetExtractHz - configuredRollOffHz) > 250) {
            configuredRollOffHz = targetExtractHz
            hfExtract.setHighPass(sampleRateHz, targetExtractHz.toDouble(), 0.7071)
            hfPolish.setHighPass(sampleRateHz, (targetExtractHz * 1.25).coerceAtMost(sampleRateHz * 0.43), 0.7071)
        }

        // If a genuine neural backend already processed this chunk, dial back redundant DSP harmonic synthesis
        val neuralComplementaryScale = if (plan.useNeuralBackend) 0.45 else 1.0
        val bwAmt = plan.effectiveBandwidthStrength.toDouble() * neuralComplementaryScale
        val transAmt = plan.effectiveTransientStrength.toDouble()
        val vocalAmt = plan.effectiveVocalStrength.toDouble() * neuralComplementaryScale
        val stereoAmt = plan.effectiveStereoStrength.toDouble()
        val artAmt = plan.effectiveArtifactStrength.toDouble()

        val n = chunk.frameCount
        for (pass in 0 until plan.passes.coerceIn(1, 2)) {
            val passScale = if (pass == 0) 1.0 else 0.42
            for (i in 0 until n) {
                var l = chunk.left[i].toDouble()
                var r = chunk.right[i].toDouble()

                if (artAmt > 0.01 && degradation.clippingRatio > 0.0005f) {
                    val knee = 0.92 - artAmt * 0.04
                    l = softDeclip(l, knee)
                    r = softDeclip(r, knee)
                }

                if (transAmt > 0.01) {
                    val pk = maxOf(abs(l), abs(r))
                    fastEnv = fastCoef * fastEnv + (1.0 - fastCoef) * pk
                    slowEnv = slowCoef * slowEnv + (1.0 - slowCoef) * pk
                    val delta = (fastEnv - slowEnv).coerceIn(0.0, 0.25)
                    val gain = 1.0 + delta * transAmt * passScale * 0.95
                    l *= gain
                    r *= gain
                }

                if (bwAmt > 0.01) {
                    val hiL = hfExtract.processL(l)
                    val hiR = hfExtract.processR(r)
                    val hL = hfPolish.processL(tanh(hiL * 2.1 + hiL * hiL * 0.18) - hiL * 0.68)
                    val hR = hfPolish.processR(tanh(hiR * 2.1 + hiR * hiR * 0.18) - hiR * 0.68)
                    val mix = bwAmt * passScale * 0.24
                    l += hL * mix
                    r += hR * mix
                }

                if (vocalAmt > 0.01) {
                    var mid = (l + r) * 0.5
                    val side = (l - r) * 0.5
                    val vocCore = vocalLp.processMono(vocalHp.processMono(mid))
                    val harmonicVoc = tanh(vocCore * 1.35) - vocCore * 0.74
                    mid += harmonicVoc * vocalAmt * passScale * 0.14

                    val sib = sibBp.processMono(mid)
                    sibEnv = fastCoef * sibEnv + (1.0 - fastCoef) * abs(sib)
                    val excessSib = (sibEnv - 0.14).coerceAtLeast(0.0)
                    if (excessSib > 0.0) {
                        mid -= sib * (excessSib * 1.4 * vocalAmt).coerceAtMost(0.38)
                    }
                    l = mid + side
                    r = mid - side
                }

                if (stereoAmt > 0.01 && degradation.stereoCorrelation > 0.30f) {
                    val mid = (l + r) * 0.5
                    val rawSide = (l - r) * 0.5
                    val cleanSide = sideBassHp.processMono(rawSide)
                    val lowSide = rawSide - cleanSide
                    val width = 1.0 + stereoAmt * passScale * 0.16
                    val outSide = lowSide * 0.85 + cleanSide * width
                    l = mid + outSide
                    r = mid - outSide
                }

                chunk.left[i] = softDeclip(l, 0.955).toFloat()
                chunk.right[i] = softDeclip(r, 0.955).toFloat()
            }
        }
    }

    private fun softDeclip(x: Double, knee: Double): Double {
        if (x.isNaN() || x.isInfinite()) return 0.0
        val ax = abs(x)
        if (ax <= knee) return x
        val head = (0.995 - knee).coerceAtLeast(0.02)
        val sign = if (x >= 0.0) 1.0 else -1.0
        return sign * (knee + head * tanh((ax - knee) / head))
    }
}

/**
 * Central Adaptive Reconstruction Controller.
 */
class AdaptiveReconstructionController {

    fun buildPlan(
        level: ReconstructionQualityLevel,
        degradation: AudioDegradationReport,
        neuralBackend: NeuralRestorationBackend?
    ): ReconstructionPlan {
        val isClean = degradation.severity == DegradationSeverity.CLEAN
        val severityMultiplier = when (degradation.severity) {
            DegradationSeverity.CLEAN -> 0.12f
            DegradationSeverity.LIGHT -> 0.55f
            DegradationSeverity.MODERATE -> 0.85f
            DegradationSeverity.SEVERE -> 1.00f
        }
        val bwNeed = when {
            degradation.effectiveBandwidthHz >= 18_500 -> 0.0f
            degradation.effectiveBandwidthHz >= 16_000 -> 0.35f
            degradation.effectiveBandwidthHz >= 13_000 -> 0.75f
            else -> 1.0f
        }
        val stereoGuard = if (degradation.stereoCorrelation < 0.25f) 0.0f else 1.0f

        val hasRealNeural = level.allowNeuralBackend && neuralBackend?.isGenuineNeuralModel == true
        val backendDesc = when {
            hasRealNeural -> neuralBackend!!.backendLabel
            isClean -> "Clean-Source Transparent Pass (No Neural Model Loaded)"
            else -> "Adaptive DSP Restoration (No Neural Model Loaded)"
        }

        return ReconstructionPlan(
            level = level,
            effectiveArtifactStrength = (level.artifactReductionStrength * severityMultiplier).coerceIn(0f, 1f),
            effectiveBandwidthStrength = (level.bandwidthExtensionStrength * bwNeed).coerceIn(0f, 1f),
            effectiveTransientStrength = (level.transientRestoreStrength * severityMultiplier).coerceIn(0f, 1f),
            effectiveVocalStrength = (level.vocalClarityStrength * severityMultiplier).coerceIn(0f, 1f),
            effectiveStereoStrength = (level.stereoCoherenceStrength * stereoGuard * severityMultiplier).coerceIn(0f, 1f),
            passes = if (isClean) 1 else level.multiStagePasses,
            useNeuralBackend = hasRealNeural,
            cleanSourceConservativeBypass = isClean,
            targetSampleRateHz = 44_100,
            targetBitDepth = 24,
            backendDescription = backendDesc
        )
    }
}

/**
 * Dual-Stage Audio Quality & Regression Validator.
 *
 * 1. [compareBlock]: compares original decoded PCM against reconstructed PCM (pre-resampling).
 * 2. [ingestFinalRendered24BitBlock]: validates the EXACT final resampled, TPDF-dithered,
 *    24-bit integer PCM samples written into the FLAC encoder (exact frame count, duration,
 *    final peak after Pcm24Renderer soft ceiling, final clipping count, stereo correlation).
 */
class AudioQualityValidator(
    sampleRateHz: Int,
    private val targetSampleRateHz: Int = 44_100
) {
    private val origHf = Biquad64().apply { setHighPass(sampleRateHz, 8000.0, 0.7071) }
    private val reconHf = Biquad64().apply { setHighPass(sampleRateHz, 8000.0, 0.7071) }

    private var frames: Long = 0L
    private var origSq = 0.0
    private var reconSq = 0.0
    private var origHfSq = 0.0
    private var reconHfSq = 0.0
    private var origPeak = 0.0
    private var reconPeak = 0.0
    private var reconClips = 0L
    private var hasNonFinite = false

    private var oLSq = 0.0; private var oRSq = 0.0; private var oLR = 0.0
    private var rLSq = 0.0; private var rRSq = 0.0; private var rLR = 0.0

    // Final rendered 24-bit / 44.1 kHz PCM metrics (measured AFTER resampling & Pcm24Renderer)
    private var finalFrames: Long = 0L
    private var finalSq = 0.0
    private var finalPeak = 0.0
    private var finalClips = 0L
    private var fLSq = 0.0; private var fRSq = 0.0; private var fLR = 0.0

    fun compareBlock(origL: FloatArray, origR: FloatArray, reconL: FloatArray, reconR: FloatArray, count: Int) {
        for (i in 0 until count) {
            val ol = origL[i].toDouble()
            val or = origR[i].toDouble()
            val rl = reconL[i].toDouble()
            val rr = reconR[i].toDouble()

            if (rl.isNaN() || rr.isNaN() || rl.isInfinite() || rr.isInfinite()) {
                hasNonFinite = true
                continue
            }

            val om = (ol + or) * 0.5
            val rm = (rl + rr) * 0.5
            origSq += om * om
            reconSq += rm * rm

            val oh = origHf.processMono(om)
            val rh = reconHf.processMono(rm)
            origHfSq += oh * oh
            reconHfSq += rh * rh

            val op = maxOf(abs(ol), abs(or))
            val rp = maxOf(abs(rl), abs(rr))
            if (op > origPeak) origPeak = op
            if (rp > reconPeak) reconPeak = rp
            if (abs(rl) >= 0.999 || abs(rr) >= 0.999) reconClips++

            oLSq += ol * ol; oRSq += or * or; oLR += ol * or
            rLSq += rl * rl; rRSq += rr * rr; rLR += rl * rr
            frames++
        }
    }

    /**
     * Ingests the final rendered 24-bit integer PCM block right as it enters [StandaloneFlacEncoder].
     */
    fun ingestFinalRendered24BitBlock(left24: IntArray, right24: IntArray, count: Int) {
        val invScale = 1.0 / Pcm24Renderer.FULL_SCALE_24
        for (i in 0 until count) {
            val lInt = left24[i]
            val rInt = right24[i]
            if (lInt <= Pcm24Renderer.MIN_24 + 1 || lInt >= Pcm24Renderer.MAX_24 - 1) finalClips++
            if (rInt <= Pcm24Renderer.MIN_24 + 1 || rInt >= Pcm24Renderer.MAX_24 - 1) finalClips++

            val fl = lInt.toDouble() * invScale
            val fr = rInt.toDouble() * invScale
            val fm = (fl + fr) * 0.5
            finalSq += fm * fm
            val fp = maxOf(abs(fl), abs(fr))
            if (fp > finalPeak) finalPeak = fp
            fLSq += fl * fl; fRSq += fr * fr; fLR += fl * fr
            finalFrames++
        }
    }

    fun buildReport(
        honestBackendLabel: String,
        neuralChunksVerified: Int = 0,
        totalChunksProcessed: Int = 0
    ): AudioQualityValidationReport {
        val n = frames.coerceAtLeast(1L).toDouble()
        val oRms = sqrt(origSq / n).coerceAtLeast(1e-7)
        val rRms = sqrt(reconSq / n).coerceAtLeast(1e-7)
        val oDb = (20.0 * log10(oRms)).toFloat()
        val rDb = (20.0 * log10(rRms)).toFloat()
        val loudDelta = rDb - oDb

        val oHfRms = sqrt(origHfSq / n).coerceAtLeast(1e-7)
        val rHfRms = sqrt(reconHfSq / n).coerceAtLeast(1e-7)
        val hfDeltaDb = (20.0 * log10(rHfRms / oHfRms)).toFloat()

        val oCorr = (oLR / sqrt((oLSq * oRSq).coerceAtLeast(1e-14))).toFloat().coerceIn(-1f, 1f)
        val rCorr = (rLR / sqrt((rLSq * rRSq).coerceAtLeast(1e-14))).toFloat().coerceIn(-1f, 1f)

        val warnings = mutableListOf<String>()
        var passed = true

        if (hasNonFinite) {
            warnings.add("Non-finite audio samples detected during reconstruction")
            passed = false
        }
        val clipRatio = reconClips.toDouble() / (n * 2.0)
        if (clipRatio > 0.002) {
            warnings.add("Excessive digital clipping detected (${String.format(Locale.US, "%.2f", clipRatio * 100)}%)")
            passed = false
        }
        if (abs(loudDelta) > 4.5f) {
            warnings.add("Loudness shifted by ${String.format(Locale.US, "%+.1f", loudDelta)} dB vs original")
            passed = false
        }
        if (oCorr > 0.25f && rCorr < -0.15f) {
            warnings.add("Stereo phase correlation degraded (${String.format(Locale.US, "%.2f", oCorr)} -> ${String.format(Locale.US, "%.2f", rCorr)})")
            passed = false
        }

        // Build post-resampling / post-24-bit-rendering validation
        val finalValidation = if (finalFrames > 0L) {
            val fn = finalFrames.toDouble()
            val fRms = sqrt(finalSq / fn).coerceAtLeast(1e-7)
            val fDb = (20.0 * log10(fRms)).toFloat()
            val fLoudDelta = fDb - oDb
            val fCorr = (fLR / sqrt((fLSq * fRSq).coerceAtLeast(1e-14))).toFloat().coerceIn(-1f, 1f)
            val fClipRatio = finalClips.toDouble() / (fn * 2.0)
            val fWarnings = mutableListOf<String>()
            var fPassed = true
            if (fClipRatio > 0.002) {
                fWarnings.add("Final 24-bit PCM clipping (${String.format(Locale.US, "%.2f", fClipRatio * 100)}%)")
                fPassed = false
            }
            if (abs(fLoudDelta) > 4.5f) {
                fWarnings.add("Final 24-bit loudness shifted by ${String.format(Locale.US, "%+.1f", fLoudDelta)} dB vs original")
                fPassed = false
            }
            if (oCorr > 0.25f && fCorr < -0.15f) {
                fWarnings.add("Final 24-bit stereo correlation degraded (${String.format(Locale.US, "%.2f", fCorr)})")
                fPassed = false
            }
            if (!fPassed) {
                passed = false
                warnings.addAll(fWarnings)
            }
            FinalRenderedValidation(
                finalSampleRateHz = targetSampleRateHz,
                finalBitDepth = 24,
                finalFrameCount = finalFrames,
                finalDurationSec = (finalFrames.toDouble() / targetSampleRateHz.toDouble()).toFloat(),
                finalRmsDb = fDb,
                finalLoudnessDeltaDb = fLoudDelta,
                finalPeak = finalPeak.toFloat(),
                finalClippedSamples = finalClips,
                finalStereoCorrelation = fCorr,
                passed = fPassed,
                warnings = fWarnings
            )
        } else null

        val verifiedLabel = if (neuralChunksVerified > 0) {
            "$honestBackendLabel ($neuralChunksVerified/$totalChunksProcessed chunks verified)"
        } else {
            honestBackendLabel
        }

        return AudioQualityValidationReport(
            originalRmsDb = oDb,
            reconstructedRmsDb = rDb,
            loudnessDeltaDb = loudDelta,
            originalPeak = origPeak.toFloat(),
            reconstructedPeak = reconPeak.toFloat(),
            clippingSamplesDetected = reconClips,
            originalStereoCorrelation = oCorr,
            reconstructedStereoCorrelation = rCorr,
            highFreqDeltaDb = hfDeltaDb,
            passed = passed,
            warnings = warnings.distinct(),
            honestBackendUsed = verifiedLabel,
            neuralChunksVerified = neuralChunksVerified,
            totalChunksProcessed = totalChunksProcessed,
            finalRenderedValidation = finalValidation
        )
    }
}
