package com.ajayrajesh.musify

import com.ajayrajesh.musify.audio.studio.AutoEqProfileCatalog
import com.ajayrajesh.musify.audio.studio.BinauralCrossfeedEngine
import com.ajayrajesh.musify.audio.studio.CrossfeedLevel
import com.ajayrajesh.musify.audio.studio.LiveSpectrumAnalyzer
import com.ajayrajesh.musify.audio.studio.LosslessSpectralAnalyzer
import com.ajayrajesh.musify.audio.studio.MusifyLookaheadLimiter
import com.ajayrajesh.musify.audio.studio.ParametricEqProcessor
import com.ajayrajesh.musify.audio.studio.PcmCrossfadeController
import com.ajayrajesh.musify.audio.studio.ReplayGainLoudnessEngine
import com.ajayrajesh.musify.audio.studio.SpectralVerdict
import com.ajayrajesh.musify.audio.studio.StatefulPolyphaseResampler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

class MusifyPhase2StudioDspTest {

    @Test
    fun lookaheadLimiterEnforcesCeilingPreservesStereoImageAndGuardsNan() {
        val limiter = MusifyLookaheadLimiter(thresholdDb = -1.0, kneeDb = 2.0, lookaheadMs = 8.0)
        limiter.configure(48_000)
        val ceiling = 10.0.pow(-1.0 / 20.0) + 1e-6

        // Feed a hot stereo burst (+6 dB on L, 0 dB on R) and verify stereo ratio & ceiling.
        val frame = DoubleArray(2)
        var maxOut = 0.0
        repeat(1_200) { i ->
            val s = sin(2.0 * PI * 440.0 * i / 48_000.0)
            frame[0] = s * 2.0
            frame[1] = s * 1.0
            limiter.processFrame(frame)
            assertTrue(frame[0].isFinite() && frame[1].isFinite())
            maxOut = maxOf(maxOut, abs(frame[0]), abs(frame[1]))
            if (abs(frame[1]) > 0.05) {
                val ratio = frame[0] / frame[1]
                assertEquals(2.0, ratio, 0.02)
            }
        }
        assertTrue("Expected peak <= ceiling ($ceiling), got $maxOut", maxOut <= ceiling)
        assertTrue("Expected positive gain reduction dB", limiter.currentGainReductionDb > 1.0f)

        // NaN injection must never poison the output.
        frame[0] = Double.NaN
        frame[1] = Double.POSITIVE_INFINITY
        limiter.processFrame(frame)
        assertTrue(frame[0].isFinite() && frame[1].isFinite())
    }

    @Test
    fun pcmCrossfadeProducesEqualPowerCurveAndRestoresUnity() {
        val (outMid, inMid) = PcmCrossfadeController.equalPowerPair(0.5)
        assertEquals(1.0, outMid * outMid + inMid * inMid, 1e-6)

        val cf = PcmCrossfadeController()
        cf.configure(8_000) // minimum supported rate: 8 samples = 1 ms (100 ms = 800 frames)
        cf.startFadeIn(durationMs = 100L, startLevel = 0.0)

        val frame = doubleArrayOf(1.0, 1.0)
        cf.applyFrame(frame)
        assertTrue(frame[0] < 0.05)

        repeat(399) {
            frame[0] = 1.0; frame[1] = 1.0
            cf.applyFrame(frame)
        }
        // Halfway through equal-power fade-in: sin(PI/4) ~= 0.7071
        assertEquals(0.7071, frame[0], 0.03)

        repeat(500) {
            frame[0] = 1.0; frame[1] = 1.0
            cf.applyFrame(frame)
        }
        assertEquals(1.0, frame[0], 1e-4)
        assertFalse(cf.isFading())
    }

    @Test
    fun binauralCrossfeedComputesWoodworthItdAndFeedsContralateralEar() {
        val itdCenter = BinauralCrossfeedEngine.calculateWoodworthItdSeconds(0.0)
        val itdSide = BinauralCrossfeedEngine.calculateWoodworthItdSeconds(PI / 2.0)
        assertEquals(0.0, itdCenter, 1e-9)
        assertTrue("Expected ~0.65 ms ITD at 90 deg, got ${itdSide * 1000} ms", itdSide in 0.00060..0.00070)

        val engine = BinauralCrossfeedEngine()
        engine.configure(48_000)
        engine.updateSettings(crossfeedLevel = CrossfeedLevel.MEDIUM, binauralEnabled = true)

        // Hard-left 250 Hz sine must bleed smoothly into the right ear after ITD delay.
        val frame = DoubleArray(2)
        var rightEnergy = 0.0
        repeat(400) { i ->
            frame[0] = sin(2.0 * PI * 250.0 * i / 48_000.0) * 0.8
            frame[1] = 0.0
            engine.processFrame(frame)
            assertTrue(frame[0].isFinite() && frame[1].isFinite())
            if (i > 40) rightEnergy += frame[1] * frame[1]
        }
        assertTrue("Expected contralateral ear crossfeed energy > 0", rightEnergy > 0.05)
    }

