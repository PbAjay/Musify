package com.ajayrajesh.musify.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.ajayrajesh.musify.BuildConfig
import com.ajayrajesh.musify.model.UpdateInfo
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class AppUpdater(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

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

                for (el in assets) {
                    val asset = el.asJsonObject
                    val name = asset.get("name")?.asString ?: ""
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkDownloadUrl = asset.get("browser_download_url")?.asString ?: ""
                        apkSizeBytes = asset.get("size")?.asLong ?: 0L
                        break
                    }
                }

                if (apkDownloadUrl.isBlank()) return@withContext null

                // Fallback HEAD check if GitHub asset JSON omitted size
                if (apkSizeBytes <= 0L) {
                    apkSizeBytes = fetchExactContentLength(apkDownloadUrl)
                }

                val remoteVersionName = tagName.removePrefix("v").removePrefix("V").substringBefore("+").trim()
                val remoteBuildCode = tagName.substringAfter("+", "")
                    .toIntOrNull()
                    ?: parseVersionCodeFromName(remoteVersionName)

                val currentCode = BuildConfig.VERSION_CODE
                val currentName = BuildConfig.VERSION_NAME

                val isNewer = remoteBuildCode > currentCode ||
                    compareSemanticVersions(remoteVersionName, currentName) > 0

                if (!isNewer) return@withContext null

                val changelog = rawBody.ifBlank {
                    "• Endless AI queue & live taste mixes\n• True ~1 MB Data Saver streaming\n• Accurate listening stats & new user taste setup"
                }

                UpdateInfo(
                    versionName = remoteVersionName,
                    versionCode = remoteBuildCode,
                    title = releaseName,
                    changelog = changelog,
                    apkUrl = apkDownloadUrl,
                    sizeBytes = apkSizeBytes
                )
            }
        } catch (_: Exception) {
            null
        }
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
        try {
            val updatesDir = File(context.cacheDir, "updates").apply {
                if (exists()) listFiles()?.forEach { it.delete() }
                mkdirs()
            }
            val targetApk = File(updatesDir, "Musify-update.apk")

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
                val totalBytes = body.contentLength()
                var downloadedBytes = 0L

                body.byteStream().use { input ->
                    FileOutputStream(targetApk).use { output ->
                        val buffer = ByteArray(8 * 1024)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            if (totalBytes > 0) {
                                onProgress((downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                        output.flush()
                    }
                }
            }

            withContext(Dispatchers.Main) {
                triggerApkInstaller(targetApk)
            }
            Result.success(targetApk)
        } catch (e: Exception) {
            Result.failure(e)
        }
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
