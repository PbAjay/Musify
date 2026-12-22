package com.ajayrajesh.musify.data

import com.ajayrajesh.musify.model.Song

/**
 * Clean-room Bulk Link Extractor & Standard Playlist Exporter (M3U8 / RFC-4180 CSV)
 * (inspired by Levyra's `BulkLinkCapture.kt` & `PlaylistExport.kt`).
 *
 * - Extracts and deduplicates up to 100 music URLs from any pasted chat message or note.
 * - Exports any Musify playlist to portable `#EXTM3U` (`.m3u8`) or RFC-4180 `.csv`.
 */
enum class PlaylistExportFormat(val extension: String, val mimeType: String, val label: String) {
    M3U8("m3u8", "audio/x-mpegurl", "M3U8 Playlist"),
    CSV("csv", "text/csv", "CSV Spreadsheet")
}

object BulkLinkAndPlaylistExporter {
    const val MAX_BULK_LINKS = 100
    private val urlRegex = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    /** Extracts unique clean URLs from arbitrary pasted text blocks. */
    fun extractBulkUrls(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (m in urlRegex.findAll(rawText)) {
            val cleaned = m.value.trimEnd('.', ',', ';', ':', '!', ')', ']', '}')
            if (cleaned.length > "https://".length) {
                seen.add(cleaned)
                if (seen.size >= MAX_BULK_LINKS) break
            }
        }
        return seen.toList()
    }

    fun exportToM3u8(playlistName: String, songs: List<Song>): String = buildString {
        append("#EXTM3U\n")
        append("#PLAYLIST:").append(playlistName.replace("\n", " ").trim()).append('\n')
        for (s in songs) {
            val dur = s.durationSec.coerceAtLeast(0L)
            val artist = s.artist.replace("\r", " ").replace("\n", " ").trim()
            val title = s.title.replace("\r", " ").replace("\n", " ").trim()
            val loc = s.youtubeUrl.ifBlank { s.localUri.ifBlank { "https://www.youtube.com/watch?v=${s.id}" } }
            append("#EXTINF:").append(dur).append(',').append(artist).append(" - ").append(title).append('\n')
            append(loc).append('\n')
        }
    }

    fun exportToCsv(songs: List<Song>): String = buildString {
        append("Title,Artist,Album,DurationSec,URL\n")
        for (s in songs) {
            val loc = s.youtubeUrl.ifBlank { s.localUri.ifBlank { "https://www.youtube.com/watch?v=${s.id}" } }
            append(csvEscape(s.title)).append(',')
            append(csvEscape(s.artist)).append(',')
            append(csvEscape(s.album)).append(',')
            append(s.durationSec.coerceAtLeast(0L)).append(',')
            append(csvEscape(loc)).append('\n')
        }
    }

    private fun csvEscape(raw: String): String {
        val clean = raw.replace("\r", " ").replace("\n", " ")
        val neutralized = if (clean.isNotEmpty() && clean[0] in charArrayOf('=', '+', '-', '@', '\t')) {
            "'$clean"
        } else {
            clean
        }
        return if (neutralized.contains(',') || neutralized.contains('"')) {
            "\"" + neutralized.replace("\"", "\"\"") + "\""
        } else {
            neutralized
        }
    }
}
