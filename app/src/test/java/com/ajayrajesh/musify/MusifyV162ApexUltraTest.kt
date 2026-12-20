package com.ajayrajesh.musify

import com.ajayrajesh.musify.audio.studio.AutoEqTextImporter
import com.ajayrajesh.musify.audio.studio.DownloadStallWatchdog
import com.ajayrajesh.musify.audio.studio.ParametricBandType
import com.ajayrajesh.musify.audio.studio.KlioWaveformAndMelAnalyzer
import com.ajayrajesh.musify.audio.studio.StreamHeaderBadgeProber
import com.ajayrajesh.musify.player.AudioOffloadEligibility
import com.ajayrajesh.musify.player.NextTrackPreloadPlanner
import com.ajayrajesh.musify.player.QueueReorderEngine
import com.ajayrajesh.musify.security.MusifyCrashLogStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin

class MusifyV162ApexUltraTest {

    @Test
    fun audioOffloadEligibilityGatingRespectsDspAndFx() {
        val clean = AudioOffloadEligibility(
            dspOrEqActive = false,
            crossfeedActive = false,
            skipSilenceEnabled = false
        )
        assertTrue(clean.canUseHardwareOffload)

        assertFalse(clean.copy(dspOrEqActive = true).canUseHardwareOffload)
        assertFalse(clean.copy(skipSilenceEnabled = true).canUseHardwareOffload)
        assertFalse(clean.copy(speed = 1.25f).canUseHardwareOffload)
        assertFalse(clean.copy(crossfadeEnabled = true).canUseHardwareOffload)
    }

    @Test
    fun dynamicPreloadPlannerTriggersAt65PercentOrLast35Seconds() {
        val early = NextTrackPreloadPlanner.evaluate("s1", "s2", null, 15_000L, 200_000L, true, false, false)
        assertFalse(early.shouldPreload)

        val ready = NextTrackPreloadPlanner.evaluate("s1", "s2", null, 140_000L, 200_000L, true, false, false)
        assertTrue(ready.shouldPreload)

        val saved = NextTrackPreloadPlanner.evaluate("s1", "s2", null, 140_000L, 200_000L, true, true, false)
        assertFalse(saved.shouldPreload)
    }

    @Test
    fun autoEqTextImporterParsesEqualizerApoFormat() {
        val sample = """
            Preamp: -6.4 dB
            Filter 1: ON LSC Fc 105 Hz Gain 5.5 dB Q 0.70
            Filter 2: ON PK Fc 1000 Hz Gain -2.3 dB Q 1.41
            Filter 3: OFF PK Fc 3000 Hz Gain 4.0 dB Q 2.00
            Filter 4: ON HSC Fc 10000 Hz Gain 2.1 dB Q 0.70
        """.trimIndent()
        val parsed = AutoEqTextImporter.parseEqualizerApoText("Sony WH-1000XM5", sample)
        assertNotNull(parsed)
        assertEquals(-6.4, parsed!!.preampDb, 0.01)
        assertEquals(3, parsed.bands.size) // OFF filter skipped
        assertEquals(ParametricBandType.LOW_SHELF, parsed.bands[0].type)
        assertEquals(ParametricBandType.PEAKING, parsed.bands[1].type)
        assertEquals(ParametricBandType.HIGH_SHELF, parsed.bands[2].type)
    }

    @Test
    fun streamHeaderBadgeProberIdentifiesFlacAacAndOgg() {
        val flac = ByteArray(24)
        flac[0] = 'f'.code.toByte(); flac[1] = 'L'.code.toByte(); flac[2] = 'a'.code.toByte(); flac[3] = 'C'.code.toByte()
        val sr = 48_000; val chM1 = 1; val bpsM1 = 23
        flac[18] = ((sr ushr 12) and 0xFF).toByte()
        flac[19] = ((sr ushr 4) and 0xFF).toByte()
        flac[20] = (((sr and 0x0F) shl 4) or (chM1 shl 1) or (bpsM1 ushr 4)).toByte()
        flac[21] = ((bpsM1 and 0x0F) shl 4).toByte()

        val badge = StreamHeaderBadgeProber.probeHeaderBytes(flac)
        assertNotNull(badge)
        assertTrue(badge!!.isLossless)
        assertEquals(48_000, badge.sampleRateHz)
        assertEquals(24, badge.bitsPerSample)
        assertEquals("FLAC • 24-bit / 48.0 kHz", badge.formatLabel())

        val ogg = byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte())
        assertEquals("Ogg / Opus", StreamHeaderBadgeProber.probeHeaderBytes(ogg)?.codec)
    }

    @Test
    fun downloadStallWatchdogDetectsFrozenStreams() {
        val wd = DownloadStallWatchdog(stallTimeoutMs = 5_000L, minThroughputBytesPerSec = 4_000L, graceWindowMs = 2_000L)
        assertFalse(wd.observeProgress(10_000L, 1_000L))
        assertFalse(wd.observeProgress(60_000L, 3_000L))
        // Freeze for 6 seconds -> must flag stall
        assertTrue(wd.observeProgress(60_000L, 9_500L))
    }

    @Test
    fun klioWaveformAndMelAnalyzerProduceNormalizedOutput() {
        val pcm = FloatArray(4_096) { i -> (sin(2.0 * PI * 440.0 * i / 44_100.0) * 0.8).toFloat() }
        val env = KlioWaveformAndMelAnalyzer.extractWaveformEnvelope(pcm, barCount = 32)
        assertEquals(32, env.bars.size)
        assertTrue(env.bars.all { it in 0f..1f })
        assertTrue(env.peakAmplitude > 0.7f)

        val mags = FloatArray(512) { i -> if (i in 10..40) 5.0f else 0.1f }
        val mel = KlioWaveformAndMelAnalyzer.computeMelBands(mags, sampleRateHz = 44_100)
        assertEquals(12, mel.size)
        assertTrue(mel.all { it in 0f..1f })
    }

    @Test
    fun queueReorderEngineAndCrashLogStoreWorkCleanly() {
        val list = listOf("A", "B", "C", "D")
        val movedCurrent = QueueReorderEngine.moveItem(list, currentIndex = 1, fromIndex = 1, toIndex = 3)
        assertEquals(listOf("A", "C", "D", "B"), movedCurrent.queue)
        assertEquals(3, movedCurrent.currentIndex)

        val movedBefore = QueueReorderEngine.moveItem(list, currentIndex = 2, fromIndex = 0, toIndex = 3)
        assertEquals(listOf("B", "C", "D", "A"), movedBefore.queue)
        assertEquals(1, movedBefore.currentIndex)

        val dir = Files.createTempDirectory("musify_crash_test_").toFile()
        try {
            repeat(7) { idx ->
                MusifyCrashLogStore.recordException(dir, "worker-$idx", IllegalStateException("Test $idx"), nowMs = 1_000L + idx)
            }
            val logs = MusifyCrashLogStore.listReportsInDir(dir)
            assertEquals(5, logs.size) // Rolling retention caps at 5
            assertEquals(5, MusifyCrashLogStore.clearDir(dir))
            assertTrue(MusifyCrashLogStore.listReportsInDir(dir).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
