package com.ajayrajesh.musify.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeMetadataNormalizerTest {

    @Test
    fun rejectsYouTubeMixesVideosAndLongCompilations() {
        assertTrue(YouTubeMetadataNormalizer.isUnwantedVideoOrMix("https://www.youtube.com/watch?v=abc12345678&list=RDabc12345678", "Test Song", durationSec = 210))
        assertTrue(YouTubeMetadataNormalizer.isUnwantedVideoOrMix("https://www.youtube.com/watch?v=abc12345678&start_radio=1", "Test Song", durationSec = 210))
        assertTrue(YouTubeMetadataNormalizer.isUnwantedVideoOrMix(null, "Sweety Video Song | Lucky The Racer Malayalam", durationSec = 261))
        assertTrue(YouTubeMetadataNormalizer.isUnwantedVideoOrMix(null, "Non-Stop 1 Hour LoFi Jukebox Mix", durationSec = 3600))
        assertTrue(YouTubeMetadataNormalizer.isUnwantedVideoOrMix(null, "Full Album Audio Jukebox", durationSec = 1800))
        assertTrue(YouTubeMetadataNormalizer.isUnwantedVideoOrMix(null, "Valid Title", durationSec = 780)) // > 12 min
        assertTrue(YouTubeMetadataNormalizer.isUnwantedVideoOrMix(null, "Short Clip", durationSec = 20)) // < 45 sec
    }

    @Test
    fun acceptsCleanYouTubeMusicStudioSongs() {
        assertFalse(
            YouTubeMetadataNormalizer.isUnwantedVideoOrMix(
                url = "https://music.youtube.com/watch?v=dQw4w9WgXcQ",
                title = "Sahiba",
                channel = "Aditya Rikhari",
                durationSec = 191,
                fromYouTubeMusicSongs = true
            )
        )
        assertFalse(
            YouTubeMetadataNormalizer.isUnwantedVideoOrMix(
                url = "https://music.youtube.com/watch?v=abc12345678",
                title = "Aeroplane (From \"Think Indie\")",
                channel = "Paal Dabba",
                durationSec = 224,
                fromYouTubeMusicSongs = true
            )
        )
    }

    @Test
    fun preservesRealArtistNamesAndNeverWipesAdityaRikhariToUnknownArtist() {
        val res = YouTubeMetadataNormalizer.normalize(
            rawTitle = "Sahiba",
            rawChannel = "Aditya Rikhari",
            artistIsStructuredFromYtm = true
        )
        assertEquals("Sahiba", res.title)
        assertEquals("Aditya Rikhari", res.artist)

        val unstructured = YouTubeMetadataNormalizer.normalize("Paaro", "Aditya Rikhari - Topic")
        assertEquals("Aditya Rikhari", unstructured.artist)
    }

    @Test
    fun phoneticCanonicalizationMatchesSpellingVariants() {
        assertEquals(
            YouTubeMetadataNormalizer.canonicalizePhonetic("Adithya Rikhari"),
            YouTubeMetadataNormalizer.canonicalizePhonetic("Aditya Rikhari")
        )
    }
}
