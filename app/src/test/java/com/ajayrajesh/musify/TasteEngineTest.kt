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
    fun detectsSearchedArtistEvenWithPhoneticSpellingVariant() {
        val songs = listOf(
            Song(id = "1", title = "Sahiba", artist = "Aditya Rikhari"),
            Song(id = "2", title = "Paaro", artist = "Aditya Rikhari"),
            Song(id = "3", title = "Samjho Na", artist = "Aditya Rikhari")
        )
        val detected = engine.detectSearchArtistCandidate("adithya rikhari", songs)
        assertEquals("Aditya Rikhari", detected)
    }

    @Test
    fun rankUpcomingEnforcesArtistDiversityAndLearnsDirectorTags() {
        val current = Song(
            id = "cur",
            title = "Track A",
            artist = "Anirudh Ravichander",
            tags = listOf("tamil", "composer:Anirudh Ravichander")
        )
        val candidates = listOf(
            Song(id = "a1", title = "Song 1", artist = "Anirudh Ravichander", tags = listOf("tamil")),
            Song(id = "a2", title = "Song 2", artist = "Anirudh Ravichander", tags = listOf("tamil")),
            Song(id = "a3", title = "Song 3", artist = "Anirudh Ravichander", tags = listOf("tamil")),
            Song(id = "b1", title = "Song 4", artist = "Sai Abhyankkar", tags = listOf("tamil")),
            Song(id = "c1", title = "Song 5", artist = "A. R. Rahman", tags = listOf("tamil")),
            Song(id = "d1", title = "Song 6", artist = "Jakes Bejoy", tags = listOf("malayalam"))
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
        // First upcoming track must NOT repeat Anirudh back-to-back when other artists exist
        assertTrue(ranked.first().artist != "Anirudh Ravichander")
        // Verify composer tag is recognized by TasteEngine.analyze()
        val profile = engine.analyze(history, emptyList(), emptyList())
        assertNotNull(profile.topDirectors.firstOrNull { it.first.contains("Anirudh", ignoreCase = true) })
    }
}
