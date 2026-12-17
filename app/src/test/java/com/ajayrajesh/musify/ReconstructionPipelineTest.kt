package com.ajayrajesh.musify.audio.reconstruction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class ReconstructionPipelineTest {

    @Test
    fun degradationAnalyzerDistinguishesCleanVsBandLimitedClippedAudio() {
        val sr = 44_100
        val frames = 16_384

        val cleanL = FloatArray(frames)
        val cleanR = FloatArray(frames)
        for (i in 0 until frames) {
            val t = i.toDouble() / sr.toDouble()
            cleanL[i] = (0.35 * sin(2.0 * PI * 440.0 * t) + 0.12 * sin(2.0 * PI * 5_000.0 * t) + 0.08 * sin(2.0 * PI * 18_000.0 * t)).toFloat()
            cleanR[i] = (0.35 * sin(2.0 * PI * 440.0 * t + 0.2) + 0.12 * sin(2.0 * PI * 5_000.0 * t) + 0.08 * sin(2.0 * PI * 18_000.0 * t)).toFloat()
        }
        val cleanAnalyzer = AudioDegradationAnalyzer(sr)
        cleanAnalyzer.ingest(cleanL, cleanR, frames)
        val cleanReport = cleanAnalyzer.finish()

        val degL = FloatArray(frames)
        val degR = FloatArray(frames)
        for (i in 0 until frames) {
            val t = i.toDouble() / sr.toDouble()
            val v = (1.35 * sin(2.0 * PI * 600.0 * t)).coerceIn(-1.0, 1.0).toFloat()
            degL[i] = v
            degR[i] = v
        }
        val degAnalyzer = AudioDegradationAnalyzer(sr)
        degAnalyzer.ingest(degL, degR, frames)
        val degReport = degAnalyzer.finish()

        assertTrue("Clean track should have higher detected bandwidth", cleanReport.effectiveBandwidthHz > degReport.effectiveBandwidthHz)
        assertTrue("Degraded track should detect clipping", degReport.clippingRatio > 0.01f)
        assertEquals(DegradationSeverity.CLEAN, cleanReport.severity)
        assertEquals(DegradationSeverity.SEVERE, degReport.severity)
    }

    @Test
    fun allFiveQualityLevelsProduceDistinctPlansAndRespectCleanSourceBypass() {
        val controller = AdaptiveReconstructionController()
        val degraded = AudioDegradationReport(
            sampleRateHz = 44_100,
            effectiveBandwidthHz = 11_000,
            clippingRatio = 0.01f,
            stereoCorrelation = 0.7f,
            severity = DegradationSeverity.SEVERE
        )
        val plans = ReconstructionQualityLevel.entries.map { lvl ->
            controller.buildPlan(lvl, degraded, neuralBackend = null)
        }
        for (i in 0 until plans.size - 1) {
            assertTrue(
                "Level ${plans[i + 1].level} should have stronger artifact budget than ${plans[i].level}",
                plans[i + 1].effectiveArtifactStrength > plans[i].effectiveArtifactStrength
            )
            assertTrue(
                "Level ${plans[i + 1].level} should have stronger bandwidth budget than ${plans[i].level}",
                plans[i + 1].effectiveBandwidthStrength > plans[i].effectiveBandwidthStrength
            )
        }
        assertFalse(plans.last().useNeuralBackend)
        assertTrue(plans.last().backendDescription.contains("No Neural Model Loaded"))

        val clean = AudioDegradationReport(
            sampleRateHz = 44_100,
            effectiveBandwidthHz = 20_000,
            clippingRatio = 0f,
            severity = DegradationSeverity.CLEAN
        )
        val cleanPlan = controller.buildPlan(ReconstructionQualityLevel.BEST_AVAILABLE_LOSSLESS, clean, null)
        assertTrue(cleanPlan.cleanSourceConservativeBypass)
        assertEquals(0f, cleanPlan.effectiveBandwidthStrength, 1e-5f)
        assertEquals(1, cleanPlan.passes)
    }

    @Test
    fun windowedSincResamplerConverts48kHzTo44100HzCleanly() {
        val inRate = 48_000
        val outRate = 44_100
        val inFrames = 9_600
        val inL = FloatArray(inFrames)
        val inR = FloatArray(inFrames)
        for (i in 0 until inFrames) {
            val t = i.toDouble() / inRate.toDouble()
            inL[i] = (0.5 * sin(2.0 * PI * 1000.0 * t)).toFloat()
            inR[i] = (0.5 * sin(2.0 * PI * 1000.0 * t + 0.5)).toFloat()
        }
        val resampler = WindowedSincResampler(inRate, outRate)
        val (outL, outR) = resampler.processChunk(inL, inR, inFrames)

        assertTrue("Expected ~8820 frames, got ${outL.size}", outL.size in 8760..8840)
        assertEquals(outL.size, outR.size)
        for (v in outL) {
            assertFalse(v.isNaN() || v.isInfinite())
            assertTrue(abs(v) <= 0.65f)
        }
    }

    @Test
    fun flac24Bit44100HzEncodeAndDecodeBackIsBitExactWithMatchingMd5() {
        val totalFrames = 9_000
        val leftF = FloatArray(totalFrames)
        val rightF = FloatArray(totalFrames)
        for (i in 0 until totalFrames) {
            val t = i.toDouble() / 44_100.0
            leftF[i] = (0.60 * sin(2.0 * PI * 440.0 * t) + 0.15 * sin(2.0 * PI * 3520.0 * t)).toFloat()
            rightF[i] = (0.55 * sin(2.0 * PI * 554.37 * t) + 0.12 * sin(2.0 * PI * 6000.0 * t)).toFloat()
        }

        val renderer = Pcm24Renderer(enableTpdfDither = true)
        val left24 = IntArray(totalFrames)
        val right24 = IntArray(totalFrames)
        renderer.renderBlock(leftF, rightF, totalFrames, left24, right24)
        val expectedMd5 = renderer.finishMd5()

        val tempFlac = File.createTempFile("musify_test_24bit_", ".flac")
        try {
            val encoder = StandaloneFlacEncoder(tempFlac, sampleRateHz = 44_100, channels = 2, bitsPerSample = 24)
            encoder.writePcm24Block(left24, right24, totalFrames)
            val written = encoder.finish(expectedMd5)
            assertEquals(totalFrames.toLong(), written)

            val verification = FlacIntegrityValidator.verifyFlacFile(
                flacFile = tempFlac,
                expectedPcmMd5 = expectedMd5,
                expectedFrames = totalFrames.toLong()
            )
            assertTrue("FLAC verification failed: ${verification.errorDetail}", verification.bitExactMatch)
            assertEquals(44_100, verification.sampleRateHz)
            assertEquals(2, verification.channels)
            assertEquals(24, verification.bitsPerSample)
            assertEquals(totalFrames.toLong(), verification.decodedFrames)
            assertEquals(verification.headerMd5Hex, verification.decodedPcmMd5Hex)
        } finally {
            tempFlac.delete()
        }
    }

    @Test
    fun qualityValidatorDetectsClippingAndPhaseInversionRegressions() {
        val n = 4096
        val origL = FloatArray(n) { i -> (0.3 * sin(2.0 * PI * 500.0 * i / 44_100.0)).toFloat() }
        val origR = origL.copyOf()

        val goodValidator = AudioQualityValidator(44_100)
        goodValidator.compareBlock(origL, origR, origL, origR, n)
        val goodRep = goodValidator.buildReport("Adaptive DSP Restoration (No Neural Model Loaded)")
        assertTrue(goodRep.passed)
        assertTrue(goodRep.warnings.isEmpty())

        val badL = FloatArray(n) { i -> (origL[i] * 5f).coerceIn(-1f, 1f) }
        val badR = FloatArray(n) { i -> -badL[i] }
        val badValidator = AudioQualityValidator(44_100)
        badValidator.compareBlock(origL, origR, badL, badR, n)
        val badRep = badValidator.buildReport("Test Broken Backend")
        assertFalse(badRep.passed)
        assertTrue(badRep.warnings.isNotEmpty())
    }
}
