package com.ajayrajesh.musify.data.lyrics

import com.ajayrajesh.musify.model.LyricLine
import com.ajayrajesh.musify.model.LyricsData
import java.io.File
import java.security.MessageDigest

/**
 * Clean-room Per-Track Custom Offline Lyrics Store
 * (inspired by Levyra's `CustomLyricsEditorSheet`).
 *
 * Allows users to paste or edit synced LRC or plain lyrics for any track locally,
 * automatically prioritizing user-edited lyrics over remote fetches.
 */
class CustomLyricsStore(
    private val storageDir: File
) {
    fun saveCustomLyrics(trackId: String, rawText: String): LyricsData? {
        val trimmed = rawText.trim()
        if (trackId.isBlank() || trimmed.isBlank()) return null
        val file = fileFor(trackId)
        try {
            storageDir.mkdirs()
            val tmp = File(storageDir, "${file.name}.tmp")
            tmp.writeText(trimmed, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(trimmed, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
            return null
        }
        return parseStored(trimmed)
    }

    fun getCustomLyrics(trackId: String): LyricsData? {
        if (trackId.isBlank()) return null
        val file = fileFor(trackId)
        if (!file.exists() || file.length() <= 0L || file.length() > MAX_LYRICS_BYTES) return null
        return runCatching { parseStored(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    fun getRawCustomLyrics(trackId: String): String {
        if (trackId.isBlank()) return ""
        val file = fileFor(trackId)
        if (!file.exists() || file.length() > MAX_LYRICS_BYTES) return ""
        return runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
    }

    fun deleteCustomLyrics(trackId: String): Boolean {
        if (trackId.isBlank()) return false
        return runCatching { fileFor(trackId).delete() }.getOrDefault(false)
    }

    private fun parseStored(raw: String): LyricsData {
        val rich = SyncedLyricsEngine.parseLrcWithOptionalWords(raw)
        val synced = rich.map { LyricLine(timeMs = it.timeMs, text = it.text) }
        val plain = if (synced.isNotEmpty()) synced.joinToString("\n") { it.text } else raw
        return LyricsData(
            syncedLines = synced,
            plainLyrics = plain,
            isInstrumental = false,
            source = "Custom Local"
        )
    }

    private fun fileFor(trackId: String): File {
        val md = MessageDigest.getInstance("SHA-256")
        val hash = md.digest(trackId.toByteArray(Charsets.UTF_8))
            .take(10)
            .joinToString("") { "%02x".format(it) }
        return File(storageDir, "custom_lrc_${hash}.txt")
    }

    companion object {
        private const val MAX_LYRICS_BYTES = 128L * 1024L
    }
}
