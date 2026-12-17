package com.ajayrajesh.musify.audio.reconstruction

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.tanh

/**
 * 24-bit PCM TPDF Dither Renderer with RFC 9639 Little-Endian PCM MD5 Accumulator.
 */
class Pcm24Renderer(
    private val enableTpdfDither: Boolean = true
) {
    private var rngState: Long = 0x2545F4914F6CDD1DL
    private val md5 = MessageDigest.getInstance("MD5")
    private var md5Scratch = ByteArray(4096 * 6)

    var totalRenderedFrames: Long = 0L
        private set

    fun renderBlock(
        left: FloatArray,
        right: FloatArray,
        frameCount: Int,
        outLeft24: IntArray,
        outRight24: IntArray
    ) {
        val neededBytes = frameCount * 6
        if (md5Scratch.size < neededBytes) {
            md5Scratch = ByteArray(neededBytes)
        }
        var bytePos = 0
        for (i in 0 until frameCount) {
            val lSafe = softCeiling(left[i].toDouble())
            val rSafe = softCeiling(right[i].toDouble())
            val dL = if (enableTpdfDither) (nextUniform() - nextUniform()) else 0.0
            val dR = if (enableTpdfDither) (nextUniform() - nextUniform()) else 0.0

            val qL = floor(lSafe * FULL_SCALE_24 + dL + 0.5).toInt().coerceIn(MIN_24, MAX_24)
            val qR = floor(rSafe * FULL_SCALE_24 + dR + 0.5).toInt().coerceIn(MIN_24, MAX_24)

            outLeft24[i] = qL
            outRight24[i] = qR

            // RFC 9639 §8.2 MD5 is computed over interleaved signed little-endian 24-bit samples
            md5Scratch[bytePos++] = (qL and 0xFF).toByte()
            md5Scratch[bytePos++] = ((qL shr 8) and 0xFF).toByte()
            md5Scratch[bytePos++] = ((qL shr 16) and 0xFF).toByte()
            md5Scratch[bytePos++] = (qR and 0xFF).toByte()
            md5Scratch[bytePos++] = ((qR shr 8) and 0xFF).toByte()
            md5Scratch[bytePos++] = ((qR shr 16) and 0xFF).toByte()
        }
        if (bytePos > 0) {
            md5.update(md5Scratch, 0, bytePos)
        }
        totalRenderedFrames += frameCount.toLong()
    }

    fun finishMd5(): ByteArray = md5.digest()

    private fun softCeiling(x: Double): Double {
        if (x.isNaN() || x.isInfinite()) return 0.0
        val ax = abs(x)
        if (ax <= 0.965) return x
        val sign = if (x >= 0.0) 1.0 else -1.0
        return sign * (0.965 + 0.032 * tanh((ax - 0.965) / 0.032))
    }

    private fun nextUniform(): Double {
        rngState = rngState * 6364136223846793005L + 1442695040888963407L
        return (rngState ushr 11).toDouble() * (1.0 / 9007199254740992.0)
    }

    companion object {
        const val FULL_SCALE_24 = 8_388_607.0
        const val MIN_24 = -8_388_608
        const val MAX_24 = 8_388_607
    }
}

/**
 * Pure-Kotlin RFC 9639 24-bit / 44.1 kHz Stereo Lossless FLAC Encoder.
 *
 * - Writes authentic `fLaC` magic + `STREAMINFO` metadata block.
 * - Encodes each stereo block using optimal Fixed-1 + RICE2 or Verbatim 24-bit subframes,
 *   protected by exact CRC-8 frame header and CRC-16 frame footer checksums.
 * - On [finish], patches exact [totalSamples], min/max frame sizes, and the 16-byte raw
 *   PCM MD5 checksum directly into `STREAMINFO` for full RFC 9639 compliance.
 */
