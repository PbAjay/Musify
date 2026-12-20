package com.ajayrajesh.musify

import com.ajayrajesh.musify.audio.engine.Biquad64
import com.ajayrajesh.musify.audio.pitch.BasicPitchConstants
import com.ajayrajesh.musify.audio.pitch.BasicPitchNoteDecoder
import com.ajayrajesh.musify.audio.pitch.FastPitchTracker
import com.ajayrajesh.musify.audio.pitch.PitchPhaseBridge
import com.ajayrajesh.musify.audio.reconstruction.AudioContainerInspector
import com.ajayrajesh.musify.data.HostProbeResult
import com.ajayrajesh.musify.data.LibrarySmartFilter
import com.ajayrajesh.musify.data.LibrarySortMode
import com.ajayrajesh.musify.data.StreamNetworkDiagnostics
import com.ajayrajesh.musify.data.lyrics.SyncedLyricsEngine
import com.ajayrajesh.musify.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin

class MusifyFullWiredApexTest {

    @Test
    fun biquad64RecoversCleanlyFromNanAndInfinityWithoutLatching() {
        val bq = Biquad64()
        bq.setPeaking(48_000, 1_000.0, 1.2, 6.0)
        assertTrue(bq.processL(Double.NaN).isFinite())
        assertTrue(bq.processR(Double.POSITIVE_INFINITY).isFinite())
        val after = bq.processL(0.4)
        assertTrue("Expected finite recovery sample, got $after", after.isFinite() && after != 0.0)
    }

    @Test
    fun syncedLyricsEngineParsesBlackCandyOffsetHeaderTag() {
        val lrc = """
            [ti:Test Song]
            [ar:Test Artist]
            [offset:+500]
            [00:10.00]First lyric line
            [00:20.00]Second lyric line
            [00:30.00]Third lyric line
        """.trimIndent()
        assertEquals(500L, SyncedLyricsEngine.extractLrcOffsetMs(lrc))
        val parsed = SyncedLyricsEngine.parseLrcWithOptionalWords(lrc)
        assertEquals(3, parsed.size)
        assertEquals(10_500L, parsed[0].timeMs)
        assertEquals("First lyric line", parsed[0].text)
    }

    @Test
    fun halacStyleSegmentManifestDetectsSingleByteCorruption() {
        val dir = Files.createTempDirectory("musify_seg_test_").toFile()
        try {
            val f = File(dir, "sample.flac")
            val payload = ByteArray(140_000) { (it * 31).toByte() }
            f.writeBytes(payload)

            val manifest = AudioContainerInspector.writeSegmentManifest(f)
            assertNotNull(manifest)
            val ok = AudioContainerInspector.verifySegmentManifest(f)
            assertNotNull(ok)
            assertTrue(ok!!.intact)
            assertEquals(3, ok.totalSegments)

            payload[70_000] = (payload[70_000].toInt() xor 0xFF).toByte()
            f.writeBytes(payload)
            val damaged = AudioContainerInspector.verifySegmentManifest(f)
            assertNotNull(damaged)
            assertFalse(damaged!!.intact)
            assertEquals(listOf(1), damaged.damagedSegments)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun flacContainerInspectorReadsStreamInfoHeader() {
        val dir = Files.createTempDirectory("musify_flac_hdr_").toFile()
        try {
            val f = File(dir, "tiny.flac")
            val bytes = ByteArray(42)
            bytes[0] = 'f'.code.toByte(); bytes[1] = 'L'.code.toByte(); bytes[2] = 'a'.code.toByte(); bytes[3] = 'C'.code.toByte()
            bytes[4] = 0x80.toByte()
            bytes[5] = 0; bytes[6] = 0; bytes[7] = 34
            val sr = 44_100
            val chMinus1 = 1
            val bpsMinus1 = 23
            val samples = 44_100L
            bytes[18] = ((sr ushr 12) and 0xFF).toByte()
            bytes[19] = ((sr ushr 4) and 0xFF).toByte()
            bytes[20] = (((sr and 0x0F) shl 4) or (chMinus1 shl 1) or (bpsMinus1 ushr 4)).toByte()
            bytes[21] = (((bpsMinus1 and 0x0F) shl 4) or ((samples ushr 32).toInt() and 0x0F)).toByte()
            bytes[22] = ((samples ushr 24) and 0xFF).toByte()
            bytes[23] = ((samples ushr 16) and 0xFF).toByte()
            bytes[24] = ((samples ushr 8) and 0xFF).toByte()
            bytes[25] = (samples and 0xFF).toByte()
            bytes[26] = 1
            f.writeBytes(bytes)

            val meta = AudioContainerInspector.inspectFlac(f)
            assertNotNull(meta)
            assertEquals(44_100, meta!!.sampleRateHz)
            assertEquals(2, meta.channels)
            assertEquals(24, meta.bitsPerSample)
            assertEquals(44_100L, meta.totalSamples)
            assertTrue(meta.hasNonZeroMd5)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun librarySmartFilterAndStreamDiagnosticsEvaluateCleanly() {
        val songs = listOf(
            Song("1", "Starlight", "Muse", durationSec = 240, localUri = "msfy:///a"),
            Song("2", "Aurora", "Kiasmos", durationSec = 310, localUri = "")
        )
        val offlineOnly = LibrarySmartFilter.filterAndSort(songs, offlineOnly = true)
        assertEquals(1, offlineOnly.size)
        assertEquals("1", offlineOnly.first().id)

        val sortedTitle = LibrarySmartFilter.filterAndSort(songs, sortMode = LibrarySortMode.TITLE_ASC)
        assertEquals("2", sortedTitle.first().id)

        val okReport = StreamNetworkDiagnostics.evaluateProbes(
            listOf(HostProbeResult("YouTube Music", "music.youtube.com", true, true, "TLSv1.3", 85L))
        )
        assertTrue(okReport.healthy)
        assertTrue(okReport.formatPlainText().contains("TLSv1.3"))

        val tlsBlocked = StreamNetworkDiagnostics.evaluateProbes(
            listOf(HostProbeResult("YouTube Music", "music.youtube.com", true, false, "", 120L, "TLS failed"))
        )
        assertFalse(tlsBlocked.healthy)
        assertTrue(tlsBlocked.overallVerdict.contains("TLS/SNI"))
    }

    @Test
    fun basicPitchEngineDetects440HzAndKey() {
        val sr = 22_050
        val sine = FloatArray(1_024) { i -> (sin(2.0 * PI * 440.0 * i / sr.toDouble()) * 0.6).toFloat() }
        val (freq, conf) = FastPitchTracker.estimateFundamentalHz(sine, sr)
        assertTrue(freq in 425f..455f && conf > 0.7f)
        assertEquals(69, BasicPitchConstants.freqHzToMidi(440.0))
        assertEquals("A4", BasicPitchConstants.midiToNoteName(69))
        assertEquals("C Major", BasicPitchNoteDecoder.estimateMusicalKey(floatArrayOf(1f, 0f, 0.2f, 0f, 0.9f, 0.2f, 0f, 0.95f, 0f, 0.1f, 0f, 0.15f)))
        PitchPhaseBridge.reset()
        assertFalse(PitchPhaseBridge.hasConsumers)
    }
}
