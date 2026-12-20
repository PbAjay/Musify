package com.ajayrajesh.musify.audio.studio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Clean-room Lock-Free Circular Stereo PCM Ring Queue & Streaming 24-bit/32-bit Float WAV Writer
 * (inspired by `Teensy4-i2s-TDM`'s `buffer_queue.h` and `WavWriter.h`).
 *
 * - [StereoPcmRingQueue]: Pre-allocated multi-slot stereo block queue (`slotCount >= 3`) for
 *   zero-GC audio producer/consumer handoffs with overflow/underrun safety.
 * - [StreamingWavWriter]: Streams stereo floating-point PCM into standard RIFF/WAVE files in
 *   either **24-bit Signed Int** (`formatTag = 1`) or **32-bit IEEE Float** (`formatTag = 3`),
 *   patching exact RIFF & `data` chunk sizes cleanly on close.
 */
class StereoPcmRingQueue(
    val blockFrames: Int = 512,
    val slotCount: Int = 4
) {
    init {
        require(blockFrames >= 32) { "blockFrames must be >= 32" }
        require(slotCount >= 2) { "slotCount must be >= 2" }
    }

    private val leftSlots = Array(slotCount) { FloatArray(blockFrames) }
    private val rightSlots = Array(slotCount) { FloatArray(blockFrames) }
    private val readPos = AtomicInteger(0)
    private val writePos = AtomicInteger(0)
    private val availableCount = AtomicInteger(0)

    val availableBlocks: Int get() = availableCount.get()

    fun offerBlock(left: FloatArray, right: FloatArray): Boolean {
        if (left.size < blockFrames || right.size < blockFrames) return false
        if (availableCount.get() >= slotCount) return false
        val idx = writePos.get()
        System.arraycopy(left, 0, leftSlots[idx], 0, blockFrames)
        System.arraycopy(right, 0, rightSlots[idx], 0, blockFrames)
        writePos.set((idx + 1) % slotCount)
        availableCount.incrementAndGet()
        return true
    }

    fun pollBlock(outLeft: FloatArray, outRight: FloatArray): Boolean {
        if (outLeft.size < blockFrames || outRight.size < blockFrames) return false
        if (availableCount.get() <= 0) return false
        val idx = readPos.get()
        System.arraycopy(leftSlots[idx], 0, outLeft, 0, blockFrames)
        System.arraycopy(rightSlots[idx], 0, outRight, 0, blockFrames)
        readPos.set((idx + 1) % slotCount)
        availableCount.decrementAndGet()
        return true
    }

    fun clear() {
        readPos.set(0)
        writePos.set(0)
        availableCount.set(0)
    }
}

enum class WavBitFormat(val formatTag: Int, val bitsPerSample: Int) {
    PCM_24_BIT(formatTag = 1, bitsPerSample = 24),
    IEEE_FLOAT_32_BIT(formatTag = 3, bitsPerSample = 32)
}

class StreamingWavWriter(
    private val targetFile: File,
    private val sampleRateHz: Int = 44_100,
    private val channels: Int = 2,
    private val format: WavBitFormat = WavBitFormat.PCM_24_BIT
) : AutoCloseable {

    private var raf: RandomAccessFile? = null
    private var dataBytesWritten: Long = 0L

    fun open() {
        targetFile.parentFile?.mkdirs()
        val f = RandomAccessFile(targetFile, "rw")
        f.setLength(0L)
        f.write(buildHeader(0L))
        raf = f
        dataBytesWritten = 0L
    }

    fun writeStereoFloatFrames(left: FloatArray, right: FloatArray, frameCount: Int = minOf(left.size, right.size)) {
        val f = raf ?: throw IllegalStateException("StreamingWavWriter must be opened first")
        val n = frameCount.coerceIn(0, minOf(left.size, right.size))
        if (n == 0) return

        val bytesPerSample = format.bitsPerSample / 8
        val buf = ByteBuffer.allocate(n * channels * bytesPerSample).order(ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until n) {
            val l = left[i].takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
            val r = right[i].takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
            when (format) {
                WavBitFormat.PCM_24_BIT -> {
                    putPcm24(buf, l)
                    if (channels == 2) putPcm24(buf, r)
                }
                WavBitFormat.IEEE_FLOAT_32_BIT -> {
                    buf.putFloat(l)
                    if (channels == 2) buf.putFloat(r)
                }
            }
        }
        val arr = buf.array()
        f.write(arr)
        dataBytesWritten += arr.size.toLong()
    }

    override fun close() {
        val f = raf ?: return
        raf = null
        try {
            f.seek(0L)
            f.write(buildHeader(dataBytesWritten))
        } finally {
            runCatching { f.close() }
        }
    }

    private fun putPcm24(buf: ByteBuffer, sample: Float) {
        val scaled = (sample.toDouble() * 8_388_607.0).toInt().coerceIn(-8_388_608, 8_388_607)
        buf.put((scaled and 0xFF).toByte())
        buf.put(((scaled ushr 8) and 0xFF).toByte())
        buf.put(((scaled ushr 16) and 0xFF).toByte())
    }

    private fun buildHeader(dataSize: Long): ByteArray {
        val safeData = dataSize.coerceIn(0L, 0x7FFF_FFC0L).toInt()
        val riffSize = 36 + safeData
        val blockAlign = channels * (format.bitsPerSample / 8)
        val byteRate = sampleRateHz * blockAlign

        val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put("RIFF".toByteArray(Charsets.US_ASCII))
        hdr.putInt(riffSize)
        hdr.put("WAVE".toByteArray(Charsets.US_ASCII))
        hdr.put("fmt ".toByteArray(Charsets.US_ASCII))
        hdr.putInt(16)
        hdr.putShort(format.formatTag.toShort())
        hdr.putShort(channels.toShort())
        hdr.putInt(sampleRateHz)
        hdr.putInt(byteRate)
        hdr.putShort(blockAlign.toShort())
        hdr.putShort(format.bitsPerSample.toShort())
        hdr.put("data".toByteArray(Charsets.US_ASCII))
        hdr.putInt(safeData)
        return hdr.array()
    }
}