    @Test
    fun autoEqCatalogSearchesParsesAndSkipsFlatBands() {
        val hits = AutoEqProfileCatalog.search("sony xm5")
        assertTrue(hits.any { it.id == "autoeq:sony-wh1000xm5" })

        val sampleTxt = """
            Preamp: -4.2 dB
            Filter 1: ON LSC Fc 105 Hz Gain -3.5 dB Q 0.71
            Filter 2: ON PK Fc 1000 Hz Gain 0.01 dB Q 1.41
            Filter 3: ON PK Fc 3200 Hz Gain +4.1 dB Q 1.80
            Filter 4: ON HSC Fc 10000 Hz Gain 2.0 dB Q 0.71
        """.trimIndent()

        val parsed = AutoEqProfileCatalog.parseParametricEqText(sampleTxt, "Test Phones")
        assertNotNull(parsed)
        assertEquals(-4.2, parsed!!.preampDb, 1e-6)
        assertEquals(4, parsed.bands.size)

        val eq = ParametricEqProcessor()
        eq.configure(48_000)
        eq.setProfile(parsed)
        // Band 2 (0.01 dB < 0.05 dB) must be automatically skipped!
        assertEquals(3, eq.activeBandCount())

        val frame = DoubleArray(2)
        repeat(512) { i ->
            val v = sin(2.0 * PI * 1_000.0 * i / 48_000.0) * 0.5
            frame[0] = v; frame[1] = v
            eq.processFrame(frame)
            assertTrue(frame[0].isFinite() && frame[1].isFinite())
        }
    }

