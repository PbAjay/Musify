package com.ajayrajesh.musify

import com.ajayrajesh.musify.audio.studio.ExponentialFetchBackoff
import com.ajayrajesh.musify.audio.studio.PedalboardStudioFxChain
import com.ajayrajesh.musify.data.BulkLinkAndPlaylistExporter
import com.ajayrajesh.musify.data.ContentExclusionFilter
import com.ajayrajesh.musify.data.DownloadHealthAuditor
import com.ajayrajesh.musify.data.lyrics.CustomLyricsStore
import com.ajayrajesh.musify.insights.ListeningReceiptBuilder
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.DownloadedTrack
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.player.PersistentQueueAndTombstoneStore
import com.ajayrajesh.musify.ui.components.DynamicGreetingProvider
import com.ajayrajesh.musify.ui.screens.SettingsSearchIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin

class MusifyV170LevyraOpenSpotTest {

    @Test
    fun persistentQueueAndTombstoneStoreRestoresSessionAndBlocksDismissed() {
        val f = File.createTempFile("musify_session_", ".json")
        try {
            val s1 = Song("id1", "Track One", "Artist A", durationSec = 200)
            val s2 = Song("id2", "Track Two", "Artist B", durationSec = 180)
            val store = PersistentQueueAndTombstoneStore(f)
            store.saveSession(s1, listOf(s1, s2), currentIndex = 0, positionMs = 42_000L, contextLabel = "Night Mix")
            store.markDismissed("id2")

            val loaded = PersistentQueueAndTombstoneStore(f).loadSession()
            assertNotNull(loaded)
            assertEquals("id1", loaded!!.currentSong.id)
            assertEquals(42_000L, loaded.positionMs)
            assertEquals(1, store.filterAllowedForAutoQueue(listOf(s1, s2)).size)

            store.clearDismissed("id2")
            assertEquals(2, store.filterAllowedForAutoQueue(listOf(s1, s2)).size)
        } finally {
            f.delete()
        }
    }

    @Test
    fun contentExclusionFilterBlocksArtistsAndAiSlop() {
        val f = File.createTempFile("musify_excl_", ".txt")
        try {
            val filter = ContentExclusionFilter(f)
            filter.excludeArtist("Blocked Artist")
            filter.aiSlopFilterEnabled = true

            val good = Song("1", "Real Song", "Good Band")
            val blocked = Song("2", "Some Track", "Blocked Artist feat. Guest")
            val slop = Song("3", "Hit Song (AI Cover Suno AI)", "Random")

            val kept = filter.filterSongs(listOf(good, blocked, slop))
            assertEquals(listOf("1"), kept.map { it.id })
        } finally {
            f.delete()
        }
    }

    @Test
    fun bulkLinkCaptureAndPlaylistExportM3u8CsvWork() {
        val note = "Check these: https://youtu.be/abcdefghijk, https://music.youtube.com/watch?v=12345678901! and duplicate https://youtu.be/abcdefghijk."
        val urls = BulkLinkAndPlaylistExporter.extractBulkUrls(note)
        assertEquals(2, urls.size)

        val songs = listOf(Song("abcdefghijk", "Hello, World", "Arijit Singh", "Album", 215, youtubeUrl = "https://youtu.be/abcdefghijk"))
        val m3u = BulkLinkAndPlaylistExporter.exportToM3u8("My Mix", songs)
        assertTrue(m3u.startsWith("#EXTM3U"))
        assertTrue(m3u.contains("#EXTINF:215,Arijit Singh - Hello, World"))

        val csv = BulkLinkAndPlaylistExporter.exportToCsv(songs)
        assertTrue(csv.contains("\"Hello, World\""))
    }

    @Test
    fun downloadHealthAuditorDetectsBrokenEntries() {
        val okTrack = DownloadedTrack(song = Song("1", "Good", "A"), quality = AudioQuality.HIGH, qualityLabel = "High", audioCodec = "M4A", bitrateKbps = 128, fileSizeBytes = 3_500_000L, mediaStoreUri = "file:///ok.m4a", fileName = "ok.m4a")
        val zeroTrack = DownloadedTrack(song = Song("2", "Zero", "B"), quality = AudioQuality.HIGH, qualityLabel = "High", audioCodec = "M4A", bitrateKbps = 128, fileSizeBytes = 0L, mediaStoreUri = "file:///zero.m4a", fileName = "zero.m4a")
        val report = DownloadHealthAuditor.audit(listOf(okTrack, zeroTrack)) { it.contains("ok.m4a") }
        assertEquals(1, report.healthyCount)
        assertEquals(1, report.brokenCount)
        assertFalse(report.allHealthy)
    }

    @Test
    fun customLyricsStoreParsesSyncedLrcAndPersistsLocally() {
        val dir = Files.createTempDirectory("musify_custom_lrc_").toFile()
        try {
            val store = CustomLyricsStore(dir)
            val saved = store.saveCustomLyrics("song_42", "[00:05.00]Line one\n[00:10.00]Line two\n[00:15.00]Line three")
            assertNotNull(saved)
            assertEquals(3, saved!!.syncedLines.size)
            assertEquals("Custom Local", store.getCustomLyrics("song_42")?.source)
            assertTrue(store.deleteCustomLyrics("song_42"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun settingsSearchIndexAndOpenSpotGreetingAndReceiptWork() {
        val hits = SettingsSearchIndex.search("chorus")
        assertTrue(hits.any { it.id == "pedalboard" })

        val (nightTitle, _) = DynamicGreetingProvider.greetingForHour(23, "Ajay")
        assertTrue(nightTitle.contains("Ajay"))

        val rec = ListeningRecord(Song("1", "Starboy", "The Weeknd"), System.currentTimeMillis(), 180_000L, true)
        val receipt = ListeningReceiptBuilder.build(listOf(rec, rec), "Ajay")
        assertEquals(2, receipt.totalPlays)
        assertEquals(6L, receipt.totalMinutes)
        assertEquals("Starboy", receipt.items.first().title)
    }

    @Test
    fun pedalboardStudioFxChainAndExponentialBackoffAreStable() {
        val fx = PedalboardStudioFxChain()
        fx.configure(48_000)
        fx.nightListeningEnabled = true
        fx.noiseGateEnabled = true
        fx.tubeWarmthAmount = 0.5f
        fx.stereoChorusMix = 0.35f

        val frame = DoubleArray(2)
        var maxOut = 0.0
        for (i in 0 until 2_000) {
            val s = sin(2.0 * PI * 440.0 * i / 48_000.0) * 0.9
            frame[0] = s; frame[1] = s
            fx.processFrame(frame)
            assertTrue(frame[0].isFinite() && frame[1].isFinite())
            if (i > 400) maxOut = maxOf(maxOut, kotlin.math.abs(frame[0]))
        }
        assertTrue("Expected Night Mode ceiling attenuation, got $maxOut", maxOut < 0.72)

        val backoff = ExponentialFetchBackoff(baseDelayMs = 500L, maxDelayMs = 4_000L, maxRetries = 4)
        assertEquals(500L, backoff.nextDelayMs())
        assertEquals(1_000L, backoff.nextDelayMs())
        assertEquals(2_000L, backoff.nextDelayMs())
        assertEquals(4_000L, backoff.nextDelayMs())
        assertFalse(backoff.canRetry())
    }
}