class StandaloneFlacEncoder(
    private val outputFile: File,
    private val sampleRateHz: Int = 44_100,
    private val channels: Int = 2,
    private val bitsPerSample: Int = 24,
    private val blockSize: Int = 4096
) : AutoCloseable {

    private val outStream = BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024)
    private val leftBuf = IntArray(blockSize)
    private val rightBuf = IntArray(blockSize)
    private var bufPos: Int = 0
    private var frameNumber: Int = 0
    private var totalWrittenSamples: Long = 0L
    private var minFrameSize: Int = Int.MAX_VALUE
    private var maxFrameSize: Int = 0
    private var closed: Boolean = false

    init {
        require(sampleRateHz == 44_100) { "StandaloneFlacEncoder targets 44,100 Hz" }
        require(channels == 2 && bitsPerSample == 24) { "StandaloneFlacEncoder targets 24-bit stereo" }
        outStream.write(buildStreamInfoHeader(0L, ByteArray(16), 0, 0))
    }

    fun writePcm24Block(left: IntArray, right: IntArray, count: Int) {
        var idx = 0
        while (idx < count) {
            val take = minOf(blockSize - bufPos, count - idx)
            System.arraycopy(left, idx, leftBuf, bufPos, take)
            System.arraycopy(right, idx, rightBuf, bufPos, take)
            bufPos += take
            idx += take
            if (bufPos == blockSize) {
                flushFrame()
            }
        }
    }

    fun finish(pcmMd5: ByteArray): Long {
        if (closed) return totalWrittenSamples
        flushFrame()
        outStream.flush()
        outStream.close()
        closed = true

        val patchedHeader = buildStreamInfoHeader(
            totalSamples = totalWrittenSamples,
            md5 = pcmMd5,
            minFrame = if (minFrameSize == Int.MAX_VALUE) 0 else minFrameSize,
            maxFrame = maxFrameSize
        )
        RandomAccessFile(outputFile, "rw").use { raf ->
            raf.seek(0L)
            raf.write(patchedHeader)
        }
        return totalWrittenSamples
    }

    override fun close() {
        if (!closed) {
            runCatching { outStream.close() }
            closed = true
        }
    }

    private fun flushFrame() {
        if (bufPos <= 0) return
        val frameBytes = encodeFrame(frameNumber++, leftBuf, rightBuf, bufPos)
        outStream.write(frameBytes)
        if (frameBytes.size < minFrameSize) minFrameSize = frameBytes.size
        if (frameBytes.size > maxFrameSize) maxFrameSize = frameBytes.size
        totalWrittenSamples += bufPos.toLong()
        bufPos = 0
    }

    private fun buildStreamInfoHeader(
        totalSamples: Long,
        md5: ByteArray,
        minFrame: Int,
        maxFrame: Int
    ): ByteArray {
        val out = ByteArray(4 + 4 + 34)
        out[0] = 'f'.code.toByte()
        out[1] = 'L'.code.toByte()
        out[2] = 'a'.code.toByte()
        out[3] = 'C'.code.toByte()
        out[4] = 0x80.toByte() // last-metadata-block flag = 1, type = 0 (STREAMINFO)
        out[5] = 0x00
        out[6] = 0x00
        out[7] = 34

        val si = ByteBuffer.wrap(out, 8, 34).slice().order(ByteOrder.BIG_ENDIAN)
        si.putShort(blockSize.toShort())
        si.putShort(blockSize.toShort())
        // 24-bit minFrameSize & 24-bit maxFrameSize
        si.put(4, ((minFrame shr 16) and 0xFF).toByte())
        si.put(5, ((minFrame shr 8) and 0xFF).toByte())
        si.put(6, (minFrame and 0xFF).toByte())
        si.put(7, ((maxFrame shr 16) and 0xFF).toByte())
        si.put(8, ((maxFrame shr 8) and 0xFF).toByte())
        si.put(9, (maxFrame and 0xFF).toByte())

        val packed = ((sampleRateHz.toLong() and 0xFFFFFL) shl 44) or
            (((channels - 1).toLong() and 0x7L) shl 41) or
            (((bitsPerSample - 1).toLong() and 0x1FL) shl 36) or
            (totalSamples and 0x0FFFFFFFFFL)
        si.putLong(10, packed)
        for (i in 0 until minOf(16, md5.size)) {
            si.put(18 + i, md5[i])
        }
        return out
    }

    private fun encodeFrame(frameIdx: Int, left: IntArray, right: IntArray, n: Int): ByteArray {
        val bw = BitWriter(n * 7 + 64)
        // Sync code 0x3FFE (14 bits) + reserved 0 (1 bit) + fixed-blocksize strategy 0 (1 bit)
        bw.writeBits(0x3FFE, 14)
        bw.writeBits(0, 1)
        bw.writeBits(0, 1)

        val bsCode = if (n == 4096) 0b1100 else 0b0111
        val srCode = 0b1001 // 44,100 Hz
        bw.writeBits(bsCode, 4)
        bw.writeBits(srCode, 4)

        // Independent 2ch (0b0001) | 24-bit (0b110) | reserved (0)
        bw.writeBits(0b0001, 4)
        bw.writeBits(0b110, 3)
        bw.writeBits(0, 1)

        writeUtf8Int(bw, frameIdx)
        if (bsCode == 0b0111) {
            bw.writeBits(n - 1, 16)
        }

        val hdrCrc = FlacCrc.crc8(bw.backingArray(), 0, bw.byteSize())
        bw.writeBits(hdrCrc, 8)

        encodeSubframe24(bw, left, n)
        encodeSubframe24(bw, right, n)

        bw.alignToByte()
        val frameCrc = FlacCrc.crc16(bw.backingArray(), 0, bw.byteSize())
        bw.writeBits(frameCrc, 16)
        return bw.toByteArray()
    }

    private fun encodeSubframe24(bw: BitWriter, samples: IntArray, n: Int) {
        if (n < 4) {
            writeVerbatim24(bw, samples, n)
            return
        }
        // Compute order-1 fixed residuals
        var sumAbs = 0L
        var maxAbs = 0L
        for (i in 1 until n) {
            val r = samples[i].toLong() - samples[i - 1].toLong()
            val a = abs(r)
            sumAbs += a
            if (a > maxAbs) maxAbs = a
        }
        val avgAbs = (sumAbs / (n - 1).coerceAtLeast(1)).coerceAtLeast(1L)
        var riceParam = 0
        var tmp = avgAbs
        while (tmp > 1L && riceParam < 28) {
            tmp = tmp shr 1
            riceParam++
        }
        val maxFolded = maxAbs * 2L + 1L
        val maxQuotient = maxFolded ushr riceParam
        if (maxQuotient > 256L || riceParam >= 24) {
            writeVerbatim24(bw, samples, n)
            return
        }

        // Subframe header: 0 (1b) | FIXED order 1 = 0b001001 (6b) | wasted-bits = 0 (1b)
        bw.writeBits(0, 1)
        bw.writeBits(0b001001, 6)
        bw.writeBits(0, 1)

        // Warm-up sample (24-bit two's complement)
        bw.writeBits(samples[0] and 0xFFFFFF, 24)

        // Residual coding: RICE2 (0b01) | partition order 0 (4b) | 5-bit rice param
        bw.writeBits(0b01, 2)
        bw.writeBits(0, 4)
        bw.writeBits(riceParam, 5)

        val remMask = (1 shl riceParam) - 1
        for (i in 1 until n) {
            val r = samples[i] - samples[i - 1]
            val folded = if (r >= 0) (r.toLong() shl 1) else ((-r.toLong() shl 1) - 1L)
            val q = (folded ushr riceParam).toInt()
            val rem = (folded.toInt() and remMask)
            bw.writeUnary(q)
            if (riceParam > 0) {
                bw.writeBits(rem, riceParam)
            }
        }
    }

    private fun writeVerbatim24(bw: BitWriter, samples: IntArray, n: Int) {
        // Subframe header: 0 (1b) | VERBATIM = 0b000001 (6b) | wasted-bits = 0 (1b)
        bw.writeBits(0, 1)
        bw.writeBits(0b000001, 6)
        bw.writeBits(0, 1)
        for (i in 0 until n) {
            bw.writeBits(samples[i] and 0xFFFFFF, 24)
        }
    }

    private fun writeUtf8Int(bw: BitWriter, v: Int) {
        when {
            v < 0x80 -> bw.writeBits(v, 8)
            v < 0x800 -> {
                bw.writeBits(0xC0 or (v shr 6), 8)
                bw.writeBits(0x80 or (v and 0x3F), 8)
            }
            v < 0x10000 -> {
                bw.writeBits(0xE0 or (v shr 12), 8)
                bw.writeBits(0x80 or ((v shr 6) and 0x3F), 8)
                bw.writeBits(0x80 or (v and 0x3F), 8)
            }
            else -> {
                bw.writeBits(0xF0 or (v shr 18), 8)
                bw.writeBits(0x80 or ((v shr 12) and 0x3F), 8)
                bw.writeBits(0x80 or ((v shr 6) and 0x3F), 8)
                bw.writeBits(0x80 or (v and 0x3F), 8)
            }
        }
    }

    private class BitWriter(initialCapacity: Int) {
        private var buf = ByteArray(initialCapacity.coerceAtLeast(256))
        private var size = 0
        private var bitBuf = 0L
        private var bitCount = 0

        private fun ensureCapacity(extra: Int) {
            if (size + extra > buf.size) {
                buf = buf.copyOf(maxOf(buf.size * 2, size + extra + 256))
            }
        }

        fun writeBits(value: Int, count: Int) {
            if (count <= 0) return
            val mask = if (count >= 32) 0xFFFFFFFFL else (1L shl count) - 1L
            bitBuf = (bitBuf shl count) or (value.toLong() and mask)
            bitCount += count
            while (bitCount >= 8) {
                bitCount -= 8
                ensureCapacity(1)
                buf[size++] = ((bitBuf ushr bitCount) and 0xFFL).toByte()
            }
        }

        fun writeUnary(zeros: Int) {
            var rem = zeros
            while (rem >= 16) {
                writeBits(0, 16)
                rem -= 16
            }
            if (rem > 0) writeBits(0, rem)
            writeBits(1, 1)
        }

        fun alignToByte() {
            if (bitCount > 0) {
                writeBits(0, 8 - bitCount)
            }
        }

        fun backingArray(): ByteArray = buf
        fun byteSize(): Int = size
        fun toByteArray(): ByteArray = buf.copyOf(size)
    }
}

