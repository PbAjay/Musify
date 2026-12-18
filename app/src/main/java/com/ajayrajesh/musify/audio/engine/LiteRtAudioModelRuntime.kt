package com.ajayrajesh.musify.audio.engine

import android.content.Context
import com.ajayrajesh.musify.audio.core.MusifyNeuralCore
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs

/**
 * Thread-safe On-Device LiteRT (TensorFlow Lite) Audio Model Runtime.
 *
 * - Strictly validates FLOAT32 dtype, matching input/output shapes, and stereo channel layout:
 *     `[frames, 2]` (INTERLEAVED_2D), `[1, frames, 2]` (INTERLEAVED_3D), or
 *     `[1, 2, frames]` (PLANAR_3D) with `frames in 128..8192`.
 * - Uses direct native-order [ByteBuffer] tensors (safe for 2D and 3D graphs in LiteRT 1.0.1)
 *   and properly de-interleaves/re-interleaves planar stereo `[1, 2, frames]`.
 * - Guarded by [runtimeLock] so concurrent callers (`LookaheadAiChunkScheduler`,
 *   `AudioModelManager`, `ReconstructionJobManager`) never race against `close()`/`loadModelFile()`.
 * - Honest reporting: loading a model NEVER marks playback as `NEURAL_AND_DSP` by itself;
 *   `MusifyNeuralCore` only upgrades status after live chunks are validated and blended.
 */
