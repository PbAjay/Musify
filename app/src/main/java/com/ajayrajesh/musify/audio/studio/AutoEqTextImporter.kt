package com.ajayrajesh.musify.audio.studio

import kotlin.math.abs

/**
 * Clean-room Monochrome-inspired Studio Utilities for Musify v1.6.2:
 *
 * 1. [AutoEqTextImporter]: Parses standard AutoEQ / EqualizerAPO parametric EQ text files
 *    (`Preamp: -6.2 dB`, `Filter 1: ON PK Fc 105 Hz Gain 5.5 dB Q 0.70`) directly into
 *    Musify's [AutoEqProfile] so users can paste any of 4,000+ headphone curves offline.
 * 2. [StreamHeaderBadgeProber]: Inspects the first 32 magic bytes of any stream/file header
 *    (`fLaC`, `ftyp`, `OggS`, `ID3`, `RIFF`) to report honest codec/bit-depth/kHz badges.
 * 3. [DownloadStallWatchdog]: Monitors throughput & ETA during offline downloads so stalled
 *    or severely throttled streams trigger clean failover instead of hanging indefinitely.
 */
object AutoEqTextImporter {
    private val preampRegex = Regex("""(?i)Preamp:\s*([+-]?\d+(?:\.\d+)?)\s*dB""")
    private val filterRegex = Regex(
        """(?i)Filter\s+\d+:\s*(ON|OFF)\s+(PK|LSC|HSC|LS|HS)\s+Fc\s+(\d+(?:\.\d+)?)\s*Hz\s+Gain\s+([+-]?\d+(?:\.\d+)?)\s*dB(?:\s+Q\s+(\d+(?:\.\d+)?))?"""
    )

    fun parseEqualizerApoText(
        profileName: String,
        rawText: String,
        brand: String = "Custom AutoEQ",
        formFactor: String = "Imported"
    ): AutoEqProfile? {
        if (rawText.isBlank()) return null
        val preampDb = preampRegex.find(rawText)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            ?.coerceIn(-18.0, 6.0) ?: 0.0

        val bands = ArrayList<ParametricBand>()
        for (line in rawText.lineSequence()) {
            if (bands.size >= 16) break
            val m = filterRegex.find(line) ?: continue
            if (!m.groupValues[1].equals("ON", ignoreCase = true)) continue
            val typeToken = m.groupValues[2].uppercase()
            val freq = m.groupValues[3].toDoubleOrNull()?.coerceIn(20.0, 20_000.0) ?: continue
            val gain = m.groupValues[4].toDoubleOrNull()?.coerceIn(-18.0, 18.0) ?: continue
            val q = m.groupValues[5].toDoubleOrNull()?.coerceIn(0.1, 18.0) ?: 0.707
            if (abs(gain) < 0.05) continue

            val type = when (typeToken) {
                "LSC", "LS" -> ParametricBandType.LOW_SHELF
                "HSC", "HS" -> ParametricBandType.HIGH_SHELF
                else -> ParametricBandType.PEAKING
            }
            bands.add(ParametricBand(type = type, frequencyHz = freq, gainDb = gain, q = q))
        }

        if (bands.isEmpty()) return null
        val cleanName = profileName.trim().ifBlank { "Custom Headphone Curve" }.take(48)
        val safeId = "custom:" + cleanName.lowercase().replace(Regex("""[^a-z0-9]+"""), "_")
        return AutoEqProfile(
            id = safeId,
            name = cleanName,
            brand = brand,
            formFactor = formFactor,
            preampDb = preampDb,
            bands = bands
        )
    }
}

data class StreamHeaderBadge(
    val codec: String,
    val isLossless: Boolean,
    val sampleRateHz: Int = 0,
    val bitsPerSample: Int = 0,
    val channels: Int = 0
) {
    fun formatLabel(): String = when {
        codec == "FLAC" && sampleRateHz > 0 && bitsPerSample > 0 ->
            "FLAC • ${bitsPerSample}-bit / ${String.format(java.util.Locale.US, "%.1f", sampleRateHz / 1000.0)} kHz"
        else -> codec
    }
}