/**
 * Pure-Kotlin RFC 9639 FLAC Integrity Validator.
 *
 * Decodes a saved `.flac` file back to raw 24-bit stereo PCM samples, validates every
 * frame's CRC-8 header and CRC-16 footer, recomputes the MD5 checksum across all decoded
 * PCM samples, and confirms bit-exact lossless fidelity against [expectedPcmMd5] and
 * `STREAMINFO`.
 */
object FlacIntegrityValidator {

    fun verifyFlacFile(
        flacFile: File,
        expectedPcmMd5: ByteArray? = null,
        expectedFrames: Long = -1L
    ): FlacVerificationResult {
        if (!flacFile.exists() || flacFile.length() < 42L) {
            return FlacVerificationResult(
                validFlacHeader = false, sampleRateHz = 0, channels = 0, bitsPerSample = 0,
                decodedFrames = 0L, expectedFrames = expectedFrames,
                headerMd5Hex = "", decodedPcmMd5Hex = "", bitExactMatch = false,
                errorDetail = "FLAC file missing or truncated"
            )
        }
        return runCatching {
            val bytes = FileInputStream(flacFile).use { it.readBytes() }
            verifyFlacBytes(bytes, expectedPcmMd5, expectedFrames)
        }.getOrElse { err ->
            FlacVerificationResult(
                validFlacHeader = false, sampleRateHz = 0, channels = 0, bitsPerSample = 0,
                decodedFrames = 0L, expectedFrames = expectedFrames,
                headerMd5Hex = "", decodedPcmMd5Hex = "", bitExactMatch = false,
                errorDetail = err.message ?: "FLAC decode failed"
            )
        }
    }

