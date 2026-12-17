package com.ajayrajesh.musify.audio.reconstruction

import com.ajayrajesh.musify.audio.engine.Biquad64
import com.ajayrajesh.musify.audio.engine.LiteRtAudioModelRuntime
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Backend contract for full-track stereo float32 chunk restoration.
 */
interface NeuralRestorationBackend {
    val backendLabel: String
    val isGenuineNeuralModel: Boolean
    fun processChunk(chunk: PcmStereoChunk, plan: ReconstructionPlan)
}

/**
 * Genuine On-Device LiteRT Neural Restoration Backend.
 * Executes real `org.tensorflow.lite.Interpreter` inference ONLY when a verified stereo
 * FLOAT32 `.tflite` restoration model is loaded into [runtime].
 */
class LiteRtChunkRestorationBackend(
    private val runtime: LiteRtAudioModelRuntime
) : NeuralRestorationBackend {

    override val backendLabel: String
        get() = if (runtime.isReadyForInference()) "LiteRT Neural (${runtime.runtimeLabel()})" else "LiteRT Standby (No Model Loaded)"

    override val isGenuineNeuralModel: Boolean
        get() = runtime.isReadyForInference()

    override fun processChunk(chunk: PcmStereoChunk, plan: ReconstructionPlan) {
        if (!runtime.isReadyForInference()) return
        val blockFrames = runtime.modelChunkFrames.coerceAtLeast(128)
        val interleaved = FloatArray(blockFrames * 2)
        val total = chunk.frameCount
        var pos = 0

        while (pos < total) {
            val n = minOf(blockFrames, total - pos)
            for (i in 0 until n) {
                interleaved[i * 2] = chunk.left[pos + i]
                interleaved[i * 2 + 1] = chunk.right[pos + i]
            }
            if (n < blockFrames) {
                interleaved.fill(0f, n * 2, blockFrames * 2)
            }
            runtime.processBlock(interleaved, n, chunk.sampleRateHz)
            // Controlled wet blend according to policy strength
            val wet = plan.effectiveArtifactStrength.coerceIn(0.15f, 0.85f)
            val dry = 1f - wet
            for (i in 0 until n) {
                val nL = interleaved[i * 2]
                val nR = interleaved[i * 2 + 1]
                if (!nL.isNaN() && !nR.isNaN()) {
                    chunk.left[pos + i] = chunk.left[pos + i] * dry + nL * wet
                    chunk.right[pos + i] = chunk.right[pos + i] * dry + nR * wet
                }
            }
            pos += n
        }
    }
}

/**
 * Optional, Opt-In Remote Server Neural Restoration Client (e.g., self-hosted Apollo/PyTorch API).
 * Disabled unless [endpointUrl] is explicitly configured by the user.
 */
class RemoteNeuralRestorationBackend(
    private val endpointUrl: String
) : NeuralRestorationBackend {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    override val backendLabel: String = "Remote Neural Server ($endpointUrl)"
    override val isGenuineNeuralModel: Boolean = endpointUrl.startsWith("https://", ignoreCase = true)

    override fun processChunk(chunk: PcmStereoChunk, plan: ReconstructionPlan) {
        if (!isGenuineNeuralModel) return
        val n = chunk.frameCount
        val payload = ByteArray(n * 8)
        val bb = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) {
            bb.putFloat(chunk.left[i])
            bb.putFloat(chunk.right[i])
        }
        val req = Request.Builder()
            .url(endpointUrl)
            .header("X-Musify-Sample-Rate", chunk.sampleRateHz.toString())
            .header("X-Musify-Quality-Level", plan.level.name)
            .post(payload.toRequestBody("application/octet-stream".toMediaType()))
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val outBytes = resp.body?.bytes() ?: return@use
                if (outBytes.size != payload.size) return@use
                val outBb = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until n) {
                    val l = outBb.float
                    val r = outBb.float
                    if (!l.isNaN() && !r.isNaN()) {
                        chunk.left[i] = l.coerceIn(-1f, 1f)
                        chunk.right[i] = r.coerceIn(-1f, 1f)
                    }
                }
            }
        }
    }
}

