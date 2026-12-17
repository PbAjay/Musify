package com.ajayrajesh.musify.audio.engine

import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.SpatialAudioMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class NeuralSoundEngineDspTest {

    @Test
    fun studioQualityOffPlanIsStrictBypass() {
        val controller = NeuralSoundController()
        val analysis = UnifiedAudioAnalysis(rmsFull = 0.25, bassDensity = 0.50)
        val plan = controller.decide(
            mode = SpatialAudioMode.OFF,
            qualityTier = AudioQuality.LOSSLESS_DAC,
            intensity = 1.0f,
            analysis = analysis,
            cal = OutputHardwareOptimizer.currentCalibration(),
            validatorTrim = 1.0f,
            neuralModelActive = false
        )
        assertTrue(plan.bypassAll)
        assertEquals(0f, plan.subBassDrive, 0.0001f)
    }

    @Test
    fun crystalVocalAnd3dDomeNeverAddUnwantedSubBass() {
        val controller = NeuralSoundController()
        val analysis = UnifiedAudioAnalysis(rmsFull = 0.20, bassDensity = 0.25, vocalProminence = 0.55)
        val cal = OutputHardwareOptimizer.currentCalibration()

        val vocalPlan = controller.decide(
            mode = SpatialAudioMode.CRYSTAL_VOCAL,
            qualityTier = AudioQuality.LOSSLESS_DAC,
            intensity = 1.2f,
            analysis = analysis,
            cal = cal,
            validatorTrim = 1.0f,
            neuralModelActive = false
        )
        val domePlan = controller.decide(
            mode = SpatialAudioMode.CONCERT_3D,
            qualityTier = AudioQuality.LOSSLESS_DAC,
            intensity = 1.2f,
            analysis = analysis,
            cal = cal,
            validatorTrim = 1.0f,
            neuralModelActive = false
        )
        val bassPlan = controller.decide(
            mode = SpatialAudioMode.DEEP_BASS,
            qualityTier = AudioQuality.LOSSLESS_DAC,
            intensity = 1.0f,
            analysis = analysis,
            cal = cal,
            validatorTrim = 1.0f,
            neuralModelActive = false
        )

        assertEquals(0f, vocalPlan.subBassDrive, 0.0001f)
        assertEquals(0f, domePlan.subBassDrive, 0.0001f)
        assertTrue("Sub-Bass & Punch must preserve strong bass drive", bassPlan.subBassDrive >= 0.5f)
    }

    @Test
    fun qualityValidatorPreventsDigitalClippingAndNaN() {
        val validator = QualitySafetyValidator()
        val frame = doubleArrayOf(2.5, -3.2)
        validator.validateAndProtect(frame)
        assertTrue(abs(frame[0]) <= 1.0)
        assertTrue(abs(frame[1]) <= 1.0)
        assertTrue(validator.clippingEventsPrevented >= 1L)

        val nanFrame = doubleArrayOf(Double.NaN, Double.POSITIVE_INFINITY)
        validator.validateAndProtect(nanFrame)
        assertFalse(nanFrame[0].isNaN())
        assertFalse(nanFrame[1].isInfinite())
    }

    @Test
    fun predictiveDynamicEqStaysFiniteAndClipSafeAcrossSineSweep() {
        val eq = MusifyAiPredictiveDynamicEqEngine()
        eq.configure(48_000)
        eq.setConfig(
            enabled = true,
            qualityTier = AudioQuality.LOSSLESS_DAC,
            aiIntensity = 1.0f,
            bitrateKbps = 128,
            normalizeLoudness = true
        )
        val frame = DoubleArray(2)
        for (n in 0 until 4800) {
            val s = 0.75 * sin(2.0 * PI * 60.0 * n / 48_000.0) + 0.20 * sin(2.0 * PI * 2000.0 * n / 48_000.0)
            frame[0] = s
            frame[1] = s
            eq.processStereo(frame)
            assertFalse(frame[0].isNaN() || frame[0].isInfinite())
            assertTrue("Output must stay within [-1.0, 1.0]", abs(frame[0]) <= 1.0)
        }
    }
}
