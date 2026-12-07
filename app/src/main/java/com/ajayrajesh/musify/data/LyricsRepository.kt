package com.ajayrajesh.musify.data

import com.ajayrajesh.musify.model.LyricLine
import com.ajayrajesh.musify.model.LyricsData
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class LyricsRepository {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val cache = mutableMapOf<String, LyricsData>()

    suspend fun fetchLyrics(
        trackName: String,
        artistName: String,
        durationSec: Long
    ): LyricsData? = withContext(Dispatchers.IO) {
        val key = "${trackName.lowercase()}_${artistName.lowercase()}"
        cache[key]?.let { return@withContext it }

        val cleanTrack = trackName
            .replace(Regex("\\(feat\\..*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\(.*?\\)"), "")
            .trim()
        val cleanArtist = artistName.substringBefore(",").substringBefore("&").trim()

        // 1. Exact match via LRCLIB /api/get
        val exact = queryGetEndpoint(cleanTrack, cleanArtist, durationSec)
        if (exact != null) {
            cache[key] = exact
            return@withContext exact
        }

        // 2. Fallback fuzzy search via LRCLIB /api/search
        val searched = querySearchEndpoint("$cleanTrack $cleanArtist")
            ?: querySearchEndpoint(cleanTrack)
        if (searched != null) {
            cache[key] = searched
        }
        searched
    }

    private fun queryGetEndpoint(track: String, artist: String, durationSec: Long): LyricsData? {
        return try {
            val t = URLEncoder.encode(track, "UTF-8")
            val a = URLEncoder.encode(artist, "UTF-8")
            val durParam = if (durationSec > 0) "&duration=$durationSec" else ""
            val url = "https://lrclib.net/api/get?track_name=$t&artist_name=$a$durParam"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Musify/1.0 (Personal Android Player by Ajay Rajesh)")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                parseRecord(JsonParser.parseString(body).asJsonObject)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun querySearchEndpoint(query: String): LyricsData? {
        return try {
            val q = URLEncoder.encode(query, "UTF-8")
            val url = "https://lrclib.net/api/search?q=$q"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Musify/1.0 (Personal Android Player by Ajay Rajesh)")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val arr = JsonParser.parseString(body).asJsonArray
                if (arr.size() == 0) return null
                // Prefer a record with syncedLyrics if available
                val best = arr.map { it.asJsonObject }
                    .firstOrNull { !it.get("syncedLyrics").isJsonNull && it.get("syncedLyrics").asString.isNotBlank() }
                    ?: arr[0].asJsonObject
                parseRecord(best)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseRecord(obj: JsonObject): LyricsData? {
        val instrumental = obj.get("instrumental")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
        val syncedRaw = obj.get("syncedLyrics")?.takeIf { !it.isJsonNull }?.asString ?: ""
        val plainRaw = obj.get("plainLyrics")?.takeIf { !it.isJsonNull }?.asString ?: ""

        if (!instrumental && syncedRaw.isBlank() && plainRaw.isBlank()) return null

        val syncedLines = parseLrc(syncedRaw)
        return LyricsData(
            syncedLines = syncedLines,
            plainLyrics = plainRaw.ifBlank { syncedLines.joinToString("\n") { it.text } },
            isInstrumental = instrumental,
            source = "LRCLIB"
        )
    }

    private fun parseLrc(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val regex = Regex("\\[(\\d{2}):(\\d{2})\\.(\\d{2,3})]\\s*(.*)")
        val result = mutableListOf<LyricLine>()
        for (line in raw.lines()) {
            val match = regex.find(line.trim()) ?: continue
            val min = match.groupValues[1].toLongOrNull() ?: 0L
            val sec = match.groupValues[2].toLongOrNull() ?: 0L
            val fracStr = match.groupValues[3]
            val millis = if (fracStr.length == 2) (fracStr.toLongOrNull() ?: 0L) * 10L
            else (fracStr.toLongOrNull() ?: 0L)
            val text = match.groupValues[4].trim()
            if (text.isNotEmpty()) {
                result.add(LyricLine(min * 60_000L + sec * 1_000L + millis, text))
            }
        }
        return result.sortedBy { it.timeMs }
    }
}
