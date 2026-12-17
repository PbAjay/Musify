package com.ajayrajesh.musify.data

import android.util.LruCache
import com.ajayrajesh.musify.model.LyricLine
import com.ajayrajesh.musify.model.LyricsData
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class LyricsRepository {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    // Bounded, synchronized memory cache (never grows unbounded during long sessions)
    private val cacheLock = Any()
    private val cache = LruCache<String, LyricsData>(80)
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<LyricsData?>>()

    suspend fun fetchLyrics(
        trackName: String,
        artistName: String,
        durationSec: Long
    ): LyricsData? = withContext(Dispatchers.IO) {
        val cleanTrack = trackName
            .replace(Regex("\\(feat\\..*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\(From.*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\(.*?\\)|\\[.*?]"), "")
            .trim()
            .ifBlank { trackName.trim() }
        val cleanArtist = artistName.substringBefore(",").substringBefore("&").trim()
        val key = "${cleanTrack.lowercase()}_${cleanArtist.lowercase()}_${durationSec / 5L}"

        synchronized(cacheLock) { cache.get(key) }?.let { return@withContext it }

        // Deduplicate simultaneous requests for the exact same track
        val existing = inFlight[key]
        if (existing != null) return@withContext existing.await()

        val deferred = CompletableDeferred<LyricsData?>()
        val race = inFlight.putIfAbsent(key, deferred)
        if (race != null) return@withContext race.await()

        try {
            val result = resolveVerifiedLyrics(cleanTrack, cleanArtist, durationSec)
            if (result != null) {
                synchronized(cacheLock) { cache.put(key, result) }
            }
            deferred.complete(result)
            result
        } catch (_: Exception) {
            deferred.complete(null)
            null
        } finally {
            inFlight.remove(key, deferred)
        }
    }

    private fun resolveVerifiedLyrics(
        cleanTrack: String,
        cleanArtist: String,
        durationSec: Long
    ): LyricsData? {
        // 1. Exact endpoint /api/get when artist is known
        if (cleanArtist.isNotBlank() && !cleanArtist.equals("Unknown Artist", ignoreCase = true) && !cleanArtist.equals("Musify Artist", ignoreCase = true)) {
            val exact = queryGetEndpoint(cleanTrack, cleanArtist, durationSec)
            if (exact != null) return exact
        }

        // 2. Confidence-ranked fuzzy search (strictly verifies title + artist + duration!)
        val queryWithArtist = if (cleanArtist.isNotBlank() && !cleanArtist.equals("Unknown Artist", ignoreCase = true)) {
            "$cleanTrack $cleanArtist"
        } else {
            cleanTrack
        }
        return queryRankedSearchEndpoint(queryWithArtist, cleanTrack, cleanArtist, durationSec)
            ?: if (queryWithArtist != cleanTrack) {
                queryRankedSearchEndpoint(cleanTrack, cleanTrack, cleanArtist, durationSec)
            } else null
    }

    private fun queryGetEndpoint(track: String, artist: String, durationSec: Long): LyricsData? {
        return try {
            val t = URLEncoder.encode(track, "UTF-8")
            val a = URLEncoder.encode(artist, "UTF-8")
            val durParam = if (durationSec > 0) "&duration=$durationSec" else ""
            val url = "https://lrclib.net/api/get?track_name=$t&artist_name=$a$durParam"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Musify/1.5.8 (Personal Android Player by Ajay Rajesh)")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val obj = JsonParser.parseString(body).asJsonObject
                // Verify duration sanity so wrong-version remixes aren't returned
                val recDur = obj.get("duration")?.takeIf { !it.isJsonNull }?.asDouble?.toLong() ?: 0L
                if (durationSec > 0L && recDur > 0L && abs(recDur - durationSec) > 18L) {
                    return null
                }
                parseRecord(obj)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun queryRankedSearchEndpoint(
        query: String,
        expectedTrack: String,
        expectedArtist: String,
        expectedDurationSec: Long
    ): LyricsData? {
        return try {
            val q = URLEncoder.encode(query, "UTF-8")
            val url = "https://lrclib.net/api/search?q=$q"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Musify/1.5.8 (Personal Android Player by Ajay Rajesh)")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val arr = JsonParser.parseString(body).asJsonArray
                if (arr.size() == 0) return null

                val expTitleNorm = YouTubeMetadataNormalizer.canonicalizePhonetic(expectedTrack)
                val expArtistNorm = YouTubeMetadataNormalizer.canonicalizePhonetic(expectedArtist)
                val expTitleTokens = expTitleNorm.split(" ").filter { it.length >= 2 }
                val expArtistTokens = expArtistNorm.split(" ").filter { it.length >= 2 }

                var bestObj: JsonObject? = null
                var bestScore = -1.0

                for (el in arr) {
                    val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val candTitle = obj.get("trackName")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    val candArtist = obj.get("artistName")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    val candDur = obj.get("duration")?.takeIf { !it.isJsonNull }?.asDouble?.toLong() ?: 0L
                    val hasSynced = !obj.get("syncedLyrics").isJsonNull && obj.get("syncedLyrics").asString.isNotBlank()
                    val hasPlain = !obj.get("plainLyrics").isJsonNull && obj.get("plainLyrics").asString.isNotBlank()
                    if (!hasSynced && !hasPlain) continue

                    val cTitleNorm = YouTubeMetadataNormalizer.canonicalizePhonetic(candTitle)
                    val cArtistNorm = YouTubeMetadataNormalizer.canonicalizePhonetic(candArtist)

                    // 1. Title similarity (mandatory)
                    val titleScore = when {
                        cTitleNorm == expTitleNorm -> 50.0
                        cTitleNorm.contains(expTitleNorm) || expTitleNorm.contains(cTitleNorm) -> 36.0
                        expTitleTokens.isNotEmpty() -> {
                            val overlap = expTitleTokens.count { cTitleNorm.contains(it) }.toDouble() / expTitleTokens.size
                            overlap * 34.0
                        }
                        else -> 0.0
                    }
                    if (titleScore < 20.0) continue

                    // 2. Artist similarity (heavily weighted to prevent wrong-artist homonyms)
                    val artistScore = if (expArtistNorm.isBlank() || expArtistNorm.contains("unknown")) {
                        10.0
                    } else when {
                        cArtistNorm == expArtistNorm -> 40.0
                        cArtistNorm.contains(expArtistNorm) || expArtistNorm.contains(cArtistNorm) -> 30.0
                        expArtistTokens.isNotEmpty() -> {
                            val overlap = expArtistTokens.count { cArtistNorm.contains(it) }.toDouble() / expArtistTokens.size
                            overlap * 28.0
                        }
                        else -> 0.0
                    }

                    // 3. Duration match (crucial to avoid remix / live / slowed mismatch)
                    val durPenalty = if (expectedDurationSec > 0L && candDur > 0L) {
                        val diff = abs(candDur - expectedDurationSec)
                        when {
                            diff <= 3L -> 16.0
                            diff <= 8L -> 8.0
                            diff <= 15L -> 0.0
                            else -> -45.0
                        }
                    } else 0.0

                    val syncedBonus = if (hasSynced) 8.0 else 0.0
                    val total = titleScore + artistScore + durPenalty + syncedBonus

                    if (total > bestScore) {
                        bestScore = total
                        bestObj = obj
                    }
                }

                // Require high confidence (>= 58) so wrong-song lyrics are NEVER shown!
                if (bestObj == null || bestScore < 58.0) return null
                parseRecord(bestObj)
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
