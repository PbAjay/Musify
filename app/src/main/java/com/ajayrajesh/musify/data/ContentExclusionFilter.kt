package com.ajayrajesh.musify.data

import com.ajayrajesh.musify.model.Song
import java.io.File

/**
 * Clean-room Excluded Artists Store & AI-Generated Slop Content Filter
 * (inspired by Levyra's `ArtistExclusions.kt` & `AiMusicFilter.kt`).
 *
 * - Lets listeners block specific artists from mixes, radio, and Autoplay.
 * - Optional AI-Slop Filter screens obvious synthetic/AI-generated cover uploads
 *   (e.g., `"AI Cover"`, `"Suno AI"`, `"Udio"`, `"AI Voice"`) using local heuristics.
 * - 100% local persistence, zero telemetry.
 */
class ContentExclusionFilter(
    private val storageFile: File? = null
) {
    private val lock = Any()
    private val excludedArtists = LinkedHashSet<String>()

    @Volatile
    var aiSlopFilterEnabled: Boolean = false

    init {
        loadSafely()
    }

    fun excludeArtist(artistName: String): Boolean {
        val norm = normalizeArtist(artistName) ?: return false
        synchronized(lock) {
            val added = excludedArtists.add(norm)
            if (added) persistSafely()
            return added
        }
    }

    fun unexcludeArtist(artistName: String): Boolean {
        val norm = normalizeArtist(artistName) ?: return false
        synchronized(lock) {
            val removed = excludedArtists.remove(norm)
            if (removed) persistSafely()
            return removed
        }
    }

    fun listExcludedArtists(): List<String> = synchronized(lock) { excludedArtists.toList() }

    fun isArtistExcluded(artistField: String): Boolean {
        if (artistField.isBlank()) return false
        val low = artistField.lowercase()
        synchronized(lock) {
            return excludedArtists.any { blocked -> low.contains(blocked) }
        }
    }

    fun isSuspectedAiSlop(song: Song): Boolean {
        val hay = "${song.title} ${song.artist} ${song.album}".lowercase()
        return AI_SLOP_PATTERNS.any { it.containsMatchIn(hay) }
    }

    fun shouldFilterOut(song: Song): Boolean {
        if (isArtistExcluded(song.artist)) return true
        if (aiSlopFilterEnabled && isSuspectedAiSlop(song)) return true
        return false
    }

    fun filterSongs(songs: List<Song>): List<Song> = songs.filterNot { shouldFilterOut(it) }

    private fun normalizeArtist(raw: String): String? {
        val clean = raw.trim().lowercase().replace("\n", " ").replace("\r", " ")
        return clean.takeIf { it.length >= 2 && it.length <= 80 }
    }

    private fun loadSafely() {
        val file = storageFile ?: return
        if (!file.exists() || file.length() <= 0L || file.length() > MAX_FILE_BYTES) return
        try {
            val lines = file.readLines(Charsets.UTF_8)
            synchronized(lock) {
                for (line in lines) {
                    val norm = normalizeArtist(line) ?: continue
                    excludedArtists.add(norm)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun persistSafely() {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            val payload = excludedArtists.joinToString("\n")
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(payload, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val MAX_FILE_BYTES = 32L * 1024L
        private val AI_SLOP_PATTERNS = listOf(
            Regex("""\bai\s+cover\b"""),
            Regex("""\bai\s+voice\b"""),
            Regex("""\bai\s+generated\b"""),
            Regex("""\bsuno\s*ai\b"""),
            Regex("""\budio\s*ai\b"""),
            Regex("""\bmade\s+with\s+ai\b""")
        )
    }
}
