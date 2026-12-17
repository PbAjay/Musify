package com.ajayrajesh.musify.audio.engine

import android.content.Context
import com.ajayrajesh.musify.audio.core.MusifyNeuralCore
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Genuine On-Device LiteRT (TensorFlow Lite) Audio Model Runtime (Option A).
 *
 * - Validates tensor rank, stereo channel dimension, FLOAT32 data type, and matching
 *   input/output frame contract before accepting any `.tflite` model.
 * - Executes strictly on the background worker thread inside [LookaheadAiChunkScheduler],
 *   never blocking the real-time Media3 audio callback.
 * - Honest status: loading a model does NOT flip Musify to "Neural + DSP Engine" by itself;
 *   [MusifyNeuralCore] transitions to `NEURAL_AND_DSP` only after live processed chunks are
 *   verified finite and actually blended into playback.
 */
class LiteRtAudioModelRuntime :
    MusifyNeuralCore.OnDeviceModelRuntime,
    MusifyAiRestorationEngine.ExternalNeuralRestorer {

    private var interpreter: Interpreter? = null
    private var loadedModelName: String = ""
    private var expectedChunkFloats: Int = 0
    private var inputBuffer: FloatArray = FloatArray(0)
    private var outputBuffer: FloatArray = FloatArray(0)

    @Volatile
    var isModelLoaded: Boolean = false
        private set

    @Volatile
    var modelChunkFrames: Int = DEFAULT_CHUNK_FRAMES
        private set

    @Volatile
    var lastInferenceTimeUs: Long = 0L
        private set

    @Volatile
    var validatedInferences: Long = 0L
        private set

    override fun runtimeLabel(): String =
        if (isModelLoaded) "LiteRT ($loadedModelName • ${modelChunkFrames}f)" else "Adaptive DSP Engine (LiteRT Ready)"

    override fun isReadyForInference(): Boolean = isModelLoaded && interpreter != null && expectedChunkFloats > 0

    fun tryLoadBundledAssetModel(context: Context, assetPath: String = DEFAULT_ASSET_MODEL_PATH): Boolean {
        return runCatching {
            val afd = context.assets.openFd(assetPath)
            afd.use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use { channel ->
                    val mapped = channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length)
                    initInterpreter(mapped, assetPath.substringAfterLast('/'))
                }
            }
        }.getOrDefault(false)
    }

    fun loadModelFile(modelFile: File): Boolean {
        if (!modelFile.exists() || modelFile.length() < 1024L) return false
        return runCatching {
            FileInputStream(modelFile).channel.use { channel ->
                val mapped: MappedByteBuffer = channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size())
                initInterpreter(mapped, modelFile.name)
            }
        }.getOrDefault(false)
    }

    private fun initInterpreter(modelBuffer: MappedByteBuffer, label: String): Boolean {
        close()
        val options = Interpreter.Options().apply {
            setNumThreads(2) // Thermal-safe budget for mid-range SoCs (e.g. Dimensity 6300)
        }
        val interp = Interpreter(modelBuffer, options)
        val inTensor = interp.getInputTensor(0)
        val outTensor = interp.getOutputTensor(0)

        // Strict stereo audio-restoration tensor contract verification
        val contractFrames = validateStereoAudioContract(
            inShape = inTensor.shape(),
            outShape = outTensor.shape(),
            inType = inTensor.dataType(),
            outType = outTensor.dataType()
        )
        if (contractFrames == null) {
            interp.close()
            return false
        }

        val totalFloats = contractFrames * 2
        interpreter = interp
        loadedModelName = label
        modelChunkFrames = contractFrames
        expectedChunkFloats = totalFloats
        inputBuffer = FloatArray(totalFloats)
        outputBuffer = FloatArray(totalFloats)
        isModelLoaded = true
        MusifyNeuralCore.registerModelRuntime(this)
        return true
    }

    /**
     * Validates that the loaded `.tflite` model accepts and outputs stereo FLOAT32 PCM chunks.
     * Accepted shapes: `[1, frames, 2]`, `[frames, 2]`, or `[1, 2, frames]` with `frames in 128..8192`.
     */
    internal fun validateStereoAudioContract(
        inShape: IntArray,
        outShape: IntArray,
        inType: DataType,
        outType: DataType
    ): Int? {
        if (inType != DataType.FLOAT32 || outType != DataType.FLOAT32) return null
        if (!inShape.contentEquals(outShape)) return null
        val frames = when {
            inShape.size == 2 && inShape[1] == 2 -> inShape[0]
            inShape.size == 3 && inShape[0] == 1 && inShape[2] == 2 -> inShape[1]
            inShape.size == 3 && inShape[0] == 1 && inShape[1] == 2 -> inShape[2]
            else -> return null
        }
        return if (frames in MIN_CHUNK_FRAMES..MAX_CHUNK_FRAMES) frames else null
    }

    override fun processBlock(interleavedPcm: FloatArray, frameCount: Int, sampleRate: Int) {
        val interp = interpreter ?: return
        if (!isModelLoaded || expectedChunkFloats <= 0) return

        val startNs = System.nanoTime()
        val n = minOf(interleavedPcm.size, expectedChunkFloats)
        System.arraycopy(interleavedPcm, 0, inputBuffer, 0, n)
        if (n < expectedChunkFloats) {
            inputBuffer.fill(0f, n, expectedChunkFloats)
        }

        runCatching {
            interp.run(inputBuffer, outputBuffer)
            var valid = true
            for (i in 0 until n) {
                val v = outputBuffer[i]
                if (v.isNaN() || v.isInfinite() || kotlin.math.abs(v) > 2.0f) {
                    valid = false
                    break
                }
            }
            if (valid) {
                System.arraycopy(outputBuffer, 0, interleavedPcm, 0, n)
                validatedInferences++
            }
        }
        lastInferenceTimeUs = (System.nanoTime() - startNs) / 1000L
    }

    fun close() {
        isModelLoaded = false
        runCatching { interpreter?.close() }
        interpreter = null
        loadedModelName = ""
        expectedChunkFloats = 0
        validatedInferences = 0L
        MusifyNeuralCore.registerModelRuntime(null)
    }

    companion object {
        const val DEFAULT_ASSET_MODEL_PATH = "models/musify_restorer.tflite"
        const val DEFAULT_CHUNK_FRAMES = 1024
        const val MIN_CHUNK_FRAMES = 128
        const val MAX_CHUNK_FRAMES = 8192
    }
}
