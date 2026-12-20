package com.ajayrajesh.musify.audio.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Timeline-Aware Asynchronous Lookahead Chunk Scheduler with Ownership-Safe Buffer Pool.
 *
 * Guarantees the real-time audio callback NEVER blocks waiting for neural inference AND
 * never overwrites a buffer that the background worker is still reading or writing:
 *  - [offerUpcomingChunkCopy] acquires a dedicated buffer from [freePool], copies PCM into it,
 *    and transfers ownership to [inputQueue].
 *  - Worker processes the owned buffer and moves it to [outputQueue] (or back to [freePool] if stale).
 *  - Consumer blends [pollEnhancedChunk] and returns ownership via [recycleChunk].
 */
class LookaheadAiChunkScheduler(
    private val defaultChunkFrames: Int = 1024
) {
    data class ChunkTicket(
        val sequenceId: Long,
        val epoch: Long,
        val submittedAtNs: Long,
        val deadlineNs: Long,
        val pcm: FloatArray
    )

    private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inputQueue = ArrayBlockingQueue<ChunkTicket>(MAX_QUEUED_CHUNKS)
    private val outputQueue = ArrayBlockingQueue<ChunkTicket>(MAX_QUEUED_CHUNKS)
    private val freePool = ArrayBlockingQueue<FloatArray>(BUFFER_POOL_SIZE)
    private val running = AtomicBoolean(false)
    private val currentEpoch = AtomicLong(0L)
    private val nextSequence = AtomicLong(0L)
    private var workerJob: Job? = null

    @Volatile
    private var expectedFloatSize: Int = defaultChunkFrames * 2

    @Volatile
    var enhancedChunksCompleted: Long = 0L
        private set

    @Volatile
    var droppedLateChunks: Long = 0L
        private set

    @Volatile
    var inferenceErrors: Long = 0L
        private set

    /** Chunks whose inference completed after their playback budget expired. */
    @Volatile
    var missedDeadlines: Long = 0L
        private set

    @Volatile
    var lastInferenceTimeUs: Long = 0L
        private set

    @Volatile
    var maxInferenceTimeUs: Long = 0L
        private set

    @Volatile
    private var chunkDeadlineNs: Long = 0L

    init {
        refillPool(defaultChunkFrames * 2)
    }

    private fun refillPool(floatSize: Int) {
        expectedFloatSize = floatSize.coerceAtLeast(256)
        freePool.clear()
        for (i in 0 until BUFFER_POOL_SIZE) {
            freePool.offer(FloatArray(expectedFloatSize))
        }
    }

    fun start(
        sampleRate: Int,
        processor: MusifyAiRestorationEngine.ExternalNeuralRestorer,
        chunkFloatSize: Int = expectedFloatSize
    ) {
        stop()
        if (processor is LiteRtAudioModelRuntime && !processor.isReadyForInference()) {
            return
        }
        refillPool(chunkFloatSize)
        val frames = (expectedFloatSize / 2).coerceAtLeast(1)
        val chunkDurationNs = ((frames.toDouble() / sampleRate.coerceAtLeast(ENGINE_MIN_SAMPLE_RATE)) * 1_000_000_000.0).toLong()
        // Allow 2x chunk duration (min 40 ms) so OS/CI thread-wakeup jitter never falsely drops
        // fast chunks, while genuinely slow/stalled inference still gets discarded cleanly.
        chunkDeadlineNs = (chunkDurationNs * 2L).coerceAtLeast(MIN_DEADLINE_NS)
        running.set(true)
        workerJob = workerScope.launch {
            while (isActive && running.get()) {
                val ticket = try {
                    inputQueue.poll(25L, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                } ?: continue
                if (ticket.epoch != currentEpoch.get()) {
                    droppedLateChunks++
                    recycleChunk(ticket.pcm)
                    continue
                }
                val inferenceStartNs = System.nanoTime()
                val ok = runCatching {
                    processor.processBlock(ticket.pcm, ticket.pcm.size / 2, sampleRate)
                    true
                }.getOrDefault(false)
                val inferenceUs = (System.nanoTime() - inferenceStartNs) / 1_000L
                lastInferenceTimeUs = inferenceUs
                if (inferenceUs > maxInferenceTimeUs) maxInferenceTimeUs = inferenceUs

                if (!ok) {
                    inferenceErrors++
                    recycleChunk(ticket.pcm)
                    continue
                }

                if (ticket.epoch == currentEpoch.get() && System.nanoTime() <= ticket.deadlineNs) {
                    enhancedChunksCompleted++
                    if (!outputQueue.offer(ticket)) {
                        val dropped = outputQueue.poll()
                        if (dropped != null) {
                            droppedLateChunks++
                            recycleChunk(dropped.pcm)
                        }
                        if (!outputQueue.offer(ticket)) {
                            droppedLateChunks++
                            recycleChunk(ticket.pcm)
                        }
                    }
                } else {
                    if (ticket.epoch == currentEpoch.get()) missedDeadlines++
                    droppedLateChunks++
                    recycleChunk(ticket.pcm)
                }
            }
        }
    }

    /** Invalidates any queued chunks immediately on track change, seek, or mode switch. */
    fun flushTimeline() {
        currentEpoch.incrementAndGet()
        while (true) {
            val t = inputQueue.poll() ?: break
            recycleChunk(t.pcm)
        }
        while (true) {
            val t = outputQueue.poll() ?: break
            recycleChunk(t.pcm)
        }
    }

    /**
     * Transfers a copy of [interleavedStereo] into an exclusively owned pool buffer.
     * Returns `false` without blocking if queues/pool are saturated.
     */
    fun offerUpcomingChunkCopy(interleavedStereo: FloatArray): Boolean {
        if (!running.get() || interleavedStereo.size != expectedFloatSize) return false
        val owned = freePool.poll() ?: run {
            droppedLateChunks++
            return false
        }
        System.arraycopy(interleavedStereo, 0, owned, 0, expectedFloatSize)
        val submittedAt = System.nanoTime()
        val ticket = ChunkTicket(
            sequenceId = nextSequence.incrementAndGet(),
            epoch = currentEpoch.get(),
            submittedAtNs = submittedAt,
            deadlineNs = submittedAt + chunkDeadlineNs,
            pcm = owned
        )
        val queued = inputQueue.offer(ticket)
        if (!queued) {
            recycleChunk(owned)
            droppedLateChunks++
        }
        return queued
    }

    /** Backward-compatible overload that copies into the owned pool safely. */
    fun offerUpcomingChunk(interleavedStereo: FloatArray): Boolean =
        offerUpcomingChunkCopy(interleavedStereo)

    /** Returns an enhanced chunk owned by the caller; call [recycleChunk] once finished. */
    fun pollEnhancedChunk(): FloatArray? {
        val epoch = currentEpoch.get()
        while (true) {
            val ticket = outputQueue.poll() ?: return null
            // The deadline is enforced where inference COMPLETES (worker thread). Re-checking it here would
            // discard finished chunks whenever the reader polls at ~one chunk-duration after submission,
            // which is exactly the steady-state cadence.
            if (ticket.epoch == epoch) return ticket.pcm
            droppedLateChunks++
            recycleChunk(ticket.pcm)
        }
    }

    fun recycleChunk(buffer: FloatArray?) {
        if (buffer != null && buffer.size == expectedFloatSize) {
            freePool.offer(buffer)
        }
    }

    fun freePoolSize(): Int = freePool.size

    fun isRunning(): Boolean = running.get()

    fun stop() {
        running.set(false)
        currentEpoch.incrementAndGet()
        workerJob?.cancel()
        workerJob = null
        flushTimeline()
    }

    companion object {
        const val MAX_QUEUED_CHUNKS = 6
        const val BUFFER_POOL_SIZE = MAX_QUEUED_CHUNKS + 4 // Guaranteed >= queue depth + active reader/writer
        private const val MIN_DEADLINE_NS = 40_000_000L // 40 ms minimum lookahead slack
    }
}
