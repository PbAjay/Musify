package com.ajayrajesh.musify.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.ajayrajesh.musify.BuildConfig
import com.ajayrajesh.musify.model.UpdateInfo
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * In-App GitHub Releases Updater for Musify.
 *
 * - Checks GitHub Releases API (`PbAjay/Musify`) for newer versions.
 * - Downloads the release APK directly inside the app with live progress.
 * - Verifies APK ZIP header (`PK`) and SHA-256 checksum (from the release notes).
 * - Checks `canRequestPackageInstalls()`, guiding the user straight to Android's
 *   "Install unknown apps" toggle if needed, and caches the verified APK so returning
 *   to tap "Update Now" launches the installer immediately without re-downloading.
 */
class AppUpdater(private val context: Context) {

    sealed class InstallResult {
        object InstallerLaunched : InstallResult()
        object NeedsInstallPermission : InstallResult()
    }

    private val appContext = context.applicationContext

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun checkForUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val url = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Musify-Android")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body?.string() ?: return@withContext null
                val json = JsonParser.parseString(body).asJsonObject

                val tagName = json.get("tag_name")?.asString ?: return@withContext null
                val releaseName = json.get("name")?.asString?.takeIf { it.isNotBlank() } ?: "Musify $tagName"
                val rawBody = json.get("body")?.asString?.trim().orEmpty()

                val assets = json.getAsJsonArray("assets") ?: return@withContext null
                var apkDownloadUrl = ""
                var apkSizeBytes = 0L
                for (el in assets) {
                    val asset = el.asJsonObject
                    val name = asset.get("name")?.asString ?: ""
                    val dlUrl = asset.get("browser_download_url")?.asString ?: ""
                    if (name.endsWith(".apk", ignoreCase = true) && dlUrl.startsWith("https://")) {
                        apkDownloadUrl = dlUrl
                        apkSizeBytes = asset.get("size")?.asLong ?: 0L
                        break
                    }
                }
                if (apkDownloadUrl.isBlank()) return@withContext null

                val remoteVersionName = tagName.removePrefix("v").removePrefix("V").substringBefore("+").trim()
                val remoteBuildCode = tagName.substringAfter("+", "")
                    .toIntOrNull()
                    ?: parseVersionCodeFromName(remoteVersionName)

                val currentCode = BuildConfig.VERSION_CODE
                val currentName = BuildConfig.VERSION_NAME

                val isNewer = remoteBuildCode > currentCode ||
                    (remoteBuildCode == currentCode && compareSemanticVersions(remoteVersionName, currentName) > 0)

                if (!isNewer) return@withContext null

                val expectedSha256 = SHA256_REGEX.find(rawBody)?.groupValues?.getOrNull(1)
                    ?.lowercase(Locale.ROOT)
                    .orEmpty()

                val cleanChangelog = rawBody
                    .lines()
                    .filterNot { it.trim().startsWith("SHA-256:", ignoreCase = true) }
                    .joinToString("\n")
                    .trim()
                    .ifBlank { "• Audio engine & stability improvements" }