    fun verifyFlacBytes(
        bytes: ByteArray,
        expectedPcmMd5: ByteArray? = null,
        expectedFrames: Long = -1L
    ): FlacVerificationResult {
        if (bytes.size < 42 || bytes[0] != 'f'.code.toByte() || bytes[1] != 'L'.code.toByte() ||
            bytes[2] != 'a'.code.toByte() || bytes[3] != 'C'.code.toByte()
        ) {
            return FlacVerificationResult(
                validFlacHeader = false, sampleRateHz = 0, channels = 0, bitsPerSample = 0,
                decodedFrames = 0L, expectedFrames = expectedFrames,
                headerMd5Hex = "", decodedPcmMd5Hex = "", bitExactMatch = false,
                errorDetail = "Invalid fLaC magic header"
            )
        }

        // Parse metadata blocks starting at offset 4
        var pos = 4
        var sr = 0
        var ch = 0
        var bps = 0
        var headerTotalSamples = 0L
        var headerMd5 = ByteArray(16)
        var isLast = false

        while (!isLast && pos + 4 <= bytes.size) {
            val b0 = bytes[pos].toInt() and 0xFF
            isLast = (b0 and 0x80) != 0
            val blockType = b0 and 0x7F
            val len = ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                (bytes[pos + 3].toInt() and 0xFF)
            pos += 4
            if (pos + len > bytes.size) {
                return FlacVerificationResult(
                    validFlacHeader = false, sampleRateHz = 0, channels = 0, bitsPerSample = 0,
                    decodedFrames = 0L, expectedFrames = expectedFrames,
                    headerMd5Hex = "", decodedPcmMd5Hex = "", bitExactMatch = false,
                    errorDetail = "Truncated FLAC metadata block"
                )
            }
            if (blockType == 0 && len >= 34) {
                val si = ByteBuffer.wrap(bytes, pos, 34).slice().order(ByteOrder.BIG_ENDIAN)
                val packed = si.getLong(10)
                sr = ((packed ushr 44) and 0xFFFFFL).toInt()
                ch = (((packed ushr 41) and 0x7L).toInt()) + 1
                bps = (((packed ushr 36) and 0x1FL).toInt()) + 1
                headerTotalSamples = packed and 0x0FFFFFFFFFL
                headerMd5 = bytes.copyOfRange(pos + 18, pos + 34)
            }
            pos += len
        }

        val br = BitReader(bytes, pos)
        val md5 = MessageDigest.getInstance("MD5")
        var totalDecoded = 0L
        val pcmChunkBytes = ByteArray(4096 * 6)

        while (br.bytePos() < bytes.size) {
            val frameStartByte = br.bytePos()
            val sync = br.readBits(14)
            if (sync != 0x3FFE) {
                return FlacVerificationResult(
                    validFlacHeader = true, sampleRateHz = sr, channels = ch, bitsPerSample = bps,
                    decodedFrames = totalDecoded, expectedFrames = expectedFrames,
                    headerMd5Hex = headerMd5.toHex(), decodedPcmMd5Hex = "", bitExactMatch = false,
                    errorDetail = "Frame sync lost at byte $frameStartByte"
                )
            }
            br.readBits(1) // reserved
            br.readBits(1) // blocking strategy
            val bsCode = br.readBits(4)
            val srCode = br.readBits(4)
            val chAssign = br.readBits(4)
            val bpsCode = br.readBits(3)
            br.readBits(1) // reserved

            readUtf8Long(br) // frame number
            val blockSize = when (bsCode) {
                0b1100 -> 4096
                0b0111 -> br.readBits(16) + 1
                0b0110 -> br.readBits(8) + 1
                else -> return FlacVerificationResult(
                    validFlacHeader = true, sampleRateHz = sr, channels = ch, bitsPerSample = bps,
                    decodedFrames = totalDecoded, expectedFrames = expectedFrames,
                    headerMd5Hex = headerMd5.toHex(), decodedPcmMd5Hex = "", bitExactMatch = false,
                    errorDetail = "Unsupported block size code $bsCode"
                )
            }
            if (srCode == 0b1100) br.readBits(8)
            else if (srCode == 0b1101 || srCode == 0b1110) br.readBits(16)

            val headerEndByte = br.bytePos()
            val expectedCrc8 = FlacCrc.crc8(bytes, frameStartByte, headerEndByte - frameStartByte)
            val storedCrc8 = br.readBits(8)
            if (storedCrc8 != expectedCrc8) {
                return FlacVerificationResult(
                    validFlacHeader = true, sampleRateHz = sr, channels = ch, bitsPerSample = bps,
                    decodedFrames = totalDecoded, expectedFrames = expectedFrames,
                    headerMd5Hex = headerMd5.toHex(), decodedPcmMd5Hex = "", bitExactMatch = false,
                    errorDetail = "CRC-8 mismatch at frame byte $frameStartByte"
                )
            }

            val frameBps = if (bpsCode == 0b110) 24 else bps
            val left = decodeSubframe(br, blockSize, frameBps)
            val right = if (chAssign == 0b0001 || ch == 2) decodeSubframe(br, blockSize, frameBps) else left

            br.alignToByte()
            val footerStartByte = br.bytePos()
            val expectedCrc16 = FlacCrc.crc16(bytes, frameStartByte, footerStartByte - frameStartByte)
            val storedCrc16 = br.readBits(16)
            if (storedCrc16 != expectedCrc16) {
                return FlacVerificationResult(
                    validFlacHeader = true, sampleRateHz = sr, channels = ch, bitsPerSample = bps,
                    decodedFrames = totalDecoded, expectedFrames = expectedFrames,
                    headerMd5Hex = headerMd5.toHex(), decodedPcmMd5Hex = "", bitExactMatch = false,
                    errorDetail = "CRC-16 mismatch at frame byte $frameStartByte"
                )
            }

            var bPos = 0
            val outBuf = if (blockSize * 6 <= pcmChunkBytes.size) pcmChunkBytes else ByteArray(blockSize * 6)
            for (i in 0 until blockSize) {
                val l = left[i]
                val r = right[i]
                outBuf[bPos++] = (l and 0xFF).toByte()
                outBuf[bPos++] = ((l shr 8) and 0xFF).toByte()
                outBuf[bPos++] = ((l shr 16) and 0xFF).toByte()
                outBuf[bPos++] = (r and 0xFF).toByte()
                outBuf[bPos++] = ((r shr 8) and 0xFF).toByte()
                outBuf[bPos++] = ((r shr 16) and 0xFF).toByte()
            }
            md5.update(outBuf, 0, bPos)
            totalDecoded += blockSize.toLong()
        }

        val decodedMd5 = md5.digest()
        val headerMd5Hex = headerMd5.toHex()
        val decodedMd5Hex = decodedMd5.toHex()
        val expectedMd5Matches = expectedPcmMd5 == null || MessageDigest.isEqual(decodedMd5, expectedPcmMd5)
        val headerMd5Matches = MessageDigest.isEqual(decodedMd5, headerMd5)
        val framesMatch = (expectedFrames < 0L || totalDecoded == expectedFrames) &&
            (headerTotalSamples == 0L || totalDecoded == headerTotalSamples)

        val allOk = sr == 44_100 && ch == 2 && bps == 24 && expectedMd5Matches && headerMd5Matches && framesMatch
        return FlacVerificationResult(
            validFlacHeader = true,
            sampleRateHz = sr,
            channels = ch,
            bitsPerSample = bps,
            decodedFrames = totalDecoded,
            expectedFrames = if (expectedFrames >= 0L) expectedFrames else headerTotalSamples,
            headerMd5Hex = headerMd5Hex,
            decodedPcmMd5Hex = decodedMd5Hex,
            bitExactMatch = allOk,
            errorDetail = if (allOk) "" else "Verification mismatch (frames=$totalDecoded, md5Match=$headerMd5Matches/$expectedMd5Matches)"
        )
    }

