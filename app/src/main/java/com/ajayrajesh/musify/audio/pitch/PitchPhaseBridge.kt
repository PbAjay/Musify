package com.ajayrajesh.musify.audio.pitch

import com.ajayrajesh.musify.ai.AudioVibeVector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unified Coordinator bridging the Basic Pitch Note Engine across all four Musify v1.6.0 phases:
 *
 * - **Phase 1 (Zero-Silence Stability):** Strictly consumer-gated & `isFinite()`-guarded so it
 *   never interferes with `MusifyDspProcessor` output or causes audio glitches.
 * - **Phase 2 (Studio DSP v2):** Consumes mono PCM snapshots without allocations on the audio thread
 *   and shares tonal chroma safely alongside `LiveSpectrumAnalyzer`.
 * - **Phase 3 (Obsidian Glass 2.0 UI):** Publishes [snapshot] for `LivePitchGuideOverlay` inside
 *   `NowPlayingSheet` / `AudiophileMinimalDeck`.
 * - **Phase 4 (Vibe Radio & Wrapped):** Exposes accumulated 12-bin chroma, detected musical key,
 *   and brightness metrics to enrich `AudioVibeVector` and listening insights.
 */
object PitchPhaseBridge {

    private val consumerCount = AtomicInteger(0)
    private val _snapshot = MutableStateFlow(LivePitchSnapshot())
    val snapshot: StateFlow<LivePitchSnapshot> = _snapshot.asStateFlow()

    private val chromaAccumulator = FloatArray(12)
    private var lastAnalyzedNotes: List<DetectedNoteEvent> = emptyList()

    val hasConsumers: Boolean
        get() = consumerCount.get() > 0

    fun registerConsumer() {
        consumerCount.incrementAndGet()
    }

    fun unregisterConsumer() {
        while (true) {
            val cur = consumerCount.get()
            if (cur <= 0) return
            if (consumerCount.compareAndSet(cur, cur - 1)) {
                if (cur - 1 == 0) {
                    reset()
                }
                return
            }
        }
    }

    /** Safe non-throwing hook called from audio analysis when at least one UI consumer is active. */
    fun observeMonoFrame(monoSamples: FloatArray, sampleRateHz: Int) {
        if (!hasConsumers || monoSamples.isEmpty()) return
        val (freq, conf) = FastPitchTracker.estimateFundamentalHz(monoSamples, sampleRateHz)
        if (freq <= 0f || conf < 0.55f) return

        val midi = BasicPitchConstants.freqHzToMidi(freq.toDouble())
        if (midi !in 0..127) return

        val pc = midi % 12
        for (i in 0 until 12) {
            chromaAccumulator[i] *= 0.96f
        }
        chromaAccumulator[pc] = (chromaAccumulator[pc] + conf * 0.45f).coerceIn(0f, 4f)
        val key = BasicPitchNoteDecoder.estimateMusicalKey(chromaAccumulator)

        _snapshot.value = LivePitchSnapshot(
            dominantMidi = midi,
            dominantNoteName = BasicPitchConstants.midiToNoteName(midi),
            dominantFreqHz = freq,
            confidence = conf,
            detectedKey = key,
            activeNotes = listOf(midi),
            chroma12 = chromaAccumulator.copyOf()
        )
    }

    /** Updates the bridge with full polyphonic note events decoded by LiteRT (`nmp.tflite`). */
    fun publishDecodedNotes(events: List<DetectedNoteEvent>) {
        lastAnalyzedNotes = events
        val chroma = FloatArray(12)
        for (ev in events) {
            if (ev.midiNote !in 0..127 || !ev.velocity.isFinite()) continue
            val durSec = ((ev.endMs - ev.startMs).coerceAtLeast(1L)) / 1000f
            chroma[ev.midiNote % 12] += durSec * ev.velocity
        }
        val key = BasicPitchNoteDecoder.estimateMusicalKey(chroma)
        val top = events.maxByOrNull { it.velocity }
        _snapshot.value = LivePitchSnapshot(
            dominantMidi = top?.midiNote ?: -1,
            dominantNoteName = top?.noteName ?: "—",
            dominantFreqHz = top?.let { BasicPitchConstants.midiToFreqHz(it.midiNote).toFloat() } ?: 0f,
            confidence = top?.velocity ?: 0f,
            detectedKey = key,
            activeNotes = events.takeLast(8).map { it.midiNote }.distinct(),
            chroma12 = chroma
        )
    }

    /** Builds a normalized [AudioVibeVector] brightness/vocal hint for Phase 4 Vibe Radio. */
    fun enrichVibeVector(base: AudioVibeVector): AudioVibeVector {
        val snap = _snapshot.value
        if (snap.dominantMidi !in 21..108) return base
        val pitchBrightness = ((snap.dominantMidi - 21f) / 87f).coerceIn(0f, 1f)
        return base.copy(
            brightness = (base.brightness * 0.7f + pitchBrightness * 0.3f).coerceIn(0f, 1f)
        )
    }

    fun recentNotes(): List<DetectedNoteEvent> = lastAnalyzedNotes

    fun reset() {
        chromaAccumulator.fill(0f)
        lastAnalyzedNotes = emptyList()
        _snapshot.value = LivePitchSnapshot()
    }
}
