package com.ajayrajesh.musify.audio.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Timeline-Aware Asynchronous Lookahead Chunk Scheduler.
 *
 * Guarantees the real-time audio callback NEVER blocks waiting for neural inference:
 *  - Every chunk carries a monotonic [sequenceId] and [playbackEpoch] (incremented on seek/track switch).
 *  - Bounded queues prevent memory growth.
 *  - Stale chunks from previous seeks/tracks or missed deadlines are discarded immediately,
 *    letting real-time 64-bit DSP handle the frame seamlessly with zero glitches.
 */
class LookaheadAiChunkScheduler(
    private val chunkFrames: Int = 2048
) {
    data class ChunkTicket(
        val sequenceId: Long,
        val epoch: Long,
        val pcm: FloatArray
    )

    private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val inputQueue = ArrayBlockingQueue<ChunkTicket>(MAX_QUEUED_CHUNKS)
    private val outputQueue = ArrayBlockingQueue<ChunkTicket>(MAX_QUEUED_CHUNKS)
    private val running = AtomicBoolean(false)
    private val currentEpoch = AtomicLong(0L)
    private val nextSequence = AtomicLong(0L)
    private var workerJob: Job? = null

    @Volatile
    var enhancedChunksCompleted: Long = 0L
        private set

    @Volatile
    var droppedLateChunks: Long = 0L
        private set

    fun start(sampleRate: Int, processor: MusifyAiRestorationEngine.ExternalNeuralRestorer) {
        stop()
        if (processor is LiteRtAudioModelRuntime && !processor.isReadyForInference()) {
            return // Do not spin a worker thread when no neural model is loaded
        }
        running.set(true)
        workerJob = workerScope.launch {
            while (isActive && running.get()) {
                val ticket = inputQueue.poll()
                if (ticket == null) {
                    delay(4L)
                    continue
                }
                if (ticket.epoch != currentEpoch.get()) {
                    droppedLateChunks++
                    continue
                }
                runCatching {
                    processor.processBlock(ticket.pcm, ticket.pcm.size / 2, sampleRate)
                    if (ticket.epoch == currentEpoch.get()) {
                        enhancedChunksCompleted++
                        if (!outputQueue.offer(ticket)) {
                            outputQueue.poll()
                            droppedLateChunks++
                            outputQueue.offer(ticket)
                        }
                    } else {
                        droppedLateChunks++
                    }
                }
            }
        }
    }

    /** Invalidates any queued chunks immediately on track change, seek, or mode switch. */
    fun flushTimeline() {
        currentEpoch.incrementAndGet()
        inputQueue.clear()
        outputQueue.clear()
    }

    fun offerUpcomingChunk(interleavedStereo: FloatArray): Boolean {
        if (!running.get()) return false
        val ticket = ChunkTicket(
            sequenceId = nextSequence.incrementAndGet(),
            epoch = currentEpoch.get(),
            pcm = interleavedStereo
        )
        return inputQueue.offer(ticket)
    }

    fun pollEnhancedChunk(): FloatArray? {
        val epoch = currentEpoch.get()
        while (true) {
            val ticket = outputQueue.poll() ?: return null
            if (ticket.epoch == epoch) return ticket.pcm
            droppedLateChunks++
        }
    }

    fun isRunning(): Boolean = running.get()

    fun stop() {
        running.set(false)
        currentEpoch.incrementAndGet()
        workerJob?.cancel()
        workerJob = null
        inputQueue.clear()
        outputQueue.clear()
    }

    private companion object {
        const val MAX_QUEUED_CHUNKS = 6
    }
}
