package com.ajayrajesh.musify.wrapped

import android.content.Context
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.WrappedArchiveSnapshot
import com.ajayrajesh.musify.model.WrappedArtistItem
import com.ajayrajesh.musify.model.WrappedGenreItem
import com.ajayrajesh.musify.model.WrappedPlaylistItem
import com.ajayrajesh.musify.model.WrappedTrackItem
import com.google.gson.Gson
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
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
        playlists: List<Playlist> = emptyList(),
        year: Int = currentYear()
    ): WrappedArchiveSnapshot {
        val now = System.currentTimeMillis()
        val expiresAt = now + DEFAULT_WRAPPED_TTL_DAYS.toLong() * 24L * 60L * 60L * 1000L
        val dayMs = 24L * 60L * 60L * 1000L

        val songCounts = mutableMapOf<String, Int>()
        val songMsMap = mutableMapOf<String, Long>()
        val songObjMap = mutableMapOf<String, Song>()
        val artistCounts = mutableMapOf<String, Int>()
        val artistArtMap = mutableMapOf<String, String>()
        val artistSongCounts = mutableMapOf<String, MutableMap<String, Int>>()
        val artistDays = mutableMapOf<String, MutableSet<Long>>()
        val artistFirstMs = mutableMapOf<String, Long>()
        val vibeCounts = mutableMapOf<String, Int>()
        val genreSample = mutableMapOf<String, Song>()

        var totalMs = 0L

        for (rec in history) {
            val maxAllowedMs = if (rec.song.durationSec > 0L) {
                rec.song.durationSec * 1000L
            } else {
                600_000L
            }
            val ms = rec.listenedMs.coerceIn(0L, maxAllowedMs)
            totalMs += ms
            songObjMap[rec.song.id] = rec.song
            songCounts[rec.song.id] = (songCounts[rec.song.id] ?: 0) + 1
            songMsMap[rec.song.id] = (songMsMap[rec.song.id] ?: 0L) + ms

            val primaryArtist = primaryArtistOf(rec.song)
            if (primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", true)) {
                artistCounts[primaryArtist] = (artistCounts[primaryArtist] ?: 0) + 1
                if (artistArtMap[primaryArtist].isNullOrBlank() && rec.song.thumbnailUrl.isNotBlank()) {
                    artistArtMap[primaryArtist] = rec.song.thumbnailUrl
                }
                val perSong = artistSongCounts.getOrPut(primaryArtist) { mutableMapOf() }
                perSong[rec.song.id] = (perSong[rec.song.id] ?: 0) + 1
                artistDays.getOrPut(primaryArtist) { mutableSetOf() }.add(rec.playedAt / dayMs)
                val prev = artistFirstMs[primaryArtist]
                if (prev == null || rec.playedAt < prev) artistFirstMs[primaryArtist] = rec.playedAt
            }

            for (tag in rec.song.tags) {
                vibeCounts[tag] = (vibeCounts[tag] ?: 0) + 1
                if (!genreSample.containsKey(tag)) genreSample[tag] = rec.song
            }
        }

        for (liked in likedSongs) {
            if (!songObjMap.containsKey(liked.id)) {
                songObjMap[liked.id] = liked
                songCounts[liked.id] = 1
                songMsMap[liked.id] = 0L
            }
            val primaryArtist = primaryArtistOf(liked)
            if (primaryArtist.isNotBlank() && artistCounts[primaryArtist] == null) {
                artistCounts[primaryArtist] = 1
                if (liked.thumbnailUrl.isNotBlank()) {
                    artistArtMap[primaryArtist] = liked.thumbnailUrl
                }
                artistSongCounts.getOrPut(primaryArtist) { mutableMapOf() }[liked.id] = 1
            }
        }

        val allRankedSongs = songCounts.entries
            .sortedByDescending { it.value }
            .mapNotNull { (id, plays) ->
                songObjMap[id]?.let { s ->
                    val trackMs = songMsMap[id] ?: 0L
                    WrappedTrackItem(
                        song = s,
                        playCount = plays,
                        minutes = trackMs / 60_000L
                    )
                }
            }
        val rankedSongs = allRankedSongs.take(10)

        val totalPlays = history.size.coerceAtLeast(1)
        val rankedArtists = artistCounts.entries
            .sortedByDescending { it.value }
            .take(8)
            .map { (name, count) ->
                val perSong = artistSongCounts[name].orEmpty()
                val topSongId = perSong.maxByOrNull { it.value }?.key
                val topSong = topSongId?.let { songObjMap[it] }
                val days = artistDays[name]?.size ?: 0
                val tracks = perSong.size
                WrappedArtistItem(
                    name = name,
                    playCount = count,
                    artworkUrl = artistArtMap[name].orEmpty(),
                    trackCount = tracks,
                    daysListened = days,
                    firstStreamMs = artistFirstMs[name] ?: 0L,
                    sharePercent = count * 100f / totalPlays,
                    listeningPower = (count * 40 + days * 25 + tracks * 35).coerceAtMost(1000),
                    topSongTitle = topSong?.title.orEmpty(),
                    topSongArtUrl = topSong?.thumbnailUrl.orEmpty(),
                    topSong = topSong
                )
            }

        val rankedGenres = vibeCounts.entries
            .sortedByDescending { it.value }
            .take(5)
            .map { (tag, count) ->
                WrappedGenreItem(name = prettyGenre(tag), playCount = count, sampleSong = genreSample[tag])
            }

        val dominantVibe = rankedGenres.firstOrNull()?.name
            ?: if (rankedArtists.isNotEmpty()) "Sonic Explorer" else "Fresh Start"

        val playlistItems = playlists.map { pl ->
            val plays = pl.songs.sumOf { songCounts[it.id] ?: 0 }
            WrappedPlaylistItem(
                id = pl.id,
                name = pl.name,
                playCount = plays,
                coverUrls = pl.songs.map { it.thumbnailUrl }.filter { it.isNotBlank() }.distinct().take(4)
            )
        }
        val listenedPlaylists = playlistItems.filter { it.playCount > 0 }
        val topPlaylists = (if (listenedPlaylists.isNotEmpty()) listenedPlaylists else playlistItems)
            .sortedByDescending { it.playCount }
            .take(5)

        val firstRecord = history.minByOrNull { it.playedAt }
        val cal = Calendar.getInstance()
        val firstYear = firstRecord?.let {
            cal.timeInMillis = it.playedAt
            cal.get(Calendar.YEAR)
        } ?: year
        val firstYearRecords = history.filter {
            cal.timeInMillis = it.playedAt
            cal.get(Calendar.YEAR) == firstYear
        }
        val firstYearTop = firstYearRecords
            .groupBy { it.song.id }
            .maxByOrNull { it.value.size }
        val firstYearSong = firstYearTop?.value?.firstOrNull()?.song
        val firstYearMinutes = (firstYearTop?.value?.sumOf { r ->
            val maxR = if (r.song.durationSec > 0L) r.song.durationSec * 1000L else 600_000L
            r.listenedMs.coerceIn(0L, maxR)
        } ?: 0L) / 60_000L
        val recentCutoff = now - 30L * dayMs
        val stillInRotation = firstYearSong != null &&
            history.any { it.song.id == firstYearSong.id && it.playedAt >= recentCutoff }

        val oldTags = setOf("retro", "classical", "melody", "acoustic", "romantic")
        val youngTags = setOf("phonk", "edm", "swag", "mass", "party", "workout", "kuthu")
        val oldShare = history.count { r -> r.song.tags.any { it in oldTags } }.toFloat() / totalPlays
        val youngShare = history.count { r -> r.song.tags.any { it in youngTags } }.toFloat() / totalPlays
        val listeningAge = if (history.isEmpty()) 0 else
            (18f + oldShare * 38f - youngShare * 6f + (vibeCounts.size.coerceAtMost(12) / 3f))
                .toInt().coerceIn(13, 80)

        val snapshot = WrappedArchiveSnapshot(
            year = year,
            generatedAtMs = now,
            expiresAtMs = expiresAt,
            totalMinutes = totalMs / 60_000L,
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
            isTemporarySeason = true,
            firstPlayMs = firstRecord?.playedAt ?: 0L,
            firstSong = firstRecord?.song,
            genreCount = vibeCounts.size,
            topGenres = rankedGenres,
            listeningAge = listeningAge,
            playlistCount = listenedPlaylists.size.takeIf { it > 0 } ?: playlists.size,
            topPlaylists = topPlaylists,
            firstYear = firstYear,
            firstYearSong = firstYearSong,
            firstYearArtist = firstYearSong?.let { primaryArtistOf(it) }.orEmpty(),
            firstYearMinutes = firstYearMinutes,
            firstYearSongStillInRotation = stillInRotation,
            topSongsForPlaylist = allRankedSongs.take(25).map { it.song }
        )

        runCatching {
            archiveFileForYear(year).writeText(gson.toJson(snapshot), Charsets.UTF_8)
        }
        return snapshot
    }

    private fun primaryArtistOf(song: Song): String =
        song.artist.substringBefore(",").substringBefore("&").trim()

    private fun prettyGenre(tag: String): String = when (tag.lowercase()) {
        "r&b" -> "R&B"
        "edm" -> "EDM"
        "lofi", "lo-fi" -> "Lo-Fi"
        "hip hop" -> "Hip Hop"
        else -> tag.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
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
