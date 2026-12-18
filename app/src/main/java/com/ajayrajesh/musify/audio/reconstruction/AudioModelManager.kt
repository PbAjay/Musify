package com.ajayrajesh.musify.audio.reconstruction

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.ajayrajesh.musify.audio.engine.LiteRtAudioModelRuntime
import com.google.gson.Gson
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin capability evaluator & atomic file swap helper (unit-testable on JVM!).
 */
object ModelVerificationPolicy {

    data class CapabilityEvalResult(
        val stage: ModelVerificationStage,
        val rmsDeltaLinear: Double,
        val rmsDeltaDb: Float,
        val rejectedReason: String? = null
    ) {
        val isAccepted: Boolean get() = rejectedReason == null && stage.ordinal >= ModelVerificationStage.CAPABILITY_VALIDATED.ordinal
    }

    /**
     * Evaluates a model inference lambda on a degraded (band-limited + softly clipped) stereo
     * test signal. Explicitly rejects:
     *  - Non-finite or exploding outputs (NaN / Inf / |v| > 2.0)
     *  - Silent / dead outputs (output RMS < 1e-4)
     *  - Identity / no-op models (mean residual RMS < 1e-4 vs degraded input)
     */
    fun evaluateRestorationCapability(
        frames: Int,
        sampleRateHz: Int = 44_100,
        runInference: (FloatArray) -> Boolean
    ): CapabilityEvalResult {
        val input = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / sampleRateHz.toDouble()
            // Simulated compressed/clipped musical test signal (fundamental + mid harmonic, no HF > 6 kHz)
            val l = (0.62 * sin(2.0 * PI * 440.0 * t) + 0.28 * sin(2.0 * PI * 2_200.0 * t)).coerceIn(-0.85, 0.85).toFloat()
            val r = (0.58 * sin(2.0 * PI * 554.37 * t) + 0.25 * sin(2.0 * PI * 3_100.0 * t)).coerceIn(-0.85, 0.85).toFloat()
            input[i * 2] = l
            input[i * 2 + 1] = r
        }
        val output = input.copyOf()
        val ok = runCatching { runInference(output) }.getOrDefault(false)
        if (!ok) {
            return CapabilityEvalResult(
                stage = ModelVerificationStage.TENSOR_CONTRACT_VALID,
                rmsDeltaLinear = 0.0,
                rmsDeltaDb = -99f,
                rejectedReason = "Dry-run inference execution failed"
            )
        }

        var diffSq = 0.0
        var outSq = 0.0
        var inSq = 0.0
        for (i in output.indices) {
            val v = output[i].toDouble()
            val src = input[i].toDouble()
            if (v.isNaN() || v.isInfinite() || abs(v) > 2.0) {
                return CapabilityEvalResult(
                    stage = ModelVerificationStage.TENSOR_CONTRACT_VALID,
                    rmsDeltaLinear = 0.0,
                    rmsDeltaDb = -99f,
                    rejectedReason = "Model produced non-finite or exploding output sample ($v)"
                )
            }
            val d = v - src
            diffSq += d * d
            outSq += v * v
            inSq += src * src
        }

        val n = output.size.coerceAtLeast(1).toDouble()
        val outRms = sqrt(outSq / n)
        val inRms = sqrt(inSq / n).coerceAtLeast(1e-7)
        val diffRms = sqrt(diffSq / n)
        val diffDb = (20.0 * log10((diffRms / inRms).coerceAtLeast(1e-7))).toFloat()

