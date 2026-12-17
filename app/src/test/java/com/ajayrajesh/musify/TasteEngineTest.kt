package com.ajayrajesh.musify.ai

import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.OnboardingPreferences
import com.ajayrajesh.musify.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteEngineTest {

    private val engine = TasteEngine()

    @Test
    fun detectsArtistFromArtistStudioAndPhoneticVariants() {
        val songs = listOf(
            Song(id = "1", title = "Sahiba", artist = "Aditya Rikhari"),
            Song(id = "2", title = "Paaro", artist = "Aditya Rikhari"),
            Song(id = "3", title = "Samjho Na", artist = "Aditya Rikhari")
        )
        val detected = engine.detectSearchArtistCandidate(
            rawQuery = "adithya rikhari",
            results = songs,
            artistStudioNames = listOf("Aditya Rikhari", "Anirudh Ravichander")
        )
        assertEquals("Aditya Rikhari", detected)
    }

    @Test
    fun rankUpcomingMatchesStructuredDirectorTagsAndEnforcesArtistDiversity() {
        val current = Song(
            id = "cur",
            title = "Track A",
            artist = "Sid Sriram",
            tags = listOf("tamil", "composer:Anirudh Ravichander", "director:Anirudh Ravichander")
        )
        val candidates = listOf(
            Song(id = "a1", title = "Song 1", artist = "Sid Sriram", tags = listOf("tamil")),
            Song(id = "a2", title = "Song 2", artist = "Sid Sriram", tags = listOf("tamil")),
            Song(id = "b1", title = "Song 3", artist = "Jonita Gandhi", tags = listOf("tamil", "director:Anirudh Ravichander")),
            Song(id = "c1", title = "Song 4", artist = "A. R. Rahman", tags = listOf("tamil")),
            Song(id = "d1", title = "Song 5", artist = "Jakes Bejoy", tags = listOf("malayalam"))
        )
        val history = listOf(
            ListeningRecord(song = current, listenedMs = 180_000L, completed = true)
        )
        val ranked = engine.rankUpcomingCandidates(
            candidates = candidates,
            currentSong = current,
            history = history,
            likedSongs = emptyList(),
            onboarding = OnboardingPreferences(completed = true)
        )
        assertTrue(ranked.size >= 4)
        // Must not repeat Sid Sriram immediately when other artists exist
        assertTrue(ranked.first().artist != "Sid Sriram")
        // Verify structured composer/director tag was learned
        val profile = engine.analyze(history, emptyList(), emptyList())
        assertNotNull(profile.topDirectors.firstOrNull { it.first.contains("Anirudh", ignoreCase = true) })
        // Jonita Gandhi (sharing director:Anirudh) should outrank unrelated artists
        assertEquals("Jonita Gandhi", ranked.first().artist)
    }
}
