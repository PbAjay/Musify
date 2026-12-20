package com.ajayrajesh.musify.data

import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.Song
import java.io.File
import java.util.UUID

/**
 * Clean-room Playlist Folder Manager & Universal M3U / M3U8 / CSV Playlist Importer.
 *
 * - Organizes playlists into custom local folders with atomic persistence and orphan cleanup.
 * - Imports M3U / M3U8 (`#EXTINF:sec,Artist - Title`), RFC-4180 CSV (Spotify/Exportify/Apple/
 *   generic headers), and plain `"Artist - Title"` text lists with strict size limits (`<= 2 MB`)
 *   so malformed or hostile files can never exhaust RAM.
 */
data class PlaylistFolder(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val colorHex: String = "#1ED760",
    val playlistIds: List<String> = emptyList()
)

data class ImportedTrackEntry(
    val title: String,
    val artist: String,
    val album: String = "",
    val durationSec: Long = 0L,
    val sourceUri: String = ""
) {
    fun toSearchQuery(): String =
        if (artist.isNotBlank()) "$artist - $title" else title
}

data class ImportedPlaylistResult(
    val name: String,
    val formatLabel: String,
    val tracks: List<ImportedTrackEntry>
)

class PlaylistFolderStore(
    private val storageFile: File? = null
) {
    private val lock = Any()
    private val folders = ArrayList<PlaylistFolder>()

    init {
        loadSafely()
    }

    fun getAllFolders(): List<PlaylistFolder> = synchronized(lock) { folders.toList() }

    fun createFolder(name: String, colorHex: String = "#1ED760"): PlaylistFolder? {
        val clean = sanitizeText(name) ?: return null
        val safeColor = if (Regex("^#[0-9A-Fa-f]{6}$").matches(colorHex)) colorHex else "#1ED760"
        val folder = PlaylistFolder(name = clean, colorHex = safeColor)
        synchronized(lock) {
            folders.add(folder)
            persistSafely()
        }
        return folder
    }

    fun renameFolder(folderId: String, newName: String): Boolean {
        val clean = sanitizeText(newName) ?: return false
        synchronized(lock) {
            val idx = folders.indexOfFirst { it.id == folderId }
            if (idx < 0) return false
            folders[idx] = folders[idx].copy(name = clean)
            persistSafely()
            return true
        }
    }

    fun deleteFolder(folderId: String): Boolean {
        synchronized(lock) {
            val removed = folders.removeAll { it.id == folderId }
            if (removed) persistSafely()
            return removed
        }
    }

    fun assignPlaylistToFolder(playlistId: String, folderId: String): Boolean {
        val cleanPid = sanitizeText(playlistId) ?: return false
        synchronized(lock) {
            val targetIdx = folders.indexOfFirst { it.id == folderId }
            if (targetIdx < 0) return false
            // Ensure playlist lives in at most one folder cleanly.
            for (i in folders.indices) {
                val f = folders[i]
                if (i != targetIdx && cleanPid in f.playlistIds) {
                    folders[i] = f.copy(playlistIds = f.playlistIds.filterNot { it == cleanPid })
                }
            }
            val target = folders[targetIdx]
            if (cleanPid !in target.playlistIds) {
                folders[targetIdx] = target.copy(playlistIds = target.playlistIds + cleanPid)
            }
            persistSafely()
            return true
        }
    }

    fun removePlaylistFromFolders(playlistId: String) {
        synchronized(lock) {
            var changed = false
            for (i in folders.indices) {
                val f = folders[i]
                if (playlistId in f.playlistIds) {
                    folders[i] = f.copy(playlistIds = f.playlistIds.filterNot { it == playlistId })
                    changed = true
                }
            }
            if (changed) persistSafely()
        }
    }

    /** Removes references to deleted playlists so folders stay tidy. */
    fun pruneOrphanPlaylists(validPlaylistIds: Set<String>) {
        synchronized(lock) {
            var changed = false
            for (i in folders.indices) {
                val f = folders[i]
                val filtered = f.playlistIds.filter { it in validPlaylistIds }
                if (filtered.size != f.playlistIds.size) {
                    folders[i] = f.copy(playlistIds = filtered)
                    changed = true
                }
            }
            if (changed) persistSafely()
        }
    }

    private fun sanitizeText(raw: String): String? {
        val clean = raw.trim().replace("\t", " ").replace("\n", " ").replace("\r", " ")
        return clean.takeIf { it.isNotEmpty() && it.length <= 80 }
    }

    private fun loadSafely() {
        val file = storageFile ?: return
        if (!file.exists() || file.length() <= 0L || file.length() > MAX_FILE_BYTES) return
        try {
            val lines = file.readLines(Charsets.UTF_8)
            synchronized(lock) {
                for (line in lines) {
                    val parts = line.split('\t')
                    if (parts.size < 3) continue
                    val id = sanitizeText(parts[0]) ?: continue
                    val name = sanitizeText(parts[1]) ?: continue
                    val color = parts[2].trim().ifBlank { "#1ED760" }
                    val pids = if (parts.size >= 4 && parts[3].isNotBlank()) {
                        parts[3].split(',').mapNotNull { sanitizeText(it) }.distinct()
                    } else {
                        emptyList()
                    }
                    folders.add(PlaylistFolder(id = id, name = name, colorHex = color, playlistIds = pids))
                }
            }
        } catch (_: Exception) {
            // Degrade cleanly.
        }
    }

    private fun persistSafely() {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            val payload = buildString {
                for (f in folders) {
                    append(f.id).append('\t')
                    append(f.name).append('\t')
                    append(f.colorHex).append('\t')
                    append(f.playlistIds.joinToString(","))
                    append('\n')
                }
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(payload, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Never interrupt UI.
        }
    }

    companion object {
        private const val MAX_FILE_BYTES = 128L * 1024L
    }
}

object UniversalPlaylistImporter {
    const val MAX_IMPORT_CHARS = 2 * 1024 * 1024
    const val MAX_TRACKS = 2_000

    fun importAuto(rawContent: String, fallbackName: String = "Imported Playlist"): ImportedPlaylistResult {
        val trimmed = rawContent.trimStart('\uFEFF').trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_IMPORT_CHARS) {
            return ImportedPlaylistResult(fallbackName, "Empty / Oversized", emptyList())
        }
        val firstLine = trimmed.lineSequence().firstOrNull()?.trim().orEmpty()
        return when {
            firstLine.startsWith("#EXTM3U", ignoreCase = true) ||
                trimmed.contains("#EXTINF:", ignoreCase = true) ->
                importM3u(trimmed, fallbackName)
            looksLikeCsvHeader(firstLine) ->
                importCsv(trimmed, fallbackName)
            else ->
                importPlainText(trimmed, fallbackName)
        }
    }

    fun importM3u(content: String, fallbackName: String = "M3U Playlist"): ImportedPlaylistResult {
        var playlistName = fallbackName
        val tracks = ArrayList<ImportedTrackEntry>()
        var pendingDuration = 0L
        var pendingArtist = ""
        var pendingTitle = ""
        var hasExtInf = false

        for (rawLine in content.lineSequence()) {
            if (tracks.size >= MAX_TRACKS) break
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#PLAYLIST:", ignoreCase = true)) {
                val n = line.substringAfter(':').trim()
                if (n.isNotEmpty()) playlistName = n
                continue
            }
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                val body = line.substringAfter(':')
                val commaIdx = body.indexOf(',')
                if (commaIdx >= 0) {
                    val durRaw = body.substring(0, commaIdx).trim().split(' ').firstOrNull()
                    pendingDuration = durRaw?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    val meta = body.substring(commaIdx + 1).trim()
                    val (artist, title) = splitArtistTitle(meta)
                    pendingArtist = artist
                    pendingTitle = title
                    hasExtInf = true
                }
                continue
            }
            if (line.startsWith("#")) continue

            val title = if (hasExtInf && pendingTitle.isNotBlank()) {
                pendingTitle
            } else {
                line.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
            }
            if (title.isNotBlank()) {
                tracks.add(
                    ImportedTrackEntry(
                        title = title.trim(),
                        artist = pendingArtist.trim(),
                        durationSec = pendingDuration,
                        sourceUri = line
                    )
                )
            }
            pendingDuration = 0L
            pendingArtist = ""
            pendingTitle = ""
            hasExtInf = false
        }
        return ImportedPlaylistResult(playlistName, "M3U8", tracks)
    }

    fun importCsv(content: String, fallbackName: String = "CSV Playlist"): ImportedPlaylistResult {
        val rows = content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (rows.size < 2) return ImportedPlaylistResult(fallbackName, "CSV", emptyList())

        val headers = parseCsvRow(rows.first()).map { it.trim().lowercase() }
        val titleCol = headers.indexOfFirst {
            it in setOf("track name", "title", "song", "song name", "track", "name")
        }
        val artistCol = headers.indexOfFirst {
            it in setOf("artist name(s)", "artist", "artists", "artist name", "performer")
        }
        val albumCol = headers.indexOfFirst {
            it in setOf("album name", "album")
        }
        val durMsCol = headers.indexOfFirst {
            it in setOf("duration (ms)", "duration_ms", "durationms")
        }
        val durSecCol = headers.indexOfFirst {
            it in setOf("duration", "duration_sec", "seconds")
        }
        if (titleCol < 0) return ImportedPlaylistResult(fallbackName, "CSV", emptyList())

        val tracks = ArrayList<ImportedTrackEntry>()
        for (i in 1 until rows.size) {
            if (tracks.size >= MAX_TRACKS) break
            val cols = parseCsvRow(rows[i])
            val title = cols.getOrNull(titleCol)?.trim().orEmpty()
            if (title.isEmpty()) continue
            val artist = if (artistCol >= 0) cols.getOrNull(artistCol)?.trim().orEmpty().replace(Regex("\\s*;\\s*"), ", ") else ""
            val album = if (albumCol >= 0) cols.getOrNull(albumCol)?.trim().orEmpty() else ""
            val durSec = when {
                durMsCol >= 0 -> (cols.getOrNull(durMsCol)?.trim()?.toLongOrNull() ?: 0L) / 1_000L
                durSecCol >= 0 -> cols.getOrNull(durSecCol)?.trim()?.toLongOrNull() ?: 0L
                else -> 0L
            }.coerceAtLeast(0L)
            tracks.add(ImportedTrackEntry(title = title, artist = artist, album = album, durationSec = durSec))
        }
        return ImportedPlaylistResult(fallbackName, "CSV", tracks)
    }

    fun importPlainText(content: String, fallbackName: String = "Text Playlist"): ImportedPlaylistResult {
        val tracks = ArrayList<ImportedTrackEntry>()
        for (raw in content.lineSequence()) {
            if (tracks.size >= MAX_TRACKS) break
            val line = raw.trim().replace(Regex("""^\d+[\.\)]\s*"""), "")
            if (line.isEmpty() || line.startsWith("#")) continue
            val (artist, title) = splitArtistTitle(line)
            if (title.isNotBlank()) {
                tracks.add(ImportedTrackEntry(title = title, artist = artist))
            }
        }
        return ImportedPlaylistResult(fallbackName, "Plain Text", tracks)
    }

    /** Exports any Musify [Playlist] to standard UTF-8 M3U8 text. */
    fun exportToM3u8(playlist: Playlist): String = buildString {
        append("#EXTM3U\n")
        append("#PLAYLIST:").append(playlist.name.replace("\n", " ")).append('\n')
        for (song: Song in playlist.songs) {
            val dur = song.durationSec.coerceAtLeast(0L)
            val label = if (song.artist.isNotBlank()) "${song.artist} - ${song.title}" else song.title
            append("#EXTINF:").append(dur).append(',').append(label.replace("\n", " ")).append('\n')
            val ref = song.localUri.ifBlank { song.youtubeUrl.ifBlank { "https://music.youtube.com/watch?v=${song.id}" } }
            append(ref).append('\n')
        }
    }

    private fun looksLikeCsvHeader(firstLine: String): Boolean {
        val lower = firstLine.lowercase()
        return lower.contains(',') &&
            (lower.contains("track") || lower.contains("title") || lower.contains("song")) &&
            lower.contains("artist")
    }

    private fun splitArtistTitle(raw: String): Pair<String, String> {
        val sepIdx = raw.indexOf(" - ")
        return if (sepIdx > 0 && sepIdx + 3 < raw.length) {
            raw.substring(0, sepIdx).trim() to raw.substring(sepIdx + 3).trim()
        } else {
            "" to raw.trim()
        }
    }

    /** RFC-4180 compliant single-row CSV parser handling quoted commas and escaped `""`. */
    internal fun parseCsvRow(row: String): List<String> {
        val cols = ArrayList<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < row.length) {
            val c = row[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < row.length && row[i + 1] == '"') {
                        sb.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    sb.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        cols.add(sb.toString())
                        sb.setLength(0)
                    }
                    else -> sb.append(c)
                }
            }
            i++
        }
        cols.add(sb.toString())
        return cols
    }
}
