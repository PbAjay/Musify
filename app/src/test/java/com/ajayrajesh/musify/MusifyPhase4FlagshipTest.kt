package com.ajayrajesh.musify

import com.ajayrajesh.musify.ai.AudioVibeVector
import com.ajayrajesh.musify.ai.CompletionWeightedSeedRanker
import com.ajayrajesh.musify.ai.QuantizedVibeRadioIndex
import com.ajayrajesh.musify.alarm.FmChimeSynthesizer
import com.ajayrajesh.musify.alarm.GentleWakeAlarm
import com.ajayrajesh.musify.alarm.GentleWakeAlarmStore
import com.ajayrajesh.musify.alarm.GentleWakeCalculator
import com.ajayrajesh.musify.data.PlaylistFolderStore
import com.ajayrajesh.musify.data.UniversalPlaylistImporter
import com.ajayrajesh.musify.insights.MusifyWrappedEngine
import com.ajayrajesh.musify.insights.TimeMachineEngine
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.recognition.AudioFingerprintRecognizer
import com.ajayrajesh.musify.recognition.LocalAcousticFingerprintIndex
import com.ajayrajesh.musify.security.ScheduledVaultBackupPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.DayOfWeek
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.sin

class MusifyPhase4FlagshipTest {

    @Test
    fun acousticFingerprintConstellationMatchesShiftedClipAndRejectsWrongSong() {
        val sr = AudioFingerprintRecognizer.SAMPLE_RATE_HZ
        // Build a 4-second synthetic harmonic chord progression for Track A
        val trackAPcm = ShortArray(sr * 4) { i ->
            val t = i.toDouble() / sr.toDouble()
            val f1 = if (t < 2.0) 440.0 else 523.25
            val f2 = if (t < 2.0) 880.0 else 1046.5
            val f3 = 2_200.0 + 180.0 * sin(2.0 * PI * 0.5 * t)
            val s = 0.35 * sin(2.0 * PI * f1 * t) +
                0.28 * sin(2.0 * PI * f2 * t) +
                0.22 * sin(2.0 * PI * f3 * t)
            (s * 30_000.0).toInt().toShort()
        }
        // Track B with completely different frequencies
        val trackBPcm = ShortArray(sr * 4) { i ->
            val t = i.toDouble() / sr.toDouble()
            val s = 0.35 * sin(2.0 * PI * 310.0 * t) +
                0.28 * sin(2.0 * PI * 1_320.0 * t) +
                0.22 * sin(2.0 * PI * 4_100.0 * t)
            (s * 30_000.0).toInt().toShort()
        }

        val fpA = AudioFingerprintRecognizer.fromPcm16Shorts(trackAPcm, sr)
        val fpB = AudioFingerprintRecognizer.fromPcm16Shorts(trackBPcm, sr)
        assertTrue("Expected peaks > 20, got ${fpA.peaks.size}", fpA.peaks.size > 20)
        assertTrue("Expected hashes > 30, got ${fpA.hashes.size}", fpA.hashes.size > 30)
        assertTrue(fpA.toEncodedSignature().isNotBlank())

        val index = LocalAcousticFingerprintIndex()
        index.indexTrack("track_a", "Midnight Echo", "Artist A", fpA)
        index.indexTrack("track_b", "Solar Wind", "Artist B", fpB)

        // Take a 2.5-second slice starting at 0.75 s inside Track A
        val clip = trackAPcm.copyOfRange((sr * 0.75).toInt(), (sr * 3.25).toInt())
        val queryFp = AudioFingerprintRecognizer.fromPcm16Shorts(clip, sr)
        val match = index.match(queryFp, minVotes = 5)
        assertNotNull("Expected acoustic match for Track A clip", match)
        assertEquals("track_a", match!!.trackId)
        assertTrue("Expected offset near 0.75s, got ${match.estimatedOffsetSec}", match.estimatedOffsetSec in 0.45..1.05)
    }

