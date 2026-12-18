package com.ajayrajesh.musify.audio.reconstruction

import com.ajayrajesh.musify.audio.engine.LiteRtAudioModelRuntime
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.tensorflow.lite.DataType
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.math.sin

class ReconstructionPipelineTest {

    @Test
    fun stereoAwareStftResistsPhaseCancellationAndSeparatesQuietMusicFromNoise() {
        val sr = 44_100
        val frames = 16_384

        // 1. Out-of-phase wide stereo 18 kHz signal (L = +sin, R = -sin -> mono sum is 0!)
        val wideL = FloatArray(frames)
        val wideR = FloatArray(frames)
        for (i in 0 until frames) {
            val t = i.toDouble() / sr.toDouble()
            val midTone = 0.30 * sin(2.0 * PI * 440.0 * t)
            val antiPhaseHf = 0.12 * sin(2.0 * PI * 18_000.0 * t)
            wideL[i] = (midTone + antiPhaseHf).toFloat()
            wideR[i] = (midTone - antiPhaseHf).toFloat()
        }
        val wideReport = AudioDegradationAnalyzer(sr).apply { ingest(wideL, wideR, frames) }.finish()
        assertTrue(
            "Stereo-aware STFT must detect 18 kHz even when L & R are out of phase (got ${wideReport.effectiveBandwidthHz})",
            wideReport.effectiveBandwidthHz >= 17_500
        )
        assertEquals(DegradationSeverity.CLEAN, wideReport.severity)

        // 2. Quiet tonal piano-like passage MUST NOT be misclassified as high noise floor
        val quietL = FloatArray(frames) { i ->
            val t = i.toDouble() / sr.toDouble()
            (0.02 * sin(2.0 * PI * 523.25 * t) + 0.01 * sin(2.0 * PI * 1046.5 * t)).toFloat()
        }
        val quietReport = AudioDegradationAnalyzer(sr).apply { ingest(quietL, quietL, frames) }.finish()
        assertTrue("Quiet tonal music must keep noise floor <= -70 dB", quietReport.estimatedNoiseFloorDb <= -70f)

        // 3. Hard-clipped band-limited recording
        val degL = FloatArray(frames) { i ->
            (1.35 * sin(2.0 * PI * 600.0 * i / sr.toDouble())).coerceIn(-1.0, 1.0).toFloat()
        }
        val degReport = AudioDegradationAnalyzer(sr).apply { ingest(degL, degL, frames) }.finish()
        assertTrue(degReport.clippingRatio > 0.01f && degReport.consecutiveClipRuns > 0)
        assertEquals(DegradationSeverity.SEVERE, degReport.severity)
    }

    @Test
    fun modelVerificationRejectsIdentityNoOpAndNaNModelsAndAcceptsGenuineChange() {
        // 1. Identity / no-op model MUST BE REJECTED
        val noop = ModelVerificationPolicy.evaluateRestorationCapability(frames = 512) { _ -> true }
        assertFalse("Identity/no-op model must be rejected", noop.isAccepted)
        assertTrue(noop.rejectedReason.orEmpty().contains("identity", ignoreCase = true))

        // 2. NaN output model MUST BE REJECTED
        val nanModel = ModelVerificationPolicy.evaluateRestorationCapability(frames = 512) { buf ->
            buf[0] = Float.NaN
            true
        }
        assertFalse("NaN model must be rejected", nanModel.isAccepted)

        // 3. Genuine modifying restoration model PASSES capability validation
        val activeModel = ModelVerificationPolicy.evaluateRestorationCapability(frames = 512) { buf ->
            for (i in buf.indices) buf[i] = (buf[i] * 0.94f + 0.015f * sin(i.toDouble()).toFloat()).coerceIn(-1f, 1f)
            true
        }
        assertTrue("Valid non-identity model should pass", activeModel.isAccepted)
        assertEquals(ModelVerificationStage.CAPABILITY_VALIDATED, activeModel.stage)
    }

