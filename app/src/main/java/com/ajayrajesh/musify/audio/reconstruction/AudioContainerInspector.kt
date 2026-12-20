package com.ajayrajesh.musify.audio.reconstruction

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Clean-room FLAC Container & Vorbis Tag Inspector (inspired by fre:ac `tag_vorbis.xml`)
 * plus Per-Segment Integrity Checksum Manifest (inspired by HALAC's segment verification).
 *
 * - Reads exact FLAC `STREAMINFO` (sample rate, channels, bit depth, total samples, MD5 flag)
 *   and `VORBIS_COMMENT` fields (`TITLE`, `ARTIST`, `ALBUM`, `REPLAYGAIN_TRACK_GAIN`, etc.)
 *   in pure Kotlin with bounded reads and zero native dependencies.
 * - Writes and verifies 64 KB per-segment SHA-256 checksums so disk-corrupted cached FLAC
 *   files are caught before playback can stutter or crash.
 */
data class FlacContainerMetadata(
    val sampleRateHz: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val totalSamples: Long,
    val hasNonZeroMd5: Boolean,
    val vorbisTags: Map<String, String>
) {
    val durationSec: Double
        get() = if (sampleRateHz > 0) totalSamples.toDouble() / sampleRateHz.toDouble() else 0.0

    val qualityBadge: String
        get() = "FLAC • ${bitsPerSample}-bit / ${String.format(java.util.Locale.US, "%.1f", sampleRateHz / 1000.0)} kHz"
}

data class SegmentIntegrityResult(
    val intact: Boolean,
    val totalSegments: Int,
    val damagedSegments: List<Int>
)

object AudioContainerInspector {
    const val SEGMENT_SIZE_BYTES = 64 * 1024
    private const val MAX_METADATA_BLOCK_BYTES = 256 * 1024

    fun inspectFlac(file: File): FlacContainerMetadata? {
        if (!file.exists() || !file.isFile || file.length() < 42L) return null
        return try {
            FileInputStream(file).use { input ->
                val magic = ByteArray(4)
                if (readFully(input, magic) != 4) return null
                if (magic[0] != 'f'.code.toByte() || magic[1] != 'L'.code.toByte() ||
                    magic[2] != 'a'.code.toByte() || magic[3] != 'C'.code.toByte()
                ) return null

                var sampleRate = 0
                var channels = 0
                var bps = 0
                var totalSamples = 0L
                var hasMd5 = false
                val tags = LinkedHashMap<String, String>()

                var isLast = false
                var blocksRead = 0
                while (!isLast && blocksRead < 32) {
                    val hdr = ByteArray(4)
                    if (readFully(input, hdr) != 4) break
                    isLast = (hdr[0].toInt() and 0x80) != 0
                    val blockType = hdr[0].toInt() and 0x7F
                    val blockLen = ((hdr[1].toInt() and 0xFF) shl 16) or
                        ((hdr[2].toInt() and 0xFF) shl 8) or
                        (hdr[3].toInt() and 0xFF)
                    if (blockLen < 0 || blockLen > MAX_METADATA_BLOCK_BYTES) break

                    when (blockType) {
                        0 -> {
                            if (blockLen < 34) return null
                            val buf = ByteArray(blockLen)
                            if (readFully(input, buf) != blockLen) return null
                            val b10 = buf[10].toInt() and 0xFF
                            val b11 = buf[11].toInt() and 0xFF
                            val b12 = buf[12].toInt() and 0xFF
                            val b13 = buf[13].toInt() and 0xFF
                            sampleRate = (b10 shl 12) or (b11 shl 4) or (b12 ushr 4)
                            channels = ((b12 ushr 1) and 0x07) + 1
                            bps = (((b12 and 0x01) shl 4) or (b13 ushr 4)) + 1
                            totalSamples = ((b13.toLong() and 0x0FL) shl 32) or
                                ((buf[14].toLong() and 0xFFL) shl 24) or
                                ((buf[15].toLong() and 0xFFL) shl 16) or
                                ((buf[16].toLong() and 0xFFL) shl 8) or
                                (buf[17].toLong() and 0xFFL)
                            hasMd5 = (18 until 34).any { buf[it].toInt() != 0 }
                        }
                        4 -> {
                            val buf = ByteArray(blockLen)
                            if (readFully(input, buf) != blockLen) break
                            parseVorbisComments(buf, tags)
                        }
                        else -> {
                            var toSkip = blockLen.toLong()
                            while (toSkip > 0L) {
                                val skipped = input.skip(toSkip)
                                if (skipped <= 0L) break
                                toSkip -= skipped
                            }
                        }
                    }
                    blocksRead++
                }

                if (sampleRate <= 0 || channels <= 0) return null
                FlacContainerMetadata(
                    sampleRateHz = sampleRate,
                    channels = channels,
                    bitsPerSample = bps,
                    totalSamples = totalSamples,
                    hasNonZeroMd5 = hasMd5,
                    vorbisTags = tags
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    fun writeSegmentManifest(audioFile: File): File? {
        if (!audioFile.exists() || !audioFile.isFile || audioFile.length() <= 0L) return null
        return try {
            val hashes = computeSegmentHashes(audioFile)
            val manifest = manifestFileFor(audioFile)
            val tmp = File(manifest.parentFile, "${manifest.name}.tmp")
            val payload = buildString {
                append("segv1\t").append(audioFile.length()).append('\t').append(SEGMENT_SIZE_BYTES).append('\n')
                for (h in hashes) {
                    append(h).append('\n')
                }
            }
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(manifest)) {
                manifest.writeText(payload, Charsets.UTF_8)
                tmp.delete()
            }
            manifest
        } catch (_: Exception) {
            null
        }
    }

    fun verifySegmentManifest(audioFile: File): SegmentIntegrityResult? {
        val manifest = manifestFileFor(audioFile)
        if (!manifest.exists() || !audioFile.exists()) return null
        return try {
            val lines = manifest.readLines(Charsets.UTF_8)
            if (lines.isEmpty()) return SegmentIntegrityResult(false, 0, listOf(0))
            val hdr = lines.first().split('\t')
            if (hdr.size != 3 || hdr[0] != "segv1") return SegmentIntegrityResult(false, 0, listOf(0))
            val expectedLen = hdr[1].toLongOrNull() ?: return SegmentIntegrityResult(false, 0, listOf(0))
            val expectedHashes = lines.drop(1).filter { it.isNotBlank() }
            if (audioFile.length() != expectedLen) {
                return SegmentIntegrityResult(false, expectedHashes.size, listOf(0))
            }
            val actualHashes = computeSegmentHashes(audioFile)
            val damaged = ArrayList<Int>()
            val total = maxOf(expectedHashes.size, actualHashes.size)
            for (i in 0 until total) {
                val exp = expectedHashes.getOrNull(i)
                val act = actualHashes.getOrNull(i)
                if (exp == null || act == null || !exp.equals(act, ignoreCase = true)) {
                    damaged.add(i)
                }
            }
            SegmentIntegrityResult(damaged.isEmpty(), total, damaged)
        } catch (_: Exception) {
            SegmentIntegrityResult(false, 0, listOf(0))
        }
    }

    fun manifestFileFor(audioFile: File): File = File(audioFile.parentFile, "${audioFile.name}.seg")

    private fun computeSegmentHashes(file: File): List<String> {
        val out = ArrayList<String>()
        val buf = ByteArray(SEGMENT_SIZE_BYTES)
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            while (true) {
                val n = readFully(input, buf)
                if (n <= 0) break
                md.reset()
                md.update(buf, 0, n)
                val digest = md.digest()
                val sb = StringBuilder(16)
                for (i in 0 until 8) {
                    sb.append(String.format("%02x", digest[i]))
                }
                out.add(sb.toString())
            }
        }
        return out
    }

    private fun parseVorbisComments(buf: ByteArray, out: MutableMap<String, String>) {
        if (buf.size < 8) return
        var pos = 0
        val vendorLen = readIntLe(buf, pos)
        pos += 4
        if (vendorLen < 0 || pos + vendorLen + 4 > buf.size) return
        pos += vendorLen
        val count = readIntLe(buf, pos).coerceIn(0, 128)
        pos += 4
        for (i in 0 until count) {
            if (pos + 4 > buf.size) break
            val entryLen = readIntLe(buf, pos)
            pos += 4
            if (entryLen <= 0 || pos + entryLen > buf.size) break
            val str = String(buf, pos, entryLen, Charsets.UTF_8)
            pos += entryLen
            val eq = str.indexOf('=')
            if (eq > 0 && eq + 1 < str.length) {
                val key = str.substring(0, eq).trim().uppercase()
                val value = str.substring(eq + 1).trim()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    out[key] = value
                }
            }
        }
    }

    private fun readIntLe(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)

    private fun readFully(input: FileInputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val r = input.read(buf, total, buf.size - total)
            if (r <= 0) break
            total += r
        }
        return total
    }
}