        if (outRms < 1e-4) {
            return CapabilityEvalResult(
                stage = ModelVerificationStage.DRY_RUN_PASSED,
                rmsDeltaLinear = diffRms,
                rmsDeltaDb = diffDb,
                rejectedReason = "Model output is silent (RMS=$outRms)"
            )
        }
        if (diffRms < MIN_NON_IDENTITY_RMS_DELTA) {
            return CapabilityEvalResult(
                stage = ModelVerificationStage.DRY_RUN_PASSED,
                rmsDeltaLinear = diffRms,
                rmsDeltaDb = diffDb,
                rejectedReason = "Rejected identity/no-op model: output matches input unchanged (delta RMS=${String.format("%.6f", diffRms)})"
            )
        }
        return CapabilityEvalResult(
            stage = ModelVerificationStage.CAPABILITY_VALIDATED,
            rmsDeltaLinear = diffRms,
            rmsDeltaDb = diffDb,
            rejectedReason = null
        )
    }

    /**
     * Atomic staged file replacement with rollback:
     * Moves existing [activeFile] -> [backupFile], moves [candidateFile] -> [activeFile],
     * runs [activateCandidate], and if activation fails, restores [backupFile] -> [activeFile]
     * and invokes [reactivatePrevious] so a working model is NEVER lost.
     */
    fun atomicReplaceWithRollback(
        candidateFile: File,
        activeFile: File,
        backupFile: File,
        activateCandidate: (File) -> Boolean,
        reactivatePrevious: (File) -> Unit
    ): Boolean {
        if (backupFile.exists()) backupFile.delete()
        val hadPrev = activeFile.exists()
        if (hadPrev && !activeFile.renameTo(backupFile)) {
            activeFile.copyTo(backupFile, overwrite = true)
            activeFile.delete()
        }

        val moved = candidateFile.renameTo(activeFile) || runCatching {
            candidateFile.copyTo(activeFile, overwrite = true)
            candidateFile.delete()
            true
        }.getOrDefault(false)

        val activated = moved && runCatching { activateCandidate(activeFile) }.getOrDefault(false)
        if (activated) {
            if (backupFile.exists()) backupFile.delete()
            return true
        }

        // Rollback cleanly to previously working model!
        if (activeFile.exists()) activeFile.delete()
        if (hadPrev && backupFile.exists()) {
            if (!backupFile.renameTo(activeFile)) {
                backupFile.copyTo(activeFile, overwrite = true)
                backupFile.delete()
            }
            runCatching { reactivatePrevious(activeFile) }
        }
        return false
    }

    const val MIN_NON_IDENTITY_RMS_DELTA = 1e-4
}

/**
 * Manages verified on-device LiteRT (`.tflite`) audio restoration models with staged atomic
 * replacement, rollback protection, and non-identity capability verification.
 */
