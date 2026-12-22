package com.ajayrajesh.musify.audio.reconstruction

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.security.MusifyStreamHeaderRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Lossless-Only Background Full-Track Reconstruction & Verified 24-bit / 44.1 kHz FLAC Cache.
 *
 * Not continuous live FLAC streaming: live streaming starts immediately while this worker
 * fetches the highest available source, verifies whether the source is already genuine FLAC
 * (or runs verified neural / Adaptive DSP reconstruction -> 44.1 kHz Kaiser-sinc -> 24-bit
 * TPDF -> RFC 9639 FLAC -> bit-exact MD5 decode verification), commits atomically, and lets
 * `MusifyViewModel` swap smoothly to the cached `.flac` file.
 *
 * Important: converting lossy YouTube AAC/Opus into FLAC preserves the reconstructed PCM
 * without further compression loss, but does not recover discarded original studio master data.
 */
@OptIn(UnstableApi::class)
class LosslessFlacCacheManager(
    context: Context,
    private val reconstructionManager: ReconstructionJobManager
) {
    private val appContext = context.applicationContext
    private val cacheDir = File(appContext.filesDir, "lossless_flac_cache").apply { mkdirs() }
    private val tmpDownloadDir = File(appContext.cacheDir, "lossless_src_tmp").apply { mkdirs() }

    /** path|length|lastModified -> already fully verified (avoids re-decoding the whole file on every play). */
    private val verifiedStamps = ConcurrentHashMap<String, Boolean>()

    init {
        // Remove leftovers from a crashed/killed build so they never count as cache entries.
        cacheDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".part")) runCatching { f.delete() }
        }
        tmpDownloadDir.listFiles()?.forEach { f -> runCatching { f.delete() } }
    }

    private fun stampOf(f: File): String = "${f.absolutePath}|${f.length()}|${f.lastModified()}"

    private fun markVerified(f: File) { verifiedStamps[stampOf(f)] = true }

    /** Atomic replace so a reader never sees a missing or half-written final file. */
    private fun commitAtomically(src: File, dst: File) {
        try {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /**
     * Returns the cached `.flac` only if it exists AND passes header/CRC/MD5 verification.
     * Automatically removes corrupted cache entries so they are rebuilt cleanly.
     */
    fun getVerifiedFlacFile(songId: String): File? {
        if (songId.isBlank()) return null
        val file = targetFlacFile(songId)
        if (!file.exists()) return null
        if (file.length() < 1024L) {
            runCatching { file.delete() }
            return null
        }
        val stamp = stampOf(file)
        if (verifiedStamps[stamp] == true) return file
        val segCheck = AudioContainerInspector.verifySegmentManifest(file)
        if (segCheck != null && !segCheck.intact) {
            runCatching { file.delete() }
            runCatching { AudioContainerInspector.manifestFileFor(file).delete() }
            return null
        }
        val check = FlacIntegrityValidator.verifyFlacFile(file)
        if (!check.validFlacHeader || !check.bitExactMatch) {
            runCatching { file.delete() }
            runCatching { AudioContainerInspector.manifestFileFor(file).delete() }
            return null
        }
        if (segCheck == null) {
            AudioContainerInspector.writeSegmentManifest(file)
        }
        verifiedStamps[stamp] = true
        return file
    }

    fun isLosslessCacheUri(uriString: String): Boolean =
        uriString.contains("lossless_flac_cache", ignoreCase = true)

    fun deleteCachedFlac(songId: String) {
        val f = targetFlacFile(songId)
        verifiedStamps.keys.removeIf { it.startsWith("${f.absolutePath}:") }
        if (f.exists()) runCatching { f.delete() }
        val seg = AudioContainerInspector.manifestFileFor(f)
        if (seg.exists()) runCatching { seg.delete() }
    }

    fun inspectCachedFlacMetadata(songId: String): FlacContainerMetadata? {
        val f = getVerifiedFlacFile(songId) ?: return null
        return AudioContainerInspector.inspectFlac(f)
    }

    fun totalCacheBytes(): Long =
        cacheDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    fun cachedFileCount(): Int =
        cacheDir.listFiles()?.count { it.isFile && it.name.endsWith(".flac") } ?: 0

    fun clearCache(): Long {
        verifiedStamps.clear()
        val files = cacheDir.listFiles() ?: return 0L
        var freed = 0L
        for (f in files) {
            if (f.isFile) {
                val len = f.length()
                if (runCatching { f.delete() }.getOrDefault(false)) freed += len
            }
        }
        return freed
    }

    private fun enforceCacheBudgetLru(maxBytes: Long = 1_500L * 1024L * 1024L) {
        val flacs = cacheDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".flac") }
            ?.sortedBy { it.lastModified() }
            ?: return
        var total = flacs.sumOf { it.length() }
        for (f in flacs) {
            if (total <= maxBytes) break
            val len = f.length()
            verifiedStamps.keys.removeIf { it.startsWith("${f.absolutePath}:") }
            runCatching { AudioContainerInspector.manifestFileFor(f).delete() }
            if (runCatching { f.delete() }.getOrDefault(false)) {
                total -= len
            }
        }
    }

    private fun hasEnoughStorage(): Boolean =
        runCatching { cacheDir.usableSpace > MIN_FREE_STORAGE_BYTES }.getOrDefault(true)

    suspend fun buildAndCacheLosslessFlac(
        song: Song,
        streamUrl: String,
        sourceIsGenuineFlac: Boolean = false,
        remoteEndpointUrl: String = "",
        remoteApiToken: String = "",
        onProgress: (stage: String, progress: Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        getVerifiedFlacFile(song.id)?.let { existing ->
            onProgress("Verified 24-bit / 44.1 kHz FLAC ready", 1f)
            return@withContext Result.success(existing)
        }
        if (!hasEnoughStorage()) {
            return@withContext Result.failure(IOException("Insufficient free storage for Lossless FLAC cache"))
        }

        val safeKey = hashId(song.id)
        val tmpSrc = File(tmpDownloadDir, "src_${safeKey}.tmp")
        val finalFile = targetFlacFile(song.id)
        val tmpCommit = File(cacheDir, "${safeKey}_24bit44k.flac.part")

        try {
            if (tmpSrc.exists()) tmpSrc.delete()
            onProgress("Buffering highest source stream for Lossless FLAC...", 0.04f)
            downloadRawSource(streamUrl, tmpSrc) { p ->
                onProgress("Buffering Lossless source...", 0.04f + p * 0.24f)
            }
            if (tmpSrc.length() < 8_192L) {
                throw IOException("Source audio too small for Lossless FLAC build")
            }

            currentCoroutineContext().ensureActive()

            // If the upstream source itself is already a genuine verified FLAC, keep it directly
            if (sourceIsGenuineFlac) {
                val srcCheck = FlacIntegrityValidator.verifyFlacFile(tmpSrc)
                if (srcCheck.validFlacHeader && srcCheck.bitExactMatch) {
                    if (tmpCommit.exists()) tmpCommit.delete()
                    tmpSrc.copyTo(tmpCommit, overwrite = true)
                    commitAtomically(tmpCommit, finalFile)
                    AudioContainerInspector.writeSegmentManifest(finalFile)
                    markVerified(finalFile)
                    onProgress("Genuine source FLAC verified & cached", 1f)
                    return@withContext Result.success(finalFile)
                }
            }

            val reconResult = reconstructionManager.reconstructTrackToFlac(
                song = song,
                sourceUriOrPath = tmpSrc.absolutePath,
                level = ReconstructionQualityLevel.BEST_AVAILABLE_LOSSLESS,
                remoteEndpointUrl = remoteEndpointUrl,
                remoteApiToken = remoteApiToken,
                onState = { st ->
                    val scaled = 0.28f + st.progress.coerceIn(0f, 1f) * 0.70f
                    onProgress(st.stageLabel.ifBlank { "Reconstructing 24-bit / 44.1 kHz FLAC..." }, scaled)
                }
            )
            val completed = reconResult.getOrElse { err -> throw err }
            val exportedFlac = File(completed.outputFlacPath)
            try {
                if (!exportedFlac.exists() || completed.flacVerification?.bitExactMatch != true) {
                    throw IOException("Generated Lossless FLAC failed bit-exact verification")
                }

                currentCoroutineContext().ensureActive()
                if (tmpCommit.exists()) tmpCommit.delete()
                if (!exportedFlac.renameTo(tmpCommit)) {
                    exportedFlac.copyTo(tmpCommit, overwrite = true)
                    exportedFlac.delete()
                }
                commitAtomically(tmpCommit, finalFile)
                AudioContainerInspector.writeSegmentManifest(finalFile)
                markVerified(finalFile)
                enforceCacheBudgetLru()
            } catch (t: Throwable) {
                runCatching { exportedFlac.delete() }
                throw t
            }

            onProgress("Verified 24-bit / 44.1 kHz FLAC ready", 1f)
            Result.success(finalFile)
        } catch (e: CancellationException) {
            runCatching { tmpCommit.delete() }
            throw e
        } catch (e: Exception) {
            runCatching { tmpCommit.delete() }
            Result.failure(e)
        } finally {
            runCatching { tmpSrc.delete() }
        }
    }

    private suspend fun downloadRawSource(
        streamUrl: String,
        dest: File,
        onProgress: (Float) -> Unit
    ) {
        val ua = MusifyStreamHeaderRegistry.userAgentFor(streamUrl)
        val req = Request.Builder()
            .url(streamUrl)
            .header("User-Agent", ua)
            .get()
            .build()

        val call = client.newCall(req)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        try {
        call.execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Lossless source HTTP ${resp.code}")
            }
            val body = resp.body ?: throw IOException("Empty audio response")
            val ct = resp.header("Content-Type").orEmpty().lowercase()
            if (ct.contains("text/html") || ct.contains("application/json")) {
                throw IOException("Unexpected content type: $ct")
            }
            val total = body.contentLength()
            var readTotal = 0L
            val buf = ByteArray(32 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(dest).use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readTotal += n
                        if (total > 0L) {
                            onProgress((readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                    out.flush()
                }
            }
            if (total > 0L && readTotal != total) {
                throw IOException("Truncated source download ($readTotal of $total bytes)")
            }
        }
        } finally {
            cancelHandle.dispose()
        }
    }

    private fun targetFlacFile(songId: String): File = File(cacheDir, "${hashId(songId)}_24bit44k.flac")

    private fun hashId(raw: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(raw.toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MIN_FREE_STORAGE_BYTES = 80L * 1024L * 1024L

        /** Lossless 24-bit / 44.1 kHz FLAC pipeline applies strictly to Streaming Quality == Lossless. */
        fun isEligibleForLosslessFlac(quality: AudioQuality): Boolean =
            quality == AudioQuality.LOSSLESS_DAC
    }
}
