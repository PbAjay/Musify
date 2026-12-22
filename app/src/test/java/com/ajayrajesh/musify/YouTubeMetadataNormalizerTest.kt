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
    fun rejectsGenericMixAndRadioStyleTitles() {
        listOf(
            "Malayalam Hits Mix", "Chill Mix", "My Mix 1", "Supermix - Arijit Singh",
            "Best Romantic Songs Mix", "Late Night Radio Mix", "Workout Mix Playlist"
        ).forEach {
            assertTrue(it, YouTubeMetadataNormalizer.isUnwantedVideoOrMix(null, it, durationSec = 200))
        }
    }

    @Test
    fun keepsLegitimateSongsThatMentionMixOrRadio() {
        listOf("Song Name (Radio Edit)", "Song Name (Extended Mix)", "Song Name - 2011 Mix", "Mixed Emotions", "Remix Kings")
            .forEach {
                assertFalse(it, YouTubeMetadataNormalizer.isUnwantedVideoOrMix(null, it, durationSec = 210, fromYouTubeMusicSongs = true))
            }
    }

    @Test
    fun queueAdmissionGateRejectsMixesButAdmitsOfflineFiles() {
        val mix = com.ajayrajesh.musify.model.Song(id = "abc12345678", title = "Malayalam Hits Mix", artist = "YouTube", durationSec = 240L,
            youtubeUrl = "https://music.youtube.com/watch?v=abc12345678&list=RDabc12345678")
        val song = com.ajayrajesh.musify.model.Song(id = "dQw4w9WgXcQ", title = "Sahiba", artist = "Aditya Rikhari", durationSec = 191L,
            youtubeUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        val offline = mix.copy(localUri = "content://local/1")
        assertFalse(YouTubeMetadataNormalizer.isQueueAdmissible(mix))
        assertTrue(YouTubeMetadataNormalizer.isQueueAdmissible(song))
        assertTrue(YouTubeMetadataNormalizer.isQueueAdmissible(offline))
    }

    private fun song(title: String, dur: Long = 210L, url: String = "https://www.youtube.com/watch?v=abc12345678", local: String = "") =
        com.ajayrajesh.musify.model.Song(id = "abc12345678", title = title, artist = "Artist", durationSec = dur, youtubeUrl = url, localUri = local)

    @Test
    fun queueGateIsStrictForReactionsInterviewsPodcastsAndMixUrls() {
        listOf("Singer Reaction to Song", "Exclusive Interview with Singer", "Tech Podcast Episode 12", "Making of Song", "Behind the Scenes")
            .forEach { assertFalse(it, YouTubeMetadataNormalizer.isQueueAdmissible(song(it))) }
        assertFalse(YouTubeMetadataNormalizer.isQueueAdmissible(song("Fine Song", url = "https://music.youtube.com/watch?v=abc12345678&list=RDabc12345678")))
        assertFalse(YouTubeMetadataNormalizer.isQueueAdmissible(song("Fine Song", url = "https://music.youtube.com/watch?v=abc12345678&start_radio=1")))
    }

    @Test
    fun queueGateAdmitsNormalSongsUnknownDurationAndLocalFiles() {
        assertTrue(YouTubeMetadataNormalizer.isQueueAdmissible(song("Sahiba")))
        assertTrue(YouTubeMetadataNormalizer.isQueueAdmissible(song("Sahiba", dur = 0L)))
        assertTrue(YouTubeMetadataNormalizer.isQueueAdmissible(song("Podcast Mix Hits", local = "content://x/1")))
        assertTrue(YouTubeMetadataNormalizer.isQueueAdmissible(song("Song Name (Radio Edit)")))
        assertFalse(YouTubeMetadataNormalizer.isQueueAdmissible(song("Rathinamo (Instrumental Version)")))
        assertFalse(YouTubeMetadataNormalizer.isQueueAdmissible(song("Rathinamo X Yaarukkum Sollaama")))
        assertTrue(YouTubeMetadataNormalizer.isUnwantedVideoOrMix(null, "Rathinamo", channel = "DJ VIM", durationSec = 200))
        assertTrue(YouTubeMetadataNormalizer.isUnwantedVideoOrMix(null, "Rathinamo Muthinamo", channel = "DJ Hari", durationSec = 200))
        assertTrue(YouTubeMetadataNormalizer.isUnwantedVideoOrMix(null, "Rathinamo song- female version", channel = "Tamil Song lyrics", durationSec = 180))
        assertEquals("rathinamo", YouTubeMetadataNormalizer.coreTrackKey("Rathinamo (Instrumental Version)"))
        assertEquals("rathinamo", YouTubeMetadataNormalizer.coreTrackKey("Rathinamo (Female Version)"))
    }

    @Test
    fun probeSelectionKeepsUnknownCandidatesWhenOnlySomeWereRejected() {
        // 403 on A, timeouts on B/C/D -> B and C must still be tried (previously returned null)
        val batch = listOf("A", "B", "C", "D")
        assertEquals(listOf("B", "C"), pickStreamsAfterProbe(batch, emptyList(), setOf("A")))
        // everything positively rejected -> nothing playable
        assertEquals(null, pickStreamsAfterProbe(batch, emptyList(), batch.toSet()))
        // verified always wins
        assertEquals(listOf("D"), pickStreamsAfterProbe(batch, listOf("D"), setOf("A")))
    }

    @Test
    fun queueGateRejectsNonMusicUploadsEvenWithMusicYoutubeUrl() {
        val u = "https://music.youtube.com/watch?v=abc12345678"
        listOf("My Daily Vlog", "Minecraft Gameplay Part 3", "iPhone Unboxing", "Guitar Tutorial", "Episode 5", "Phone Review")
            .forEach { assertFalse(it, YouTubeMetadataNormalizer.isQueueAdmissible(song(it, url = u))) }
        // ambiguous single words stay allowed: they are real song titles
        listOf("Scene", "Clip", "News", "Review").forEach {
            assertTrue(it, YouTubeMetadataNormalizer.isQueueAdmissible(song(it, url = u)))
        }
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
