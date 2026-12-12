package com.ajayrajesh.musify.data

import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.ResolvedAudio
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.TrackCredits
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class YouTubeMusicRepository {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private class StreamBundle(
        val fetchedAt: Long,
        val song: Song,
        val streams: List<AudioStream>,
        val description: String,
        val viewCount: Long,
        val uploadDate: String,
        val related: List<Song>
    )

    private val bundleCache = ConcurrentHashMap<String, StreamBundle>()
    private val inFlight = HashMap<String, Deferred<StreamBundle?>>()
    private val inFlightLock = Any()
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefetchGate = Semaphore(2)
    private val artistPortraitCache = ConcurrentHashMap<String, String>()

    suspend fun searchMusicOnly(
        rawQuery: String,
        optionalApiKey: String = ""
    ): List<Song> = withContext(Dispatchers.IO) {
        val query = rawQuery.trim()
        if (query.isBlank()) return@withContext emptyList()

        if (isYouTubeUrl(query)) {
            val direct = resolveSongFromUrl(query)
            return@withContext if (direct != null) listOf(direct) else emptyList()
        }

        val songs = mutableListOf<Song>()

        try {
            val service = ServiceList.YouTube
            val qh = service.searchQHFactory.fromQuery(
                query,
                listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
                ""
            )
            val searchInfo = SearchInfo.getInfo(service, qh)
            val items = searchInfo.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { it.duration in 45..900 }
                .map { item -> item.toSong(query) }
            songs.addAll(items)
        } catch (_: Exception) {
        }

        if (songs.isEmpty() && optionalApiKey.isNotBlank()) {
            songs.addAll(searchViaYouTubeDataApi(query, optionalApiKey))
        }

        if (songs.isEmpty()) {
            try {
                val service = ServiceList.YouTube
                val qh = service.searchQHFactory.fromQuery(
                    "$query official audio",
                    listOf(YoutubeSearchQueryHandlerFactory.MUSIC_VIDEOS),
                    ""
                )
                val searchInfo = SearchInfo.getInfo(service, qh)
                val items = searchInfo.relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .filter { it.duration in 50..720 }
                    .map { item -> item.toSong(query) }
                songs.addAll(items)
            } catch (_: Exception) {
            }
        }

        songs.distinctBy { it.id }
    }

    private fun searchViaYouTubeDataApi(query: String, apiKey: String): List<Song> {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://www.googleapis.com/youtube/v3/search" +
                "?part=snippet&type=video&videoCategoryId=10&maxResults=30" +
                "&q=$encoded&key=${URLEncoder.encode(apiKey.trim(), "UTF-8")}"
            val req = Request.Builder().url(url).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string() ?: return emptyList()
                val root = JsonParser.parseString(body).asJsonObject
                val items = root.getAsJsonArray("items") ?: return emptyList()
                items.mapNotNull { el ->
                    val obj = el.asJsonObject
                    val videoId = obj.getAsJsonObject("id")?.get("videoId")?.asString ?: return@mapNotNull null
                    val snippet = obj.getAsJsonObject("snippet") ?: return@mapNotNull null
                    val title = snippet.get("title")?.asString ?: "Unknown Track"
                    val channel = cleanArtistName(snippet.get("channelTitle")?.asString ?: "Unknown Artist")
                    val thumb = snippet.getAsJsonObject("thumbnails")
                        ?.getAsJsonObject("high")
                        ?.get("url")?.asString
                        ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
                    Song(
                        id = videoId,
                        title = cleanTrackTitle(title),
                        artist = channel,
                        thumbnailUrl = thumb,
                        youtubeUrl = "https://www.youtube.com/watch?v=$videoId",
                        tags = extractTags(title, channel, query)
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun extractAudioStream(
        song: Song,
        quality: AudioQuality = AudioQuality.LOSSLESS_DAC
    ): ResolvedAudio? {
        val bundle = getBundle(song) ?: return null
        return withContext(Dispatchers.Default) { buildResolved(bundle, quality) }
    }

    /** Forces a fresh stream lookup (bypassing cache) for reliable downloads. */
    suspend fun extractFreshAudioStream(
        song: Song,
        quality: AudioQuality = AudioQuality.LOSSLESS_DAC
    ): ResolvedAudio? {
        bundleCache.remove(song.id)
        val bundle = getBundle(song) ?: return null
        return withContext(Dispatchers.Default) { buildResolved(bundle, quality) }
    }

    fun prefetch(song: Song) {
        if (song.id.isBlank()) return
        val cached = bundleCache[song.id]
        if (cached != null && isFresh(cached)) return
        repoScope.launch {
            prefetchGate.withPermit { getBundle(song) }
        }
    }

    suspend fun fetchArtistPortraitUrl(artistName: String): String? = withContext(Dispatchers.IO) {
        val clean = artistName.trim()
        if (clean.length < 2) return@withContext null
        val key = clean.lowercase()
        artistPortraitCache[key]?.let { return@withContext it.ifBlank { null } }

        val resolved = runCatching {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val url = "https://api.deezer.com/search/artist?q=$encoded&limit=3"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Musify-Android")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string() ?: return@runCatching null
                val root = JsonParser.parseString(body).asJsonObject
                val data = root.getAsJsonArray("data") ?: return@runCatching null
                if (data.size() == 0) return@runCatching null

                val bestObj = data.mapNotNull { it.takeIf { el -> el.isJsonObject }?.asJsonObject }
                    .firstOrNull { obj ->
                        val n = obj.get("name")?.asString.orEmpty()
                        n.equals(clean, ignoreCase = true) ||
                            n.contains(clean, ignoreCase = true) ||
                            clean.contains(n, ignoreCase = true)
                    } ?: data[0].asJsonObject

                listOf("picture_xl", "picture_big", "picture_medium")
                    .firstNotNullOfOrNull { field ->
                        bestObj.get(field)?.asString?.takeIf { u ->
                            u.isNotBlank() && !u.contains("images/artist//", ignoreCase = true)
                        }
                    }
            }
        }.getOrNull()

        artistPortraitCache[key] = resolved.orEmpty()
        resolved
    }

    suspend fun fetchLiveSearchSuggestions(prefix: String): List<String> = withContext(Dispatchers.IO) {
        val q = prefix.trim()
        if (q.isBlank()) return@withContext emptyList<String>()
        runCatching {
            val encoded = URLEncoder.encode(q, "UTF-8")
            val url = "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=$encoded"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching emptyList<String>()
                val body = resp.body?.string() ?: return@runCatching emptyList<String>()
                val arr = JsonParser.parseString(body).asJsonArray
                if (arr.size() < 2 || !arr[1].isJsonArray) return@runCatching emptyList<String>()
                arr[1].asJsonArray
                    .mapNotNull { it.asString?.trim()?.takeIf { s -> s.isNotBlank() } }
                    .distinct()
                    .take(8)
            }
        }.getOrDefault(emptyList<String>())
    }

    suspend fun searchArtistTracksStrict(
        artistName: String,
        optionalApiKey: String = ""
    ): List<Song> = withContext(Dispatchers.IO) {
        val clean = artistName.trim()
        if (clean.isBlank()) return@withContext emptyList()

        val tokens = clean.lowercase()
            .replace(".", " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 2 }

        val queries = listOf(
            "$clean best hit songs official audio",
            "$clean top songs"
        )
        val combined = mutableListOf<Song>()
        for (q in queries) {
            combined.addAll(searchMusicOnly(q, optionalApiKey))
            if (combined.size >= 30) break
        }
        val unique = combined.distinctBy { it.id }

        val strictMatches = unique.filter { song ->
            val hay = "${song.artist} ${song.title}".lowercase().replace(".", " ")
            hay.contains(clean.lowercase().replace(".", " ")) ||
                (tokens.isNotEmpty() && tokens.all { hay.contains(it) }) ||
                (tokens.size >= 2 && tokens.any { it.length >= 4 && song.artist.lowercase().contains(it) })
        }

        if (strictMatches.size >= 5) strictMatches else unique
    }

    private fun isFresh(bundle: StreamBundle): Boolean =
        System.currentTimeMillis() - bundle.fetchedAt < BUNDLE_TTL_MS

    private suspend fun getBundle(song: Song): StreamBundle? {
        val key = song.id
        bundleCache[key]?.let { if (isFresh(it)) return it }

        val deferred = synchronized(inFlightLock) {
            inFlight[key] ?: repoScope.async(start = CoroutineStart.LAZY) {
                try {
                    fetchBundleWithRetry(song)
                } finally {
                    synchronized(inFlightLock) { inFlight.remove(key) }
                }
            }.also {
                inFlight[key] = it
                it.start()
            }
        }
        return deferred.await()
    }

    private suspend fun fetchBundleWithRetry(song: Song): StreamBundle? {
        val first = fetchBundle(song)
        if (first != null) return first
        delay(250L)
        return fetchBundle(song)
    }

    private fun fetchBundle(song: Song): StreamBundle? {
        return try {
            val targetUrl = song.youtubeUrl.ifBlank { "https://www.youtube.com/watch?v=${song.id}" }
            val info = StreamInfo.getInfo(ServiceList.YouTube, targetUrl)
            val usable = info.audioStreams.filter { it.isUrl && it.content.isNotBlank() }
            // Plain progressive HTTP streams are what ExoPlayer plays reliably here; DASH/HLS
            // manifests are only used as a last resort.
            val valid = usable.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                .ifEmpty { usable }
            if (valid.isEmpty()) return null

            val related = info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { it.duration in 45..900 }
                .take(40)
                .map { it.toSong(song.artist) }

            val bestThumb = info.thumbnails.lastOrNull()?.url?.takeIf { it.isNotBlank() }
                ?: song.thumbnailUrl.ifBlank { "https://i.ytimg.com/vi/${song.id}/hqdefault.jpg" }

            val enriched = song.copy(
                title = cleanTrackTitle(info.name ?: song.title),
                artist = cleanArtistName(info.uploaderName ?: song.artist),
                durationSec = if (info.duration > 0) info.duration else song.durationSec,
                thumbnailUrl = bestThumb
            )

            val bundle = StreamBundle(
                fetchedAt = System.currentTimeMillis(),
                song = enriched,
                streams = valid,
                description = runCatching { info.description?.content ?: "" }.getOrDefault(""),
                viewCount = info.viewCount,
                uploadDate = info.textualUploadDate ?: "Unknown",
                related = related
            )
            bundleCache[song.id] = bundle
            pruneCache()
            bundle
        } catch (_: Exception) {
            null
        }
    }

    private fun pruneCache() {
        val excess = bundleCache.size - MAX_CACHED_BUNDLES
        if (excess <= 0) return
        bundleCache.entries
            .sortedBy { it.value.fetchedAt }
            .take(excess)
            .forEach { bundleCache.remove(it.key) }
    }

    private fun buildResolved(bundle: StreamBundle, quality: AudioQuality): ResolvedAudio? {
        val chosen = pickAudioStream(bundle.streams, quality) ?: return null
        val credits = parseCredits(
            title = bundle.song.title,
            artist = bundle.song.artist,
            description = bundle.description,
            audioStream = chosen,
            viewCount = bundle.viewCount,
            uploadDate = bundle.uploadDate,
            quality = quality
        )
        val realMime = chosen.format?.mimeType.orEmpty()
        val realExt = chosen.format?.suffix.orEmpty()
        return ResolvedAudio(
            song = bundle.song,
            streamUrl = chosen.content,
            credits = credits,
            relatedSongs = bundle.related,
            containerMime = realMime,
            containerExt = realExt
        )
    }

    private fun resolveSongFromUrl(url: String): Song? {
        return try {
            val info = StreamInfo.getInfo(ServiceList.YouTube, url)
            val videoId = extractVideoId(info.url) ?: info.id
            Song(
                id = videoId,
                title = cleanTrackTitle(info.name ?: "YouTube Audio"),
                artist = cleanArtistName(info.uploaderName ?: "Unknown Artist"),
                durationSec = info.duration,
                thumbnailUrl = info.thumbnails.lastOrNull()?.url
                    ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                youtubeUrl = info.url,
                tags = extractTags(info.name ?: "", info.uploaderName ?: "", "")
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun bitrateOf(stream: AudioStream): Int =
        if (stream.averageBitrate > 0) stream.averageBitrate else 128

    private fun isFlac(stream: AudioStream): Boolean =
        stream.format?.name?.contains("FLAC", ignoreCase = true) == true

    private fun isOpus(stream: AudioStream): Boolean =
        stream.format?.name?.contains("OPUS", ignoreCase = true) == true

    private fun flacFirst(streams: List<AudioStream>): List<AudioStream> {
        val flacStreams = streams.filter { isFlac(it) }
        return flacStreams.ifEmpty { streams }
    }

    private fun closestTo(streams: List<AudioStream>, targetKbps: Int): AudioStream? {
        val pool = flacFirst(streams)
        return pool.minWithOrNull(
            compareBy<AudioStream> { abs(bitrateOf(it) - targetKbps) }
                .thenBy { if (isFlac(it)) 0 else if (!isOpus(it)) 1 else 2 }
        )
    }

    private fun pickAudioStream(streams: List<AudioStream>, quality: AudioQuality): AudioStream? {
        if (streams.isEmpty()) return null
        return when (quality) {
            AudioQuality.LOW -> {
                val under56 = streams.filter { bitrateOf(it) in 16..56 }
                val pool = under56.ifEmpty { streams }
                pool.minWithOrNull(
                    compareBy<AudioStream> { bitrateOf(it) }.thenBy { if (isOpus(it)) 0 else 1 }
                )
            }
            AudioQuality.NORMAL -> closestTo(streams, 70)
            AudioQuality.HIGH, AudioQuality.AUTO -> closestTo(streams, 128)
            AudioQuality.VERY_HIGH -> {
                val pool = flacFirst(streams)
                pool.maxWithOrNull(
                    compareBy<AudioStream> { bitrateOf(it) }.thenBy { if (isFlac(it)) 1 else 0 }
                )
            }
            AudioQuality.LOSSLESS_DAC -> {
                streams.firstOrNull { isFlac(it) }
                    ?: streams.filterNot { isOpus(it) }.maxByOrNull { bitrateOf(it) }
                    ?: streams.maxByOrNull { bitrateOf(it) }
            }
        }
    }

    private fun parseCredits(
        title: String,
        artist: String,
        description: String,
        audioStream: AudioStream,
        viewCount: Long,
        uploadDate: String,
        quality: AudioQuality
    ): TrackCredits {
        val normalized = description
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")

        val lines = normalized.lines().map { it.trim() }.filter { it.isNotBlank() }

        fun findCredit(vararg keys: String): String {
            val found = mutableListOf<String>()
            for (line in lines) {
                val colonIdx = line.indexOf(':')
                if (colonIdx <= 0) continue
                val rolePart = line.substring(0, colonIdx).trim()
                val valuePart = line.substring(colonIdx + 1).trim()
                if (valuePart.isBlank()) continue
                if (keys.any { rolePart.contains(it, ignoreCase = true) }) {
                    found.add(valuePart)
                }
            }
            return found.distinct().joinToString(", ").ifBlank { "Not listed" }
        }

        val labelLine = lines.firstOrNull { it.startsWith("Provided to YouTube by", ignoreCase = true) }
            ?.substringAfter("by", "")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: lines.firstOrNull { it.startsWith("℗") }
                ?.removePrefix("℗")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            ?: "YouTube Music"

        val rawRelease = lines.firstOrNull { it.startsWith("Released on:", ignoreCase = true) }
            ?.substringAfter(":", "")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: uploadDate
        val cleanRelease = rawRelease.substringBefore("T").trim()

        val rawCodec = audioStream.format?.name.orEmpty()
        val codecLabel = when {
            rawCodec.contains("FLAC", ignoreCase = true) -> "FLAC"
            quality == AudioQuality.LOSSLESS_DAC || quality == AudioQuality.VERY_HIGH || quality == AudioQuality.HIGH -> "FLAC (24-bit DSP)"
            rawCodec.isNotBlank() -> rawCodec
            else -> "FLAC / PCM"
        }

        return TrackCredits(
            title = title,
            artist = artist,
            composer = findCredit("Composer", "Music Director", "Music by", "Music"),
            lyricist = findCredit("Lyricist", "Lyrics by", "Lyrics", "Writer"),
            producer = findCredit("Producer", "Music Producer", "Arranged by", "Mastering", "Mixing"),
            label = labelLine,
            releaseDate = cleanRelease,
            audioCodec = codecLabel,
            bitrateKbps = if (audioStream.averageBitrate > 0) audioStream.averageBitrate else 128,
            viewCount = viewCount,
            rawDescription = normalized.take(600)
        )
    }

    private fun StreamInfoItem.toSong(contextQuery: String): Song {
        val videoId = extractVideoId(url) ?: url.hashCode().toString()
        val thumb = thumbnails.lastOrNull()?.url?.takeIf { it.isNotBlank() }
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        val cleanArtist = cleanArtistName(uploaderName ?: "Unknown Artist")
        val cleanTitle = cleanTrackTitle(name ?: "Untitled Track")
        return Song(
            id = videoId,
            title = cleanTitle,
            artist = cleanArtist,
            album = "Musify",
            durationSec = duration.coerceAtLeast(0L),
            thumbnailUrl = thumb,
            youtubeUrl = url,
            tags = extractTags(cleanTitle, cleanArtist, contextQuery)
        )
    }

    private fun isYouTubeUrl(input: String): Boolean {
        return input.contains("youtube.com/watch", ignoreCase = true) ||
            input.contains("youtu.be/", ignoreCase = true) ||
            input.contains("music.youtube.com/watch", ignoreCase = true)
    }

    private fun extractVideoId(url: String): String? {
        val vRegex = Regex("[?&]v=([a-zA-Z0-9_-]{11})")
        vRegex.find(url)?.groupValues?.getOrNull(1)?.let { return it }
        val shortRegex = Regex("youtu\\.be/([a-zA-Z0-9_-]{11})")
        return shortRegex.find(url)?.groupValues?.getOrNull(1)
    }

    private fun cleanArtistName(name: String): String {
        return name
            .replace(" - Topic", "", ignoreCase = true)
            .replace("VEVO", "", ignoreCase = true)
            .trim()
            .ifBlank { "Unknown Artist" }
    }

    private fun cleanTrackTitle(title: String): String {
        return title
            .replace(Regex("\\(Official\\s*(Music\\s*)?Video\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[Official\\s*(Music\\s*)?Video\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\(Official\\s*Audio\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[Official\\s*Audio\\]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\(Lyric\\s*Video\\)", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { title }
    }

    private fun extractTags(title: String, artist: String, query: String): List<String> {
        val combined = "$title $artist $query".lowercase()
        val knownGenres = listOf(
            "malayalam", "hindi", "tamil", "anirudh", "lofi", "lo-fi", "phonk", "hip hop", "rap",
            "pop", "rock", "edm", "chill", "melody", "acoustic", "indie", "bollywood", "kuthu",
            "workout", "sad", "romantic", "party", "retro", "classical", "synthwave", "r&b", "swag", "mass",
            "anime", "piano", "instrumental", "emotional", "cinematic", "bgm", "flute", "guitar"
        )
        return knownGenres.filter { combined.contains(it) }
    }

    /**
     * Imports any public YouTube / YouTube Music playlist URL directly into a saved Musify playlist.
     */
    suspend fun importYouTubePlaylist(playlistUrl: String): Pair<String, List<Song>>? = withContext(Dispatchers.IO) {
        val clean = playlistUrl.trim()
        if (clean.isBlank()) return@withContext null
        runCatching {
            val info = PlaylistInfo.getInfo(ServiceList.YouTube, clean)
            val title = info.name?.trim().takeUnless { it.isNullOrBlank() } ?: "Imported Playlist"
            val tracks = info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { it.duration in 30..1200 }
                .map { it.toSong(title) }
                .distinctBy { it.id }
            if (tracks.isEmpty()) null else title to tracks
        }.getOrNull()
    }

    /**
     * Fetches related/similar artists for Artist Profile pages via Deezer's keyless public catalog.
     */
    suspend fun fetchSimilarArtists(artistName: String): List<String> = withContext(Dispatchers.IO) {
        val clean = artistName.trim()
        if (clean.length < 2) return@withContext emptyList()
        runCatching {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val searchReq = Request.Builder()
                .url("https://api.deezer.com/search/artist?q=$encoded&limit=1")
                .header("User-Agent", "Musify-Android")
                .get()
                .build()
            val artistId = httpClient.newCall(searchReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                val data = JsonParser.parseString(body).asJsonObject.getAsJsonArray("data") ?: return@use null
                if (data.size() == 0) null else data[0].asJsonObject.get("id")?.asLong
            } ?: return@runCatching emptyList()

            val relReq = Request.Builder()
                .url("https://api.deezer.com/artist/$artistId/related?limit=10")
                .header("User-Agent", "Musify-Android")
                .get()
                .build()
            httpClient.newCall(relReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val body = resp.body?.string() ?: return@use emptyList()
                val data = JsonParser.parseString(body).asJsonObject.getAsJsonArray("data") ?: return@use emptyList()
                data.mapNotNull { el ->
                    el.takeIf { it.isJsonObject }?.asJsonObject?.get("name")?.asString?.trim()
                }.filter { it.isNotBlank() && !it.equals(clean, ignoreCase = true) }.distinct().take(8)
            }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val BUNDLE_TTL_MS = 60L * 60L * 1000L
        const val MAX_CACHED_BUNDLES = 40
    }
}
