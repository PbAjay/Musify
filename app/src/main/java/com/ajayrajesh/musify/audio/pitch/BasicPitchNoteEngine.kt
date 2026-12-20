package com.ajayrajesh.musify.audio.pitch

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Clean-room Kotlin Polyphonic Pitch & Note-Event Engine for Musify v1.6.0.
 *
 * Uses the standard 88-key piano annotation layout (22,050 Hz mono, 256-sample hop,
 * A0 = 27.5 Hz, 88 note bins, 264 contour bins at 3 bins/semitone).
 * Works both with decoded LiteRT onset/frame/contour tensors and via a lightweight
 * pure-Kotlin pitch tracker when no model asset is bundled.
 */
data class DetectedNoteEvent(
    val midiNote: Int,
    val noteName: String,
    val startMs: Long,
    val endMs: Long,
    val velocity: Float,
    val pitchBendCents: Float = 0f
)

data class LivePitchSnapshot(
    val dominantMidi: Int = -1,
    val dominantNoteName: String = "—",
    val dominantFreqHz: Float = 0f,
    val confidence: Float = 0f,
    val detectedKey: String = "—",
    val activeNotes: List<Int> = emptyList(),
    val chroma12: FloatArray = FloatArray(12)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LivePitchSnapshot) return false
        return dominantMidi == other.dominantMidi &&
            dominantNoteName == other.dominantNoteName &&
            confidence == other.confidence &&
            detectedKey == other.detectedKey &&
            activeNotes == other.activeNotes &&
            chroma12.contentEquals(other.chroma12)
    }

    override fun hashCode(): Int {
        var r = dominantMidi
        r = 31 * r + dominantNoteName.hashCode()
        r = 31 * r + detectedKey.hashCode()
        r = 31 * r + chroma12.contentHashCode()
        return r
    }
}

object BasicPitchConstants {
    const val SAMPLE_RATE_HZ = 22_050
    const val FFT_HOP = 256
    const val WINDOW_SECONDS = 2
    const val AUDIO_N_SAMPLES = SAMPLE_RATE_HZ * WINDOW_SECONDS - FFT_HOP // 43,844
    const val ANNOTATIONS_FPS = SAMPLE_RATE_HZ / FFT_HOP // 86 fps
    const val ANNOT_N_FRAMES = ANNOTATIONS_FPS * WINDOW_SECONDS // 172 frames
    const val BASE_FREQ_HZ = 27.5 // A0
    const val N_SEMITONES = 88
    const val CONTOURS_BINS_PER_SEMITONE = 3
    const val N_FREQ_BINS_NOTES = N_SEMITONES
    const val N_FREQ_BINS_CONTOURS = N_SEMITONES * CONTOURS_BINS_PER_SEMITONE // 264
    const val MIDI_OFFSET = 21 // A0

    val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    fun midiToNoteName(midi: Int): String {
        if (midi !in 0..127) return "—"
        val name = NOTE_NAMES[midi % 12]
        val octave = (midi / 12) - 1
        return "$name$octave"
    }

    fun midiToFreqHz(midi: Int): Double =
        440.0 * 2.0.pow((midi - 69).toDouble() / 12.0)

    fun freqHzToMidi(freqHz: Double): Int {
        if (!freqHz.isFinite() || freqHz <= 20.0) return -1
        return (69.0 + 12.0 * log2(freqHz / 440.0)).roundToInt().coerceIn(0, 127)
    }

    fun noteIndexToFreqHz(noteIdx: Int): Double =
        BASE_FREQ_HZ * 2.0.pow(noteIdx.toDouble() / 12.0)
}

object BasicPitchNoteDecoder {

    // Krumhansl-Schmuckler tonal key profiles (C major / C minor rotated across 12 keys)
    private val MAJOR_PROFILE = doubleArrayOf(
        6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88
    )
    private val MINOR_PROFILE = doubleArrayOf(
        6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17
    )

