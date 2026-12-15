package com.ajayrajesh.musify.audio.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.ajayrajesh.musify.audio.DspParams
import com.ajayrajesh.musify.security.MusifyVaultCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.floor

/**
 * Pure-Kotlin / Android MediaCodec 24-bit / 44.1 kHz Lossless FLAC Mastering & AES-256 Vault Pipeline.
 * Zero FFmpeg dependencies.
 *
 * Pipeline stages:
 * 1. Native hardware MediaExtractor + MediaCodec decodes source AAC/Opus audio to linear PCM.
 * 2. Linear-phase stereo resampling to 44,100 Hz.
 * 3. Full 64-bit floating-point MusifyMasterRack non-EQ mastering:
 *    HiRes DC Blocker -> Sub-Bass Harmonics -> Codec Air Restorer -> Transient Punch ->
 *    Vocal Center Focus -> Spatial Dome -> Multiband Dynamics & Soft-Clip Limiter.
 * 4. 24-bit TPDF dithering + bit-exact RFC 9639 FLAC encoding (Fixed-1 + RICE2 + CRC-8 + CRC-16).
 * 5. Direct on-the-fly AES-256-CTR + HMAC-SHA256 encryption into app-private .msfy vault file.
 */
object LosslessAudioMasterPipeline {

    private const val TARGET_SR = 44_100
    private const val BLOCK_SIZE = 4096
    private const val FULL_SCALE_24 = 8_388_607.0
    private const val MIN_24 = -8_388_608
    private const val MAX_24 = 8_388_607

    private val secureRandom = SecureRandom()

