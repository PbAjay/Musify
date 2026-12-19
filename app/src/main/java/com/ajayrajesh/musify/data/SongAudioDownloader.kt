package com.ajayrajesh.musify.data

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.DownloadedTrack
import com.ajayrajesh.musify.model.ResolvedAudio
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.security.MusifyRoutingDataSourceFactory
import com.ajayrajesh.musify.security.MusifyStreamHeaderRegistry
import com.ajayrajesh.musify.security.MusifyVaultCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Fast, silent offline audio downloader.
 *
 * - Downloads the native highest-clarity stream directly into hidden app-private storage
 *   (`filesDir/.media_cache/<hash>.dat` with `.nomedia`), silently AES-256-CTR encrypted
 *   so no file manager, gallery, or third-party app can identify, play, export, or convert it.
 * - Zero slow offline FLAC transcoding: downloads finish in seconds (~2-5 MB), play 100%
 *   offline with instant zero-gap startup, and run through Musify's 64-bit AI Studio engine live.
 */
@OptIn(UnstableApi::class)
class SongAudioDownloader(
    private val context: Context,
    private val ytRepo: YouTubeMusicRepository
) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    private val probeClient = client.newBuilder()
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    private val secureRandom = SecureRandom()
    // Serialize writes for the same song/quality so concurrent requests cannot share a temp file.
    private val downloadLocks = ConcurrentHashMap<String, Mutex>()

    suspend fun downloadSong(
        song: Song,
        quality: AudioQuality,
        onProgress: (Float) -> Unit
    ): Result<DownloadedTrack> = withContext(Dispatchers.IO) {
        val lockKey = opaqueHash(song.id, quality.name)
        val lock = downloadLocks.computeIfAbsent(lockKey) { Mutex() }
        try {
            lock.withLock {
                currentCoroutineContext().ensureActive()
                onProgress(0.02f)

                var resolved = ytRepo.extractAudioStream(song, quality)
                    ?: ytRepo.extractFreshAudioStream(song, quality)
                    ?: return@withContext Result.failure(IOException("Could not resolve audio stream"))

                var probe = probeStream(resolved.streamUrl)
                if (probe.httpCode == 403 || probe.httpCode == 410 || !probe.ok) {
                    resolved = ytRepo.extractFreshAudioStream(song, quality, excludeUrl = resolved.streamUrl)
                        ?: return@withContext Result.failure(IOException("Stream unavailable (HTTP ${probe.httpCode})"))
                    probe = probeStream(resolved.streamUrl)
                }
                if (!probe.ok) {
                    return@withContext Result.failure(IOException("Audio server returned HTTP ${probe.httpCode}"))
                }

                currentCoroutineContext().ensureActive()
                val (_, mimeType, realCodecLabel) = resolveTrueContainer(resolved, probe.contentType)

                downloadDirectToHiddenStore(resolved, quality, probe, realCodecLabel, mimeType, onProgress)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun downloadDirectToHiddenStore(
        resolved: ResolvedAudio,
        quality: AudioQuality,
        probe: ProbeResult,
        realCodecLabel: String,
        mimeType: String,
        onProgress: (Float) -> Unit
    ): Result<DownloadedTrack> {
        val storeDir = File(context.filesDir, ".media_cache").apply {
            mkdirs()
            val noMedia = File(this, ".nomedia")
            if (!noMedia.exists()) runCatching { noMedia.createNewFile() }
        }
        val opaqueName = "${opaqueHash(resolved.song.id, quality.name)}.dat"
        val outFile = File(storeDir, opaqueName)
        val tempFile = File(storeDir, "$opaqueName.tmp")
        if (tempFile.exists()) tempFile.delete()

        val masterKey = MusifyVaultCrypto.getOrCreateAudioVaultKey(context)
        val encKey = MusifyVaultCrypto.deriveVaultEncKey(masterKey)
        val macKey = MusifyVaultCrypto.deriveVaultMacKey(masterKey)
        val iv = ByteArray(16).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(iv))
        }
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(macKey, "HmacSHA256"))
            update(MusifyVaultCrypto.AUDIO_MAGIC_V2)
            update(iv)
        }

        return try {
            val rawOutput = FileOutputStream(tempFile)
            rawOutput.write(MusifyVaultCrypto.AUDIO_MAGIC_V2)
            rawOutput.write(iv)
            rawOutput.write(ByteArray(32))

            val encryptingSink = object : OutputStream() {
                override fun write(b: Int) {
                    write(byteArrayOf(b.toByte()), 0, 1)
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    val enc = cipher.update(b, off, len)
                    if (enc != null && enc.isNotEmpty()) {
                        mac.update(enc)
                        rawOutput.write(enc)
                    }
                }

                override fun flush() {
                    rawOutput.flush()
                }

                override fun close() {
                    val tail = cipher.doFinal()
                    if (tail != null && tail.isNotEmpty()) {
                        mac.update(tail)
                        rawOutput.write(tail)
                    }
                    rawOutput.flush()
                    rawOutput.close()
                }
            }

            val writtenBytes = encryptingSink.use { out ->
                downloadStreamBytes(
                    url = resolved.streamUrl,
                    knownTotalBytes = probe.totalBytes,
                    supportsRange = probe.supportsRange,
                    out = out,
                    onProgress = onProgress
                )
            }

            if (writtenBytes <= 0L) {
                throw IOException("Downloaded 0 bytes")
            }

            if (probe.totalBytes > 0L && writtenBytes != probe.totalBytes) {
                throw IOException("Incomplete download ($writtenBytes / ${probe.totalBytes} bytes)")
            }
            if (writtenBytes < 16_384L) {
                throw IOException("Downloaded audio too small ($writtenBytes bytes)")
            }

            val tag = mac.doFinal()
            RandomAccessFile(tempFile, "rw").use { raf ->
                raf.seek(20L)
                raf.write(tag)
            }

            // Full read-back cryptographic HMAC + audio container verification BEFORE atomic commit
            if (tempFile.length() != MusifyVaultCrypto.AUDIO_HEADER_SIZE + writtenBytes) {
                throw IOException("Encrypted container size mismatch (${tempFile.length()} bytes)")
            }
            if (!MusifyVaultCrypto.verifyVaultAudioFileIntegrity(context, tempFile)) {
                throw IOException("Downloaded audio failed cryptographic & container integrity check")
            }

            // Atomic replacement so a failed commit never destroys a previously valid download
            val backupPrev = File(storeDir, "$opaqueName.prev")
            if (backupPrev.exists()) {
                if (!outFile.exists()) {
                    if (!backupPrev.renameTo(outFile)) {
                        throw IOException("Could not recover the previous verified download")
                    }
                } else if (!backupPrev.delete()) {
                    throw IOException("Could not clear stale download backup")
                }
            }
            val hadExisting = outFile.exists()
            if (hadExisting && !outFile.renameTo(backupPrev)) {
                throw IOException("Could not preserve the previous verified download")
            }

            // Never copy directly over the destination: a failed copy must not leave a partial file.
            var committed = tempFile.renameTo(outFile)
            if (!committed) {
                val stagedCommit = File(storeDir, "$opaqueName.commit")
                if (stagedCommit.exists()) stagedCommit.delete()
                committed = runCatching {
                    tempFile.copyTo(stagedCommit, overwrite = false)
                    stagedCommit.renameTo(outFile)
                }.getOrDefault(false)
                if (!committed) stagedCommit.delete()
            }
            if (!committed) {
                outFile.delete()
                if (hadExisting && backupPrev.exists() && !backupPrev.renameTo(outFile)) {
                    throw IOException("Commit failed and previous download could not be restored")
                }
                throw IOException("Failed to commit verified offline audio")
            }
            if (backupPrev.exists() && !backupPrev.delete()) {
                // The new verified file is committed; stale backup cleanup is non-fatal.
                Log.w(TAG, "Could not remove previous download backup")
            }

            onProgress(1f)
            Result.success(
                DownloadedTrack(
                    song = resolved.song,
                    quality = quality,
                    qualityLabel = quality.label,
                    audioCodec = realCodecLabel,
                    bitrateKbps = resolved.credits.bitrateKbps,
                    fileSizeBytes = writtenBytes,
                    mediaStoreUri = MusifyRoutingDataSourceFactory.toVaultUri(outFile.absolutePath),
                    fileName = opaqueName,
                    mimeType = mimeType,
                    isEncryptedVault = true
                )
            )
        } catch (e: CancellationException) {
            if (tempFile.exists()) tempFile.delete()
            throw e
        } catch (e: Exception) {
            if (tempFile.exists()) tempFile.delete()
            Result.failure(e)
        }
    }

    private fun opaqueHash(songId: String, qualityName: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest("m_off:$songId:$qualityName".toByteArray(Charsets.UTF_8))
        return bytes.take(12).joinToString("") { "%02x".format(it) }
    }

    private data class ProbeResult(
        val ok: Boolean,
        val httpCode: Int,
        val totalBytes: Long,
        val contentType: String,
        val supportsRange: Boolean
    )

    private fun probeStream(url: String): ProbeResult {
        val ua = MusifyStreamHeaderRegistry.userAgentFor(url)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", ua)
            .header("Range", "bytes=0-0")
            .get()
            .build()

        return runCatching {
            probeClient.newCall(req).execute().use { resp ->
                val code = resp.code
                val ct = resp.header("Content-Type").orEmpty().substringBefore(';').trim()
                if (code == 206) {
                    val rangeHeader = resp.header("Content-Range").orEmpty()
                    val total = rangeHeader.substringAfter('/', "").toLongOrNull() ?: -1L
                    ProbeResult(ok = true, httpCode = code, totalBytes = total, contentType = ct, supportsRange = total > 0L)
                } else if (code in 200..299) {
                    val total = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    ProbeResult(ok = true, httpCode = code, totalBytes = total, contentType = ct, supportsRange = false)
                } else {
                    ProbeResult(ok = false, httpCode = code, totalBytes = -1L, contentType = ct, supportsRange = false)
                }
            }
        }.getOrElse {
            ProbeResult(ok = false, httpCode = 0, totalBytes = -1L, contentType = "", supportsRange = false)
        }
    }

    private suspend fun downloadStreamBytes(
        url: String,
        knownTotalBytes: Long,
        supportsRange: Boolean,
        out: OutputStream,
        onProgress: (Float) -> Unit
    ): Long {
        if (!supportsRange || knownTotalBytes <= 0L) {
            return downloadSingleGet(url, knownTotalBytes, out, onProgress)
        }

        val ua = MusifyStreamHeaderRegistry.userAgentFor(url)
        var downloaded = 0L
        val ioBuf = ByteArray(16 * 1024)
        val rangeRegex = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

        while (downloaded < knownTotalBytes) {
            currentCoroutineContext().ensureActive()
            val chunkStart = downloaded
            val endByte = minOf(chunkStart + CHUNK_SIZE_BYTES - 1L, knownTotalBytes - 1L)
            val expectedChunkLen = (endByte - chunkStart + 1L).toInt()
            var chunkData: ByteArray? = null
            var lastError: Exception? = null

            for (attempt in 0..2) {
                currentCoroutineContext().ensureActive()
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", ua)
                        .header("Range", "bytes=$chunkStart-$endByte")
                        .get()
                        .build()

                    client.newCall(req).execute().use { resp ->
                        val ct = resp.header("Content-Type").orEmpty().lowercase()
                        if (ct.contains("text/html") || ct.contains("application/json")) {
                            throw IOException("Invalid audio content type: $ct")
                        }
                        if (resp.code != 206) {
                            throw IOException("Expected HTTP 206 for range $chunkStart-$endByte, got HTTP ${resp.code}")
                        }
                        val cr = resp.header("Content-Range")?.trim().orEmpty()
                        val match = rangeRegex.matchEntire(cr)
                            ?: throw IOException("Missing or invalid Content-Range header: '$cr'")
                        val rStart = match.groupValues[1].toLong()
                        val rEnd = match.groupValues[2].toLong()
                        val rTotal = match.groupValues[3].toLongOrNull()
                        if (rStart != chunkStart || rEnd != endByte) {
                            throw IOException("Content-Range mismatch: got $rStart-$rEnd, expected $chunkStart-$endByte")
                        }
                        if (rTotal != null && rTotal != knownTotalBytes) {
                            throw IOException("Content-Range total mismatch: got $rTotal, expected $knownTotalBytes")
                        }

                        val body = resp.body ?: throw IOException("Empty chunk body")
                        val staging = ByteArrayOutputStream(expectedChunkLen)
                        body.byteStream().use { input ->
                            var read: Int
                            while (input.read(ioBuf).also { read = it } != -1) {
                                currentCoroutineContext().ensureActive()
                                staging.write(ioBuf, 0, read)
                                val provisional = ((chunkStart + staging.size()).toFloat() / knownTotalBytes.toFloat()).coerceIn(0f, 1f)
                                onProgress(provisional)
                            }
                        }
                        val assembled = staging.toByteArray()
                        if (assembled.size != expectedChunkLen) {
                            throw IOException("Truncated chunk: got ${assembled.size} bytes, expected $expectedChunkLen")
                        }
                        chunkData = assembled
                    }
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                }
            }

            val verifiedChunk = chunkData ?: throw (lastError ?: IOException("Chunk download failed at offset $chunkStart"))
            out.write(verifiedChunk)
            downloaded += verifiedChunk.size
            onProgress((downloaded.toFloat() / knownTotalBytes.toFloat()).coerceIn(0f, 1f))
        }

        out.flush()
        return downloaded
    }

    private suspend fun downloadSingleGet(
        url: String,
        knownTotalBytes: Long,
        out: OutputStream,
        onProgress: (Float) -> Unit
    ): Long {
        val ua = MusifyStreamHeaderRegistry.userAgentFor(url)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", ua)
            .get()
            .build()

        var written = 0L
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Download failed (HTTP ${resp.code})")
            }
            val body = resp.body ?: throw IOException("Empty audio response")
            val total = body.contentLength().takeIf { it > 0L } ?: knownTotalBytes
            val buffer = ByteArray(16 * 1024)
            body.byteStream().use { input ->
                var read: Int
                while (input.read(buffer).also { read = it } != -1) {
                    currentCoroutineContext().ensureActive()
                    out.write(buffer, 0, read)
                    written += read
                    if (total > 0L) {
                        val frac = (written.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        onProgress(frac)
                    }
                }
            }
            out.flush()
        }
        return written
    }

    private fun resolveTrueContainer(
        resolved: ResolvedAudio,
        httpContentType: String
    ): Triple<String, String, String> {
        val urlMime = runCatching {
            val raw = Regex("[?&]mime=([^&]+)").find(resolved.streamUrl)?.groupValues?.getOrNull(1).orEmpty()
            URLDecoder.decode(raw, "UTF-8")
        }.getOrDefault("")

        val combined = "${resolved.containerMime} $httpContentType $urlMime ${resolved.containerExt}".lowercase()
        return when {
            combined.contains("flac") -> Triple("flac", "audio/flac", "FLAC")
            combined.contains("mp4") 
|| combined.contains("m4a") || combined.contains("aac") -> Triple("m4a", "audio/mp4", "M4A / AAC")
            combined.contains("webm") -> Triple("webm", "audio/webm", "WebM / Opus")
            combined.contains("ogg") || combined.contains("opus") -> Triple("ogg", "audio/ogg", "Ogg / Opus")
            else -> Triple("m4a", "audio/mp4", "M4A / AAC")
        }
    }

    fun isPlayableLocally(uriString: String): Boolean {
        if (uriString.isBlank()) return false
        return runCatching {
            val uri = Uri.parse(uriString)
            when (uri.scheme) {
                MusifyRoutingDataSourceFactory.SCHEME_MSFY, "file" -> {
                    val path = uri.path ?: return@runCatching false
                    val f = File(path)
                    f.exists() && f.length() > MusifyVaultCrypto.AUDIO_HEADER_SIZE
                }
                else -> {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
                }
            }
        }.getOrDefault(false)
    }

    fun deleteDownloadedFile(uriString: String) {
        if (uriString.isBlank()) return
        runCatching {
            val uri = Uri.parse(uriString)
            when (uri.scheme) {
                MusifyRoutingDataSourceFactory.SCHEME_MSFY, "file" -> {
                    uri.path?.let { File(it).delete() }
                }
                else -> {
                    context.contentResolver.delete(uri, null, null)
                }
            }
        }
    }

    private companion object {
        const val CHUNK_SIZE_BYTES = 512L * 1024L
        const val TAG = "MusifyDownloader"
    }
}
