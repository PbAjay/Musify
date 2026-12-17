package com.ajayrajesh.musify.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.ajayrajesh.musify.BuildConfig
import com.ajayrajesh.musify.model.UpdateInfo
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class AppUpdater(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Volatile
    private var lastCheckedInfo: UpdateInfo? = null

    suspend fun checkForUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val url = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Musify-Android-Updater")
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
                var assetDigestSha256 = ""

                for (el in assets) {
                    val asset = el.asJsonObject
                    val name = asset.get("name")?.asString ?: ""
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkDownloadUrl = asset.get("browser_download_url")?.asString ?: ""
                        apkSizeBytes = asset.get("size")?.asLong ?: 0L
                        val rawDigest = asset.get("digest")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        if (rawDigest.startsWith("sha256:", ignoreCase = true)) {
                            assetDigestSha256 = rawDigest.substringAfter(":").trim().lowercase()
                        }
                        break
                    }
                }

                if (apkDownloadUrl.isBlank()) return@withContext null
                if (apkSizeBytes <= 0L) apkSizeBytes = fetchExactContentLength(apkDownloadUrl)

                val expectedSha256 = assetDigestSha256.ifBlank { extractSha256FromReleaseBody(rawBody) }
                val remoteVersionName = tagName.removePrefix("v").removePrefix("V").substringBefore("+").trim()
                val remoteBuildCode = tagName.substringAfter("+", "")
                    .toIntOrNull()
                    ?: parseVersionCodeFromName(remoteVersionName)

                val currentCode = BuildConfig.VERSION_CODE
                val currentName = BuildConfig.VERSION_NAME

                val isNewer = remoteBuildCode > currentCode ||
                    (remoteBuildCode == currentCode && compareSemanticVersions(remoteVersionName, currentName) > 0)

                if (!isNewer) return@withContext null

                val changelog = rawBody.ifBlank {
                    "• Unified Musify Neural Sound Engine\n• Reliable YouTube Music audio playback & 2-stage TasteEngine AI\n• Strengthened vault encryption & backup integrity"
                }

                UpdateInfo(
                    versionName = remoteVersionName,
                    versionCode = remoteBuildCode,
                    title = releaseName,
                    changelog = changelog,
                    apkUrl = apkDownloadUrl,
                    sizeBytes = apkSizeBytes,
                    expectedSha256 = expectedSha256
                ).also { lastCheckedInfo = it }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractSha256FromReleaseBody(body: String): String {
        val m = Regex("""SHA-?256\s*[:=]\s*`?([0-9a-fA-F]{64})`?""", RegexOption.IGNORE_CASE).find(body)
        return m?.groupValues?.getOrNull(1)?.lowercase().orEmpty()
    }

    private fun fetchExactContentLength(url: String): Long {
        return runCatching {
            val headReq = Request.Builder()
                .url(url)
                .header("User-Agent", "Musify-Android-Updater")
                .head()
                .build()
            client.newCall(headReq).execute().use { r ->
                r.header("Content-Length")?.toLongOrNull() ?: 0L
            }
        }.getOrDefault(0L)
    }

    suspend fun downloadAndInstallApk(
        apkUrl: String,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply {
            if (exists()) listFiles()?.forEach { it.delete() }
            mkdirs()
        }
        val tempApk = File(updatesDir, "Musify-update.apk.tmp")
        val targetApk = File(updatesDir, "Musify-update.apk")

        try {
            val expectedMeta = lastCheckedInfo?.takeIf { it.apkUrl == apkUrl }
            val req = Request.Builder()
                .url(apkUrl)
                .header("User-Agent", "Musify-Android-Updater")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(Exception("Download failed (HTTP ${resp.code})"))
                }
                val body = resp.body ?: return@withContext Result.failure(Exception("Empty update file"))
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: (expectedMeta?.sizeBytes ?: -1L)
                var downloadedBytes = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempApk).use { output ->
                        val buffer = ByteArray(8 * 1024)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            if (totalBytes > 0L) {
                                onProgress((downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.98f))
                            }
                        }
                        output.flush()
                    }
                }

                if (totalBytes > 0L && tempApk.length() != totalBytes) {
                    tempApk.delete()
                    return@withContext Result.failure(Exception("Incomplete APK download (${tempApk.length()} / $totalBytes bytes)"))
                }
                if (tempApk.length() < 1_000_000L) {
                    tempApk.delete()
                    return@withContext Result.failure(Exception("Downloaded file is too small to be a valid Musify APK"))
                }
            }

            val expectedSha = expectedMeta?.expectedSha256.orEmpty()
            if (expectedSha.length == 64) {
                val actualSha = computeFileSha256(tempApk)
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    tempApk.delete()
                    return@withContext Result.failure(SecurityException("APK SHA-256 checksum verification failed"))
                }
            }

            val verifyError = verifyDownloadedApkSignatureAndIdentity(tempApk, expectedMeta)
            if (verifyError != null) {
                tempApk.delete()
                return@withContext Result.failure(SecurityException(verifyError))
            }

            if (targetApk.exists()) targetApk.delete()
            if (!tempApk.renameTo(targetApk)) {
                tempApk.copyTo(targetApk, overwrite = true)
                tempApk.delete()
            }
            onProgress(1f)

            withContext(Dispatchers.Main) {
                triggerApkInstaller(targetApk)
            }
            Result.success(targetApk)
        } catch (e: Exception) {
            runCatching { tempApk.delete() }
            Result.failure(e)
        }
    }

    private fun verifyDownloadedApkSignatureAndIdentity(apkFile: File, expected: UpdateInfo?): String? {
        val pm = context.packageManager
        val archiveFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

        val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, archiveFlags)
            ?: return "Downloaded file is not a valid Android APK"

        if (archiveInfo.packageName != context.packageName) {
            return "APK package mismatch: expected ${context.packageName}, got ${archiveInfo.packageName}"
        }

        val archiveVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archiveInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            archiveInfo.versionCode.toLong()
        }
        if (archiveVersionCode < BuildConfig.VERSION_CODE.toLong()) {
            return "Downloaded APK versionCode ($archiveVersionCode) is older than installed (${BuildConfig.VERSION_CODE})"
        }
        if (expected != null && expected.versionCode > 0 && archiveVersionCode < expected.versionCode.toLong()) {
            return "Downloaded APK versionCode ($archiveVersionCode) does not match release (${expected.versionCode})"
        }

        val installedCerts = getPackageCertDigests(pm.getPackageInfo(context.packageName, archiveFlags))
        val archiveCerts = getPackageCertDigests(archiveInfo)
        if (installedCerts.isNotEmpty() && archiveCerts.isNotEmpty() && installedCerts.intersect(archiveCerts).isEmpty()) {
            return "APK signing certificate does not match installed Musify signature"
        }
        return null
    }

    private fun getPackageCertDigests(pkgInfo: android.content.pm.PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.signingInfo?.let { info ->
                if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures
        } ?: return emptySet()

        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(16 * 1024)
            var n: Int
            while (input.read(buf).also { n = it } != -1) {
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun triggerApkInstaller(apkFile: File) {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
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
    }
}