    suspend fun masterAndEncryptToFlacVault(
        context: Context,
        sourceFile: File,
        vaultOutFile: File,
        dspParams: DspParams,
        onProgress: (Float) -> Unit
    ): Long {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val keyBytes = MusifyVaultCrypto.getOrCreateAudioVaultKey(context)
        val iv = ByteArray(16).also { secureRandom.nextBytes(it) }

        val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, 
SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
        }
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(keyBytes, "HmacSHA256"))
            update(MusifyVaultCrypto.AUDIO_MAGIC)
            update(iv)
        }

        var rawOut: FileOutputStream? = null
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrackIdx = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    trackFormat = fmt
                    break
                }
            }
            if (audioTrackIdx < 0 || trackFormat == null) {
                throw IOException("No audio track found in source stream")
            }

            extractor.selectTrack(audioTrackIdx)
            val mime = trackFormat.getString(MediaFormat.KEY_MIME)!!
            var srcSampleRate = if (trackFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 48_000
            var srcChannels = if (trackFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
            } else 2
            val durationUs = if (trackFormat.containsKey(MediaFormat.KEY_DURATION)) {
                trackFormat.getLong(MediaFormat.KEY
_DURATION)
            } else 0L

            val expectedTargetSamples = if (durationUs > 0L) {
                ((durationUs / 1_000_000.0) * TARGET_SR).toLong().coerceAtLeast(1L)
            } else 0L

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(trackFormat, null, null, 0)
                start()
            }

            if (vaultOutFile.exists()) vaultOutFile.delete()
            val vaultOut = FileOutputStream(vaultOutFile)
            rawOut = vaultOut
            vaultOut.write(MusifyVaultCrypto.AUDIO_MAGIC)
            vaultOut.write(iv)
            vaultOut.write(ByteArray(32)) // placeholder for HMAC-SHA256

            var encryptedPayloadBytes = 0L
            fun writeEncryptedBytes(plain: ByteArray) {
                if (plain.isEmpty()) return
                val enc = cipher.update(plain)
                if (enc != null && enc.isNotEmpty()) {
                    mac.update(enc)
                    vaultOut.write(enc)
                    encryptedPayloadBytes += enc.size
                }
            }

            // Write FLAC signature + STREAMINFO block (totalSamples set to expected or 0 = streamable)
            writeEncryptedBytes(buildFlacHeaderWithStreamInfo(TARGET_SR, 2, 24, expectedTargetSamples, BLOCK_SIZE))

            // Dedicated 64-bit mastering rack running at 44.1 kHz
            val rack = MusifyMasterRack().apply {
                configure(TARGET_SR)
                updateParams(dspParams)
            }

            val leftBlock = IntArray(BLOCK_SIZE)
            val rightBlock = IntArray(BLOCK_SIZE)
            var blockPos = 0
            var frameNumber = 0
            var totalOutputFrames = 0L
            val frameBuf = DoubleArray(2)
            var rngState = 0x2545F4914F6CDD1DL

            fun nextUniform(): Double {
                rngState = rngState * 6364136223846793005L + 1442695040888963407L
                return (rngState ushr 11).toDouble() * (1.0 / 9007199254740992.0)
            }

            fun flushFlacBlock() {
                if (blockPos <= 0) return
                val encodedFrame = encodeFlacFrame24Bit44100(frameNumber++, leftBlock, rightBlock, blockPos)
                writeEncryptedBytes(encodedFrame)
                blockPos = 0
            }

            fun pushMasteredSample(lIn: Double, rIn: Double) {
                frameBuf[0] = lIn
                frameBuf[1] = rIn
                rack.processPreEq(frameBuf)
                rack.processPostEq(frameBuf)

                val ditherL = nextUniform() - nextUniform()
                val ditherR = nextUniform() - nextUniform()
                val qL = floor(frameBuf[0].coerceIn(-1.0, 1.0) * FULL_SCALE_24 + ditherL + 0.5)
                    .toInt().coerceIn(MIN_24, MAX_24)
                val qR = floor(frameBuf[1].coerceIn(-1.0, 1.0) * FULL_SCALE_24 + ditherR + 0.5)
                    .toInt().coerceIn(MIN_24, MAX_24)

                leftBlock[blockPos] = qL
                rightBlock[blockPos] = qR
                blockPos++
                totalOutputFrames++
                if (blockPos == BLOCK_SIZE) {
                    flushFlacBlock()
                }
            }

            // Resampler state (source sampleRate -> 44,100 Hz)
            var resamplePos = 0.0
            var prevL = 0.0
            var prevR = 0.0
            var hasPrev = false

            val info = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false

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
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, 
sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outFmt = codec.outputFormat
                    if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                    }
                } else if (outIdx >= 0) {
                    val outBuf = 
codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val leBuf = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN)
                        val sampleCount = info.size / (2 * srcChannels)
                        val step = srcSampleRate.toDouble() / TARGET_SR.toDouble()

                        for (i in 0 until sampleCount) {
                            val curL = leBuf.short.toDouble() / 32768.0
                            val curR = if (srcChannels == 2) leBuf.short.toDouble() / 32768.0 else curL

                            if (srcSampleRate == TARGET_SR) {
                                pushMasteredSample(curL, curR)
                            } else {
                                if (!hasPrev) {
                                    prevL = curL
                                    prevR = curR
                                    hasPrev = true
                                } else {
                                    while (resamplePos < 1.0) {
                                        val interpL = prevL + (curL - prevL) * resamplePos
                                        val interpR = prevR + (curR - prevR) * resamplePos
                                        pushMasteredSample(interpL, interpR)
                                        resamplePos += step
                                    }
                                    resamplePos -= 1.0
                                    prevL = curL
                                    prevR = curR
                                }
                            }
                        }

                        if (durationUs > 0L && info.presentationTimeUs > 0L) {
                            val decodeFrac = (info.presentationTimeUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 1f)
                            onProgress(0.25f + decodeFrac * 0.72f)
                        }
                    }

                    val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    codec.releaseOutputBuffer(outIdx, false)
                    if (eos) sawOutputEos = true
                }
            }

            flushFlacBlock()

            val finalCipher = cipher.doFinal()
            if (finalCipher != null && finalCipher.isNotEmpty()) {
                mac.update(finalCipher)
                vaultOut.write(finalCipher)
                encryptedPayloadBytes += finalCipher.size
            }
            vaultOut.flush()
            vaultOut.close()
            rawOut = null

            // Write authentic HMAC-SHA256 tag into vault header bytes [20..52)
            val tag = mac.doFinal()
            RandomAccessFile(vaultOutFile, "rw").use 
{ raf ->
                raf.seek(20L)
                raf.write(tag)
            }

            onProgress(1f)
            return encryptedPayloadBytes
        } catch (e: CancellationException) {
            runCatching { rawOut?.close() }
            if (vaultOutFile.exists()) vaultOutFile.delete()
            throw e
        } catch (e: Exception) {
            runCatching { rawOut?.close() }
            if (vaultOutFile.exists()) vaultOutFile.delete()
            throw e
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun buildFlacHeaderWithStreamInfo(
        sampleRate: Int,
        channels: Int,
        bps: Int,
        totalSamples: Long,
        blockSize: Int
    ): ByteArray {
        val out = ByteArray(4 + 4 + 34)
        out[0] = 'f'.code.toByte()
        out[1] = 'L'.code.toByte()
        out[2] = 'a'.code.toByte()
        out[3] = 'C'.code.toByte()
        out[4] = 0x80.toByte() // last metadata block, type 0 = STREAMINFO
        out[5] = 0x00
        out[6] = 0x00
        out[7] = 34

        val si = ByteBuffer.wrap(out, 8, 34).slice().order(ByteOrder.BIG_ENDIAN)
        si.putShort(blockSize.toShort())
        si.putShort(blockSize.toShort())
        // bytes 4..9 = 0 (min/max frame size unknown)
        val packed = ((sampleRate.toLong() and 0xFFFFFL) shl 44) or
            (((channels - 1).toLong() and 0x7L) shl 41) or
            (((bps - 1).toLong() and 0x1FL) shl 36) or
            (totalSamples and 0x0FFFFFFFFFL)
        si.putLong(10, packed)
        return out
    }

    private fun encodeFlacFrame24Bit44100(
        frameNumber: Int,
        left: IntArray,
        right: IntArray,
        blockSize: Int
    ): ByteArray {
        val bw = FlacBitWriter(blockSize * 7 + 64)
        // Sync 0x3FFE (14b) + reserved 0 (1b) + fixed-blocksize 0 (1b)
        bw.writeBits(0x3FFE, 14)
        bw.writeBits(0, 1)
        bw.writeBits(0, 1)

        val bsCode = if (blockSize == 4096) 0b1100 else 0b0111
        val srCode = 0b1001 // 44.1 kHz
        bw.writeBits(bsCode, 4)
        bw.writeBits(srCode, 4)

        // Independent 2ch (0b0001) | 24-bit (0b110) | reserved (0)
        bw.writeBits(0b0001, 4)
        bw.writeBits(0b110, 3)
        bw.writeBits(0, 1)

        writeUtf8Int(bw, frameNumber)
        if (bsCode == 0b0111) {
            bw.writeBits(blockSize - 1, 16)
        }

        val hdrCrc = crc8Flac(bw.backingArray(), 0, bw.byteSize())
        bw.writeBits(hdrCrc, 8)

        encodeSubframe24(bw, left, blockSize)
        encodeSubframe24(bw, right, blockSize)

        bw.alignToByte()
        val frameLen = bw.byteSize()
        val crc16 = crc16Flac(bw.backingArray(), 0, frameLen)
        bw.writeBits(crc16, 16)
        return bw.toByteArray()
    }

    private fun encodeSubframe24(bw: FlacBitWriter, samples: IntArray, n: Int) {
        if (n < 2) {
            writeVerbatim24(bw, samples, n)
            return
        }

        // Fixed order-1 residuals + zigzag mapping
        val zig = IntArray(n - 1)
        var sumZig = 0L
        var maxZig = 0
        for (i in 1 until n) {
            val r = samples[i] - samples[i - 1]
            val z = if (r >= 0) (r shl 1) else ((-r) shl 1) - 1
            zig[i - 1] = z
            sumZig += z
            if (z > maxZig) maxZig = z
        }

        val avg = sumZig.toDouble() / (n - 1).toDouble()
        var k = 0
        while (k < 24 && (1 shl k) < avg) k++
        while (k < 24 && (maxZig ushr k) >= 1024) k++

        var estBits = 36L
        for (z in zig) {
            estBits += (z ushr k) + 1 + k
        }

        if (estBits < n.toLong() * 24L && (maxZig 
ushr k) < 1024) {
            // FIXED order 1 (type = 9), no wasted bits
            bw.writeBits(0, 1)
            bw.writeBits(9, 6)
            bw.writeBits(0, 1)
            bw.writeBits(samples[0] and 0xFFFFFF, 24)
            bw.writeBits(0b01, 2) // RICE2 (5-bit parameter)
            bw.writeBits(0, 4) // partition order 0
            bw.writeBits(k, 5)
            val mask = (1 shl k) - 1
            for (z in zig) {
                bw.writeUnary(z ushr k)
                if (k > 0) bw.writeBits(z and mask, k)
            }
        } else {
            writeVerbatim24(bw, samples, n)
        }
    }

    private fun writeVerbatim24(bw: FlacBitWriter, samples: IntArray, n: Int) {
        bw.writeBits(0, 1)
        bw.writeBits(1, 6) // VERBATIM
        bw.writeBits(0, 1)
        for (i in 0 until n) {
            bw.writeBits(samples[i] and 0xFFFFFF, 24)
        }
    }

    private fun writeUtf8Int(bw: FlacBitWriter, v: Int) {
        when {
            v < 0x80 -> bw.writeBits(v, 8)
            v < 0x800 -> {
                bw.writeBits(0xC0 or (v ushr 6), 8)
                bw.writeBits(0x80 or (v and 0x3F), 8)
            }
            v < 0x10000 -> {
                bw.writeBits(0xE0 or (v ushr 12), 8)
                bw.writeBits(0x80 or ((v ushr 6) and 0x3F), 8)
                bw.writeBits(0x80 or (v and 0x3F), 8)
            }
            else -> {
                bw.writeBits(0xF0 or (v ushr 18), 8)
                bw.writeBits(0x80 or ((v ushr 12) and 0x3F), 8)
                bw.writeBits(0x80 or ((v ushr 6) and 0x3F), 8)
                bw.writeBits(0x80 or (v and 0x3F), 8)
            }
        }
    }

    private fun crc8Flac(buf: ByteArray, offset: Int, len: Int): Int {
        var crc = 0
        for (i in offset until (offset + len)) {
            crc = crc xor (buf[i].toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
            }
        }
        return crc
    }

    private fun crc16Flac(buf: ByteArray, offset: Int, len: Int): Int {
        var crc = 0
        for (i in offset until (offset + len)) {
            crc = crc xor ((buf[i].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x8005) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }

    private class FlacBitWriter(initialCapacity: Int) {
        private var buf = ByteArray(initialCapacity.coerceAtLeast(256))
        private var size = 0
        private var acc = 0L
        private var bits = 0

        private fun ensureCapacity(extra: Int) {
            if (size + extra > buf.size) {
                buf = buf.copyOf(maxOf(buf.size * 2, size + extra + 1024))
            }
        }

        fun writeBits(value: Int, count: Int) {
            if (count <= 0) return
            val mask = (1L shl count) - 1L
            acc = (acc shl count) or (value.toLong() and mask)
            bits += count
            ensureCapacity(8)
            while (bits >= 8) {
                bits -= 8
                buf[size++] = ((acc ushr bits) and 0xFFL).toByte()
                acc = acc and ((1L shl bits) - 1L)
            }
        }

        fun writeUnary(zeros: Int) {
            var q = zeros
            while (q >= 16) {
                writeBits(0, 16)
                q -= 16
            }
            if (q > 0) writeBits(0, q)
            writeBits(1, 1)
        }

        fun alignToByte() {
            if (bits > 0) writeBits(0, 8 - bits)
        }

        fun backingArray(): ByteArray = buf
        fun byteSize(): Int = size
        fun toByteArray(): ByteArray = buf.copyOf(size)
    }
}
