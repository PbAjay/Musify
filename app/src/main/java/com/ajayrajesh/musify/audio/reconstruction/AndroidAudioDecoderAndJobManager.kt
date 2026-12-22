package com.ajayrajesh.musify.audio.reconstruction

import android.app.ActivityManager
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.ajayrajesh.musify.audio.engine.LiteRtAudioModelRuntime
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.security.MusifyRoutingDataSourceFactory
import com.ajayrajesh.musify.security.MusifyVaultCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteOrder

/**
 * Hardware-accelerated Android MediaExtractor + MediaCodec decoder producing stereo Float32
 * PCM chunks while respecting `MediaFormat.KEY_PCM_ENCODING` (both 16-bit Int and 32-bit Float).
 */
@OptIn(UnstableApi::class)
class AndroidAudioDecoder(private val context: Context) {

    suspend fun decodeToStereoChunks(
        sourceFile: File,
        chunkFrames: Int = 8192,
        onMetadata: (AudioSourceMetadata) -> Unit = {},
        onProgress: (Float) -> Unit = {},
        onChunk: suspend (PcmStereoChunk) -> Unit
    ): AudioSourceMetadata = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var trackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIdx = i
                    format = fmt
                    break
                }
            }
            if (trackIdx < 0 || format == null) {
                throw IOException("No audio track found in source file")
            }

            extractor.selectTrack(trackIdx)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 44_100
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
            } else 2
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else 0L
            val bitrateKbps = if (format.containsKey(MediaFormat.KEY_BIT_RATE)) {
                (format.getInteger(MediaFormat.KEY_BIT_RATE) / 1000).coerceAtLeast(32)
            } else 128

            var isFloatPcm = false
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            var meta = AudioSourceMetadata(
                sampleRateHz = sampleRate,
                channels = channels,
                durationMs = durationUs / 1000L,
                sourceBitrateKbps = bitrateKbps,
                sourceMime = mime,
                sourceCodecLabel = mime.substringAfter("audio/").uppercase(),
                decodedPcmBits = 16
            )
            var metaEmitted = false

            val leftAcc = FloatArray(chunkFrames)
            val rightAcc = FloatArray(chunkFrames)
            var accPos = 0
            var emittedFrames = 0L

            val info = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false

            var eosIdleSpins = 0
            while (!sawOutputEos) {
                currentCoroutineContext().ensureActive()

                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (sawInputEos && ++eosIdleSpins > 200) {
                        break
                    }
                    continue
                }
                eosIdleSpins = 0
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outFmt = codec.outputFormat
                    if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        isFloatPcm = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    meta = meta.copy(
                        sampleRateHz = sampleRate,
                        channels = channels,
                        decodedPcmBits = if (isFloatPcm) 32 else 16
                    )
                    if (!metaEmitted) {
                        metaEmitted = true
                        onMetadata(meta)
                    }
                } else if (outIdx >= 0) {
                    if (!metaEmitted) {
                        metaEmitted = true
                        onMetadata(meta)
                    }
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val le = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN)
                        val bytesPerSample = if (isFloatPcm) 4 else 2
                        val frames = info.size / (bytesPerSample * channels)

                        for (i in 0 until frames) {
                            val l = if (isFloatPcm) le.float else (le.short.toFloat() / 32768f)
                            val r = if (channels == 2) {
                                if (isFloatPcm) le.float else (le.short.toFloat() / 32768f)
                            } else l

                            leftAcc[accPos] = l
                            rightAcc[accPos] = r
                            accPos++
                            if (accPos == chunkFrames) {
                                onChunk(PcmStereoChunk(leftAcc.copyOf(), rightAcc.copyOf(), sampleRate, emittedFrames))
                                emittedFrames += chunkFrames
                                accPos = 0
                            }
                        }

                        if (durationUs > 0L && info.presentationTimeUs > 0L) {
                            onProgress((info.presentationTimeUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 1f))
                        }
                    }

                    val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    codec.releaseOutputBuffer(outIdx, false)
                    if (eos) sawOutputEos = true
                }
            }

            if (accPos > 0) {
                onChunk(PcmStereoChunk(leftAcc.copyOf(accPos), rightAcc.copyOf(accPos), sampleRate, emittedFrames))
            }
            meta
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Resolves a local `content://`, `file://`, or Musify encrypted `msfy://` vault URI into a
     * readable temporary file for decoding without EVER modifying the user's original file.
     */
    fun prepareReadableTempSource(sourceUriOrPath: String, workDir: File): File {
        val uri = Uri.parse(sourceUriOrPath)
        val tmp = File(workDir, "recon_src_${System.currentTimeMillis()}.tmp")
        when {
            uri.scheme.equals(MusifyRoutingDataSourceFactory.SCHEME_MSFY, ignoreCase = true) -> {
                val vaultPath = uri.path ?: throw IOException("Missing encrypted vault path")
                decryptVaultFileToTemp(File(vaultPath), tmp)
            }
            uri.scheme.equals("content", ignoreCase = true) -> {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tmp).use { output -> input.copyTo(output) }
                } ?: throw IOException("Cannot open source audio URI")
            }
            else -> {
                val path = uri.path ?: sourceUriOrPath
                val src = File(path)
                if (!src.exists()) throw IOException("Source audio file not found")
                src.copyTo(tmp, overwrite = true)
            }
        }
        return tmp
    }

    private fun decryptVaultFileToTemp(vaultFile: File, destTemp: File) {
        RandomAccessFile(vaultFile, "r").use { raf ->
            val magic = ByteArray(4)
            val iv = ByteArray(16)
            val tag = ByteArray(32)
            raf.readFully(magic)
            raf.readFully(iv)
            raf.readFully(tag)
            val isV2 = magic.contentEquals(MusifyVaultCrypto.AUDIO_MAGIC_V2)
            val cipher = MusifyVaultCrypto.createSeekableAudioCipher(context, iv, 0L, useV2Keys = isV2)
            FileOutputStream(destTemp).use { out ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = raf.read(buf)
                    if (n <= 0) break
                    val plain = cipher.update(buf, 0, n)
                    if (plain != null && plain.isNotEmpty()) out.write(plain)
                }
                cipher.doFinal()?.let { if (it.isNotEmpty()) out.write(it) }
                out.flush()
            }
        }
    }
}

