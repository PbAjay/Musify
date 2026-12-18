package com.ajayrajesh.musify.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.ajayrajesh.musify.BuildConfig
import com.ajayrajesh.musify.model.UpdateInfo
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Lightweight GitHub Release version checker.
 * Opens the official GitHub release page in the system browser when the user chooses to update.
 */
class AppUpdater(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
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
                val htmlUrl = json.get("html_url")?.asString?.takeIf { it.startsWith("https://") }
                    ?: "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
                val rawBody = json.get("body")?.asString?.trim().orEmpty()

                val assets = json.getAsJsonArray("assets")
                var apkSizeBytes = 0L
                if (assets != null) {
                    for (el in assets) {
                        val asset = el.asJsonObject
                        val name = asset.get("name")?.asString ?: ""
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkSizeBytes = asset.get("size")?.asLong ?: 0L
                            break
                        }
                    }
                }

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
                    "• Audio engine & stability improvements"
                }

                UpdateInfo(
                    versionName = remoteVersionName,
                    versionCode = remoteBuildCode,
                    title = releaseName,
                    changelog = changelog,
                    apkUrl = htmlUrl,
                    sizeBytes = apkSizeBytes
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    fun openReleasePageInBrowser(releaseUrl: String): Result<Unit> {
        return runCatching {
            val safeUrl = if (releaseUrl.startsWith("https://github.com/$GITHUB_OWNER/$GITHUB_REPO")) {
                releaseUrl
            } else {
                "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
            }
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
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