    private fun decodeSubframe(br: BitReader, blockSize: Int, bps: Int): IntArray {
        val pad = br.readBits(1)
        require(pad == 0) { "Invalid subframe padding bit" }
        val type = br.readBits(6)
        val hasWasted = br.readBits(1)
        var wasted = 0
        if (hasWasted == 1) {
            wasted = br.readUnary() + 1
        }
        val effBps = bps - wasted
        val out = IntArray(blockSize)

        when {
            type == 0b000000 -> {
                val c = signExtend(br.readBits(effBps), effBps)
                out.fill(c)
            }
            type == 0b000001 -> {
                for (i in 0 until blockSize) {
                    out[i] = signExtend(br.readBits(effBps), effBps)
                }
            }
            type in 0b001000..0b001100 -> {
                val order = type - 0b001000
                for (i in 0 until order) {
                    out[i] = signExtend(br.readBits(effBps), effBps)
                }
                val codingMethod = br.readBits(2)
                val paramBits = if (codingMethod == 0b01) 5 else 4
                val escapeCode = if (codingMethod == 0b01) 31 else 15
                val partitionOrder = br.readBits(4)
                val partitions = 1 shl partitionOrder
                var sampleIdx = order

                for (p in 0 until partitions) {
                    val riceParam = br.readBits(paramBits)
                    val partCount = if (partitionOrder == 0) {
                        blockSize - order
                    } else if (p == 0) {
                        (blockSize / partitions) - order
                    } else {
                        blockSize / partitions
                    }
                    if (riceParam == escapeCode) {
                        val rawBits = br.readBits(5)
                        for (k in 0 until partCount) {
                            val res = if (rawBits == 0) 0 else signExtend(br.readBits(rawBits), rawBits)
                            out[sampleIdx] = predictFixed(out, sampleIdx, order) + res
                            sampleIdx++
                        }
                    } else {
                        for (k in 0 until partCount) {
                            val q = br.readUnary()
                            val rem = if (riceParam > 0) br.readBits(riceParam) else 0
                            val folded = (q.toLong() shl riceParam) or rem.toLong()
                            val res = if ((folded and 1L) == 0L) (folded ushr 1).toInt() else -((folded ushr 1).toInt() + 1)
                            out[sampleIdx] = predictFixed(out, sampleIdx, order) + res
                            sampleIdx++
                        }
                    }
                }
            }
            else -> throw IllegalArgumentException("Unsupported FLAC subframe type $type")
        }

        if (wasted > 0) {
            for (i in 0 until blockSize) out[i] = out[i] shl wasted
        }
        return out
    }