                UpdateInfo(
                    versionName = remoteVersionName,
                    versionCode = remoteBuildCode,
                    title = releaseName,
                    changelog = cleanChangelog,
                    apkUrl = apkDownloadUrl,
                    sizeBytes = apkSizeBytes,
                    expectedSha256 = expectedSha256
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun downloadAndInstallApk(
        info: UpdateInfo,
        onProgress: (Float) -> Unit
    ): Result<InstallResult> = withContext(Dispatchers.IO) {
        try {
            val url = info.apkUrl.trim()
            if (!isTrustedReleaseUrl(url)) {
                return@withContext Result.failure(IOException("Untrusted update download URL"))
            }

            val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
            val finalApk = File(updatesDir, "musify-update-${info.versionCode}.apk")

            // If already downloaded & verified (e.g., user just enabled "Install unknown apps"), skip download!
            val alreadyVerified = finalApk.exists() &&
                finalApk.length() > MIN_APK_BYTES &&
                hasZipMagic(finalApk) &&
                (info.expectedSha256.isBlank() || computeSha256(finalApk).equals(info.expectedSha256, ignoreCase = true))

            if (!alreadyVerified) {
                // Clean older update APKs
                updatesDir.listFiles()?.forEach { f ->
                    if (f.isFile) runCatching { f.delete() }
                }

                val partFile = File(updatesDir, "musify-update-${info.versionCode}.apk.part")
                downloadToFileWithSha256(url, partFile, info.sizeBytes, info.expectedSha256, onProgress)

                if (finalApk.exists()) finalApk.delete()
                if (!partFile.renameTo(finalApk)) {
                    partFile.copyTo(finalApk, overwrite = true)
                    partFile.delete()
                }
            } else {
                onProgress(1f)
            }

            withContext(Dispatchers.Main) {
                launchSystemInstallerOrPermissionSettings(finalApk)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun downloadToFileWithSha256(
        apkUrl: String,
        destPart: File,
        expectedSizeBytes: Long,
        expectedSha256: String,
        onProgress: (Float) -> Unit
    ) {
        val req = Request.Builder()
            .url(apkUrl)
            .header("User-Agent", "Musify-Android")
            .header("Accept", "application/octet-stream")
            .get()
            .build()

        val call = client.newCall(req)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Download failed (HTTP ${resp.code})")
                }
                val body = resp.body ?: throw IOException("Empty update response")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: expectedSizeBytes
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                val buf = ByteArray(32 * 1024)

                body.byteStream().use { input ->
                    FileOutputStream(destPart).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            downloaded += n
                            if (totalBytes > 0L) {
                                onProgress((downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.99f))
                            }
                        }
                        output.flush()
                    }
                }

                if (downloaded < MIN_APK_BYTES) {
                    destPart.delete()
                    throw IOException("Downloaded file is too small ($downloaded bytes)")
                }
                if (totalBytes > 0L && downloaded != totalBytes) {
                    destPart.delete()
                    throw IOException("Incomplete download ($downloaded of $totalBytes bytes)")
                }
                if (!hasZipMagic(destPart)) {
                    destPart.delete()
                    throw IOException("Downloaded file is not a valid APK package")
                }

                val actualSha = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
                if (expectedSha256.isNotBlank() && !actualSha.equals(expectedSha256, ignoreCase = true)) {
                    destPart.delete()
                    throw IOException("Update checksum verification failed")
                }
                onProgress(1f)
            }
        } catch (e: Exception) {
            runCatching { destPart.delete() }
            throw e
        } finally {
            cancelHandle.dispose()
        }
    }

    private fun launchSystemInstallerOrPermissionSettings(apkFile: File): Result<InstallResult> {
        if (!appContext.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(settingsIntent)
            return Result.success(InstallResult.NeedsInstallPermission)
        }

        val uri = FileProvider.getUriForFile(
            appContext,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        appContext.startActivity(installIntent)
        return Result.success(InstallResult.InstallerLaunched)
    }

    private fun isTrustedReleaseUrl(url: String): Boolean {
        return url.startsWith("https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/", ignoreCase = true) ||
            url.startsWith("https://objects.githubusercontent.com/", ignoreCase = true) ||
            url.startsWith("https://release-assets.githubusercontent.com/", ignoreCase = true)
    }

    private fun hasZipMagic(file: File): Boolean {
        return runCatching {
            FileInputStream(file).use { fis ->
                val hdr = ByteArray(4)
                fis.read(hdr) == 4 &&
                    hdr[0] == 0x50.toByte() &&
                    hdr[1] == 0x4B.toByte() &&
                    hdr[2] == 0x03.toByte() &&
                    hdr[3] == 0x04.toByte()
            }
        }.getOrDefault(false)
    }

    private fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    private fun parseVersionCodeFromName(ver: String): Int {
        val parts = ver.split(".").mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val major = parts.getOrElse(0) { 1 }
        val minor = parts.getOrElse(1) { 0 }
        val patch = parts.getOrElse(2) { 0 }
        return major * 10000 + minor * 100 + patch
    }

    private fun compareSemanticVersions(remote: String, local: String): Int {
        val r = remote.split(".").mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val l = local.split(".").mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val maxLen = maxOf(r.size, l.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv.compareTo(lv)
        }
        return 0
    }

    companion object {
        const val GITHUB_OWNER = "PbAjay"
        const val GITHUB_REPO = "Musify"
        private const val MIN_APK_BYTES = 1_000_000L
        private val SHA256_REGEX = Regex("""SHA-256:\s*`?([a-fA-F0-9]{64})`?""", RegexOption.IGNORE_CASE)
    }
}
