package com.ajayrajesh.musify.security

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Maps each extracted stream URL to the exact User-Agent used to extract it,
 * preventing googlevideo.com HTTP 403 Forbidden responses caused by client UA mismatch.
 */
object MusifyStreamHeaderRegistry {
    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:131.0) Gecko/20100101 Firefox/131.0"

    private val urlUserAgents = ConcurrentHashMap<String, String>()

    fun register(url: String, userAgent: String) {
        if (url.isBlank() || userAgent.isBlank()) return
        if (urlUserAgents.size > 160) {
            urlUserAgents.clear()
        }
        urlUserAgents[url] = userAgent
    }

    fun userAgentFor(url: String?): String {
        if (url.isNullOrBlank()) return DEFAULT_USER_AGENT
        return urlUserAgents[url] ?: DEFAULT_USER_AGENT
    }
}

/**
 * Seekable Media3 DataSource that decrypts hidden AES-256-CTR offline audio files on the fly
 * with zero temporary plaintext files written to disk.
 *
 * Also automatically repairs legacy v1.4.0 FLAC STREAMINFO headers where `sampleRate` was
 * written at offset 10 instead of 18 (which previously caused `ArithmeticException: divide by zero`).
 */
@UnstableApi
class EncryptedAudioDataSource(
    private val context: Context
) : BaseDataSource(/* isNetwork = */ false) {

    private var currentUri: Uri? = null
    private var raf: RandomAccessFile? = null
    private var cipher: Cipher? = null
    private var bytesRemaining: Long = 0L
    private var currentPlainOffset: Long = 0L
    private var repairedFlacHeader: ByteArray? = null
    private var opened: Boolean = false

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        currentUri = uri
        repairedFlacHeader = null
        transferInitializing(dataSpec)

        val filePath = uri.path ?: throw IOException("Missing offline audio file path")
        val file = File(filePath)
        if (!file.exists() || file.length() <= MusifyVaultCrypto.AUDIO_HEADER_SIZE) {
            throw IOException("Offline audio file missing or corrupted: $filePath")
        }

        val handle = RandomAccessFile(file, "r")
        try {
            val magic = ByteArray(4)
            handle.readFully(magic)
            val isV2 = magic.contentEquals(MusifyVaultCrypto.AUDIO_MAGIC_V2)
            val isV1 = magic.contentEquals(MusifyVaultCrypto.AUDIO_MAGIC)
            if (!isV1 && !isV2) {
                throw IOException("Invalid offline audio container header")
            }

            val iv = ByteArray(16)
            handle.readFully(iv)

            // Read & verify complete 32-byte HMAC-SHA256 tag over magic + IV + full ciphertext
            val storedTag = ByteArray(32)
            handle.readFully(storedTag)
            val ivHex = iv.joinToString("") { "%02x".format(it) }
            val tagHex = storedTag.joinToString("") { "%02x".format(it) }
            val cacheKey = "${file.absolutePath}:${file.length()}:${file.lastModified()}:$ivHex:$tagHex"
            if (dataSpec.position == 0L || !verifiedFiles.containsKey(cacheKey)) {
                verifyVaultHmacOrThrow(handle, magic, iv, storedTag, isV2)
                verifiedFiles[cacheKey] = true
            }

            val payloadSize = (file.length() - MusifyVaultCrypto.AUDIO_HEADER_SIZE).coerceAtLeast(0L)

            // Inspect first 42 plaintext bytes once to auto-repair legacy v1.4.0 FLAC headers
            if (payloadSize >= FLAC_HEADER_LEN) {
                val encHead = ByteArray(FLAC_HEADER_LEN)
                handle.seek(MusifyVaultCrypto.AUDIO_HEADER_SIZE.toLong())
                handle.readFully(encHead)
                val probeCipher = MusifyVaultCrypto.createSeekableAudioCipher(context, iv, 0L, useV2Keys = isV2)
                val decHead = probeCipher.update(encHead)
                if (decHead != null && decHead.size == FLAC_HEADER_LEN) {
                    repairedFlacHeader = buildRepairedFlacHeaderIfCorrupted(decHead)
                }
            }

            val startPos = dataSpec.position.coerceIn(0L, payloadSize)
            handle.seek(MusifyVaultCrypto.AUDIO_HEADER_SIZE + startPos)

            cipher = MusifyVaultCrypto.createSeekableAudioCipher(context, iv, startPos, useV2Keys = isV2)
            raf = handle
            currentPlainOffset = startPos

            val available = payloadSize - startPos
            bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                minOf(dataSpec.length, available)
            } else {
                available
            }
            opened = true
            transferStarted(dataSpec)
            return bytesRemaining
        } catch (e: Exception) {
            runCatching { handle.close() }
            throw if (e is IOException) e else IOException(e)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val handle = raf ?: return C.RESULT_END_OF_INPUT
        val activeCipher = cipher ?: return C.RESULT_END_OF_INPUT

        val toRead = minOf(length.toLong(), bytesRemaining).toInt()
        val encBuf = ByteArray(toRead)
        val readCount = handle.read(encBuf, 0, toRead)
        if (readCount == -1) return C.RESULT_END_OF_INPUT

        val decrypted = activeCipher.update(encBuf, 0, readCount) ?: 
ByteArray(0)
        val copyLen = minOf(decrypted.size, length)
        System.arraycopy(decrypted, 0, buffer, offset, copyLen)

        // Overlay repaired 42-byte FLAC STREAMINFO header if reading inside bytes [0..42)
        val patched = repairedFlacHeader
        if (patched != null && currentPlainOffset < FLAC_HEADER_LEN) {
            val start = currentPlainOffset.toInt()
            val overlap = minOf(copyLen, FLAC_HEADER_LEN - start)
            if (overlap > 0) {
                System.arraycopy(patched, start, buffer, offset, overlap)
            }
        }

        currentPlainOffset += copyLen
        bytesRemaining -= copyLen
        bytesTransferred(copyLen)
        return copyLen
    }

    private fun 