/**
 * Adaptive Multi-Stage DSP Restoration Processor (used alongside neural backends, or as
 * the honest local fallback when no trained `.tflite` model is loaded).
 *
 * Performs targeted non-EQ restoration driven strictly by [AudioDegradationReport] and
 * [ReconstructionPlan]:
 *  1. Soft De-Clipping / Compression Artifact Smoothing
 *  2. Bandwidth-Gated Harmonic High-Frequency Reconstruction (only above detected roll-off)
 *  3. Transient Attack Preservation
 *  4. Mid-Channel Vocal Clarity & Sibilance Protection
 *  5. Phase-Safe Stereo Preservation (bass-mono safe <120 Hz, never artificially over-widens)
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
            return // Preserve already-clean studio source untouched!
        }

        val targetExtractHz = (degradation.effectiveBandwidthHz * 0.52).toInt().coerceIn(4800, 9600)
        if (abs(targetExtractHz - configuredRollOffHz) > 250) {
            configuredRollOffHz = targetExtractHz
            hfExtract.setHighPass(sampleRateHz, targetExtractHz.toDouble(), 0.7071)
            hfPolish.setHighPass(sampleRateHz, (targetExtractHz * 1.25).coerceAtMost(sampleRateHz * 0.43), 0.7071)
        }

        val bwAmt = plan.effectiveBandwidthStrength.toDouble()
        val transAmt = plan.effectiveTransientStrength.toDouble()
        val vocalAmt = plan.effectiveVocalStrength.toDouble()
        val stereoAmt = plan.effectiveStereoStrength.toDouble()
        val artAmt = plan.effectiveArtifactStrength.toDouble()

        val n = chunk.frameCount
        for (pass in 0 until plan.passes.coerceIn(1, 2)) {
            val passScale = if (pass == 0) 1.0 else 0.42
            for (i in 0 until n) {
                var l = chunk.left[i].toDouble()
                var r = chunk.right[i].toDouble()

                // 1. Soft De-Clipping / Peak Rounding for squashed lossy encodes
                if (artAmt > 0.01 && degradation.clippingRatio > 0.0005f) {
                    val knee = 0.92 - artAmt * 0.04
                    l = softDeclip(l, knee)
                    r = softDeclip(r, knee)
                }

                // 2. Transient Restoration (recovers softened drum/pluck attacks)
                if (transAmt > 0.01) {
                    val pk = maxOf(abs(l), abs(r))
                    fastEnv = fastCoef * fastEnv + (1.0 - fastCoef) * pk
                    slowEnv = slowCoef * slowEnv + (1.0 - slowCoef) * pk
                    val delta = (fastEnv - slowEnv).coerceIn(0.0, 0.25)
                    val gain = 1.0 + delta * transAmt * passScale * 0.95
                    l *= gain
                    r *= gain
                }

                // 3. Harmonic Bandwidth Extension (strictly gated by detected roll-off)
                if (bwAmt > 0.01) {
                    val hiL = hfExtract.processL(l)
                    val hiR = hfExtract.processR(r)
                    val hL = hfPolish.processL(tanh(hiL * 2.1 + hiL * hiL * 0.18) - hiL * 0.68)
                    val hR = hfPolish.processR(tanh(hiR * 2.1 + hiR * hiR * 0.18) - hiR * 0.68)
                    val mix = bwAmt * passScale * 0.24
                    l += hL * mix
                    r += hR * mix
                }

                // 4. Vocal Clarity & Sibilance De-Esser (Mid-channel only)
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

                // 5. Phase-Safe Stereo Preservation (protects mono compatibility & avoids over-widening)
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

                // Final transparent ceiling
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
 *
 * Maps the 5 distinct [ReconstructionQualityLevel] policies + [AudioDegradationReport] +
 * available [NeuralRestorationBackend] into a concrete [ReconstructionPlan].
 * Automatically dials back unnecessary processing when the source is already clean.
 */
class AdaptiveReconstructionController {

    fun buildPlan(
        level: ReconstructionQualityLevel,
        degradation: AudioDegradationReport,
        neuralBackend: NeuralRestorationBackend?
    ): ReconstructionPlan {
        val isClean = degradation.severity == DegradationSeverity.CLEAN
        val severityMultiplier = when (degradation.severity) {
            DegradationSeverity.CLEAN -> 0.12f // Clean source: conservative touch only!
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
 * Audio Quality & Regression Validator.
 *
 * Compares the original decoded PCM against the reconstructed PCM before finalizing export.
 * Flags clipping, excessive loudness shift, stereo phase inversion, or NaN corruption.
 */
class AudioQualityValidator(
    sampleRateHz: Int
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

    fun buildReport(honestBackendLabel: String): AudioQualityValidationReport {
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
            warnings.add("Excessive digital clipping detected (${String.format("%.2f", clipRatio * 100)}%)")
            passed = false
        }
        if (abs(loudDelta) > 4.5f) {
            warnings.add("Loudness shifted by ${String.format("%+.1f", loudDelta)} dB vs original")
            passed = false
        }
        if (oCorr > 0.25f && rCorr < -0.15f) {
            warnings.add("Stereo phase correlation degraded (${String.format("%.2f", oCorr)} -> ${String.format("%.2f", rCorr)})")
            passed = false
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
            warnings = warnings,
            honestBackendUsed = honestBackendLabel
        )
    }
}