class AudioModelManager(
    private val context: Context,
    private val runtime: LiteRtAudioModelRuntime
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()
    private val modelsDir = File(context.applicationContext.filesDir, "models").apply { mkdirs() }

    fun getInstalledModelInfo(): InstalledModelInfo? {
        val raw = prefs.getString(KEY_INSTALLED_MODEL, null) ?: return null
        val info = runCatching { gson.fromJson(raw, InstalledModelInfo::class.java) }.getOrNull() ?: return null
        val file = File(info.filePath)
        if (!file.exists() || !info.dryRunVerified) return null
        if (info.verificationStage.ordinal < ModelVerificationStage.CAPABILITY_VALIDATED.ordinal) return null
        return info
    }

    fun initializeSavedOrBundledModel(): InstalledModelInfo? {
        val saved = getInstalledModelInfo()
        if (saved != null) {
            val file = File(saved.filePath)
            if (file.exists() && computeSha256(file).equals(saved.sha256, ignoreCase = true)) {
                if (runtime.loadModelFile(file) && evaluateRuntimeCapability(runtime).isAccepted) {
                    return saved
                }
            }
            runtime.close()
        }
        if (runtime.tryLoadBundledAssetModel(context)) {
            val eval = evaluateRuntimeCapability(runtime)
            if (eval.isAccepted) {
                return InstalledModelInfo(
                    modelName = "Bundled musify_restorer.tflite",
                    filePath = "asset://${LiteRtAudioModelRuntime.DEFAULT_ASSET_MODEL_PATH}",
                    sha256 = "bundled-asset",
                    chunkFrames = runtime.modelChunkFrames,
                    dryRunVerified = true,
                    verificationStage = eval.stage,
                    capabilityRmsDeltaDb = eval.rmsDeltaDb,
                    manifest = ModelCapabilityManifest(
                        modelId = "musify_bundled_restorer",
                        architecture = "LiteRT Stereo Audio Restorer",
                        chunkFrames = runtime.modelChunkFrames
                    ),
                    installedAt = System.currentTimeMillis()
                )
            }
            runtime.close()
        }
        return null
    }

    fun importModelFromUri(uri: Uri): Result<InstalledModelInfo> {
        val displayName = queryDisplayName(uri) ?: "custom_restorer.tflite"
        if (!displayName.endsWith(".tflite", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Please select a valid .tflite model file"))
        }

        val candidateFile = File(modelsDir, "candidate_${System.currentTimeMillis()}.tflite.tmp")
        val activeFile = File(modelsDir, "musify_active_restorer.tflite")
        val backupFile = File(modelsDir, "musify_active_restorer.tflite.bak")

        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(candidateFile).use { output -> input.copyTo(output) }
            } ?: return Result.failure(IllegalArgumentException("Could not read selected model file"))

            if (candidateFile.length() < 4096L) {
                candidateFile.delete()
                return Result.failure(IllegalArgumentException("Model file too small (${candidateFile.length()} bytes) to be a real LiteRT model"))
            }

            // Isolated verification BEFORE touching the currently active model!
            val testRuntime = LiteRtAudioModelRuntime()
            val contractOk = testRuntime.loadModelFile(candidateFile)
            if (!contractOk) {
                testRuntime.close()
                candidateFile.delete()
                return Result.failure(
                    IllegalArgumentException(
                        "Incompatible .tflite contract: requires FLOAT32 stereo shape [1, frames, 2], [frames, 2], or [1, 2, frames] (128..8192 frames)"
                    )
                )
            }

            val eval = evaluateRuntimeCapability(testRuntime)
            val chunkFrames = testRuntime.modelChunkFrames
            testRuntime.close()

            if (!eval.isAccepted) {
                candidateFile.delete()
                return Result.failure(IllegalArgumentException(eval.rejectedReason ?: "Model failed restoration capability verification"))
            }

            val sha256 = computeSha256(candidateFile)
            val swapped = ModelVerificationPolicy.atomicReplaceWithRollback(
                candidateFile = candidateFile,
                activeFile = activeFile,
                backupFile = backupFile,
                activateCandidate = { newFile -> runtime.loadModelFile(newFile) },
                reactivatePrevious = { prevFile -> runtime.loadModelFile(prevFile) }
            )
            if (!swapped) {
                runCatching { candidateFile.delete() }
                return Result.failure(IllegalStateException("Activation failed; safely rolled back to previous working model"))
            }

            val info = InstalledModelInfo(
                modelName = displayName,
                filePath = activeFile.absolutePath,
                sha256 = sha256,
                chunkFrames = chunkFrames,
                fileSizeBytes = activeFile.length(),
                dryRunVerified = true,
                verificationStage = eval.stage,
                capabilityRmsDeltaDb = eval.rmsDeltaDb,
                manifest = ModelCapabilityManifest(
                    modelId = displayName.removeSuffix(".tflite"),
                    architecture = "LiteRT Stereo FLOAT32",
                    expectedSampleRateHz = 44_100,
                    chunkFrames = chunkFrames
                ),
                installedAt = System.currentTimeMillis()
            )
            prefs.edit().putString(KEY_INSTALLED_MODEL, gson.toJson(info)).apply()
            Result.success(info)
        } catch (e: Exception) {
            runCatching { candidateFile.delete() }
            Result.failure(e)
        }
    }

    fun removeInstalledModel(): Boolean {
        runtime.close()
        prefs.edit().remove(KEY_INSTALLED_MODEL).apply()
        val f = File(modelsDir, "musify_active_restorer.tflite")
        return !f.exists() || f.delete()
    }

    private fun evaluateRuntimeCapability(target: LiteRtAudioModelRuntime): ModelVerificationPolicy.CapabilityEvalResult {
        val frames = target.modelChunkFrames.coerceIn(128, 8192)
        return ModelVerificationPolicy.evaluateRestorationCapability(frames = frames) { interleaved ->
            val before = target.validatedInferences
            target.processBlock(interleaved, frames, 44_100)
            target.validatedInferences > before
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(16 * 1024)
            var n: Int
            while (input.read(buf).also { n = it } != -1) {
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val PREFS_NAME = "musify_neural_model_registry_v1"
        const val KEY_INSTALLED_MODEL = "installed_model_json"
    }
}