    @Test
    fun wrappedAndTimeMachineComputeStreaksPersonasAndCapsules() {
        val song1 = Song(id = "s1", title = "Starlight", artist = "Nova", durationSec = 200)
        val song2 = Song(id = "s2", title = "Ocean", artist = "Drift", durationSec = 180)
        val zone = ZoneOffset.UTC
        val day1 = ZonedDateTime.of(2026, 11, 10, 23, 15, 0, 0, zone).toInstant().toEpochMilli()
        val day2 = ZonedDateTime.of(2026, 11, 11, 23, 30, 0, 0, zone).toInstant().toEpochMilli()
        val day3 = ZonedDateTime.of(2026, 11, 12, 23, 45, 0, 0, zone).toInstant().toEpochMilli()
        val decDay = ZonedDateTime.of(2026, 12, 2, 23, 10, 0, 0, zone).toInstant().toEpochMilli()

        val history = listOf(
            ListeningRecord(song1, day1, 200_000L, completed = true, skippedEarly = false),
            ListeningRecord(song1, day2, 200_000L, completed = true, skippedEarly = false),
            ListeningRecord(song2, day3, 180_000L, completed = true, skippedEarly = false),
            ListeningRecord(song1, decDay, 195_000L, completed = true, skippedEarly = false)
        )

        val wrapped = MusifyWrappedEngine.buildWrapped(history, zoneId = zone)
        assertEquals(4, wrapped.totalPlays)
        assertEquals(3, wrapped.longestStreakDays)
        assertEquals("Midnight Audiophile", wrapped.listenerPersona)
        assertEquals("s1", wrapped.topSongs.first().song.id)
        assertEquals("Nova", wrapped.topArtists.first().artist)

        val monthly = TimeMachineEngine.buildMonthlyCapsules(history, zoneId = zone)
        assertEquals(2, monthly.size)
        assertEquals("2026-12", monthly[0].periodKey)
        assertEquals("2026-11", monthly[1].periodKey)

        val weekly = TimeMachineEngine.buildWeeklyCapsules(history, zoneId = zone)
        assertEquals(2, weekly.size)
    }

    @Test
    fun quantizedVibeIndexFindsClosestTrackAndRanksCompletionSeeds() {
        val tmp = File.createTempFile("musify_vibe_test_", ".tsv")
        try {
            val idx = QuantizedVibeRadioIndex(tmp)
            idx.upsert("edm_1", AudioVibeVector.fromRawMetrics(128f, 0.92f, 0.90f, 0.50f, 0.85f, 0.30f, 6f, 0.85f))
            idx.upsert("edm_2", AudioVibeVector.fromRawMetrics(126f, 0.88f, 0.86f, 0.52f, 0.80f, 0.34f, 7f, 0.82f))
            idx.upsert("ambient_1", AudioVibeVector.fromRawMetrics(65f, 0.15f, 0.12f, 0.70f, 0.20f, 0.10f, 18f, 0.25f))

            val reloaded = QuantizedVibeRadioIndex(tmp)
            val neighbors = reloaded.querySimilarToTrack("edm_1", limit = 2)
            assertEquals(2, neighbors.size)
            assertEquals("edm_2", neighbors.first().trackId)
            assertTrue(neighbors.first().similarity > neighbors.last().similarity)
        } finally {
            tmp.delete()
        }

        val fav = Song(id = "fav", title = "Favorite", artist = "A")
        val skipped = Song(id = "skip", title = "Skipped", artist = "B")
        val ranked = CompletionWeightedSeedRanker.selectSmartSeeds(
            likedSongs = listOf(fav),
            playlists = listOf(Playlist(name = "Gym", songs = listOf(fav))),
            history = listOf(
                ListeningRecord(fav, 1L, 180_000L, completed = true, skippedEarly = false),
                ListeningRecord(skipped, 2L, 8_000L, completed = false, skippedEarly = true)
            )
        )
        assertEquals("fav", ranked.first().song.id)
        assertTrue(ranked.first().score > ranked.last().score)
    }

