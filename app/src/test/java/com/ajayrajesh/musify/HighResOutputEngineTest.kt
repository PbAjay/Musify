package com.ajayrajesh.musify.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.ajayrajesh.musify.audio.core.MusifyNeuralCore
import com.ajayrajesh.musify.audio.engine.HiResPcmMasterStage
import com.ajayrajesh.musify.audio.engine.LiteRtAudioModelRuntime
import com.ajayrajesh.musify.audio.engine.LookaheadAiChunkScheduler
import com.ajayrajesh.musify.audio.engine.MusifyAiRestorationEngine
import com.ajayrajesh.musify.audio.engine.NegotiatedOutputFormat
import com.ajayrajesh.musify.audio.engine.OutputFormatNegotiator
import com.ajayrajesh.musify.audio.engine.OutputHardwareOptimizer
import com.ajayrajesh.musify.audio.engine.OutputHardwareType
import com.ajayrajesh.musify.audio.engine.UnifiedAudioAnalysis
import com.ajayrajesh.musify.audio.reconstruction.LosslessFlacCacheManager
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.SpatialAudioMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tensorflow.lite.DataType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class HighResOutputEngineTest {

    @Test
    fun hardwareProfilesAdaptDynamicallyToSourceInsteadOfBlindBoosts() {
        val twsBase = OutputHardwareOptimizer.currentCalibration().copy(
            type = OutputHardwareType.TWS_EARBUDS,
            bassScale = 1.05f,
            exciterScale = 1.18f,
            widthScale = 1.12f,
            ambienceScale = 1.05f
        )

        val neutralAnalysis = UnifiedAudioAnalysis(bassDensity = 0.20, highFreqAirRatio = 0.16, sideEnergyRatio = 0.28, stereoCorrelation = 0.75, isQuietPassage = false)
        val bassHeavyBrightWide = UnifiedAudioAnalysis(bassDensity = 0.56, highFreqAirRatio = 0.40, sibilanceRatio = 0.28, sideEnergyRatio = 0.58, stereoCorrelation = 0.12, isQuietPassage = false)

        val calNeutral = OutputHardwareOptimizer.adaptCalibrationToAnalysis(twsBase, neutralAnalysis)
        val calHeavy = OutputHardwareOptimizer.adaptCalibrationToAnalysis(twsBase, bassHeavyBrightWide)

        assertTrue("TWS must reduce bassScale on bass-heavy tracks", calHeavy.bassScale < calNeutral.bassScale)
        assertTrue("TWS must reduce exciterScale on bright/sibilant tracks", calHeavy.exciterScale < calNeutral.exciterScale)
        assertTrue("TWS must reduce widthScale on wide/low-correlation tracks", calHeavy.widthScale < calNeutral.widthScale)
        assertTrue("TWS must reduce ambienceScale on already-wide tracks", calHeavy.ambienceScale < calNeutral.ambienceScale)
    }

    @Test
    fun outputFormatNegotiatorPrefersNativeHardwareRateThen44100Hz() {
        assertEquals(48_000, OutputFormatNegotiator.choosePreferredSampleRate(48_000, intArrayOf(44_100, 48_000, 96_000)))
        assertEquals(44_100, OutputFormatNegotiator.choosePreferredSampleRate(44_100, intArrayOf(44_100, 48_000)))
        assertEquals(44_100, OutputFormatNegotiator.choosePreferredSampleRate(32_000, intArrayOf(44_100, 48_000)))
        assertEquals(48_000, OutputFormatNegotiator.choosePreferredSampleRate(48_000, intArrayOf()))
    }

    @Test
    fun hiRes24BitQuantizerIsBoundedSafeAndAccurate() {
        val stage = HiResPcmMasterStage()
        stage.configure(44_100)
        stage.setParams(enableNoiseShaping = true)

        assertEquals(0, stage.quantize24Bit(Double.NaN, false))
        assertEquals(0, stage.quantize24Bit(Double.POSITIVE_INFINITY, true))
        assertTrue(stage.quantize24Bit(1.5, false) <= 8_388_607)
        assertTrue(stage.quantize24Bit(-1.5, true) >= -8_388_608)

        val orig = 0.4123456
        val q = stage.quantize24Bit(orig, false)
        assertTrue(abs(orig - (q.toDouble() / 8_388_608.0)) < 1e-6)
    }

    @Test
    fun dspProcessorPasses24BitPackedInputBitExactlyInBypassAndProcessesActive24Bit() {
        val processor = MusifyDspProcessor()
        processor.setOutputEncodingOverride(C.ENCODING_PCM_24BIT)
        processor.setParams(DspParams.BYPASS)

        val inFmt = AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_24BIT)
        val outFmt = processor.configure(inFmt)
        assertEquals(C.ENCODING_PCM_24BIT, outFmt.encoding)
        processor.flush()

        val testSamples = intArrayOf(123456, -654321, 4194304, -4194304, 0, 777777)
        val inBuf = ByteBuffer.allocateDirect(testSamples.size * 3).order(ByteOrder.LITTLE_ENDIAN)
        for (s in testSamples) {
            inBuf.put((s and 0xFF).toByte())
            inBuf.put(((s ushr 8) and 0xFF).toByte())
            inBuf.put(((s ushr 16) and 0xFF).toByte())
        }
        inBuf.flip()
        processor.queueInput(inBuf)
        val outBuf = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(testSamples.size * 3, outBuf.remaining())

        for (expected in testSamples) {
            val b0 = outBuf.get().toInt() and 0xFF
            val b1 = outBuf.get().toInt() and 0xFF
            val b2 = outBuf.get().toInt()
            assertEquals("24-bit bypass must be bit-exact", expected, (b2 shl 16) or (b1 shl 8) or b0)
        }

        processor.setParams(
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
                qualityTier = AudioQuality.LOSSLESS_DAC,
                spatialMode = SpatialAudioMode.MUSIFY_AI
            )
        )
        val activeBuf = ByteBuffer.allocateDirect(512 * 2 * 3).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 512) {
            val v = (0.45 * sin(2.0 * PI * 440.0 * i / 44_100.0) * 8_388_607.0).toInt()
            repeat(2) {
                activeBuf.put((v and 0xFF).toByte())
                activeBuf.put(((v ushr 8) and 0xFF).toByte())
                activeBuf.put(((v ushr 16) and 0xFF).toByte())
            }
        }
        activeBuf.flip()
        processor.queueInput(activeBuf)
        assertEquals(512 * 2 * 3, processor.output.remaining())
    }

    @Test
    fun losslessFlacModeAppliesStrictlyToLosslessStreamingQualityOnly() {
        assertEquals("Lossless", AudioQuality.LOSSLESS_DAC.label)
        assertTrue(LosslessFlacCacheManager.isEligibleForLosslessFlac(AudioQuality.LOSSLESS_DAC))
        assertFalse(LosslessFlacCacheManager.isEligibleForLosslessFlac(AudioQuality.LOW))
        assertFalse(LosslessFlacCacheManager.isEligibleForLosslessFlac(AudioQuality.NORMAL))
        assertFalse(LosslessFlacCacheManager.isEligibleForLosslessFlac(AudioQuality.HIGH))
        assertFalse(LosslessFlacCacheManager.isEligibleForLosslessFlac(AudioQuality.VERY_HIGH))
        assertFalse(LosslessFlacCacheManager.isEligibleForLosslessFlac(AudioQuality.AUTO))
    }

    @Test
    fun neuralCoreSeparatesRequestedNegotiatedAndConfirmedAudioTrackFormats() {
        MusifyNeuralCore.clearConfirmedAudioTrack()
        assertFalse(MusifyNeuralCore.diagnostics.value.hasConfirmedAudioTrack)

        MusifyNeuralCore.updateNegotiatedOutput(
            NegotiatedOutputFormat(
                sourceSampleRateHz = 48_000,
                sampleRateHz = 44_100,
                channels = 2,
                requestedLabel = "24-bit Packed PCM (Target 44.1 kHz)",
                encoding = C.ENCODING_PCM_24BIT,
                bitDepthLabel = "24-bit",
                encodingLabel = "24-bit Packed PCM",
                routeType = OutputHardwareType.USB_DAC_HEADSET,
                routeLabel = "USB Hi-Res DAC",
                isBluetoothReencoded = false,
                isHighResActive = true
            )
        )
        assertEquals("24-bit", MusifyNeuralCore.diagnostics.value.outputBitDepthLabel)
        assertEquals("24-bit Packed PCM (Target 44.1 kHz)", MusifyNeuralCore.diagnostics.value.requestedOutputFormat)
        assertFalse(MusifyNeuralCore.diagnostics.value.hasConfirmedAudioTrack)

        MusifyNeuralCore.updateConfirmedAudioTrack(C.ENCODING_PCM_16BIT, 48_000, 2)
        assertTrue(MusifyNeuralCore.diagnostics.value.hasConfirmedAudioTrack)
        assertTrue(MusifyNeuralCore.diagnostics.value.confirmedOutputFormat.contains("16-bit"))
        assertEquals(48_000, MusifyNeuralCore.diagnostics.value.confirmedSampleRateHz)
    }

    @Test
    fun liteRtRuntimePacksAndUnpacksPlanarStereo3DCorrectly() {
        val rt = LiteRtAudioModelRuntime()
        val planarContract = rt.detectTensorContract(
            inShape = intArrayOf(1, 2, 128),
            outShape = intArrayOf(1, 2, 128),
            inType = DataType.FLOAT32,
            outType = DataType.FLOAT32
        )
        assertEquals(LiteRtAudioModelRuntime.TensorLayout.PLANAR_3D, planarContract?.layout)
        assertEquals(128, planarContract?.frames)

        val interleaved = FloatArray(128 * 2) { i -> if (i % 2 == 0) 0.25f else -0.75f }
        val bb = ByteBuffer.allocateDirect(128 * 2 * 4).order(ByteOrder.nativeOrder())
        val fb = bb.asFloatBuffer()
        rt.packInputPcm(interleaved, 128, 128, LiteRtAudioModelRuntime.TensorLayout.PLANAR_3D, fb)

        // First 128 floats must be Left (+0.25f), next 128 floats must be Right (-0.75f)
        assertEquals(0.25f, fb.get(0), 1e-6f)
        assertEquals(0.25f, fb.get(127), 1e-6f)
        assertEquals(-0.75f, fb.get(128), 1e-6f)
        assertEquals(-0.75f, fb.get(255), 1e-6f)

        val unpacked = FloatArray(128 * 2)
        assertTrue(rt.unpackOutputPcm(fb, unpacked, 128, 128, LiteRtAudioModelRuntime.TensorLayout.PLANAR_3D))
        assertEquals(0.25f, unpacked[0], 1e-6f)
        assertEquals(-0.75f, unpacked[1], 1e-6f)
    }

    @Test
    fun lookaheadSchedulerCopiesIntoPoolWithoutOverwritingCallerBuffer() {
        val scheduler = LookaheadAiChunkScheduler(defaultChunkFrames = 128)
        val initialFree = scheduler.freePoolSize()
        assertEquals(LookaheadAiChunkScheduler.BUFFER_POOL_SIZE, initialFree)
        assertTrue(initialFree >= LookaheadAiChunkScheduler.MAX_QUEUED_CHUNKS + 2)

        val mockRestorer = object : MusifyAiRestorationEngine.ExternalNeuralRestorer {
            override fun processBlock(interleavedPcm: FloatArray, frameCount: Int, sampleRate: Int) {
                for (i in interleavedPcm.indices) interleavedPcm[i] *= 0.5f
            }
        }
        scheduler.start(44_100, mockRestorer, chunkFloatSize = 256)
        try {
            val callerStaging = FloatArray(256) { 0.8f }
            assertTrue(scheduler.offerUpcomingChunkCopy(callerStaging))
            // Mutate caller buffer immediately — worker copy MUST remain isolated!
            callerStaging.fill(0.0f)

            var enhanced: FloatArray? = null
            val deadline = System.currentTimeMillis() + 500L
            while (enhanced == null && System.currentTimeMillis() < deadline) {
                enhanced = scheduler.pollEnhancedChunk()
                if (enhanced == null) Thread.sleep(5L)
            }
            assertTrue("Worker should return isolated processed chunk", enhanced != null)
            assertEquals(0.4f, enhanced!![0], 1e-5f)
            scheduler.recycleChunk(enhanced)
        } finally {
            scheduler.stop()
        }
        assertEquals(initialFree, scheduler.freePoolSize())
    }
}