    /**
     * Decodes `[numFrames][88]` onset and frame activation matrices (and optional `[numFrames][264]`
     * contour matrix) into clean [DetectedNoteEvent] instances.
     */
    fun decodeNotes(
        onsets: Array<FloatArray>,
        frames: Array<FloatArray>,
        contours: Array<FloatArray>? = null,
        onsetThreshold: Float = 0.50f,
        frameThreshold: Float = 0.30f,
        minNoteLenFrames: Int = 11,
        fps: Double = BasicPitchConstants.ANNOTATIONS_FPS.toDouble()
    ): List<DetectedNoteEvent> {
        val nFrames = min(onsets.size, frames.size)
        if (nFrames == 0 || fps <= 0.0) return emptyList()
        val msPerFrame = 1_000.0 / fps
        val events = ArrayList<DetectedNoteEvent>()

        for (noteIdx in 0 until BasicPitchConstants.N_FREQ_BINS_NOTES) {
            var t = 0
            while (t < nFrames) {
                val onsetVal = onsets[t].getOrElse(noteIdx) { 0f }
                val isPeak = onsetVal.isFinite() && onsetVal >= onsetThreshold &&
                    (t == 0 || onsetVal >= onsets[t - 1].getOrElse(noteIdx) { 0f }) &&
                    (t == nFrames - 1 || onsetVal >= onsets[t + 1].getOrElse(noteIdx) { 0f })

                if (!isPeak) {
                    t++
                    continue
                }

                var endT = t + 1
                var peakFrameVal = frames[t].getOrElse(noteIdx) { onsetVal }.takeIf { it.isFinite() } ?: 0f
                while (endT < nFrames) {
                    val fv = frames[endT].getOrElse(noteIdx) { 0f }
                    if (!fv.isFinite() || fv < frameThreshold) break
                    if (fv > peakFrameVal) peakFrameVal = fv
                    endT++
                }

                val lenFrames = endT - t
                if (lenFrames >= minNoteLenFrames) {
                    val midi = noteIdx + BasicPitchConstants.MIDI_OFFSET
                    val bendCents = if (contours != null) {
                        estimatePitchBendCents(contours, t, endT, noteIdx)
                    } else {
                        0f
                    }
                    events.add(
                        DetectedNoteEvent(
                            midiNote = midi,
                            noteName = BasicPitchConstants.midiToNoteName(midi),
                            startMs = (t * msPerFrame).toLong(),
                            endMs = (endT * msPerFrame).toLong(),
                            velocity = ((onsetVal + peakFrameVal) * 0.5f).coerceIn(0.05f, 1f),
                            pitchBendCents = bendCents
                        )
                    )
                }
                t = max(endT, t + 1)
            }
        }
        return events.sortedBy { it.startMs }
    }

    /** Estimates average pitch-bend deviation in cents (`-33..+33`) from contour sub-bins. */
    private fun estimatePitchBendCents(
        contours: Array<FloatArray>,
        startFrame: Int,
        endFrame: Int,
        noteIdx: Int
    ): Float {
        val centerBin = noteIdx * BasicPitchConstants.CONTOURS_BINS_PER_SEMITONE + 1
        var weightedSum = 0.0
        var totalWeight = 0.0
        for (t in startFrame until min(endFrame, contours.size)) {
            val row = contours[t]
            if (centerBin + 1 >= row.size) continue
            val low = row[centerBin - 1].toDouble().takeIf { it.isFinite() } ?: 0.0
            val mid = row[centerBin].toDouble().takeIf { it.isFinite() } ?: 0.0
            val high = row[centerBin + 1].toDouble().takeIf { it.isFinite() } ?: 0.0
            val w = low + mid + high
            if (w > 1e-4) {
                weightedSum += (high - low) * 33.333
                totalWeight += w
            }
        }
        if (totalWeight <= 1e-4) return 0f
        return (weightedSum / totalWeight).toFloat().coerceIn(-50f, 50f)
    }

