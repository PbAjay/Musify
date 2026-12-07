package com.ajayrajesh.musify.ai

import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.TasteProfile

/**
 * On-device personal music taste analyzer.
 * Learns from every song played, completed, skipped, liked, or searched
 * to dynamically shape personalized recommendations on the Home feed.
 */
class TasteEngine {

    fun analyze(
        history: List<ListeningRecord>,
        likedSongs: List<Song>,
        recentSearches: List<String>
    ): TasteProfile {
        val artistScores = mutableMapOf<String, Int>()
        val genreScores = mutableMapOf<String, Int>()
        var totalMs = 0L

        val now = System.currentTimeMillis()
        for (record in history) {
            totalMs += record.listenedMs.coerceAtLeast(30_000L)
            val ageDays = ((now - record.playedAt) / (1000L * 60 * 60 * 24)).coerceAtLeast(0L)
            val recencyBoost = when {
                ageDays <= 2 -> 4
                ageDays <= 7 -> 3
                ageDays <= 21 -> 2
                else -> 1
            }

            val engagementWeight = when {
                record.completed -> 5 * recencyBoost
                record.skippedEarly -> -2
                else -> 2 * recencyBoost
            }

            val primaryArtist = record.song.artist
                .substringBefore(",")
                .substringBefore("&")
                .trim()
            if (primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", true)) {
                artistScores[primaryArtist] = (artistScores[primaryArtist] ?: 0) + engagementWeight
            }

            for (tag in record.song.tags) {
                genreScores[tag] = (genreScores[tag] ?: 0) + engagementWeight
            }
        }

        // Likes carry strong positive signal
        for (song in likedSongs) {
            val primaryArtist = song.artist.substringBefore(",").trim()
            if (primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", true)) {
                artistScores[primaryArtist] = (artistScores[primaryArtist] ?: 0) + 12
            }
            for (tag in song.tags) {
                genreScores[tag] = (genreScores[tag] ?: 0) + 8
            }
        }

        // Search queries indicate explicit mood/taste interest
        for (query in recentSearches.take(6)) {
            if (!query.contains("http", ignoreCase = true) && query.length in 3..35) {
                genreScores[query.lowercase()] = (genreScores[query.lowercase()] ?: 0) + 4
            }
        }

        val topArtists = artistScores.entries
            .filter { it.value > 0 }
            .sortedByDescending { it.value }
            .take(6)
            .map { it.key to it.value }

        val topGenres = genreScores.entries
            .filter { it.value > 0 }
            .sortedByDescending { it.value }
            .take(6)
            .map { it.key to it.value }

        val recommendedQueries = buildList {
            topArtists.take(3).forEach { (artist, _) ->
                add("$artist best songs")
            }
            topGenres.take(2).forEach { (genre, _) ->
                add("$genre hits songs")
            }
            if (isEmpty()) {
                add("Top Trending Songs 2026")
                add("Malayalam Hit Songs")
                add("Chill Lo-Fi Beats Music")
                add("Global Pop Hits Official Audio")
            }
        }.distinct()

        return TasteProfile(
            topArtists = topArtists,
            topGenres = topGenres,
            totalPlays = history.size,
            totalMinutesListened = totalMs / 60_000L,
            recommendedQueries = recommendedQueries
        )
    }

    fun getHeavyRotation(history: List<ListeningRecord>, likedSongs: List<Song>): List<Song> {
        val songScore = mutableMapOf<String, Int>()
        val songMap = mutableMapOf<String, Song>()

        for (record in history) {
            songMap[record.song.id] = record.song
            val delta = if (record.completed) 4 else if (record.skippedEarly) -1 else 2
            songScore[record.song.id] = (songScore[record.song.id] ?: 0) + delta
        }
        for (song in likedSongs) {
            songMap[song.id] = song
            songScore[song.id] = (songScore[song.id] ?: 0) + 6
        }

        return songScore.entries
            .sortedByDescending { it.value }
            .mapNotNull { songMap[it.key] }
            .take(15)
    }
}