    private fun predictFixed(out: IntArray, idx: Int, order: Int): Int = when (order) {
        0 -> 0
        1 -> out[idx - 1]
        2 -> 2 * out[idx - 1] - out[idx - 2]
        3 -> 3 * out[idx - 1] - 3 * out[idx - 2] + out[idx - 3]
        4 -> 4 * out[idx - 1] - 6 * out[idx - 2] + 4 * out[idx - 3] - out[idx - 4]
        else -> 0
    }

    private fun signExtend(value: Int, bits: Int): Int {
        val shift = 32 - bits
        return (value shl shift) shr shift
    }

    private fun readUtf8Long(br: BitReader): Long {
        val b0 = br.readBits(8)
        if ((b0 and 0x80) == 0) return b0.toLong()
        var mask = 0x40
        var extraBytes = 0
        while ((b0 and mask) != 0 && extraBytes < 6) {
            extraBytes++
            mask = mask shr 1
        }
        var v = (b0 and (mask - 1)).toLong()
        for (i in 0 until extraBytes) {
            v = (v shl 6) or (br.readBits(8) and 0x3F).toLong()
        }
        return v
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private class BitReader(private val data: ByteArray, startByte: Int) {
        private var pos = startByte
        private var bitBuf = 0
        private var bitsLeft = 0

        fun bytePos(): Int = pos

        fun readBits(count: Int): Int {
            var res = 0
            var rem = count
            while (rem > 0) {
                if (bitsLeft == 0) {
                    bitBuf = data[pos++].toInt() and 0xFF
                    bitsLeft = 8
                }
                val take = minOf(rem, bitsLeft)
                val shift = bitsLeft - take
                val chunk = (bitBuf ushr shift) and ((1 shl take) - 1)
                res = (res shl take) or chunk
                bitsLeft -= take
                rem -= take
            }
            return res
        }

        fun readUnary(): Int {
            var zeros = 0
            while (readBits(1) == 0) {
                zeros++
            }
            return zeros
        }

        fun alignToByte() {
            bitsLeft = 0
        }
    }
}

internal object FlacCrc {
    fun crc8(buf: ByteArray, offset: Int, len: Int): Int {
        var crc = 0
        for (i in offset until (offset + len)) {
            crc = crc xor (buf[i].toInt() and 0xFF)
            for (b in 0 until 8) {
                crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
            }
        }
        return crc
    }

    fun crc16(buf: ByteArray, offset: Int, len: Int): Int {
        var crc = 0
        for (i in offset until (offset + len)) {
            crc = crc xor ((buf[i].toInt() and 0xFF) shl 8)
            for (b in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x8005) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }
}