buildRepairedFlacHeaderIfCorrupted(hdr: ByteArray): ByteArray? {
        if (hdr.size < FLAC_HEADER_LEN) return null
        if (hdr[0] != 'f'.code.toByte() ||
            hdr[1] != 'L'.code.toByte() ||
            hdr[2] != 'a'.code.toByte() ||
            hdr[3] != 'C'.code.toByte()
        ) return null

        var bytes18To25AllZero = true
        for (i in 18..25) {
            if (hdr[i].toInt() != 0) {
                bytes18To25AllZero = false
                break
            }
        }
        if (!bytes18To25AllZero) return null

        val rescuedPacked = ByteBuffer.wrap(hdr, 10, 8).order(ByteOrder.BIG_ENDIAN).long
        val rescuedSr = ((rescuedPacked ushr 44) and 0xFFFFFL).toInt()
        val rescuedCh = (((rescuedPacked ushr 41) and 0x7L).toInt()) + 1
        val rescuedBps = (((rescuedPacked ushr 36) and 0x1FL).toInt()) + 1

        val fixed = ByteArray(FLAC_HEADER_LEN)
        fixed[0] = 'f'.code.toByte()
        fixed[1] = 'L'.code.toByte()
        fixed[2] = 'a'.code.toByte()
        fixed[3] = 'C'.code.toByte()
        fixed[4] = 0x80.toByte()
        fixed[5] = 0x00
        fixed[6] = 0x00
        fixed[7] = 34

        val bb = ByteBuffer.wrap(fixed).order(ByteOrder.BIG_ENDIAN)
        bb.putShort(8, 4096)
        bb.putShort(10, 4096)
        val validPacked = if (rescuedSr in 8_000..192_000 && rescuedCh in 1..2 && rescuedBps in 8..32) {
            rescuedPacked
        } else {
            ((44_100L and 0xFFFFFL) shl 44) or
                ((1L and 0x7L) shl 41) or
                ((23L and 0x1FL) shl 36)
        }
        bb.putLong(18, validPacked)
        return fixed
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        cipher = null
        repairedFlacHeader = null
        currentPlainOffset = 0L
        runCatching { raf?.close() }
        raf = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun verifyVaultHmacOrThrow(
        handle: RandomAccessFile,
        magic: ByteArray,
        iv: ByteArray,
        storedTag: ByteArray,
        isV2: Boolean
    ) {
        val masterKey = MusifyVaultCrypto.getOrCreateAudioVaultKey(context)
        val macKey = if (isV2) MusifyVaultCrypto.deriveVaultMacKey(masterKey) else masterKey
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(macKey, "HmacSHA256"))
            update(magic)
            update(iv)
        }
        handle.seek(MusifyVaultCrypto.AUDIO_HEADER_SIZE.toLong())
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = handle.read(buf)
            if (n <= 0) break
            mac.update(buf, 0, n)
        }
        val computed = mac.doFinal()
        if (!MessageDigest.isEqual(computed, storedTag)) {
            throw IOException("Offline audio integrity check failed (HMAC mismatch). Please re-download this track.")
        }
    }

    private companion object {
        const val FLAC_HEADER_LEN = 42
        val verifiedFiles = ConcurrentHashMap<String, Boolean>()
    }
}

