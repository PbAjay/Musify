package com.ajayrajesh.musify.wrapped

import android.content.Context
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.WrappedArchiveSnapshot
import com.ajayrajesh.musify.model.WrappedArtistItem
import com.ajayrajesh.musify.model.WrappedTrackItem
import com.google.gson.Gson
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class WrappedStore(context: Context) {

    private val wrappedDir: File = File(context.filesDir, "wrapped_archive").apply {
        if (!exists()) mkdirs()
    }
    private val gson = Gson()

    fun archiveFileForYear(year: Int = currentYear()): File {
        return File(wrappedDir, "musify_wrapped_$year.json")
    }

    fun purgeExpiredWrapped(maxAgeDays: Int = DEFAULT_WRAPPED_TTL_DAYS): Int {
        var deletedCount = 0
        val cutoffMs = System.currentTimeMillis() - maxAgeDays.toLong() * 24L * 60L * 60L * 1000L
        wrappedDir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoffMs) {
                if (file.delete()) deletedCount++
            }
        }
        return deletedCount
    }

    fun clearAllWrappedArchives(): Int {
        var deletedCount = 0
        wrappedDir.listFiles()?.forEach { file ->
            if (file.isFile && file.delete()) deletedCount++
        }
        return deletedCount
    }

    fun buildAndSaveSnapshot(
        history: List<ListeningRecord>,
        likedSongs: List<Song>,
        year: Int = currentYear()
    ): WrappedArchiveSnapshot {
        val now = System.currentTimeMillis()
        val expiresAt = now + DEFAULT_WRAPPED_TTL_DAYS.toLong() * 24L * 60L * 60L * 1000L

        val songCounts = mutableMapOf<String, Int>()
        val songMinutesMap = mutableMapOf<String, Long>()
        val songObjMap = mutableMapOf<String, Song>()
        val artistCounts = mutableMapOf<String, Int>()
        val artistArtMap = mutableMapOf<String, String>()
        val vibeCounts = mutableMapOf<String, Int>()

        var totalMs = 0L

        for (rec in history) {
            val ms = rec.listenedMs.coerceAtLeast(35_000L)
            totalMs += ms
            songObjMap[rec.song.id] = rec.song
            songCounts[rec.song.id] = (songCounts[rec.song.id] ?: 0) + 1
            songMinutesMap[rec.song.id] = (songMinutesMap[rec.song.id] ?: 0L) + (ms / 60_000L).coerceAtLeast(1L)

            val primaryArtist = rec.song.artist
                .substringBefore(",")
                .substringBefore("&")
                .trim()
            if (primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", true)) {
                artistCounts[primaryArtist] = (artistCounts[primaryArtist] ?: 0) + 1
                if (artistArtMap[primaryArtist].isNullOrBlank() && rec.song.thumbnailUrl.isNotBlank()) {
                    artistArtMap[primaryArtist] = rec.song.thumbnailUrl
                }
            }

            for (tag in rec.song.tags) {
                vibeCounts[tag] = (vibeCounts[tag] ?: 0) + 1
            }
        }

        for (liked in likedSongs) {
            if (!songObjMap.containsKey(liked.id)) {
                songObjMap[liked.id] = liked
                songCounts[liked.id] = 1
                songMinutesMap[liked.id] = 3L
            }
            val primaryArtist = liked.artist.substringBefore(",").trim()
            if (primaryArtist.isNotBlank() && artistCounts[primaryArtist] == null) {
                artistCounts[primaryArtist] = 1
                if (liked.thumbnailUrl.isNotBlank()) {
                    artistArtMap[primaryArtist] = liked.thumbnailUrl
                }
            }
        }

        val rankedSongs = songCounts.entries
            .sortedByDescending { it.value }
            .take(10)
            .mapNotNull { (id, plays) ->
                songObjMap[id]?.let { s ->
                    WrappedTrackItem(
                        song = s,
                        playCount = plays,
                        minutes = songMinutesMap[id] ?: (plays * 3L)
                    )
                }
            }

        val rankedArtists = artistCounts.entries
            .sortedByDescending { it.value }
            .take(8)
            .map { (name, count) ->
                WrappedArtistItem(
                    name = name,
                    playCount = count,
                    artworkUrl = artistArtMap[name].orEmpty()
                )
            }

        val dominantVibe = vibeCounts.maxByOrNull { it.value }?.key
            ?.replaceFirstChar { it.uppercase() }
            ?: if (rankedArtists.isNotEmpty()) "Sonic Explorer" else "Fresh Start"

        val snapshot = WrappedArchiveSnapshot(
            year = year,
            generatedAtMs = now,
            expiresAtMs = expiresAt,
            totalMinutes = (totalMs / 60_000L).coerceAtLeast(if (rankedSongs.isNotEmpty()) 1L else 0L),
            totalStreams = history.size,
            uniqueTracks = songObjMap.size,
            uniqueArtists = artistCounts.size,
            topSong = rankedSongs.firstOrNull()?.song,
            topSongPlays = rankedSongs.firstOrNull()?.playCount ?: 0,
            topArtist = rankedArtists.firstOrNull()?.name,
            topArtistArtUrl = rankedArtists.firstOrNull()?.artworkUrl.orEmpty(),
            topArtistPlays = rankedArtists.firstOrNull()?.playCount ?: 0,
            topSongs = rankedSongs,
            topArtists = rankedArtists,
            dominantVibe = dominantVibe,
            isTemporarySeason = true
        )

        runCatching {
            archiveFileForYear(year).writeText(gson.toJson(snapshot), Charsets.UTF_8)
        }
        return snapshot
    }

    private fun currentYear(): Int {
        return SimpleDateFormat("yyyy", Locale.US).format(Date()).toIntOrNull() ?: 2026
    }

    companion object {
        const val DEFAULT_WRAPPED_TTL_DAYS = 90

        fun formatExpiryDate(epochMs: Long): String {
            return SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(epochMs))
        }
    }
}
