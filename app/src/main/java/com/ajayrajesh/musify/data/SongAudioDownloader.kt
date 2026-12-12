package com.ajayrajesh.musify.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.DownloadedTrack
import com.ajayrajesh.musify.model.ResolvedAudio
import com.ajayrajesh.musify.model.Song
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
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

class SongAudioDownloader(
    private val context: Context,
    private val ytRepo: YouTubeMusicRepository
) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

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
            val (ext, mimeType, realCodecLabel) = resolveTrueContainer(resolved, probe.contentType)
            val displayFileName = buildSafeFileName(resolved.song, quality, ext)

            var pendingMediaUri: Uri? = null
            var fallbackFile: File? = null

            try {
                val (targetUri, outputStream) = openDestination(
                    song = resolved.song,
                    fileName = displayFileName,
                    mimeType = mimeType,
                    onCreatedPendingUri = { pendingMediaUri = it },
                    onCreatedFallbackFile = { fallbackFile = it }
                )

                val writtenBytes = outputStream.use { out ->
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

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pendingMediaUri != null) {
                    val publish = ContentValues().apply {
                        put(MediaStore.Audio.Media.IS_PENDING, 0)
                    }
                    context.contentResolver.update(pendingMediaUri!!, publish, null, null)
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
                        mediaStoreUri = targetUri.toString(),
                        fileName = displayFileName,
                        mimeType = mimeType
                    )
                )
            } catch (e: CancellationException) {
                cleanupIncomplete(pendingMediaUri, fallbackFile)
                throw e
            } catch (e: Exception) {
                cleanupIncomplete(pendingMediaUri, fallbackFile)
                Result.failure(e)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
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
                                val frac = 0.05f + 0.94f * (downloaded.toFloat() / knownTotalBytes.toFloat())
                                onProgress(frac.coerceIn(0.05f, 0.99f))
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
                        val frac = 0.05f + 0.94f * (written.toFloat() / total.toFloat())
                        onProgress(frac.coerceIn(0.05f, 0.99f))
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

    private fun buildSafeFileName(song: Song, quality: AudioQuality, ext: String): String {
        val cleanTitle = song.title
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .take(55)
            .ifBlank { song.id }
        val cleanArtist = song.artist
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .take(35)
            .ifBlank { "Musify" }
        val qualityTag = quality.label.replace(" ", "")
        return "$cleanTitle -$cleanArtist [$qualityTag].$ext"
    }

    private fun openDestination(
        song: Song,
        fileName: String,
        mimeType: String,
        onCreatedPendingUri: (Uri) -> Unit,
        onCreatedFallbackFile: (File) -> Unit
    ): Pair<Uri, OutputStream> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.TITLE, song.title)
                put(MediaStore.Audio.Media.ARTIST, song.artist)
                put(MediaStore.Audio.Media.ALBUM, "Musify")
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Musify")
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                val os = resolver.openOutputStream(uri)
                if (os != null) {
                    onCreatedPendingUri(uri)
                    return uri to os
                } else {
                    runCatching { resolver.delete(uri, null, null) }
                }
            }
        } else {
            runCatching {
                @Suppress("DEPRECATION")
                val publicDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    "Musify"
                ).apply { mkdirs() }
                val targetFile = File(publicDir, fileName)
                val os = FileOutputStream(targetFile)
                onCreatedFallbackFile(targetFile)
                return Uri.fromFile(targetFile) to os
            }
        }

        val privateDir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir,
            "Musify"
        ).apply { mkdirs() }
        val privateFile = File(privateDir, fileName)
        onCreatedFallbackFile(privateFile)
        return Uri.fromFile(privateFile) to FileOutputStream(privateFile)
    }

    private fun cleanupIncomplete(pendingUri: Uri?, fallbackFile: File?) {
        if (pendingUri != null) {
            runCatching { context.contentResolver.delete(pendingUri, null, null) }
        }
        if (fallbackFile != null && fallbackFile.exists()) {
            runCatching { fallbackFile.delete() }
        }
    }

    fun isPlayableLocally(uriString: String): Boolean {
        if (uriString.isBlank()) return false
        return runCatching {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file") {
                val path = uri.path ?: return@runCatching false
                val f = File(path)
                f.exists() && f.length() > 0L
            } else {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
            }
        }.getOrDefault(false)
    }

    fun deleteDownloadedFile(uriString: String) {
        if (uriString.isBlank()) return
        runCatching {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file") {
                uri.path?.let { File(it).delete() }
            } else {
                context.contentResolver.delete(uri, null, null)
            }
        }
    }

    private companion object {
        const val CHUNK_SIZE_BYTES = 2L * 1024L * 1024L
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
    }
}