@UnstableApi
class MusifyRoutingDataSourceFactory(
    private val context: Context
) : DataSource.Factory {

    override fun createDataSource(): DataSource {
        return RoutingDataSource(
            appContext = context.applicationContext,
            encryptedSource = EncryptedAudioDataSource(context.applicationContext)
        )
    }

    private class RoutingDataSource(
        private val appContext: Context,
        private val encryptedSource: EncryptedAudioDataSource
    ) : DataSource {

        private val transferListeners = mutableListOf<androidx.media3.datasource.TransferListener>()
        private var active: DataSource? = null

        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
            transferListeners.add(transferListener)
            encryptedSource.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            close()
            val uri = dataSpec.uri
            val chosen: DataSource = if (uri.scheme.equals(SCHEME_MSFY, ignoreCase = true)) {
                encryptedSource
            } else {
                val urlStr = uri.toString()
                val ua = MusifyStreamHeaderRegistry.userAgentFor(urlStr)
                val headers = buildMap<String, String> {
                    if (urlStr.contains("googlevideo.com", ignoreCase = true)) {
                        put("Accept", "*/*")
                        put("Accept-Language", "en-US,en;q=0.9")
                        if (ua.contains("Mozilla", ignoreCase = true)) {
                            put("Origin", "https://music.youtube.com")
                            put("Referer", "https://music.youtube.com/")
                        }
                    }
                }
                val isGoogleVideo = urlStr.contains("googlevideo.com", ignoreCase = true)
                val httpFactory = DefaultHttpDataSource.Factory()
                    .setUserAgent(ua)
                    .setDefaultRequestProperties(headers)
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(if (isGoogleVideo) 12_000 else 14_000)
                    .setReadTimeoutMs(if (isGoogleVideo) 15_000 else 20_000)
                val ds: DataSource = if (isGoogleVideo && (uri.scheme.equals("https", ignoreCase = true) || uri.scheme.equals("http", ignoreCase = true))) {
                    ChunkedYouTubeDataSource(httpFactory.createDataSource())
                } else {
                    DefaultDataSource.Factory(appContext, httpFactory).createDataSource()
                }
                transferListeners.forEach { ds.addTransferListener(it) }
                ds
            }
            active = chosen
            return chosen.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: 
Int, length: Int): Int {
            return active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        }

        override fun getUri(): Uri? = active?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            active?.responseHeaders ?: emptyMap()

        override fun close() {
            active?.close()
            active = null
        }
    }


    /**
     * Fetches unbounded `googlevideo.com` progressive streams in 512 KB HTTP Range chunks.
     *
     * YouTube's CDN throttles or drops unbounded full-file GETs on ~10% of tracks (especially
     * SABR / range-gated audio), causing 5-15s 0:00 stalls even when a small header probe passed.
     * Reading in 512 KB range chunks matches mobile player behavior, keeps throughput high, and
     * preserves full seeking via `Content-Range` total length parsing.
     */
    private class ChunkedYouTubeDataSource(
        private val inner: DefaultHttpDataSource
    ) : DataSource {

        private var baseSpec: DataSpec? = null
        private var chunkedMode: Boolean = false
        private var currentPos: Long = 0L
        private var totalContentLength: Long = C.LENGTH_UNSET.toLong()
        private var chunkRemaining: Long = 0L
        private var chunkBytesRead: Long = 0L
        private var consecutiveZeroReadReopens: Int = 0
        private var reachedEof: Boolean = false

        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
            inner.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            close()
            baseSpec = dataSpec
            currentPos = dataSpec.position
            totalContentLength = C.LENGTH_UNSET.toLong()
            chunkRemaining = 0L
            chunkBytesRead = 0L
            consecutiveZeroReadReopens = 0
            reachedEof = false

            // If ExoPlayer requested a bounded sub-range (e.g. WebM Cues / MP4 moov), pass through.
            if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                chunkedMode = false
                return inner.open(dataSpec)
            }

            chunkedMode = true
            val firstOpened = openNextChunk(isInitial = true)
            if (!firstOpened) {
                reachedEof = true
                return 0L
            }
            return if (totalContentLength != C.LENGTH_UNSET.toLong() && totalContentLength >= currentPos) {
                totalContentLength - currentPos
            } else {
                C.LENGTH_UNSET.toLong()
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (!chunkedMode) return inner.read(buffer, offset, length)
            if (reachedEof) return C.RESULT_END_OF_INPUT

            while (true) {
                if (chunkRemaining == 0L) {
                    if (totalContentLength != C.LENGTH_UNSET.toLong() && currentPos >= totalContentLength) {
                        reachedEof = true
                        return C.RESULT_END_OF_INPUT
                    }
                    if (!openNextChunk(isInitial = false)) {
                        reachedEof = true
                        return C.RESULT_END_OF_INPUT
                    }
                }

                val toRead = if (chunkRemaining != Long.MAX_VALUE) {
                    minOf(length.toLong(), chunkRemaining).toInt()
                } else {
                    length
                }
                val read = inner.read(buffer, offset, toRead)
                if (read == C.RESULT_END_OF_INPUT) {
                    val hitKnownEnd = totalContentLength != C.LENGTH_UNSET.toLong() && currentPos >= totalContentLength
                    val shortFinalChunkWithUnknownTotal = totalContentLength == C.LENGTH_UNSET.toLong() &&
                        chunkRemaining != Long.MAX_VALUE && chunkBytesRead in 1L until CHUNK_SIZE_BYTES
                    val hasMoreKnownBytes = totalContentLength != C.LENGTH_UNSET.toLong() && currentPos < totalContentLength
                    if (chunkBytesRead == 0L && hasMoreKnownBytes && consecutiveZeroReadReopens < 2) {
                        // Transient empty TCP close mid-song while known bytes remain: reopen range cleanly.
                        consecutiveZeroReadReopens++
                        chunkRemaining = 0L
                        continue
                    }
                    if (hitKnownEnd || shortFinalChunkWithUnknownTotal || chunkBytesRead == 0L) {
                        reachedEof = true
                        return C.RESULT_END_OF_INPUT
                    }
                    // Mid-stream TCP reset or partial chunk while totalContentLength > currentPos: reopen next range chunk cleanly.
                    chunkRemaining = 0L
                    continue
                }

                consecutiveZeroReadReopens = 0
                currentPos += read.toLong()
                chunkBytesRead += read.toLong()
                if (chunkRemaining != Long.MAX_VALUE) {
                    chunkRemaining = (chunkRemaining - read.toLong()).coerceAtLeast(0L)
                }
                return read
            }
        }

        private fun openNextChunk(isInitial: Boolean): Boolean {
            val spec = baseSpec ?: return false
            if (!isInitial) {
                runCatching { inner.close() }
            }
            val desiredLen = if (totalContentLength != C.LENGTH_UNSET.toLong()) {
                val left = totalContentLength - currentPos
                if (left <= 0L) return false
                minOf(CHUNK_SIZE_BYTES, left)
            } else {
                CHUNK_SIZE_BYTES
            }
            val chunkSpec = spec.buildUpon()
                .setPosition(currentPos)
                .setLength(desiredLen)
                .build()

            var lastErr: IOException? = null
            var openedLen: Long = C.LENGTH_UNSET.toLong()
            var succeeded = false
            val maxAttempts = if (isInitial) 1 else 3
            for (attempt in 1..maxAttempts) {
                try {
                    openedLen = inner.open(chunkSpec)
                    succeeded = true
                    break
                } catch (e: HttpDataSource.InvalidResponseCodeException) {
                    if (!isInitial && e.responseCode == 416) return false
                    if (!isInitial && e.responseCode in 500..504 && attempt < maxAttempts) {
                        lastErr = e
                        runCatching { inner.close() }
                        try { Thread.sleep(250L * attempt) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw e }
                        continue
                    }
                    throw e
                } catch (e: IOException) {
                    if (!isInitial && attempt < maxAttempts) {
                        lastErr = e
                        runCatching { inner.close() }
                        try { Thread.sleep(250L * attempt) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw e }
                        continue
                    }
                    throw e
                }
            }
            if (!succeeded) throw (lastErr ?: IOException("Chunk continuation failed at offset $currentPos"))

            // Parse total length from Content-Range header (e.g. "bytes 0-524287/5312904")
            if (totalContentLength == C.LENGTH_UNSET.toLong()) {
                val cr = inner.responseHeaders.entries
                    .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
                    ?.value?.firstOrNull()
                if (!cr.isNullOrBlank()) {
                    val slashIdx = cr.lastIndexOf('/')
                    if (slashIdx > 0 && slashIdx + 1 < cr.length) {
                        val total = cr.substring(slashIdx + 1).trim().toLongOrNull()
                        if (total != null && total > 0L) {
                            totalContentLength = total
                        }
                    }
                }
            }

            chunkBytesRead = 0L
            chunkRemaining = when {
                openedLen > 0L -> openedLen
                openedLen == C.LENGTH_UNSET.toLong() -> Long.MAX_VALUE
                else -> 0L
            }
            return chunkRemaining > 0L
        }

        override fun getUri(): Uri? = inner.uri ?: baseSpec?.uri

        override fun getResponseHeaders(): Map<String, List<String>> = inner.responseHeaders

        override fun close() {
            runCatching { inner.close() }
            chunkRemaining = 0L
            chunkBytesRead = 0L
            consecutiveZeroReadReopens = 0
            reachedEof = false
            baseSpec = null
        }

        private companion object {
            const val CHUNK_SIZE_BYTES = 2L * 1024L * 1024L
        }
    }

    companion object {
        const val SCHEME_MSFY = "msfy"

        fun toVaultUri(filePath: String): String =
            Uri.Builder().scheme(SCHEME_MSFY).path(filePath).build().toString()
    }
}
