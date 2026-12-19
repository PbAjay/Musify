package com.ajayrajesh.musify.audio.engine

import com.ajayrajesh.musify.audio.DspParams
import com.ajayrajesh.musify.audio.core.MusifyNeuralCore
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
    fun studioQualityOffIsBitExactUntouchedInMasterRack() {
        val rack = MusifyMasterRack()
        rack.configure(48_000)
        rack.updateParams(DspParams.BYPASS)

        val frame = doubleArrayOf(0.412345, -0.678901)
        rack.processPreEq(frame)
        rack.processPostEq(frame)
        assertEquals(0.412345, frame[0], 1e-12)
        assertEquals(-0.678901, frame[1], 1e-12)
    }

    @Test
    fun crystalVocalAnd3dDomeStrictlyBlockBassInControllerAndSecondHarmonizer() {
        val controller = NeuralSoundController()
        val analysis = UnifiedAudioAnalysis(rmsFull = 0.22, bassDensity = 0.25, vocalProminence = 0.55)
        val cal = OutputHardwareOptimizer.currentCalibration()

        val vocalPlan = controller.decide(SpatialAudioMode.CRYSTAL_VOCAL, AudioQuality.LOSSLESS_DAC, 1.2f, analysis, cal, 1.0f, false)
        val domePlan = controller.decide(SpatialAudioMode.CONCERT_3D, AudioQuality.LOSSLESS_DAC, 1.2f, analysis, cal, 1.0f, false)
        val bassPlan = controller.decide(SpatialAudioMode.DEEP_BASS, AudioQuality.LOSSLESS_DAC, 1.0f, analysis, cal, 1.0f, false)

        assertEquals(0f, vocalPlan.subBassDrive, 0.0001f)
        assertEquals(0f, domePlan.subBassDrive, 0.0001f)
        assertTrue(bassPlan.subBassDrive >= 0.5f)

        // Verify MusifySecondAiHarmonizer enforces mode-locked zero bass & removes old 10000x multiplier labels
        val secondAi = MusifySecondAiHarmonizer()
        secondAi.configure(48_000)
        secondAi.setMasterConfig(
            enabled = true,
            qualityTier = AudioQuality.LOSSLESS_DAC,
            aiIntensity = 1.2f,
            bassBias = 0.9f, // Even if a caller passes non-zero bassBias, CRYSTAL_VOCAL MUST lock warmth to 0!
            vocalBias = 0.9f,
            widthBias = 1.2f,
            spatialMode = SpatialAudioMode.CRYSTAL_VOCAL
        )
        secondAi.syncFromFirstAi(MusifySecondAiHarmonizer.AiSpectralTelemetry(subRatio = 0.15, rmsLevel = 0.20))
        assertEquals(0.0, secondAi.currentTargetWarmth(), 1e-9)
        assertFalse(secondAi.liveCoProcessorBadge.contains("10000x"))
    }

    @Test
    fun fullMasterRackRunsAllActiveModesSafelyWithoutClippingOrNaN() {
        val rack = MusifyMasterRack()
        rack.configure(48_000)
        val modes = listOf(
            SpatialAudioMode.MUSIFY_AI,
            SpatialAudioMode.CRYSTAL_VOCAL,
            SpatialAudioMode.CONCERT_3D,
            SpatialAudioMode.DEEP_BASS
        )
        val frame = DoubleArray(2)
        for (mode in modes) {
            rack.updateParams(
                DspParams(
                    enabled = true,
                    preGainDb = 0f,
                    bassAmount = 0f,
                    bassCutoffHz = 82f,
                    exciterAmount = 0f,
                    exciterCutoffHz = 7800f,
                    transientPunch = 0f,
                    vocalFocus = 0f,
                    width = 1f,
                    bassMonoHz = 110f,
                    ambience = 0f,
                    compThresholdDb = -5f,
                    compRatio = 1f,
                    compAttackMs = 24f,
                    compReleaseMs = 155f,
                    compMakeupDb = 0f,
                    aiIntensity = 1.0f,
                    spatialMode = mode
                )
            )
            for (n in 0 until 2400) {
                val s = 0.70 * sin(2.0 * PI * 75.0 * n / 48_000.0) + 0.25 * sin(2.0 * PI * 1800.0 * n / 48_000.0)
                frame[0] = s
                frame[1] = s * 0.92
                rack.processPreEq(frame)
                rack.processPostEq(frame)
                assertFalse("NaN in $mode", frame[0].isNaN() || frame[1].isNaN())
                assertTrue("Clipped in $mode", abs(frame[0]) <= 1.0 && abs(frame[1]) <= 1.0)
            }
        }
    }

    @Test
    fun masterRackSurvivesSampleRateTransitionsWithFiniteStereoOutput() {
        val rack = MusifyMasterRack()
        val frame = doubleArrayOf(0.35, -0.27)
        for (rate in listOf(48_000, 44_100, 96_000, 48_000)) {
            rack.configure(rate)
            rack.updateParams(
                DspParams(
                    enabled = true,
                    preGainDb = 0f,
                    bassAmount = 0f,
                    bassCutoffHz = 82f,
                    exciterAmount = 0f,
                    exciterCutoffHz = 7800f,
                    transientPunch = 0f,
                    vocalFocus = 0f,
                    width = 1f,
                    bassMonoHz = 110f,
                    ambience = 0f,
                    compThresholdDb = -5f,
                    compRatio = 1f,
                    compAttackMs = 24f,
                    compReleaseMs = 155f,
                    compMakeupDb = 0f,
                    aiIntensity = 0.8f,
                    spatialMode = SpatialAudioMode.MUSIFY_AI
                )
            )
            repeat(256) {
                frame[0] = 0.35
                frame[1] = -0.27
                rack.processPreEq(frame)
                rack.processPostEq(frame)
                assertTrue(frame[0].isFinite())
                assertTrue(frame[1].isFinite())
                assertTrue(abs(frame[0]) <= 1.0 && abs(frame[1]) <= 1.0)
            }
        }
    }

    @Test
    fun qualitySafetyValidatorContainsNonFiniteAndOversizedSamples() {
        val validator = QualitySafetyValidator()
        val frame = doubleArrayOf(Double.NaN, 4.0)
        validator.validateAndProtect(frame)
        assertEquals(0.0, frame[0], 0.0)
        assertTrue(frame[1].isFinite())
        assertTrue(abs(frame[1]) <= 1.0)
    }

    @Test
    fun neuralCoreReportsAdaptiveDspUntilLiveNeuralChunkIsActuallyBlended() {
        MusifyNeuralCore.registerModelRuntime(null)
        MusifyNeuralCore.updateOutputAndSummary("Phone Speaker", "Adaptive DSP Engine", isBypass = false)
        assertEquals(MusifyNeuralCore.EngineModeStatus.ADAPTIVE_DSP, MusifyNeuralCore.diagnostics.value.engineStatus)

        // Register a mock ready runtime — status MUST STAY ADAPTIVE_DSP until a chunk is blended!
        val readyRuntime = object : MusifyNeuralCore.OnDeviceModelRuntime {
            override fun runtimeLabel(): String = "TestLiteRT"
            override fun isReadyForInference(): Boolean = true
        }
        MusifyNeuralCore.registerModelRuntime(readyRuntime)
        assertEquals(MusifyNeuralCore.EngineModeStatus.ADAPTIVE_DSP, MusifyNeuralCore.diagnostics.value.engineStatus)

        // Once live audio actually blends a neural chunk, status honestly upgrades to NEURAL_AND_DSP
        MusifyNeuralCore.recordNeuralChunkBlended()
        assertEquals(MusifyNeuralCore.EngineModeStatus.NEURAL_AND_DSP, MusifyNeuralCore.diagnostics.value.engineStatus)
        MusifyNeuralCore.registerModelRuntime(null)
    }
}