class LiteRtAudioModelRuntime :
    MusifyNeuralCore.OnDeviceModelRuntime,
    MusifyAiRestorationEngine.ExternalNeuralRestorer {

    enum class TensorLayout {
        UNKNOWN,
        INTERLEAVED_2D, // [frames, 2]
        INTERLEAVED_3D, // [1, frames, 2]
        PLANAR_3D       // [1, 2, frames]
    }

    data class TensorContract(
        val frames: Int,
        val layout: TensorLayout,
        val shape: IntArray
    )

    private val runtimeLock = Any()
    private var interpreter: Interpreter? = null
    private var loadedModelName: String = ""
    private var expectedChunkFloats: Int = 0
    private var inputByteBuffer: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    private var outputByteBuffer: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    private var scratchOutput: FloatArray = FloatArray(0)

    @Volatile
    var activeLayout: TensorLayout = TensorLayout.UNKNOWN
        private set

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

    @Volatile
    var inferenceFailures: Long = 0L
        private set

    override fun runtimeLabel(): String =
        if (isModelLoaded) {
            "LiteRT ($loadedModelName • ${modelChunkFrames}f • ${activeLayout.name})"
        } else {
            "Adaptive DSP Engine (LiteRT Ready)"
        }

    override fun isReadyForInference(): Boolean = synchronized(runtimeLock) {
        isModelLoaded && interpreter != null && expectedChunkFloats > 0
    }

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

    private fun initInterpreter(modelBuffer: MappedByteBuffer, label: String): Boolean = synchronized(runtimeLock) {
        closeUnlocked()
        val options = Interpreter.Options().apply {
            setNumThreads(2) // Thermal-safe budget for mid-range mobile SoCs (e.g. Dimensity 6300)
        }
        val interp = Interpreter(modelBuffer, options)
        val inTensor = interp.getInputTensor(0)
        val outTensor = interp.getOutputTensor(0)

        val contract = detectTensorContract(
            inShape = inTensor.shape(),
            outShape = outTensor.shape(),
            inType = inTensor.dataType(),
            outType = outTensor.dataType()
        )
        if (contract == null) {
            runCatching { interp.close() }
            return false
        }

        val totalFloats = contract.frames * 2
        val totalBytes = totalFloats * 4
        if (inTensor.numBytes() != totalBytes || outTensor.numBytes() != totalBytes) {
            runCatching { interp.close() }
            return false
        }

        interpreter = interp
        loadedModelName = label
        modelChunkFrames = contract.frames
        activeLayout = contract.layout
        expectedChunkFloats = totalFloats
        inputByteBuffer = ByteBuffer.allocateDirect(totalBytes).order(ByteOrder.nativeOrder())
        outputByteBuffer = ByteBuffer.allocateDirect(totalBytes).order(ByteOrder.nativeOrder())
        scratchOutput = FloatArray(totalFloats)
        isModelLoaded = true
        MusifyNeuralCore.registerModelRuntime(this)
        return true
    }

    /**
     * Validates that the `.tflite` model accepts and emits stereo FLOAT32 PCM chunks and
     * determines whether channels are interleaved or planar.
     */
    internal fun detectTensorContract(
        inShape: IntArray,
        outShape: IntArray,
        inType: DataType,
        outType: DataType
    ): TensorContract? {
        if (inType != DataType.FLOAT32 || outType != DataType.FLOAT32) return null
        if (!inShape.contentEquals(outShape)) return null
        val (frames, layout) = when {
            inShape.size == 2 && inShape[1] == 2 -> inShape[0] to TensorLayout.INTERLEAVED_2D
            inShape.size == 3 && inShape[0] == 1 && inShape[2] == 2 -> inShape[1] to TensorLayout.INTERLEAVED_3D
            inShape.size == 3 && inShape[0] == 1 && inShape[1] == 2 -> inShape[2] to TensorLayout.PLANAR_3D
            else -> return null
        }
        if (frames !in MIN_CHUNK_FRAMES..MAX_CHUNK_FRAMES) return null
        return TensorContract(frames = frames, layout = layout, shape = inShape.copyOf())
    }

    /** Backward-compatible helper used by existing unit tests. */
    internal fun validateStereoAudioContract(
        inShape: IntArray,
        outShape: IntArray,
        inType: DataType,
        outType: DataType
    ): Int? = detectTensorContract(inShape, outShape, inType, outType)?.frames

    override fun processBlock(interleavedPcm: FloatArray, frameCount: Int, sampleRate: Int) = synchronized(runtimeLock) {
        val interp = interpreter ?: return
        if (!isModelLoaded || expectedChunkFloats <= 0) return
        val totalFrames = modelChunkFrames
        val layout = activeLayout
        val copyFrames = minOf(frameCount, interleavedPcm.size / 2, totalFrames)
        if (copyFrames <= 0) return

        val startNs = System.nanoTime()
        inputByteBuffer.clear()
        val inFloat = inputByteBuffer.asFloatBuffer()
        packInputPcm(interleavedPcm, copyFrames, totalFrames, layout, inFloat)
        inputByteBuffer.rewind()
        outputByteBuffer.clear()

        val ok = runCatching {
            interp.run(inputByteBuffer, outputByteBuffer)
            true
        }.getOrDefault(false)

        if (!ok) {
            inferenceFailures++
            lastInferenceTimeUs = (System.nanoTime() - startNs) / 1000L
            return
        }

        outputByteBuffer.rewind()
        val outFloat = outputByteBuffer.asFloatBuffer()
        val unpackedOk = unpackOutputPcm(outFloat, scratchOutput, copyFrames, totalFrames, layout)
        if (unpackedOk) {
            System.arraycopy(scratchOutput, 0, interleavedPcm, 0, copyFrames * 2)
            validatedInferences++
        } else {
            inferenceFailures++
        }
        lastInferenceTimeUs = (System.nanoTime() - startNs) / 1000L
    }

    /** Pure-Kotlin packing helper (interleaved stereo -> interleaved or planar tensor). */
    internal fun packInputPcm(
        interleavedSrc: FloatArray,
        copyFrames: Int,
        modelFrames: Int,
        layout: TensorLayout,
        dst: java.nio.FloatBuffer
    ) {
        dst.clear()
        when (layout) {
            TensorLayout.PLANAR_3D -> {
                // Channel 0 (Left)
                for (i in 0 until modelFrames) {
                    dst.put(if (i < copyFrames) interleavedSrc[i * 2] else 0f)
                }
                // Channel 1 (Right)
                for (i in 0 until modelFrames) {
                    dst.put(if (i < copyFrames) interleavedSrc[i * 2 + 1] else 0f)
                }
            }
            else -> {
                for (i in 0 until modelFrames) {
                    if (i < copyFrames) {
                        dst.put(interleavedSrc[i * 2])
                        dst.put(interleavedSrc[i * 2 + 1])
                    } else {
                        dst.put(0f)
                        dst.put(0f)
                    }
                }
            }
        }
        dst.flip()
    }

    /** Pure-Kotlin unpacking helper (validates finite bounds and converts planar -> interleaved). */
    internal fun unpackOutputPcm(
        src: java.nio.FloatBuffer,
        interleavedDst: FloatArray,
        copyFrames: Int,
        modelFrames: Int,
        layout: TensorLayout
    ): Boolean {
        val needed = copyFrames * 2
        if (interleavedDst.size < needed || src.remaining() < modelFrames * 2) return false
        when (layout) {
            TensorLayout.PLANAR_3D -> {
                for (i in 0 until copyFrames) {
                    val l = src.get(i)
                    val r = src.get(modelFrames + i)
                    if (!isValidSample(l) || !isValidSample(r)) return false
                    interleavedDst[i * 2] = l
                    interleavedDst[i * 2 + 1] = r
                }
            }
            else -> {
                for (i in 0 until needed) {
                    val v = src.get(i)
                    if (!isValidSample(v)) return false
                    interleavedDst[i] = v
                }
            }
        }
        return true
    }

    private fun isValidSample(v: Float): Boolean = !v.isNaN() && !v.isInfinite() && abs(v) <= 2.0f

    fun close() = synchronized(runtimeLock) {
        closeUnlocked()
    }

    private fun closeUnlocked() {
        isModelLoaded = false
        runCatching { interpreter?.close() }
        interpreter = null
        loadedModelName = ""
        activeLayout = TensorLayout.UNKNOWN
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
