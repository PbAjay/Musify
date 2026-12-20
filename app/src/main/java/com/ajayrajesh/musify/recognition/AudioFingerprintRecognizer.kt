package com.ajayrajesh.musify.recognition

import java.util.Base64
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Clean-room Pure-Kotlin Acoustic Constellation Fingerprinter & Local Song Recognizer.
 *
 * - Runs a 2048-point Hann-windowed radix-2 FFT at 16 kHz (128-sample hop = 8 ms resolution)
 *   to extract local spectral peaks across 4 perceptual frequency bands.
 * - Pairs anchor peaks with nearby target peaks in time-frequency space into compact 32-bit
 *   constellation hashes `(f1, f2, deltaFrame)` and scores matches via time-offset histogram voting.
 * - 100% pure Kotlin, zero native blobs, zero network upload, zero automatic mic capture.
 */
data class SpectralPeak(
    val frameIndex: Int,
    val binIndex: Int,
    val magnitudeLog: Double
)

data class ConstellationHash(
    val hash: Int,
    val anchorFrame: Int
)

data class AudioFingerprint(
    val sampleRateHz: Int,
    val durationSec: Double,
    val peaks: List<SpectralPeak>,
    val hashes: List<ConstellationHash>
) {
    /** Compact base64-encoded binary signature (`MSFP` header + peak/hash count + packed pairs). */
    fun toEncodedSignature(): String {
        val maxHashes = minOf(hashes.size, 512)
        val out = ByteArray(12 + maxHashes * 6)
        out[0] = 'M'.code.toByte()
        out[1] = 'S'.code.toByte()
        out[2] = 'F'.code.toByte()
        out[3] = 'P'.code.toByte()
        writeIntBe(out, 4, sampleRateHz)
        writeIntBe(out, 8, maxHashes)
        var pos = 12
        for (i in 0 until maxHashes) {
            val h = hashes[i]
            writeIntBe(out, pos, h.hash)
            val f16 = h.anchorFrame.coerceIn(0, 65_535)
            out[pos + 4] = ((f16 ushr 8) and 0xFF).toByte()
            out[pos + 5] = (f16 and 0xFF).toByte()
            pos += 6
        }
        return Base64.getEncoder().encodeToString(out)
    }

    private fun writeIntBe(buf: ByteArray, offset: Int, v: Int) {
        buf[offset] = ((v ushr 24) and 0xFF).toByte()
        buf[offset + 1] = ((v ushr 16) and 0xFF).toByte()
        buf[offset + 2] = ((v ushr 8) and 0xFF).toByte()
        buf[offset + 3] = (v and 0xFF).toByte()
    }
}

data class RecognitionMatchResult(
    val trackId: String,
    val title: String,
    val artist: String,
    val alignedVotes: Int,
    val confidence: Float,
    val estimatedOffsetSec: Double
)

object AudioFingerprintRecognizer {
    const val SAMPLE_RATE_HZ = 16_000
    const val FFT_SIZE = 2048
    const val HOP_SIZE = 128
    const val MAX_SECONDS = 12.0

    // 4 perceptual frequency bands in bin indices at 16 kHz / 2048 (~7.8125 Hz per bin):
    // Band 0: ~250-520 Hz | Band 1: ~520-1450 Hz | Band 2: ~1450-3500 Hz | Band 3: ~3500-5600 Hz
    private val bandRanges = arrayOf(
        32..66,
        67..186,
        187..448,
        449..716
    )

    private val hannWindow = DoubleArray(FFT_SIZE) { i ->
        0.5 * (1.0 - cos(2.0 * PI * i.toDouble() / (FFT_SIZE - 1).toDouble()))
    }

    /** Generates a constellation fingerprint from 16-bit little-endian mono PCM bytes at 16 kHz. */
    fun fromPcm16LeBytes(pcmBytes: ByteArray, sampleRateHz: Int = SAMPLE_RATE_HZ): AudioFingerprint {
        require(pcmBytes.size >= 2 && pcmBytes.size % 2 == 0) { "PCM bytes must be 16-bit little-endian" }
        val count = pcmBytes.size / 2
        val shorts = ShortArray(count) { i ->
            val o = i * 2
            ((pcmBytes[o].toInt() and 0xFF) or (pcmBytes[o + 1].toInt() shl 8)).toShort()
        }
        return fromPcm16Shorts(shorts, sampleRateHz)
    }