/**
 * Full-Track AI Audio Reconstruction & 24-bit / 44.1 kHz FLAC Export Job Manager.
 *
 * Non-destructive: always writes to a separate `.flac` file inside app-private
 * `files/reconstructed_flac/` and never overwrites the original track.
 */
class ReconstructionJobManager(
    private val context: Context,
    private val liteRtRuntime: LiteRtAudioModelRuntime
) {
    private val decoder = AndroidAudioDecoder(context.applicationContext)
    private val controller = AdaptiveReconstructionController()

    fun hasSufficientMemoryForFullTrack(): Boolean {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            !mi.lowMemory && mi.availMem > 220L * 1024L * 1024L
        }.getOrDefault(true)
    }

    suspend fun reconstructTrackToFlac(
        song: Song,
        sourceUriOrPath: String,
        level: ReconstructionQualityLevel,
        remoteEndpointUrl: String = "",
        remoteApiToken: String = "",
        onState: (ReconstructionJobState) -> Unit
    ): Result<ReconstructionJobState> = withContext(Dispatchers.IO) {
        if (!hasSufficientMemoryForFullTrack()) {
            return@withContext Result.failure(IOException("Low available device memory — close background apps before full-track reconstruction"))
        }

        val workDir = File(context.cacheDir, "recon_work").apply { mkdirs() }
        val exportDir = File(context.filesDir, "reconstructed_flac").apply { mkdirs() }
        val safeBase = song.title.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(40).ifBlank { song.id }
        val tmpFlac = File(workDir, "${safeBase}_${level.name.lowercase()}.flac.tmp")
        val finalFlac = File(exportDir, "${safeBase}_${song.id.take(8)}_${level.name.lowercase()}_24bit44k.flac")
        var tempSource: File? = null

        fun emit(stage: String, progress: Float, status: ReconstructionStatus = ReconstructionStatus.RUNNING) {
            onState(
                ReconstructionJobState(
                    status = status,
                    songId = song.id,
                    songTitle = song.title,
                    level = level,
                    stageLabel = stage,
                    progress = progress.coerceIn(0f, 1f)
                )
            )
        }

        try {
            emit("Preparing source audio...", 0.03f)
            tempSource = decoder.prepareReadableTempSource(sourceUriOrPath, workDir)

            // Pass 1: Decode & Analyze Source Degradation
            emit("Analyzing source bandwidth, clipping & dynamics...", 0.08f)
            var sourceMeta = AudioSourceMetadata()
            var degAnalyzer: AudioDegradationAnalyzer? = null

            decoder.decodeToStereoChunks(
                sourceFile = tempSource,
                onMetadata = { m ->
                    sourceMeta = m
                    degAnalyzer = AudioDegradationAnalyzer(m.sampleRateHz)
                },
                onProgress = { p -> emit("Analyzing source audio...", 0.08f + p * 0.22f) },
                onChunk = { chunk -> degAnalyzer?.ingest(chunk.left, chunk.right, chunk.frameCount) }
            )
            val degradation = degAnalyzer?.finish() ?: AudioDegradationReport(sampleRateHz = sourceMeta.sampleRateHz)

            // Verify remote neural server handshake if configured (never trusts HTTPS URL alone!)
            var remoteFallbackWarning: String? = null
            var processingSampleRateHz = sourceMeta.sampleRateHz
            val neuralBackend: NeuralRestorationBackend? = when {
                level.preferRemoteForHeavyModels && remoteEndpointUrl.isNotBlank() -> {
                    emit("Verifying remote neural server handshake...", 0.30f)
                    val remote = RemoteNeuralRestorationBackend(remoteEndpointUrl, apiToken = remoteApiToken)
                    // Check general server availability & supported rates (adapt input SR cleanly if needed!)
                    val handshake = remote.verifyHandshake(requiredSampleRateHz = 0)
                    if (handshake.isSuccess) {
                        val srvInfo = handshake.getOrThrow()
                        processingSampleRateHz = if (sourceMeta.sampleRateHz in srvInfo.supportedSampleRates) {
                            sourceMeta.sampleRateHz
                        } else {
                            srvInfo.preferredSampleRateHz
                        }
                        remote
                    } else {
                        remoteFallbackWarning = "Remote neural server unavailable (${handshake.exceptionOrNull()?.message}); using local fallback"
                        if (level.allowNeuralBackend && liteRtRuntime.isReadyForInference()) {
                            LiteRtChunkRestorationBackend(liteRtRuntime)
                        } else null
                    }
                }
                level.allowNeuralBackend && liteRtRuntime.isReadyForInference() ->
                    LiteRtChunkRestorationBackend(liteRtRuntime)
                else -> null
            }
            val plan = controller.buildPlan(level, degradation, neuralBackend)

            // Pass 2: Optional Pre-Model Resample (e.g. 96/32 kHz -> 44.1 kHz Apollo native) ->
            // Overlap-Add Reconstruction -> Dual Validation -> Final 44.1 kHz 24-bit FLAC
            emit("Reconstructing (${level.label} • ${plan.backendDescription})...", 0.32f)
            val preModelResampler = if (processingSampleRateHz != sourceMeta.sampleRateHz) {
                WindowedSincResampler(sourceMeta.sampleRateHz, processingSampleRateHz)
            } else null
            val overlapProcessor = OverlapAddChunkProcessor(overlapFrames = 512)
            val adaptiveStage = AdaptiveSpectralRestorationStage(processingSampleRateHz)
            val qualityValidator = AudioQualityValidator(processingSampleRateHz, targetSampleRateHz = 44_100)
            val resampler = WindowedSincResampler(processingSampleRateHz, 44_100)
            val pcm24 = Pcm24Renderer(enableTpdfDither = true)

            if (tmpFlac.exists()) tmpFlac.delete()
            val flacEncoder = StandaloneFlacEncoder(tmpFlac, sampleRateHz = 44_100, channels = 2, bitsPerSample = 24)
            var outL24 = IntArray(8192)
            var outR24 = IntArray(8192)
            var totalChunks = 0
            var neuralChunksOk = 0

            fun encodeResampledBlock(resL: FloatArray, resR: FloatArray) {
                val rCount = minOf(resL.size, resR.size)
                if (rCount <= 0) return
                if (outL24.size < rCount) {
                    outL24 = IntArray(rCount)
                    outR24 = IntArray(rCount)
                }
                pcm24.renderBlock(resL, resR, rCount, outL24, outR24)
                // Validate the EXACT final rendered 24-bit / 44.1 kHz PCM samples written to FLAC!
                qualityValidator.ingestFinalRendered24BitBlock(outL24, outR24, rCount)
                flacEncoder.writePcm24Block(outL24, outR24, rCount)
            }

            try {
                decoder.decodeToStereoChunks(
                    sourceFile = tempSource,
                    onProgress = { p -> emit("Reconstructing & encoding 24-bit/44.1 kHz FLAC...", 0.32f + p * 0.56f) },
                    onChunk = { rawChunk ->
                        val workChunk = if (preModelResampler != null) {
                            val (pL, pR) = preModelResampler.processChunk(rawChunk.left, rawChunk.right, rawChunk.frameCount)
                            if (pL.isEmpty()) return@decodeToStereoChunks
                            PcmStereoChunk(pL, pR, processingSampleRateHz, rawChunk.startFrameIndex)
                        } else {
                            rawChunk
                        }
                        totalChunks++
                        val origL = workChunk.left.copyOf()
                        val origR = workChunk.right.copyOf()
                        var chunkUsedNeural = false

                        overlapProcessor.processWithOverlap(workChunk) { extChunk ->
                            if (plan.useNeuralBackend && neuralBackend != null) {
                                if (neuralBackend.processChunk(extChunk, plan)) {
                                    chunkUsedNeural = true
                                }
                            }
                            adaptiveStage.processChunk(extChunk, degradation, plan)
                        }
                        if (chunkUsedNeural) neuralChunksOk++

                        qualityValidator.compareBlock(origL, origR, workChunk.left, workChunk.right, workChunk.frameCount)
                        val (resL, resR) = resampler.processChunk(workChunk.left, workChunk.right, workChunk.frameCount)
                        encodeResampledBlock(resL, resR)
                    }
                )
                if (preModelResampler != null) {
                    val (preTailL, preTailR) = preModelResampler.flush()
                    if (preTailL.isNotEmpty()) {
                        val tailChunk = PcmStereoChunk(preTailL, preTailR, processingSampleRateHz, 0L)
                        totalChunks++
                        val origL = tailChunk.left.copyOf()
                        val origR = tailChunk.right.copyOf()
                        var chunkUsedNeural = false
                        overlapProcessor.processWithOverlap(tailChunk) { extChunk ->
                            if (plan.useNeuralBackend && neuralBackend != null && neuralBackend.processChunk(extChunk, plan)) {
                                chunkUsedNeural = true
                            }
                            adaptiveStage.processChunk(extChunk, degradation, plan)
                        }
                        if (chunkUsedNeural) neuralChunksOk++
                        qualityValidator.compareBlock(origL, origR, tailChunk.left, tailChunk.right, tailChunk.frameCount)
                        val (resL, resR) = resampler.processChunk(tailChunk.left, tailChunk.right, tailChunk.frameCount)
                        encodeResampledBlock(resL, resR)
                    }
                }
                // Flush final 44.1 kHz resampler tail so duration & frame count are exact!
                val (tailL, tailR) = resampler.flush()
                encodeResampledBlock(tailL, tailR)
            } catch (t: Throwable) {
                runCatching { flacEncoder.close() }
                throw t
            }

            val pcmMd5 = pcm24.finishMd5()
            val writtenFrames = try {
                flacEncoder.finish(pcmMd5)
            } catch (t: Throwable) {
                runCatching { flacEncoder.close() }
                throw t
            }
            val baseValidation = qualityValidator.buildReport(
                honestBackendLabel = plan.backendDescription,
                neuralChunksVerified = neuralChunksOk,
                totalChunksProcessed = totalChunks
            )
            val validationReport = if (remoteFallbackWarning != null) {
                baseValidation.copy(warnings = (baseValidation.warnings + remoteFallbackWarning).distinct())
            } else {
                baseValidation
            }

            // Pass 3: Bit-Exact RFC 9639 Decode-Back Verification!
            emit("Verifying 24-bit/44.1 kHz FLAC integrity (bit-exact decode + MD5)...", 0.91f)
            val flacCheck = FlacIntegrityValidator.verifyFlacFile(
                flacFile = tmpFlac,
                expectedPcmMd5 = pcmMd5,
                expectedFrames = writtenFrames
            )
            if (!flacCheck.bitExactMatch) {
                tmpFlac.delete()
                throw IOException("FLAC integrity verification failed: ${flacCheck.errorDetail}")
            }

            // Atomic commit to separate non-destructive output file
            if (finalFlac.exists()) finalFlac.delete()
            if (!tmpFlac.renameTo(finalFlac)) {
                tmpFlac.copyTo(finalFlac, overwrite = true)
                tmpFlac.delete()
            }

            val doneState = ReconstructionJobState(
                status = ReconstructionStatus.COMPLETED,
                songId = song.id,
                songTitle = song.title,
                level = level,
                stageLabel = if (validationReport.passed) {
                    "Verified 24-bit / 44.1 kHz FLAC Ready"
                } else {
                    "Completed with quality warnings"
                },
                progress = 1f,
                outputFlacPath = finalFlac.absolutePath,
                outputFileSizeBytes = finalFlac.length(),
                degradationReport = degradation,
                validationReport = validationReport,
                flacVerification = flacCheck
            )
            onState(doneState)
            Result.success(doneState)
        } catch (e: CancellationException) {
            runCatching { tmpFlac.delete() }
            onState(
                ReconstructionJobState(
                    status = ReconstructionStatus.CANCELLED,
                    songId = song.id,
                    songTitle = song.title,
                    level = level,
                    stageLabel = "Cancelled"
                )
            )
            throw e
        } catch (e: Exception) {
            runCatching { tmpFlac.delete() }
            val failState = ReconstructionJobState(
                status = ReconstructionStatus.FAILED,
                songId = song.id,
                songTitle = song.title,
                level = level,
                stageLabel = "Reconstruction failed",
                errorMessage = e.message ?: "Unknown error"
            )
            onState(failState)
            Result.failure(e)
        } finally {
            runCatching { tempSource?.delete() }
        }
    }
}