    /**
     * Estimates musical key (e.g. `"C Major"`, `"A Minor"`) from a 12-bin pitch-class chroma
     * vector using Pearson correlation against Krumhansl-Schmuckler profiles.
     */
    fun estimateMusicalKey(chroma12: FloatArray): String {
        if (chroma12.size != 12) return "—"
        val total = chroma12.sumOf { if (it.isFinite() && it > 0f) it.toDouble() else 0.0 }
        if (total <= 1e-6) return "—"

        var bestName = "—"
        var bestCorr = Double.NEGATIVE_INFINITY
        for (root in 0 until 12) {
            val majCorr = pearsonShifted(chroma12, MAJOR_PROFILE, root)
            if (majCorr > bestCorr) {
                bestCorr = majCorr
                bestName = "${BasicPitchConstants.NOTE_NAMES[root]} Major"
            }
            val minCorr = pearsonShifted(chroma12, MINOR_PROFILE, root)
            if (minCorr > bestCorr) {
                bestCorr = minCorr
                bestName = "${BasicPitchConstants.NOTE_NAMES[root]} Minor"
            }
        }
        return bestName
    }

    private fun pearsonShifted(chroma: FloatArray, profile: DoubleArray, shift: Int): Double {
        var meanC = 0.0
        var meanP = 0.0
        for (i in 0 until 12) {
            val v = chroma[i].toDouble().let { if (it.isFinite()) it else 0.0 }
            meanC += v
            meanP += profile[(i - shift + 12) % 12]
        }
        meanC /= 12.0
        meanP /= 12.0

        var num = 0.0
        var denC = 0.0
        var denP = 0.0
        for (i in 0 until 12) {
            val dc = chroma[i].toDouble().let { if (it.isFinite()) it else 0.0 } - meanC
            val dp = profile[(i - shift + 12) % 12] - meanP
            num += dc * dp
            denC += dc * dc
            denP += dp * dp
        }
        val denom = sqrt(denC * denP)
        return if (denom > 1e-9) num / denom else 0.0
    }
}

/**
 * Lightweight zero-dependency autocorrelation pitch tracker for real-time mono audio fallback
 * when no LiteRT model file is bundled. Fully finite-guarded and JVM-unit-testable.
 */
object FastPitchTracker {

    fun estimateFundamentalHz(monoSamples: FloatArray, sampleRateHz: Int): Pair<Float, Float> {
        val n = monoSamples.size
        if (n < 256 || sampleRateHz < 8_000) return 0f to 0f

        var rmsSq = 0.0
        for (s in monoSamples) {
            val v = if (s.isFinite()) s.toDouble() else 0.0
            rmsSq += v * v
        }
        val rms = sqrt(rmsSq / n)
        if (rms < 0.015) return 0f to 0f

        val minLag = (sampleRateHz / 1_100).coerceAtLeast(2)
        val maxLag = min(n / 2, sampleRateHz / 65)
        if (minLag >= maxLag) return 0f to 0f

        var bestLag = -1
        var bestCorr = 0.0
        var energy0 = 0.0
        for (i in 0 until maxLag) {
            val v = monoSamples[i].toDouble().let { if (it.isFinite()) it else 0.0 }
            energy0 += v * v
        }
        if (energy0 < 1e-6) return 0f to 0f

        for (lag in minLag..maxLag) {
            var corr = 0.0
            var energyLag = 0.0
            val count = maxLag
            for (i in 0 until count) {
                val a = monoSamples[i].toDouble().let { if (it.isFinite()) it else 0.0 }
                val b = monoSamples[i + lag].toDouble().let { if (it.isFinite()) it else 0.0 }
                corr += a * b
                energyLag += b * b
            }
            val norm = corr / sqrt((energy0 * energyLag).coerceAtLeast(1e-12))
            if (norm.isFinite() && norm > bestCorr) {
                bestCorr = norm
                bestLag = lag
            }
        }

        if (bestLag <= 0 || bestCorr < 0.55) return 0f to 0f
        val freq = sampleRateHz.toFloat() / bestLag.toFloat()
        return freq to bestCorr.toFloat().coerceIn(0f, 1f)
    }
}