    /** Generates a constellation fingerprint from 16-bit mono PCM shorts. */
    fun fromPcm16Shorts(pcm: ShortArray, sampleRateHz: Int = SAMPLE_RATE_HZ): AudioFingerprint {
        val sr = sampleRateHz.coerceIn(8_000, 48_000)
        val maxSamples = minOf(pcm.size, (sr * MAX_SECONDS).toInt())
        if (maxSamples < FFT_SIZE) {
            return AudioFingerprint(sr, maxSamples.toDouble() / sr.toDouble(), emptyList(), emptyList())
        }

        val re = DoubleArray(FFT_SIZE)
        val im = DoubleArray(FFT_SIZE)
        val mag = DoubleArray(FFT_SIZE / 2 + 1)
        val peaks = ArrayList<SpectralPeak>()

        var offset = 0
        var frameIdx = 0
        while (offset + FFT_SIZE <= maxSamples) {
            for (i in 0 until FFT_SIZE) {
                re[i] = (pcm[offset + i].toDouble() / 32_768.0) * hannWindow[i]
                im[i] = 0.0
            }
            radix2Fft(re, im)
            for (k in 0..FFT_SIZE / 2) {
                mag[k] = sqrt(re[k] * re[k] + im[k] * im[k])
            }

            // Pick strongest local spectral peak in each perceptual band above noise floor.
            for (range in bandRanges) {
                var bestBin = -1
                var bestMag = 0.0
                var bandSum = 0.0
                var bandCount = 0
                for (b in range) {
                    val v = mag[b]
                    bandSum += v
                    bandCount++
                    if (v > bestMag && b > range.first && b < range.last && v >= mag[b - 1] && v >= mag[b + 1]) {
                        bestMag = v
                        bestBin = b
                    }
                }
                val mean = if (bandCount > 0) bandSum / bandCount else 0.0
                if (bestBin > 0 && bestMag > max(0.08, mean * 2.2)) {
                    peaks.add(SpectralPeak(frameIdx, bestBin, ln(bestMag + 1e-6)))
                }
            }

            offset += HOP_SIZE
            frameIdx++
        }

        val hashes = buildConstellationHashes(peaks)
        return AudioFingerprint(
            sampleRateHz = sr,
            durationSec = maxSamples.toDouble() / sr.toDouble(),
            peaks = peaks,
            hashes = hashes
        )
    }

    /** Pairs each anchor peak with up to 4 target peaks in a forward time window (`2..32` hops). */
    private fun buildConstellationHashes(peaks: List<SpectralPeak>): List<ConstellationHash> {
        if (peaks.size < 2) return emptyList()
        val hashes = ArrayList<ConstellationHash>(peaks.size * 3)
        val n = peaks.size
        for (i in 0 until n) {
            val anchor = peaks[i]
            var paired = 0
            for (j in i + 1 until n) {
                val target = peaks[j]
                val dt = target.frameIndex - anchor.frameIndex
                if (dt < 2) continue
                if (dt > 32) break
                val f1 = anchor.binIndex and 0x3FF
                val f2 = target.binIndex and 0x3FF
                val delta = dt and 0x3F
                val packed = (f1 shl 16) or (f2 shl 6) or delta
                hashes.add(ConstellationHash(packed, anchor.frameIndex))
                paired++
                if (paired >= 4) break
            }
        }
        return hashes
    }

    private fun radix2Fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n ushr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit ushr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len ushr 1
            val angle = -2.0 * PI / len.toDouble()
            val wLenRe = cos(angle)
            val wLenIm = sin(angle)
            var i = 0
            while (i < n) {
                var wRe = 1.0
                var wIm = 0.0
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/**
 * In-memory local acoustic fingerprint index for matching short audio clips against indexed
 * offline/library tracks via coherent time-offset histogram voting.
 */
class LocalAcousticFingerprintIndex {

    private data class TrackMeta(val trackId: String, val title: String, val artist: String)
    private data class Posting(val trackIdx: Int, val anchorFrame: Int)

    private val tracks = ArrayList<TrackMeta>()
    private val invertedIndex = HashMap<Int, ArrayList<Posting>>()

    fun indexTrack(trackId: String, title: String, artist: String, fingerprint: AudioFingerprint) {
        if (fingerprint.hashes.isEmpty()) return
        val idx = tracks.size
        tracks.add(TrackMeta(trackId, title, artist))
        for (h in fingerprint.hashes) {
            invertedIndex.getOrPut(h.hash) { ArrayList(2) }.add(Posting(idx, h.anchorFrame))
        }
    }

    fun match(query: AudioFingerprint, minVotes: Int = 6): RecognitionMatchResult? {
        if (query.hashes.isEmpty() || tracks.isEmpty()) return null
        val votesByTrackOffset = HashMap<Long, Int>()
        val bestVotesPerTrack = IntArray(tracks.size)
        val bestOffsetPerTrack = IntArray(tracks.size)

        for (qh in query.hashes) {
            val postings = invertedIndex[qh.hash] ?: continue
            for (p in postings) {
                // Quantize offset to 2-frame buckets to tolerate slight drift/jitter.
                val offsetBucket = (p.anchorFrame - qh.anchorFrame) / 2
                val key = (p.trackIdx.toLong() shl 32) or (offsetBucket.toLong() and 0xFFFFFFFFL)
                val nextCount = (votesByTrackOffset[key] ?: 0) + 1
                votesByTrackOffset[key] = nextCount
                if (nextCount > bestVotesPerTrack[p.trackIdx]) {
                    bestVotesPerTrack[p.trackIdx] = nextCount
                    bestOffsetPerTrack[p.trackIdx] = offsetBucket * 2
                }
            }
        }

        var winningIdx = -1
        var winningVotes = 0
        for (i in bestVotesPerTrack.indices) {
            if (bestVotesPerTrack[i] > winningVotes) {
                winningVotes = bestVotesPerTrack[i]
                winningIdx = i
            }
        }
        if (winningIdx < 0 || winningVotes < minVotes) return null

        val meta = tracks[winningIdx]
        val confidence = (winningVotes.toFloat() / max(12, query.hashes.size / 3).toFloat()).coerceIn(0f, 1f)
        val offsetSec = (bestOffsetPerTrack[winningIdx].toDouble() * AudioFingerprintRecognizer.HOP_SIZE) /
            query.sampleRateHz.toDouble()
        return RecognitionMatchResult(
            trackId = meta.trackId,
            title = meta.title,
            artist = meta.artist,
            alignedVotes = winningVotes,
            confidence = confidence,
            estimatedOffsetSec = abs(offsetSec)
        )
    }

    fun clear() {
        tracks.clear()
        invertedIndex.clear()
    }
}
