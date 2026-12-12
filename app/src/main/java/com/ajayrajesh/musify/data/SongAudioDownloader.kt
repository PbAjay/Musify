package com.ajayrajesh.musify.data

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.ajayrajesh.musify.audio.MusifyAudioEnhancer
import com.ajayrajesh.musify.audio.engine.LosslessAudioMasterPipeline
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.DownloadedTrack
import com.ajayrajesh.musify.model.ResolvedAudio
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.security.MusifyRoutingDataSourceFactory
import com.ajayrajesh.musify.security.MusifyVaultCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Fully encrypted offline downloader (Spotify / Apple Music vault model).
 *
 * - Every download is stored ONLY inside Musify's private AES-256-CTR + HMAC-SHA256 vault
 *   (filesDir/encrypted_vault/<id>.msfy) — never exposed in Internal storage > Music > Musify.
 * - For Lossless quality, audio is decoded via native Android MediaCodec, mastered through
 *   Musify's 64-bit MusifyMasterRack non-EQ DSP, resampled to 44.1 kHz, dithered to 24-bit,
 *   and encoded into genuine RFC 9639 24-bit/44.1kHz FLAC directly inside the AES-256 vault.
 */
@OptIn(UnstableApi::class)
class SongAudioDownloader(
    private val context: Context,
    private val ytRepo: YouTubeMusicRepository
) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val secureRandom = SecureRandom()

    suspend fun downloadSong(
        song: Song,
        quality: AudioQuality,
        onProgress: (Float) -> Unit
    ): Result<DownloadedTrack> = withContext(Dispatchers.IO) {
        try {
            currentCoroutineContext().ensureActive()
            onProgress(0.02f)

            var resolved = ytRepo.extractAudioStream(song, quality)
                ?: ytRepo.extractFreshAudioStream(song, quality)
                ?: return@withContext Result.failure(IOException("Could not resolve audio stream"))

            var probe = probeStream(resolved.streamUrl)
            if (probe.httpCode == 403 || probe.httpCode == 410 || !probe.ok) {
                resolved = ytRepo.extractFreshAudioStream(song, quality)
                    ?: return@withContext Result.failure(IOException("Stream expired (HTTP ${probe.httpCode})"))
                probe = probeStream(resolved.streamUrl)
            }
            if (!probe.ok) {
                return@withContext Result.failure(IOException("Audio server returned HTTP ${probe.httpCode}"))
            }

            currentCoroutineContext().ensureActive()
            val (_, mimeType, realCodecLabel) = resolveTrueContainer(resolved, probe.contentType)

            if (quality == AudioQuality.LOSSLESS_DAC) {
                downloadAndMaster24BitFlacVault(resolved, quality, probe, onProgress)
            } else {
                downloadDirectToEncryptedVault(resolved, quality, probe, realCodecLabel, mimeType, onProgress)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun downloadAndMaster24BitFlacVault(
        resolved: ResolvedAudio,
        quality: AudioQuality,
        probe: ProbeResult,
        onProgress: (Float) -> Unit
    ): Result<DownloadedTrack> {
        val tempDir = File(context.cacheDir, "master_tmp").apply { mkdirs() }
        val tempSource = File(tempDir, "${resolved.song.id}_${System.currentTimeMillis()}.tmp")
        val vaultDir = File(context.filesDir, "encrypted_vault").apply { mkdirs() }
        val fileName = "${resolved.song.id}_lossless_24bit441k_flac.msfy"
        val outFile = File(vaultDir, fileName)

        return try {
            // Phase 1 (0% -> 25%): Fetch source stream into ephemeral cache
            FileOutputStream(tempSource).use { out ->
                downloadStreamBytes(
                    url = resolved.streamUrl,
                    knownTotalBytes = probe.totalBytes,
                    supportsRange = probe.supportsRange,
                    out = out,
                    onProgress = { p -> onProgress(0.02f + p * 0.23f) }
                )
            }

            currentCoroutineContext().ensureActive()

            // Phase 2 (25% -> 100%): Native MediaCodec decode -> 64-bit MusifyMasterRack -> 24-bit/44.1kHz FLAC -> AES-256-CTR Vault
            val dspParams = MusifyAudioEnhancer.buildOfflineMasteringParams(resolved.song, resolved.credits.bitrateKbps)
            val encryptedFlacBytes = LosslessAudioMasterPipeline.masterAndEncryptToFlacVault(
                context = context,
                sourceFile = tempSource,
                vaultOutFile = outFile,
                dspParams = dspParams,
                onProgress = onProgress
            )

            val durSec = resolved.song.durationSec.coerceAtLeast(1L)
            val actualBitrateKbps = ((encryptedFlacBytes * 8L) / (durSec * 1000L)).toInt().coerceIn(800, 2200)

            Result.success(
                DownloadedTrack(
                    song = resolved.song,
                    quality = quality,
                    qualityLabel = "Lossless 24-bit/44.1kHz FLAC",
                    audioCodec = "24-bit/44.1kHz Mastered FLAC • AES-256",
                    bitrateKbps = actualBitrateKbps,
                    fileSizeBytes = encryptedFlacBytes,
                    mediaStoreUri = MusifyRoutingDataSourceFactory.toVaultUri(outFile.absolutePath),
                    fileName = fileName,
                    mimeType = "audio/flac",
                    isEncryptedVault = true
                )
            )
        } catch (e: CancellationException) {
            if (outFile.exists()) outFile.delete()
            throw e
        } catch (e: Exception) {
            if (outFile.exists()) outFile.delete()
            Result.failure(e)
        } finally {
            // Always wipe ephemeral decode file so zero plaintext audio remains
            if (tempSource.exists()) tempSource.delete()
        }
    }

    private suspend fun downloadDirectToEncryptedVault(
        resolved: ResolvedAudio,
        quality: AudioQuality,
        probe: ProbeResult,
        realCodecLabel: String,
        mimeType: String,
        onProgress: (Float) -> Unit
    ): Result<DownloadedTrack> {
        val vaultDir = File(context.filesDir, "encrypted_vault").apply { mkdirs() }
        val fileName = "${resolved.song.id}_${quality.name.lowercase()}.msfy"
        val outFile = File(vaultDir, fileName)
        if (outFile.exists()) outFile.delete()

        val keyBytes = MusifyVaultCrypto.getOrCreateAudioVaultKey(context)
        val iv = ByteArray(16).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
        }
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(keyBytes, "HmacSHA256"))
            update(MusifyVaultCrypto.AUDIO_MAGIC)
            update(iv)
        }

        return try {
            val rawOutput = FileOutputStream(outFile)
            rawOutput.write(MusifyVaultCrypto.AUDIO_MAGIC)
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

            val tag = mac.doFinal()
            RandomAccessFile(outFile, "rw").use { raf ->
                raf.seek(20L)
                raf.write(tag)
            }

            onProgress(1f)
            Result.success(
                DownloadedTrack(
                    song = resolved.song,
                    quality = quality,
                    qualityLabel = quality.label,
                    audioCodec = "$realCodecLabel • AES-256 Vault",
                    bitrateKbps = resolved.credits.bitrateKbps,
                    fileSizeBytes = writtenBytes,
                    mediaStoreUri = MusifyRoutingDataSourceFactory.toVaultUri(outFile.absolutePath),
                    fileName = fileName,
                    mimeType = mimeType,
                    isEncryptedVault = true
                )
            )
        } catch (e: CancellationException) {
            if (outFile.exists()) outFile.delete()
            throw e
        } catch (e: Exception) {
            if (outFile.exists()) outFile.delete()
            Result.failure(e)
        }
    }

    private data class ProbeResult(
        val ok: Boolean,
        val httpCode: Int,
        val totalBytes: Long,
        val contentType: String,
        val supportsRange: Boolean
    )

    private fun probeStream(url: String): ProbeResult {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Range", "bytes=0-0")
            .get()
            .build()

        return runCatching {
            client.newCall(req).execute().use { resp ->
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

        var downloaded = 0L
        val buffer = ByteArray(16 * 1024)

        while (downloaded < knownTotalBytes) {
            currentCoroutineContext().ensureActive()
            val endByte = minOf(downloaded + CHUNK_SIZE_BYTES - 1L, knownTotalBytes - 1L)
            var chunkSucceeded = false
            var lastError: Exception? = null

            for (attempt in 0..1) {
                currentCoroutineContext().ensureActive()
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", USER_AGENT)
                        .header("Range", "bytes=$downloaded-$endByte")
                        .get()
                        .build()

                    client.newCall(req).execute().use { resp ->
                        if (resp.code != 206 && resp.code != 200) {
                            throw IOException("Chunk HTTP ${resp.code}")
                        }
                        val body = resp.body ?: throw IOException("Empty chunk body")
                        body.byteStream().use { input ->
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                currentCoroutineContext().ensureActive()
                                out.write(buffer, 0, read)
                                downloaded += read
                                val frac = (downloaded.toFloat() / knownTotalBytes.toFloat()).coerceIn(0f, 1f)
                                onProgress(frac)
                            }
                        }
                    }
                    chunkSucceeded = true
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                }
            }

            if (!chunkSucceeded) {
                throw lastError ?: IOException("Chunk download failed")
            }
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
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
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

        val combined = "${resolved.containerMime}$httpContentType $urlMime${resolved.containerExt}".lowercase()
        return when {
            combined.contains("flac") -> Triple("flac", "audio/flac", "FLAC")
            combined.contains("mp4") || combined.contains("m4a") || combined.contains("aac") -> Triple("m4a", "audio/mp4", "M4A / AAC")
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
        const val CHUNK_SIZE_BYTES = 2L * 1024L * 1024L
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
    }
}