    @Test
    fun replayGain2MeasuresAccurateLufsAndAlbumGating() {
        val sr = 48_000
        val frames = sr * 2 // 2 seconds
        val pcm = FloatArray(frames * 2)
        // 1 kHz stereo sine at -18 dBFS peak -> RMS -21 dBFS per channel, stereo sum ~= -18 dB
        val amp = 10.0.pow(-18.0 / 20.0).toFloat()
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * 1_000.0 * i / sr.toDouble()) * amp).toFloat()
            pcm[i * 2] = s
            pcm[i * 2 + 1] = s
        }
        val track = ReplayGainLoudnessEngine.measureStereo(pcm, sr)
        assertNotNull(track)
        // BS.1770 integrated LUFS for dual -18 dBFS 1 kHz sine sits around -18.7 LUFS.
        assertTrue("Unexpected LUFS: ${track!!.integratedLufs}", track.integratedLufs in -21.0..-16.0)
        assertTrue(track.samplePeak in 0.10..0.15)

        val album = ReplayGainLoudnessEngine.measureAlbum(listOf(track, track))
        assertNotNull(album)
        assertEquals(track.integratedLufs, album!!.integratedLufs, 0.01)

        // Clipping prevention must cap linear gain when peak is already 0.98.
        val safeGain = ReplayGainLoudnessEngine.computeSafeLinearGain(gainDb = 12.0, samplePeak = 0.98, preventClipping = true)
        assertTrue("Safe gain should prevent clipping: $safeGain", safeGain <= 1.02)
    }

    @Test
    fun statefulPolyphaseResamplerConverts44100To48000WithoutBoundaryClicks() {
        val resampler = StatefulPolyphaseResampler(inputRateHz = 44_100, outputRateHz = 48_000, channels = 2)
        assertEquals(160, resampler.upFactor)
        assertEquals(147, resampler.downFactor)

        val chunkFrames = 441
        val outputs = mutableListOf<Float>()
        var globalIdx = 0
        repeat(10) {
            val chunk = FloatArray(chunkFrames * 2)
            for (i in 0 until chunkFrames) {
                val v = (sin(2.0 * PI * 1_000.0 * globalIdx / 44_100.0) * 0.7).toFloat()
                chunk[i * 2] = v
                chunk[i * 2 + 1] = v
                globalIdx++
            }
            val out = resampler.processChunk(chunk)
            for (s in out) outputs.add(s)
        }
        val outFrames = outputs.size / 2
        // 4,410 input frames at 44.1 kHz ~= 4,800 output frames at 48 kHz (minus initial filter latency)
        assertTrue("Expected ~4700..4820 frames, got $outFrames", outFrames in 4_650..4_820)

        // Verify steady-state output has smooth sine continuity and zero boundary spikes.
        var maxStep = 0f
        for (i in 200 until outFrames - 10) {
            val step = abs(outputs[(i + 1) * 2] - outputs[i * 2])
            if (step > maxStep) maxStep = step
        }
        // Max step of a 1 kHz 0.7-amp sine at 48 kHz is 0.7 * 2*PI*1000/48000 ~= 0.0916
        assertTrue("Detected resampler discontinuity/click: maxStep=$maxStep", maxStep < 0.14f)
    }

    @Test
    fun liveSpectrumAnalyzerDetects1kHzPeakAndZeroesWhenNoConsumers() {
        LiveSpectrumAnalyzer.reset()
        assertFalse(LiveSpectrumAnalyzer.hasConsumers)

        val block = DoubleArray(LiveSpectrumAnalyzer.FFT_SIZE) { n ->
            sin(2.0 * PI * 1_000.0 * n / 48_000.0) * 0.8
        }
        // With no consumers and force=false, spectrum stays zeroed.
        val idle = LiveSpectrumAnalyzer.analyzeBlock(block, 48_000, force = false)
        assertEquals(0f, idle.maxOrNull() ?: 0f, 1e-6f)

        LiveSpectrumAnalyzer.registerConsumer()
        try {
            assertTrue(LiveSpectrumAnalyzer.hasConsumers)
            val active = LiveSpectrumAnalyzer.analyzeBlock(block, 48_000, force = false)
            assertEquals(LiveSpectrumAnalyzer.BAND_COUNT, active.size)
            val peakIdx = active.indices.maxByOrNull { active[it] } ?: -1
            // Band 9 is centered at 1,000 Hz.
            assertEquals(9, peakIdx)
            assertTrue("Expected strong 1 kHz bar > 0.4, got ${active[peakIdx]}", active[peakIdx] > 0.4f)
        } finally {
            LiveSpectrumAnalyzer.unregisterConsumer()
        }
        assertFalse(LiveSpectrumAnalyzer.hasConsumers)
    }

    @Test
    fun losslessSpectralAnalyzerDistinguishesFullBandLosslessVs16kHzLossyVsSilence() {
        val sr = 44_100
        val frames = sr * 1 // 1 second

        // 1. Full-band lossless test signal (2 kHz + 10 kHz + 21.2 kHz harmonics).
        val losslessPcm = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / sr.toDouble()
            val s = (sin(2.0 * PI * 2_000.0 * t) * 0.35 +
                sin(2.0 * PI * 10_000.0 * t) * 0.20 +
                sin(2.0 * PI * 21_200.0 * t) * 0.12).toFloat()
            losslessPcm[i * 2] = s
            losslessPcm[i * 2 + 1] = s
        }
        val losslessReport = LosslessSpectralAnalyzer.analyzePcm(losslessPcm, sr, channels = 2)
        assertEquals(SpectralVerdict.TRUE_LOSSLESS, losslessReport.verdict)
        assertTrue(losslessReport.estimatedCutoffHz >= 20_500)

        // 2. Bandwidth-capped lossy test signal (2 kHz + 10 kHz + 16 kHz, nothing above 16 kHz).
        val lossyPcm = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / sr.toDouble()
            val s = (sin(2.0 * PI * 2_000.0 * t) * 0.35 +
                sin(2.0 * PI * 10_000.0 * t) * 0.20 +
                sin(2.0 * PI * 16_000.0 * t) * 0.15).toFloat()
            lossyPcm[i * 2] = s
            lossyPcm[i * 2 + 1] = s
        }
        val lossyReport = LosslessSpectralAnalyzer.analyzePcm(lossyPcm, sr, channels = 2)
        assertEquals(SpectralVerdict.STANDARD_LOSSY, lossyReport.verdict)
        assertTrue(lossyReport.estimatedCutoffHz in 15_500..18_000)

        // 3. Silent / ultra-quiet track must honestly report INCONCLUSIVE.
        val quietReport = LosslessSpectralAnalyzer.analyzePcm(FloatArray(frames * 2), sr, channels = 2)
        assertEquals(SpectralVerdict.INCONCLUSIVE, quietReport.verdict)
    }
}
