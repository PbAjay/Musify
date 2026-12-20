package com.ajayrajesh.musify

import com.ajayrajesh.musify.ai.AudioVibeVector
import com.ajayrajesh.musify.ai.VibeAttributesFilter
import com.ajayrajesh.musify.ai.VibeMoodPreset
import com.ajayrajesh.musify.audio.OutputDeviceHistoryStore
import com.ajayrajesh.musify.audio.studio.CrossfeedLevel
import com.ajayrajesh.musify.audio.studio.StereoPcmRingQueue
import com.ajayrajesh.musify.audio.studio.StreamingWavWriter
import com.ajayrajesh.musify.audio.studio.WavBitFormat
import com.ajayrajesh.musify.data.MusicPlatform
import com.ajayrajesh.musify.data.MusicUrlKind
import com.ajayrajesh.musify.data.SafeFilenameAndUrlParser
import com.ajayrajesh.musify.ui.components.BidiTextGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MusifyV163ApexTitanTest {

    @Test
    fun outputDeviceHistoryStorePersistsAndRanksByFrequency() {
        val tmp = File.createTempFile("musify_dev_hist_", ".tsv")
        try {
            var now = 10_000L
            val store = OutputDeviceHistoryStore(tmp, clockMs = { now })
            store.recordRouteUsed("Phone Speaker")
            now += 1000L
            store.recordRouteUsed("USB DAC")
            now += 1000L
            store.recordRouteUsed("USB DAC")
            store.saveDspForRoute("USB DAC", "autoeq:hd600", CrossfeedLevel.MEDIUM)

            val reloaded = OutputDeviceHistoryStore(tmp)
            val routes = reloaded.recentRoutes()
            assertEquals("USB DAC", routes.first().routeLabel)
            assertEquals(2, routes.first().useCount)
            assertEquals("autoeq:hd600", routes.first().preferredAutoEqId)
            assertEquals(CrossfeedLevel.MEDIUM, routes.first().preferredCrossfeed)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun bidiTextGuardDetectsRtlAndLtrCleanly() {
        assertTrue(BidiTextGuard.isRtlDominant("مرحبا بالعالم"))
        assertFalse(BidiTextGuard.isRtlDominant("Blinding Lights"))
        assertFalse(BidiTextGuard.isRtlDominant("മലയാളം"))
    }

    @Test
    fun vibeAttributesFilterRanksMoodPresetsAccurately() {
        val gym = AudioVibeVector.fromRawMetrics(132f, 0.92f, 0.90f, 0.50f, 0.80f, 0.40f, 6f, 0.82f)
        val chill = AudioVibeVector.fromRawMetrics(76f, 0.30f, 0.40f, 0.70f, 0.35f, 0.25f, 14f, 0.32f)

        val gymRanked = VibeAttributesFilter.rankTracks(
            mapOf("gym_track" to gym, "chill_track" to chill),
            VibeMoodPreset.HIGH_ENERGY_GYM.attributes
        )
        assertEquals(1, gymRanked.size)
        assertEquals("gym_track", gymRanked.first().first)
        assertTrue(gymRanked.first().second > 0.85f)

        val chillRanked = VibeAttributesFilter.rankTracks(
            mapOf("gym_track" to gym, "chill_track" to chill),
            VibeMoodPreset.CHILL_FOCUS.attributes
        )
        assertEquals(1, chillRanked.size)
        assertEquals("chill_track", chillRanked.first().first)
    }

    @Test
    fun safeFilenameAndUrlParserSanitizesAndClassifiesCleanly() {
        val safe = SafeFilenameAndUrlParser.sanitizeFilename("../bad:name*?<>|con", "flac")
        assertFalse(safe.contains(".."))
        assertFalse(safe.contains("/"))
        assertTrue(safe.endsWith(".flac"))

        val reserved = SafeFilenameAndUrlParser.sanitizeFilename("CON", "wav")
        assertEquals("Musify_Track.wav", reserved)

        val yt = SafeFilenameAndUrlParser.parseMusicUrl("https://music.youtube.com/playlist?list=PL123456")
        assertNotNull(yt)
        assertEquals(MusicPlatform.YOUTUBE_MUSIC, yt!!.platform)
        assertEquals(MusicUrlKind.PLAYLIST, yt.kind)
        assertEquals("PL123456", yt.mediaId)

        val sp = SafeFilenameAndUrlParser.parseMusicUrl("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT")
        assertNotNull(sp)
        assertEquals(MusicPlatform.SPOTIFY, sp!!.platform)
        assertEquals(MusicUrlKind.TRACK, sp.kind)
    }

    @Test
    fun stereoPcmRingQueueAndStreamingWavWriterWorkFor24BitAndFloat32() {
        val ring = StereoPcmRingQueue(blockFrames = 64, slotCount = 3)
        val l = FloatArray(64) { 0.5f }
        val r = FloatArray(64) { -0.5f }
        assertTrue(ring.offerBlock(l, r))
        assertTrue(ring.offerBlock(l, r))
        assertTrue(ring.offerBlock(l, r))
        assertFalse(ring.offerBlock(l, r)) // Full at 3 slots

        val outL = FloatArray(64)
        val outR = FloatArray(64)
        assertTrue(ring.pollBlock(outL, outR))
        assertEquals(0.5f, outL[0], 1e-6f)
        assertEquals(-0.5f, outR[0], 1e-6f)

        val dir = Files.createTempDirectory("musify_wav_test_").toFile()
        try {
            val wav24 = File(dir, "studio_24.wav")
            StreamingWavWriter(wav24, sampleRateHz = 44_100, channels = 2, format = WavBitFormat.PCM_24_BIT).use { w ->
                w.open()
                w.writeStereoFloatFrames(l, r, 64)
            }
            // 44-byte header + 64 frames * 2 channels * 3 bytes = 428 bytes
            assertEquals(428L, wav24.length())
            val hdr = wav24.readBytes().copyOfRange(0, 4)
            assertEquals("RIFF", String(hdr, Charsets.US_ASCII))

            val wav32 = File(dir, "studio_f32.wav")
            StreamingWavWriter(wav32, sampleRateHz = 48_000, channels = 2, format = WavBitFormat.IEEE_FLOAT_32_BIT).use { w ->
                w.open()
                w.writeStereoFloatFrames(l, r, 64)
            }
            // 44-byte header + 64 frames * 2 channels * 4 bytes = 556 bytes
            assertEquals(556L, wav32.length())
        } finally {
            dir.deleteRecursively()
        }
    }
}