object StreamHeaderBadgeProber {
    /** Identifies container/codec cleanly from the first <= 32 header bytes (zero allocations/IO). */
    fun probeHeaderBytes(bytes: ByteArray): StreamHeaderBadge? {
        if (bytes.size < 4) return null
        // FLAC ("fLaC" + STREAMINFO)
        if (bytes[0] == 'f'.code.toByte() && bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'a'.code.toByte() && bytes[3] == 'C'.code.toByte()
        ) {
            if (bytes.size >= 22) {
                val b18 = bytes[18].toInt() and 0xFF
                val b19 = bytes[19].toInt() and 0xFF
                val b20 = bytes[20].toInt() and 0xFF
                val b21 = bytes[21].toInt() and 0xFF
                val sr = (b18 shl 12) or (b19 shl 4) or (b20 ushr 4)
                val ch = ((b20 ushr 1) and 0x07) + 1
                val bps = (((b20 and 0x01) shl 4) or (b21 ushr 4)) + 1
                return StreamHeaderBadge("FLAC", isLossless = true, sampleRateHz = sr, bitsPerSample = bps, channels = ch)
            }
            return StreamHeaderBadge("FLAC", isLossless = true)
        }
        // MP4 / M4A ("....ftyp")
        if (bytes.size >= 8 &&
            bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()
        ) {
            return StreamHeaderBadge("AAC / M4A", isLossless = false)
        }
        // Ogg / Opus ("OggS")
        if (bytes[0] == 'O'.code.toByte() && bytes[1] == 'g'.code.toByte() &&
            bytes[2] == 'g'.code.toByte() && bytes[3] == 'S'.code.toByte()
        ) {
            return StreamHeaderBadge("Ogg / Opus", isLossless = false)
        }
        // WebM / Matroska EBML header (0x1A 0x45 0xDF 0xA3)
        if ((bytes[0].toInt() and 0xFF) == 0x1A && (bytes[1].toInt() and 0xFF) == 0x45 &&
            (bytes[2].toInt() and 0xFF) == 0xDF && (bytes[3].toInt() and 0xFF) == 0xA3
        ) {
            return StreamHeaderBadge("WebM / Opus", isLossless = false)
        }
        // RIFF / WAV
        if (bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte()
        ) {
            return StreamHeaderBadge("WAV PCM", isLossless = true)
        }
        // MP3 ("ID3" or frame sync 0xFF 0xE0)
        if ((bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) ||
            ((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xE0) == 0xE0)
        ) {
            return StreamHeaderBadge("MP3", isLossless = false)
        }
        return null
    }
}

class DownloadStallWatchdog(
    private val stallTimeoutMs: Long = 10_000L,
    private val minThroughputBytesPerSec: Long = 8_192L,
    private val graceWindowMs: Long = 5_000L
) {
    private var startMs: Long = -1L
    private var lastByteAdvanceMs: Long = -1L
    private var lastBytes: Long = 0L

    fun reset(nowMs: Long = 0L) {
        startMs = nowMs
        lastByteAdvanceMs = nowMs
        lastBytes = 0L
    }

    /** Returns `true` if the stream has stalled or dropped below safe throughput after [graceWindowMs]. */
    fun observeProgress(totalBytesReceived: Long, nowMs: Long): Boolean {
        if (startMs < 0L) {
            reset(nowMs)
        }
        if (totalBytesReceived > lastBytes) {
            lastBytes = totalBytesReceived
            lastByteAdvanceMs = nowMs
        }
        val elapsed = (nowMs - startMs).coerceAtLeast(0L)
        if (elapsed < graceWindowMs) return false
        if ((nowMs - lastByteAdvanceMs) >= stallTimeoutMs) return true
        val bytesPerSec = (totalBytesReceived * 1_000L) / elapsed.coerceAtLeast(1L)
        return bytesPerSec < minThroughputBytesPerSec
    }
}