    @Test
    fun atomicModelReplacementRollsBackSafelyOnActivationFailure() {
        val dir = File(System.getProperty("java.io.tmpdir"), "musify_rollback_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            val active = File(dir, "active.tflite").apply { writeText("WORKING_OLD_MODEL") }
            val candidate = File(dir, "candidate.tflite.tmp").apply { writeText("BROKEN_NEW_MODEL") }
            val backup = File(dir, "active.tflite.bak")
            var reactivatedContent = ""

            val replaced = ModelVerificationPolicy.atomicReplaceWithRollback(
                candidateFile = candidate,
                activeFile = active,
                backupFile = backup,
                activateCandidate = { false },
                reactivatePrevious = { prev -> reactivatedContent = prev.readText() }
            )

            assertFalse("Replacement should report failure", replaced)
            assertTrue("Previous active model file MUST still exist after rollback", active.exists())
            assertEquals("WORKING_OLD_MODEL", active.readText())
            assertEquals("WORKING_OLD_MODEL", reactivatedContent)
            assertFalse("Backup file should be cleaned up", backup.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun remoteBackendVerifiesAuthExactModelIdentityAndOutputFrameCountOverHttp() {
        val expectedToken = "secret-test-token"
        var returnWrongIdentity = false
        var returnTruncatedPayload = false

        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val auth = req.header("Authorization")
                if (auth != "Bearer $expectedToken") {
                    return@addInterceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(401)
                        .message("Unauthorized")
                        .body("Unauthorized".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
                when (req.url.encodedPath) {
                    "/health" -> {
                        val json = """{"status":"ok","model_name":"JusperLee-Apollo-44k","model_version":"1.0.0","adapter_name":"apollo_pytorch","format":"float32_stereo","preferred_sample_rate":44100,"supported_sample_rates":[44100],"max_chunk_frames":132300,"auth_required":true}"""
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(json.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    "/restore" -> {
                        val buf = Buffer()
                        req.body?.writeTo(buf)
                        val rawIn = buf.readByteArray()
                        val modelHdr = if (returnWrongIdentity) "WrongModel@9.9.9" else "JusperLee-Apollo-44k@1.0.0"
                        val respBytes = if (returnTruncatedPayload) rawIn.copyOf(rawIn.size / 2) else rawIn
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("X-Musify-Model-Used", modelHdr)
                            .body(respBytes.toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                    }
                    else -> {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(404)
                            .message("Not Found")
                            .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                    }
                }
            }
            .build()

        val baseUrl = "https://musify-test.local"
        val plan = AdaptiveReconstructionController().buildPlan(
            ReconstructionQualityLevel.BEST_AVAILABLE_LOSSLESS,
            AudioDegradationReport(severity = DegradationSeverity.SEVERE),
            null
        )

        // 1. Missing/wrong token MUST FAIL handshake
        val unauth = RemoteNeuralRestorationBackend(baseUrl, apiToken = "wrong-token", client = mockClient)
        assertTrue(unauth.verifyHandshake().isFailure)
        assertFalse(unauth.isGenuineNeuralModel)

        // 2. Valid token passes handshake and verifies exact identity
        val authed = RemoteNeuralRestorationBackend(baseUrl, apiToken = expectedToken, client = mockClient)
        val hs = authed.verifyHandshake(44_100)
        assertTrue("Authenticated handshake should succeed: ${hs.exceptionOrNull()}", hs.isSuccess)
        assertTrue(authed.isGenuineNeuralModel)

        // 3. Valid inference succeeds
        val chunk = PcmStereoChunk(FloatArray(256) { 0.25f }, FloatArray(256) { 0.25f }, 44_100, 0L)
        assertTrue(authed.processChunk(chunk, plan))
        assertEquals(1, authed.verifiedChunksProcessed)

        // 4. Mismatched X-Musify-Model-Used MUST THROW
        returnWrongIdentity = true
        var threwIdentity = false
        try { authed.processChunk(chunk, plan) } catch (_: Exception) { threwIdentity = true }
        assertTrue("Model identity mismatch must throw", threwIdentity)
        returnWrongIdentity = false

        // 5. Truncated / wrong output frame count MUST THROW
        returnTruncatedPayload = true
        var threwLen = false
        try { authed.processChunk(chunk, plan) } catch (_: Exception) { threwLen = true }
        assertTrue("Truncated output frame count must throw", threwLen)
    }

    @Test
    fun windowedSincResamplerWithFlushProducesExactFrameCountsAcrossRates() {
        val testRates = listOf(48_000, 44_100, 96_000, 32_000)
        val outRate = 44_100

        for (inRate in testRates) {
            val totalInFrames = inRate / 2
            val resampler = WindowedSincResampler(inRate, outRate)
            val chunkSize = 4096
            var pos = 0
            var totalOut = 0L

            while (pos < totalInFrames) {
                val n = minOf(chunkSize, totalInFrames - pos)
                val inL = FloatArray(n) { i -> (0.5 * sin(2.0 * PI * 1000.0 * (pos + i) / inRate.toDouble())).toFloat() }
                val inR = FloatArray(n) { i -> (0.5 * sin(2.0 * PI * 1000.0 * (pos + i) / inRate.toDouble() + 0.4)).toFloat() }
                val (oL, oR) = resampler.processChunk(inL, inR, n)
                assertEquals(oL.size, oR.size)
                totalOut += oL.size.toLong()
                pos += n
            }
            val (tailL, tailR) = resampler.flush()
            assertEquals(tailL.size, tailR.size)
            totalOut += tailL.size.toLong()

            val expectedExact = ((totalInFrames.toDouble() * outRate.toDouble()) / inRate.toDouble()).roundToLong()
            assertEquals("Exact frame count mismatch for $inRate Hz -> $outRate Hz", expectedExact, totalOut)
        }
    }

    @Test
    fun finalValidationDetectsFinalRenderedLoudnessRegressionAndExternalFlacDecodesCleanly() {
        val totalFrames = 9_000
        val leftF = FloatArray(totalFrames)
        val rightF = FloatArray(totalFrames)
        for (i in 0 until totalFrames) {
            val t = i.toDouble() / 44_100.0
            leftF[i] = (0.30 * sin(2.0 * PI * 440.0 * t) + 0.10 * sin(2.0 * PI * 3520.0 * t)).toFloat()
            rightF[i] = (0.28 * sin(2.0 * PI * 554.37 * t) + 0.08 * sin(2.0 * PI * 6000.0 * t)).toFloat()
        }

        // 1. Healthy loudness-matched render + independent Xiph.Org `flac -t` verification
        val renderer = Pcm24Renderer(enableTpdfDither = true)
        val validator = AudioQualityValidator(44_100, targetSampleRateHz = 44_100)
        val left24 = IntArray(totalFrames)
        val right24 = IntArray(totalFrames)
        renderer.renderBlock(leftF, rightF, totalFrames, left24, right24)
        validator.compareBlock(leftF, rightF, leftF, rightF, totalFrames)
        validator.ingestFinalRendered24BitBlock(left24, right24, totalFrames)
        val expectedMd5 = renderer.finishMd5()

        val report = validator.buildReport("Adaptive DSP Restoration (No Neural Model Loaded)")
        assertTrue(report.passed)
        assertNotNull(report.finalRenderedValidation)
        assertTrue(abs(report.finalRenderedValidation!!.finalLoudnessDeltaDb) < 0.5f)

        // 2. Final rendered loudness jump (+8 dB) MUST FAIL finalRenderedValidation
        val loudValidator = AudioQualityValidator(44_100, targetSampleRateHz = 44_100)
        loudValidator.compareBlock(leftF, rightF, leftF, rightF, totalFrames)
        val boosted24L = IntArray(totalFrames) { i -> (left24[i] * 2.6).toInt().coerceIn(Pcm24Renderer.MIN_24, Pcm24Renderer.MAX_24) }
        val boosted24R = IntArray(totalFrames) { i -> (right24[i] * 2.6).toInt().coerceIn(Pcm24Renderer.MIN_24, Pcm24Renderer.MAX_24) }
        loudValidator.ingestFinalRendered24BitBlock(boosted24L, boosted24R, totalFrames)
        val loudReport = loudValidator.buildReport("Loud Test")
        assertFalse("Final +8 dB loudness jump must fail validation", loudReport.passed)
        assertFalse(loudReport.finalRenderedValidation!!.passed)

        // 3. Encode 24-bit/44.1 kHz FLAC & verify via internal + external Xiph.Org `flac -t`
        val tempFlac = File.createTempFile("musify_ref_24bit_", ".flac")
        try {
            val encoder = StandaloneFlacEncoder(tempFlac, sampleRateHz = 44_100, channels = 2, bitsPerSample = 24)
            encoder.writePcm24Block(left24, right24, totalFrames)
            assertEquals(totalFrames.toLong(), encoder.finish(expectedMd5))

            val verification = FlacIntegrityValidator.verifyFlacFile(tempFlac, expectedMd5, totalFrames.toLong())
            assertTrue("Internal FLAC verification failed: ${verification.errorDetail}", verification.bitExactMatch)

            val flacCliAvailable = runCatching { ProcessBuilder("flac", "--version").start().waitFor() == 0 }.getOrDefault(false)
            if (flacCliAvailable) {
                val proc = ProcessBuilder("flac", "-t", "-s", tempFlac.absolutePath).redirectErrorStream(true).start()
                val output = proc.inputStream.bufferedReader().readText()
                assertEquals("Reference Xiph.Org `flac -t` rejected 24-bit FLAC: $output", 0, proc.waitFor())
            }
        } finally {
            tempFlac.delete()
        }
    }

    @Test
    fun liteRtContractValidatorAcceptsValidStereoFloatAndRejectsInvalidTensors() {
        val rt = LiteRtAudioModelRuntime()
        assertEquals(1024, rt.validateStereoAudioContract(intArrayOf(1, 1024, 2), intArrayOf(1, 1024, 2), DataType.FLOAT32, DataType.FLOAT32))
        assertEquals(2048, rt.validateStereoAudioContract(intArrayOf(1, 2, 2048), intArrayOf(1, 2, 2048), DataType.FLOAT32, DataType.FLOAT32))
        assertNull(rt.validateStereoAudioContract(intArrayOf(1, 1024, 1), intArrayOf(1, 1024, 1), DataType.FLOAT32, DataType.FLOAT32))
        assertNull(rt.validateStereoAudioContract(intArrayOf(1, 1024, 2), intArrayOf(1, 1024, 2), DataType.INT8, DataType.INT8))
    }
}
