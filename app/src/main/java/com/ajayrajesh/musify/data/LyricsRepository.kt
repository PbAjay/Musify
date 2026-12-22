package com.ajayrajesh.musify.data

import android.util.LruCache
import com.ajayrajesh.musify.data.lyrics.LyricsLookupQuery
import com.ajayrajesh.musify.data.lyrics.LyricsProviderCandidate
import com.ajayrajesh.musify.data.lyrics.SyncedLyricsEngine
import com.ajayrajesh.musify.data.lyrics.SyncedLyricsProvider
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

/**
 * Musify v1.6.1 Synced-First Multi-Strategy Lyrics Repository.
 *
 * Wired directly to [SyncedLyricsEngine]:
 * - Never settles for plain-only lyrics if a subsequent phrasing or provider returns valid
 *   synced lyrics (`WORD_SYNCED > LINE_SYNCED > PLAIN`).
 * - Applies plausibility checks, `[offset:±ms]` header tag shifting, and out-of-range
 *   timestamp stripping against track duration.
 * - Strictly local bounded cache, bounded HTTP response reads, zero telemetry.
 */
class LyricsRepository {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    private val cacheLock = Any()
    private val cache = LruCache<String, LyricsData>(100)
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<LyricsData?>>()

    suspend fun fetchLyrics(
        trackName: String,
        artistName: String,
        durationSec: Long,
        albumName: String = ""
    ): LyricsData? = withContext(Dispatchers.IO) {
        val cleanTrack = SyncedLyricsEngine.simplifyTitleForLyrics(trackName)
            .ifBlank { trackName.trim() }
        val cleanArtist = artistName.substringBefore(",").substringBefore("&").trim()
        val key = "${cleanTrack.lowercase()}_${cleanArtist.lowercase()}_${durationSec / 5L}"

        synchronized(cacheLock) { cache.get(key) }?.let { return@withContext it }

        val existing = inFlight[key]
        if (existing != null) return@withContext existing.await()

        val deferred = CompletableDeferred<LyricsData?>()
        val race = inFlight.putIfAbsent(key, deferred)
        if (race != null) return@withContext race.await()

        try {
            val lookup = LyricsLookupQuery(
                trackId = key,
                title = trackName.trim(),
                artist = artistName.trim(),
                album = albumName.trim(),
                durationMs = (durationSec.coerceAtLeast(0L)) * 1_000L
            )
            val result = resolveSyncedFirstLyrics(lookup, cleanTrack, cleanArtist, durationSec)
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

    private suspend fun resolveSyncedFirstLyrics(
        lookup: LyricsLookupQuery,
        cleanTrack: String,
        cleanArtist: String,
        durationSec: Long
    ): LyricsData? {
        val phrasings = SyncedLyricsEngine.buildQueryPhrasings(lookup)
        val providers = mutableListOf<SyncedLyricsProvider>()

        for (p in phrasings.take(2)) {
            if (p.artist.isNotBlank() &&
                !p.artist.equals("Unknown Artist", ignoreCase = true) &&
                !p.artist.equals("Musify Artist", ignoreCase = true)
            ) {
                providers.add(SyncedLyricsProvider {
                    queryGetCandidate(p.title, p.artist, p.album, durationSec)
                })
            }
        }

        val queryWithArtist = if (cleanArtist.isNotBlank() && !cleanArtist.equals("Unknown Artist", ignoreCase = true)) {
            "$cleanTrack $cleanArtist"
        } else {
            cleanTrack
        }
        providers.add(SyncedLyricsProvider {
            queryRankedSearchCandidate(queryWithArtist, cleanTrack, cleanArtist, durationSec)
        })

        if (queryWithArtist != cleanTrack && cleanTrack.length >= 3) {
            providers.add(SyncedLyricsProvider {
                queryRankedSearchCandidate(cleanTrack, cleanTrack, cleanArtist, durationSec)
            })
        }

        val resolved = SyncedLyricsEngine.fetchSyncedFirst(lookup, providers)
        return resolved?.lyricsData
    }

    private fun queryGetCandidate(
        track: String,
        artist: String,
        album: String,
        durationSec: Long
    ): LyricsProviderCandidate? {
        return try {
            val t = URLEncoder.encode(track, "UTF-8")
            val a = URLEncoder.encode(artist, "UTF-8")
            val albParam = if (album.isNotBlank()) "&album_name=${URLEncoder.encode(album, "UTF-8")}" else ""
            val durParam = if (durationSec > 0L) "&duration=$durationSec" else ""
            val url = "https://lrclib.net/api/get?track_name=$t&artist_name=$a$albParam$durParam"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string()?.takeIf { it.length <= MAX_RESPONSE_CHARS } ?: return null
                val obj = JsonParser.parseString(body).asJsonObject
                val recDur = obj.get("duration")?.takeIf { !it.isJsonNull }?.asDouble?.toLong() ?: 0L
                if (durationSec > 0L && recDur > 0L && abs(recDur - durationSec) > 18L) {
                    return null
                }
                toCandidate(obj, "LRCLIB Exact")
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun queryRankedSearchCandidate(
        query: String,
        expectedTrack: String,
        expectedArtist: String,
        expectedDurationSec: Long
    ): LyricsProviderCandidate? {
        return try {
            val q = URLEncoder.encode(query, "UTF-8")
            val url = "https://lrclib.net/api/search?q=$q"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string()?.takeIf { it.length <= MAX_RESPONSE_CHARS } ?: return null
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
                    val hasSynced = obj.get("syncedLyrics")?.takeIf { !it.isJsonNull }?.asString?.isNotBlank() == true
                    val hasPlain = obj.get("plainLyrics")?.takeIf { !it.isJsonNull }?.asString?.isNotBlank() == true
                    if (!hasSynced && !hasPlain) continue

                    val cTitleNorm = YouTubeMetadataNormalizer.canonicalizePhonetic(candTitle)
                    val cArtistNorm = YouTubeMetadataNormalizer.canonicalizePhonetic(candArtist)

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

                    val durPenalty = if (expectedDurationSec > 0L && candDur > 0L) {
                        val diff = abs(candDur - expectedDurationSec)
                        when {
                            diff <= 3L -> 16.0
                            diff <= 8L -> 8.0
                            diff <= 15L -> 0.0
                            else -> -45.0
                        }
                    } else 0.0

                    val syncedBonus = if (hasSynced) 18.0 else 0.0
                    val total = titleScore + artistScore + durPenalty + syncedBonus

                    if (total > bestScore) {
                        bestScore = total
                        bestObj = obj
                    }
                }

                if (bestObj == null || bestScore < 58.0) return null
                toCandidate(bestObj, "LRCLIB")
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun toCandidate(obj: JsonObject, providerName: String): LyricsProviderCandidate? {
        val instrumental = obj.get("instrumental")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
        val syncedRaw = obj.get("syncedLyrics")?.takeIf { !it.isJsonNull }?.asString ?: ""
        val plainRaw = obj.get("plainLyrics")?.takeIf { !it.isJsonNull }?.asString ?: ""
        if (!instrumental && syncedRaw.isBlank() && plainRaw.isBlank()) return null
        return LyricsProviderCandidate(
            providerName = providerName,
            syncedLrc = syncedRaw,
            plainLyrics = plainRaw,
            isInstrumental = instrumental
        )
    }

    companion object {
        private const val USER_AGENT = "Musify/1.6.1 (Personal Android Player by Ajay Rajesh)"
        private const val MAX_RESPONSE_CHARS = 512 * 1024
    }
}
