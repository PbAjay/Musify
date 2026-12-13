package com.ajayrajesh.musify.audio.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Asynchronous Lookahead AI Chunk Scheduler ("Enhance Ahead While Playing").
 *
 * Keeps song startup instantaneous (<0.3s) while allowing heavy AI restoration chunks
 * (such as FlashSR ONNX bandwidth extension or multi-band spectral repair) to process
 * upcoming audio frames on a background thread ahead of the playback cursor.
 *
 * Uses a bounded ring queue with zero blocking on the audio callback thread: if a lookahead
 * chunk is ready, it is blended seamlessly; if still warming up on sample 0, the real-time
 * 64-bit engine handles the frame immediately with zero stutter.
 */
class LookaheadAiChunkScheduler(
    private val chunkFrames: Int = 2048
) {
    private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val inputQueue = ArrayBlockingQueue<FloatArray>(MAX_QUEUED_CHUNKS)
    private val outputQueue = ArrayBlockingQueue<FloatArray>(MAX_QUEUED_CHUNKS)
    private val running = AtomicBoolean(false)
    private var workerJob: Job? = null

    @Volatile
    var enhancedChunksCompleted: Long = 0L
        private set

    fun start(sampleRate: Int, processor: MusifyAiRestorationEngine.ExternalNeuralRestorer) {
        stop()
        running.set(true)
        workerJob = workerScope.launch {
            while (isActive && running.get()) {
                val chunk = inputQueue.poll()
                if (chunk == null) {
                    kotlinx.coroutines.delay(4L)
                    continue
                }
                runCatching {
                    processor.processBlock(chunk, chunk.size / 2, sampleRate)
                    enhancedChunksCompleted++
                    if (!outputQueue.offer(chunk)) {
                        outputQueue.poll()
                        outputQueue.offer(chunk)
                    }
                }
            }
        }
    }

    /** Non-blocking submit of upcoming decoded stereo PCM chunk. */
    fun offerUpcomingChunk(interleavedStereo: FloatArray): Boolean {
        if (!running.get()) return false
        return inputQueue.offer(interleavedStereo)
    }

    /** Non-blocking poll of an already-enhanced chunk for playback. */
    fun pollEnhancedChunk(): FloatArray? = outputQueue.poll()

    fun stop() {
        running.set(false)
        workerJob?.cancel()
        workerJob = null
        inputQueue.clear()
        outputQueue.clear()
    }

    private companion object {
        const val MAX_QUEUED_CHUNKS = 8
    }
}