    @Test
    fun playlistFoldersAndUniversalImporterHandleM3u8AndQuotedCsv() {
        val tmp = File.createTempFile("musify_folders_test_", ".tsv")
        try {
            val store = PlaylistFolderStore(tmp)
            val folder = store.createFolder("Workout Mixes", "#FF5500")
            assertNotNull(folder)
            assertTrue(store.assignPlaylistToFolder("pl_1", folder!!.id))

            val reloaded = PlaylistFolderStore(tmp)
            assertEquals(1, reloaded.getAllFolders().size)
            assertEquals(listOf("pl_1"), reloaded.getAllFolders().first().playlistIds)
            reloaded.pruneOrphanPlaylists(emptySet())
            assertTrue(reloaded.getAllFolders().first().playlistIds.isEmpty())
        } finally {
            tmp.delete()
        }

        val m3u = """
            #EXTM3U
            #PLAYLIST:Late Night Drive
            #EXTINF:215,The Weeknd - Blinding Lights
            https://music.youtube.com/watch?v=fHI8X4OXluQ
            #EXTINF:268,Arijit Singh - Kesariya
            https://music.youtube.com/watch?v=BddP6PYo2gs
        """.trimIndent()
        val m3uRes = UniversalPlaylistImporter.importAuto(m3u)
        assertEquals("Late Night Drive", m3uRes.name)
        assertEquals("M3U8", m3uRes.formatLabel)
        assertEquals(2, m3uRes.tracks.size)
        assertEquals("The Weeknd", m3uRes.tracks[0].artist)
        assertEquals("Blinding Lights", m3uRes.tracks[0].title)
        assertEquals(215L, m3uRes.tracks[0].durationSec)

        val csv = """
            Track Name,Artist Name(s),Album Name,Duration (ms)
            "Hello, World","Daft Punk; Pharrell","Random Access Memories",248000
            "Nights","Frank Ocean","Blonde",307000
        """.trimIndent()
        val csvRes = UniversalPlaylistImporter.importAuto(csv, "Spotify Export")
        assertEquals("CSV", csvRes.formatLabel)
        assertEquals(2, csvRes.tracks.size)
        assertEquals("Hello, World", csvRes.tracks[0].title)
        assertEquals("Daft Punk, Pharrell", csvRes.tracks[0].artist)
        assertEquals(248L, csvRes.tracks[0].durationSec)

        val exported = UniversalPlaylistImporter.exportToM3u8(
            Playlist(name = "Exported", songs = listOf(Song("abc12345678", "Track", "Artist", durationSec = 180)))
        )
        assertTrue(exported.startsWith("#EXTM3U"))
        assertTrue(exported.contains("#EXTINF:180,Artist - Track"))
    }

    @Test
    fun gentleWakeAlarmScheduleRampAndFmSynthAreSafe() {
        val monday = ZonedDateTime.of(2026, 12, 21, 7, 30, 0, 0, ZoneOffset.UTC) // Monday
        val alarm = GentleWakeAlarm(
            label = "School Wake",
            hour24 = 6,
            minute = 45,
            repeatDays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)
        )
        val next = GentleWakeCalculator.computeNextTrigger(alarm, monday)
        assertNotNull(next)
        assertEquals(DayOfWeek.WEDNESDAY, next!!.dayOfWeek)
        assertEquals(6, next.hour)
        assertEquals(45, next.minute)

        // Volume ramp must climb monotonically from 0.03f -> 0.85f
        val v0 = GentleWakeCalculator.volumeAtElapsedMs(0L, 60, 0.85f)
        val vMid = GentleWakeCalculator.volumeAtElapsedMs(30_000L, 60, 0.85f)
        val vEnd = GentleWakeCalculator.volumeAtElapsedMs(60_000L, 60, 0.85f)
        assertTrue(v0 < vMid && vMid < vEnd)
        assertEquals(0.85f, vEnd, 1e-4f)

        val tmp = File.createTempFile("musify_alarm_test_", ".tsv")
        try {
            val store = GentleWakeAlarmStore(tmp)
            store.upsert(alarm)
            val reloaded = GentleWakeAlarmStore(tmp)
            assertEquals(1, reloaded.getAll().size)
            assertEquals("School Wake", reloaded.getAll().first().label)
        } finally {
            tmp.delete()
        }

        val pcm = FmChimeSynthesizer.synthesizePcm16(FmChimeSynthesizer.Preset.MORNING_CHORD)
        assertTrue(pcm.size > 20_000)
        assertTrue("Expected audible FM chime waveform", pcm.maxOf { kotlin.math.abs(it.toInt()) } > 2_000)
    }

    @Test
    fun scheduledVaultBackupRotatesAndDetectsCorruption() {
        val dir = Files.createTempDirectory("musify_vault_backup_test_").toFile()
        try {
            var now = 1_700_000_000_000L
            val planner = ScheduledVaultBackupPlanner(
                backupDir = dir,
                intervalMs = 1_000L,
                maxBackupsToKeep = 3,
                clockMs = { now }
            )
            assertTrue(planner.isBackupDue())

            repeat(5) { idx ->
                now += 2_000L
                val entry = planner.writeBackup("encrypted-snapshot-$idx".toByteArray())
                assertTrue(planner.verifyIntegrity(entry))
            }

            // Retention keeps only the 3 newest snapshots.
            val remaining = planner.listBackups()
            assertEquals(3, remaining.size)
            assertFalse(planner.isBackupDue())

            // Tampering with a backup file must fail SHA-256 verification.
            val latest = remaining.first()
            latest.file.writeBytes("corrupted-bytes".toByteArray())
            assertFalse(planner.verifyIntegrity(latest))
        } finally {
            dir.deleteRecursively()
        }
    }
}
