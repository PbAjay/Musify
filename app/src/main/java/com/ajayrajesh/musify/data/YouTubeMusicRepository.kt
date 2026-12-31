package com.ajayrajesh.musify.data

import android.util.Log
import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.ResolvedAudio
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.TrackCredits
import com.ajayrajesh.musify.model.upgradeArtworkUrl
import com.ajayrajesh.musify.security.MusifyStreamHeaderRegistry
import com.google.gson.JsonArray
import com.google.gson.JsonObject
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class YouTubeMusicRepository {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    /** Short-fuse client used only for stream health probes so a dead candidate can't stall start-up. */
    private val probeClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    /** Bounded probe pool: at most 6 concurrent probes (+12 queued); overflow is rejected and treated as "unknown". */
    private val probeExecutor: java.util.concurrent.ExecutorService =
        java.util.concurrent.ThreadPoolExecutor(
            6, 6, 20L, TimeUnit.SECONDS,
            java.util.concurrent.LinkedBlockingQueue<Runnable>(12),
            { r -> Thread(r, "musify-stream-probe").apply { isDaemon = true } },
            // Reject (never run on the caller): at most 6 probes execute concurrently, ever.
            java.util.concurrent.ThreadPoolExecutor.AbortPolicy()
        ).apply { allowCoreThreadTimeOut(true) }

    private data class CandidateStream(
        val url: String,
        val bitrateKbps: Int,
        val codecName: String,
        val mimeType: String,
        val ext: String,
        val isProgressive: Boolean = true,
        val userAgent: String = MusifyStreamHeaderRegistry.DEFAULT_USER_AGENT
    )

    private class StreamBundle(
        val fetchedAt: Long,
        val song: Song,
        val streams: List<CandidateStream>,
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

    @Volatile
    private var clientHealthStore: StreamClientHealthStore? = null

    @Volatile
    private var verifiedPinStore: VerifiedStreamPinStore? = null

    /** Attaches Phase 1/3 persistent reliability & verified-stream-pin stores cleanly. */
    fun attachReliabilityStores(
        healthStore: StreamClientHealthStore?,
        pinStore: VerifiedStreamPinStore? = null
    ) {
        clientHealthStore = healthStore
        verifiedPinStore = pinStore
    }

    /** Clears cached stream URLs cleanly when network scope changes (e.g. Wi-Fi <-> 5G). */
    fun clearStreamUrlCache() {
        bundleCache.clear()
    }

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

        // Layer 1 (PRIMARY): Official YouTube Music Songs-Only Innertube API (WEB_REMIX)
        songs.addAll(searchYouTubeMusicSongsInnertube(query))

        // Layer 2: NewPipeExtractor YouTube Music Songs-Only fallback (NEVER regular YouTube videos!)
        if (songs.size < 6) {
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
                    .filter {
                        val hasSquareYtmArt = it.thumbnails.any { t ->
                            t.url.contains("googleusercontent.com", ignoreCase = true) ||
                                (t.width > 0 && t.height > 0 && t.width.toFloat() / t.height.toFloat() <= 1.18f)
                        }
                        hasSquareYtmArt &&
                            it.duration in YouTubeMetadataNormalizer.MIN_SONG_DURATION_SEC..YouTubeMetadataNormalizer.MAX_SONG_DURATION_SEC &&
                            !YouTubeMetadataNormalizer.isUnwantedVideoOrMix(
                                url = it.url,
                                title = it.name.orEmpty(),
                                channel = it.uploaderName,
                                durationSec = it.duration,
                                fromYouTubeMusicSongs = true
                            )
                    }
                    .map { item -> item.toSong(query, fromYtmMusicSongs = true) }
                songs.addAll(items)
            } catch (_: Exception) {
            }
        }

        songs.distinctBy { it.id }
    }

    private fun searchYouTubeMusicSongsInnertube(query: String): List<Song> {
        return runCatching {
            val payload = JsonObject().apply {
                addProperty("query", query)
                addProperty("params", YTM_SONGS_SEARCH_PARAM)
                add("context", buildWebRemixContext())
            }
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
                .header("User-Agent", WEB_REMIX_UA)
                .header("Content-Type", "application/json")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", WEB_REMIX_VERSION)
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching emptyList()
                val body = resp.body?.string() ?: return@runCatching emptyList()
                val root = JsonParser.parseString(body).asJsonObject
                val out = mutableListOf<Song>()
                collectYtmSongRenderers(root, query, out)
                out.distinctBy { it.id }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchYouTubeMusicUpNext(videoId: String, contextHint: String = ""): List<Song> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.length != 11) return@withContext emptyList()
        runCatching {
            val payload = JsonObject().apply {
                addProperty("videoId", cleanId)
                addProperty("playlistId", "RDAMVM$cleanId")
                addProperty("isAudioOnly", true)
                addProperty("enablePersistentPlaylistPanel", true)
                add("context", buildWebRemixContext())
            }
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/next?prettyPrint=false")
                .header("User-Agent", WEB_REMIX_UA)
                .header("Content-Type", "application/json")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
                .header("X-YouTube-Client-Name", "67")
                .header("X-YouTube-Client-Version", WEB_REMIX_VERSION)
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching emptyList()
                val body = resp.body?.string() ?: return@runCatching emptyList()
                val root = JsonParser.parseString(body).asJsonObject
                val out = mutableListOf<Song>()
                collectYtmPanelRenderers(root, contextHint, out)
                out.filter { it.id != cleanId }
                    .distinctBy { it.id }
                    .distinctBy { YouTubeMetadataNormalizer.coreTrackKey(it.title).ifBlank { it.id } }
            }
        }.getOrDefault(emptyList())
    }

    private fun buildWebRemixContext(): JsonObject = JsonObject().apply {
        add("client", JsonObject().apply {
            addProperty("clientName", "WEB_REMIX")
            addProperty("clientVersion", WEB_REMIX_VERSION)
            addProperty("hl", "en")
            addProperty("gl", "IN")
        })
    }

    private fun collectYtmSongRenderers(el: com.google.gson.JsonElement?, contextQuery: String, out: MutableList<Song>) {
        if (el == null || out.size >= 30) return
        if (el.isJsonArray) {
            for (child in el.asJsonArray) collectYtmSongRenderers(child, contextQuery, out)
            return
        }
        if (!el.isJsonObject) return
        val obj = el.asJsonObject
        val renderer = obj.getAsJsonObject("musicResponsiveListItemRenderer")
        if (renderer != null) {
            parseYtmResponsiveSong(renderer, contextQuery)?.let { out.add(it) }
            return
        }
        for (entry in obj.entrySet()) {
            collectYtmSongRenderers(entry.value, contextQuery, out)
        }
    }

    private fun isWidescreenVideoThumbnail(thumbArr: com.google.gson.JsonArray?): Boolean {
        val last = thumbArr?.lastOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return false
        val w = last.get("width")?.asInt ?: 0
        val h = last.get("height")?.asInt ?: 0
        if (w > 0 && h > 0 && w.toFloat() / h.toFloat() > 1.18f) return true
        val url = last.get("url")?.asString.orEmpty()
        // Regular YouTube video thumbnails (i.ytimg.com) without square YTM art indicate a video upload
        if (url.contains("i.ytimg.com", ignoreCase = true) && !url.contains("lh3.googleusercontent.com", ignoreCase = true)) {
            return w == 0 || h == 0 || w != h
        }
        return false
    }

    private fun parseYtmResponsiveSong(renderer: JsonObject, contextQuery: String): Song? {
        val playWatchEndpoint = renderer.getAsJsonObject("overlay")
            ?.getAsJsonObject("musicItemThumbnailOverlayRenderer")
            ?.getAsJsonObject("content")
            ?.getAsJsonObject("musicPlayButtonRenderer")
            ?.getAsJsonObject("playNavigationEndpoint")
            ?.getAsJsonObject("watchEndpoint")
        val videoId = renderer.getAsJsonObject("playlistItemData")?.get("videoId")?.asString
            ?: playWatchEndpoint?.get("videoId")?.asString
            ?: return null
        if (videoId.length != 11) return null

        // STRICT YOUTUBE MUSIC AUDIO-ONLY GATE: allow ONLY official Art Track Audio (ATV),
        // rejecting YouTube Music Videos (OMV), UGC fan videos, and podcasts.
        val musicVideoType = playWatchEndpoint
            ?.getAsJsonObject("watchEndpointMusicSupportedConfigs")
            ?.getAsJsonObject("watchEndpointMusicConfig")
            ?.get("musicVideoType")?.asString.orEmpty()
        if (musicVideoType.isNotBlank() && !musicVideoType.equals("MUSIC_VIDEO_TYPE_ATV", ignoreCase = true)) {
            return null
        }

        val flexCols = renderer.getAsJsonArray("flexColumns") ?: return null
        val rawTitle = extractRunsText(
            flexCols.getOrNull(0)?.asJsonObject
                ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                ?.getAsJsonObject("text")
        ).trim()
        if (rawTitle.isBlank()) return null

        val subRuns = flexCols.getOrNull(1)?.asJsonObject
            ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
            ?.getAsJsonObject("text")
            ?.getAsJsonArray("runs")

        val artists = mutableListOf<String>()
        var durationSec = 0L
        var albumName: String? = null

        if (subRuns != null) {
            val parts = mutableListOf<String>()
            for (r in subRuns) {
                val rObj = r.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val txt = rObj.get("text")?.asString?.trim().orEmpty()
                if (txt.isBlank() || txt == "•" || txt == "·" || txt == "&" || txt == ",") continue
                val parsedDur = parseDurationSeconds(txt)
                if (parsedDur > 0L) {
                    durationSec = parsedDur
                    continue
                }
                if (txt.equals("Video", ignoreCase = true) || txt.equals("Episode", ignoreCase = true) || txt.equals("Podcast", ignoreCase = true)) {
                    return null
                }
                if (txt.equals("Song", ignoreCase = true) || txt.contains("plays", ignoreCase = true)) {
                    continue
                }
                val browseId = rObj.getAsJsonObject("navigationEndpoint")
                    ?.getAsJsonObject("browseEndpoint")
                    ?.get("browseId")?.asString.orEmpty()
                when {
                    browseId.startsWith("UC") -> artists.add(txt)
                    browseId.startsWith("MPRE") -> if (albumName == null) albumName = txt
                    else -> parts.add(txt)
                }
            }
            if (artists.isEmpty() && parts.isNotEmpty()) {
                artists.add(parts.first())
            }
            if (albumName == null && parts.size >= 2) {
                albumName = parts[1]
            }
        }

        if (durationSec > 0L && (durationSec < YouTubeMetadataNormalizer.MIN_SONG_DURATION_SEC || durationSec > YouTubeMetadataNormalizer.MAX_SONG_DURATION_SEC)) {
            return null
        }

        val rawArtist = artists.distinct().joinToString(", ").trim()
        if (YouTubeMetadataNormalizer.isUnwantedVideoOrMix(
                url = "https://music.youtube.com/watch?v=$videoId",
                title = rawTitle,
                channel = rawArtist,
                durationSec = durationSec,
                fromYouTubeMusicSongs = true
            )
        ) {
            return null
        }

        val thumbArr = renderer.getAsJsonObject("thumbnail")
            ?.getAsJsonObject("musicThumbnailRenderer")
            ?.getAsJsonObject("thumbnail")
            ?.getAsJsonArray("thumbnails")
        if (isWidescreenVideoThumbnail(thumbArr)) return null
        val rawThumb = thumbArr?.lastOrNull()?.asJsonObject?.get("url")?.asString
            ?: "https://i.ytimg.com/vi/$videoId/sddefault.jpg"
        val thumb = upgradeArtworkUrl(rawThumb, 1200)

        val meta = YouTubeMetadataNormalizer.normalize(
            rawTitle = rawTitle,
            rawChannel = rawArtist,
            artistIsStructuredFromYtm = rawArtist.isNotBlank()
        )
        return Song(
            id = videoId,
            title = meta.title,
            artist = meta.artist,
            album = albumName?.takeIf { it.isNotBlank() } ?: meta.album ?: "Musify",
            durationSec = durationSec,
            thumbnailUrl = thumb,
            youtubeUrl = "https://www.youtube.com/watch?v=$videoId",
            tags = extractTags(meta.title, meta.artist, contextQuery)
        )
    }

    private fun collectYtmPanelRenderers(el: com.google.gson.JsonElement?, contextHint: String, out: MutableList<Song>) {
        if (el == null || out.size >= 30) return
        if (el.isJsonArray) {
            for (child in el.asJsonArray) collectYtmPanelRenderers(child, contextHint, out)
            return
        }
        if (!el.isJsonObject) return
        val obj = el.asJsonObject
        val item = obj.getAsJsonObject("playlistPanelVideoRenderer")
        if (item != null) {
            parseYtmPanelSong(item, contextHint)?.let { out.add(it) }
            return
        }
        for (entry in obj.entrySet()) {
            collectYtmPanelRenderers(entry.value, contextHint, out)
        }
    }

    private fun parseYtmPanelSong(item: JsonObject, contextHint: String): Song? {
        val videoId = item.get("videoId")?.asString?.takeIf { it.length == 11 } ?: return null
        val rawTitle = extractRunsText(item.getAsJsonObject("title")).trim()
        if (rawTitle.isBlank()) return null

        // Keep the radio/mix playlist context so the normalizer's `list=RD...` detection can work,
        // and drop podcast episodes that YouTube Music mixes into Up Next.
        val watchEndpoint = item.getAsJsonObject("navigationEndpoint")?.getAsJsonObject("watchEndpoint")
        val upNextPlaylistId = watchEndpoint?.get("playlistId")?.asString.orEmpty()
        val upNextVideoType = watchEndpoint
            ?.getAsJsonObject("watchEndpointMusicSupportedConfigs")
            ?.getAsJsonObject("watchEndpointMusicConfig")
            ?.get("musicVideoType")?.asString.orEmpty()
        // STRICT YOUTUBE MUSIC AUDIO-ONLY GATE: reject OMV/UGC videos & podcasts in Up Next
        if (upNextVideoType.isNotBlank() && !upNextVideoType.equals("MUSIC_VIDEO_TYPE_ATV", ignoreCase = true)) {
            return null
        }
        val upNextWatchUrl = buildString {
            append("https://music.youtube.com/watch?v=").append(videoId)
            if (upNextPlaylistId.startsWith("RD")) {
                append("&list=").append(upNextPlaylistId)
            }
        }

        val durText = extractRunsText(item.getAsJsonObject("lengthText")).trim()
        val durationSec = parseDurationSeconds(durText)
        if (durationSec > 0L && (durationSec < YouTubeMetadataNormalizer.MIN_SONG_DURATION_SEC || durationSec > YouTubeMetadataNormalizer.MAX_SONG_DURATION_SEC)) {
            return null
        }

        val bylineRuns = item.getAsJsonObject("longBylineText")?.getAsJsonArray("runs")
            ?: item.getAsJsonObject("shortBylineText")?.getAsJsonArray("runs")
        val artists = mutableListOf<String>()
        var albumName: String? = null
        if (bylineRuns != null) {
            val fallbackParts = mutableListOf<String>()
            for (r in bylineRuns) {
                val rObj = r.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val txt = rObj.get("text")?.asString?.trim().orEmpty()
                if (txt.isBlank() || txt == "•" || txt == "·" || txt == "&" || txt == ",") continue
                if (Regex("^\\d{4}$").matches(txt)) continue
                val browseId = rObj.getAsJsonObject("navigationEndpoint")
                    ?.getAsJsonObject("browseEndpoint")
                    ?.get("browseId")?.asString.orEmpty()
                when {
                    browseId.startsWith("UC") -> artists.add(txt)
                    browseId.startsWith("MPRE") -> if (albumName == null) albumName = txt
                    else -> fallbackParts.add(txt)
                }
            }
            if (artists.isEmpty() && fallbackParts.isNotEmpty()) {
                artists.add(fallbackParts.first())
            }
        }

        val rawArtist = artists.distinct().joinToString(", ").trim()
        if (YouTubeMetadataNormalizer.isUnwantedVideoOrMix(
                url = upNextWatchUrl,
                title = rawTitle,
                channel = rawArtist,
                durationSec = durationSec,
                fromYouTubeMusicSongs = true
            )
        ) {
            return null
        }

        val thumbArr = item.getAsJsonObject("thumbnail")?.getAsJsonArray("thumbnails")
        if (isWidescreenVideoThumbnail(thumbArr)) return null
        val rawThumb = thumbArr?.lastOrNull()?.asJsonObject?.get("url")?.asString
            ?: "https://i.ytimg.com/vi/$videoId/sddefault.jpg"
        val thumb = upgradeArtworkUrl(rawThumb, 1200)

        val meta = YouTubeMetadataNormalizer.normalize(
            rawTitle = rawTitle,
            rawChannel = rawArtist,
            artistIsStructuredFromYtm = rawArtist.isNotBlank()
        )
        return Song(
            id = videoId,
            title = meta.title,
            artist = meta.artist,
            album = albumName?.takeIf { it.isNotBlank() } ?: meta.album ?: "Musify",
            durationSec = durationSec,
            thumbnailUrl = thumb,
            youtubeUrl = "https://www.youtube.com/watch?v=$videoId",
            tags = extractTags(meta.title, meta.artist, contextHint)
        )
    }

    private fun extractRunsText(textObj: JsonObject?): String {
        val runs = textObj?.getAsJsonArray("runs") ?: return textObj?.get("simpleText")?.asString.orEmpty()
        val sb = StringBuilder()
        for (r in runs) {
            r.takeIf { it.isJsonObject }?.asJsonObject?.get("text")?.asString?.let { sb.append(it) }
        }
        return sb.toString()
    }

    private fun parseDurationSeconds(text: String): Long {
        val clean = text.trim()
        if (!clean.contains(":")) return 0L
        val parts = clean.split(":").mapNotNull { it.trim().toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60L + parts[1]
            3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
            else -> 0L
        }
    }

    private fun JsonArray.getOrNull(index: Int): com.google.gson.JsonElement? =
        if (index in 0 until size()) get(index) else null

    suspend fun resolveCanonicalArtistName(rawQuery: String): String? = withContext(Dispatchers.IO) {
        val clean = rawQuery.trim()
        if (clean.length < 2 || clean.length > 40) return@withContext null
        runCatching {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val req = Request.Builder()
                .url("https://api.deezer.com/search/artist?q=$encoded&limit=3")
                .header("User-Agent", "Musify-Android")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string() ?: return@runCatching null
                val data = JsonParser.parseString(body).asJsonObject.getAsJsonArray("data")
                    ?: return@runCatching null
                val qPhonetic = YouTubeMetadataNormalizer.canonicalizePhonetic(clean)
                for (el in data) {
                    val name = el.takeIf { it.isJsonObject }?.asJsonObject?.get("name")?.asString?.trim().orEmpty()
                    if (name.isBlank()) continue
                    val nPhonetic = YouTubeMetadataNormalizer.canonicalizePhonetic(name)
                    if (nPhonetic == qPhonetic || nPhonetic.contains(qPhonetic) || qPhonetic.contains(nPhonetic)) {
                        return@runCatching name
                    }
                }
                null
            }
        }.getOrNull()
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
                    if (YouTubeMetadataNormalizer.isMixOrRadio(null, title, 0L)) return@mapNotNull null
                    val meta = YouTubeMetadataNormalizer.normalize(title, snippet.get("channelTitle")?.asString)
                    val channel = meta.artist
                    val thumbsObj = snippet.getAsJsonObject("thumbnails")
                    val rawThumb = listOf("maxres", "standard", "high")
                        .firstNotNullOfOrNull { k -> thumbsObj?.getAsJsonObject(k)?.get("url")?.asString?.takeIf { it.isNotBlank() } }
                        ?: "https://i.ytimg.com/vi/$videoId/sddefault.jpg"
                    val thumb = upgradeArtworkUrl(rawThumb, 1200)
                    Song(
                        id = videoId,
                        title = meta.title,
                        artist = channel,
                        album = meta.album ?: "Musify",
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

    suspend fun extractFreshAudioStream(
        song: Song,
        quality: AudioQuality = AudioQuality.LOSSLESS_DAC,
        excludeUrl: String? = null,
        forceMirrorRescue: Boolean = false,
        excludeUrls: Set<String> = emptySet(),
        skipNewPipe: Boolean = false,
        allowMirrorRescue: Boolean = true
    ): ResolvedAudio? = withContext(Dispatchers.IO) {
        val allExcluded = buildSet {
            if (!excludeUrl.isNullOrBlank()) add(excludeUrl)
            addAll(excludeUrls)
        }
        // Fast path: if we already have another unfailed stream in cache for this track,
        // test and switch immediately without full re-extraction!
        if (!forceMirrorRescue && !skipNewPipe && allExcluded.isNotEmpty()) {
            val cached = bundleCache[song.id]
            if (cached != null && isFresh(cached)) {
                val alt = filterPlayableStreams(cached, allExcluded, verifyHttpOk = true)
                if (alt != null) {
                    cacheBundle(song.id, alt)
                    val resolvedAlt = buildResolved(alt, quality)
                    if (resolvedAlt != null) return@withContext resolvedAlt
                }
            }
        }

        bundleCache.remove(song.id)
        val cleanId = extractVideoId(song.youtubeUrl) ?: song.id.takeIf { it.length == 11 }
        val bundle = if (forceMirrorRescue) {
            rescueUnplayableSongViaMirror(song, cleanId, allExcluded)?.also { cacheBundle(song.id, it) }
        } else {
            fetchBundleWithFullRescue(
                song = song,
                excludeUrls = allExcluded,
                verifyHttpOk = true,
                skipNewPipe = skipNewPipe,
                allowMirrorRescue = allowMirrorRescue
            )
        } ?: return@withContext null
        buildResolved(bundle, quality)
    }

    fun isCachedFresh(songId: String): Boolean {
        if (songId.isBlank()) return false
        val cached = bundleCache[songId] ?: return false
        return isFresh(cached)
    }

    fun prefetch(song: Song) {
        if (song.id.isBlank()) return
        val cached = bundleCache[song.id]
        if (cached != null && isFresh(cached)) return
        repoScope.launch {
            prefetchGate.withPermit {
                runCatching { getBundle(song) }
            }
        }
    }

    /** Pre-warms the next 2-3 upcoming tracks in parallel (bounded by prefetchGate) for instant playback & crossfade. */
    fun prefetchBatch(songs: List<Song>) {
        songs.filter { it.id.isNotBlank() && it.localUri.isBlank() }
            .distinctBy { it.id }
            .take(3)
            .forEach { prefetch(it) }
    }

    suspend fun fetchArtistPortraitUrl(artistName: String): String? = withContext(Dispatchers.IO) {
        val clean = artistName.trim()
        if (clean.length < 2) return@withContext null
        val key = clean.lowercase()
        artistPortraitCache[key]?.let { if (it.isNotBlank()) return@withContext it }

        // Layer 1: Deezer Artist Portrait API
        var resolved = runCatching {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val url = "https://api.deezer.com/search/artist?q=$encoded&limit=4"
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

        // Layer 2: iTunes Search API high-res artwork (great for South Indian & indie artists)
        if (resolved.isNullOrBlank()) {
            resolved = runCatching {
                val encoded = URLEncoder.encode(clean, "UTF-8")
                val url = "https://itunes.apple.com/search?term=$encoded&entity=song&limit=3"
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Musify-Android")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    val body = resp.body?.string() ?: return@runCatching null
                    val results = JsonParser.parseString(body).asJsonObject.getAsJsonArray("results")
                        ?: return@runCatching null
                    if (results.size() == 0) return@runCatching null
                    val rawArt = results[0].asJsonObject.get("artworkUrl100")?.asString.orEmpty()
                    rawArt.replace("100x100bb", "1000x1000bb").takeIf { it.isNotBlank() }
                }
            }.getOrNull()
        }

        // Layer 3: NewPipe Music Search thumbnail fallback for hyper-local regional artists
        if (resolved.isNullOrBlank()) {
            resolved = runCatching {
                val found = searchMusicOnly("$clean songs")
                found.firstOrNull()?.thumbnailUrl?.takeIf { it.isNotBlank() }
            }.getOrNull()
        }

        if (!resolved.isNullOrBlank()) {
            artistPortraitCache[key] = resolved
        }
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
            clean,
            "$clean songs"
        )
        val combined = mutableListOf<Song>()
        for (q in queries) {
            combined.addAll(searchMusicOnly(q, optionalApiKey))
            if (combined.size >= 30) break
        }
        val unique = combined.distinctBy { it.id }

        val cleanPhonetic = YouTubeMetadataNormalizer.canonicalizePhonetic(clean)
        val pTokens = cleanPhonetic.split(" ").filter { it.length >= 2 }
        val strictMatches = unique.filter { song ->
            val hay = YouTubeMetadataNormalizer.canonicalizePhonetic("${song.artist} ${song.title}")
            hay.contains(cleanPhonetic) ||
                (pTokens.isNotEmpty() && pTokens.all { hay.contains(it) }) ||
                (tokens.isNotEmpty() && tokens.all { song.artist.lowercase().contains(it) })
        }

        if (strictMatches.size >= 5) strictMatches else unique
    }

    private val LOG_TAG = "MusifyStream"

    private val expireParamRegex = Regex("""[?&/]expire[=/](\d{9,11})""")

    /** Epoch-ms at which a googlevideo URL stops working, or null if it carries no `expire` param. */
    private fun streamExpiryMs(url: String): Long? =
        expireParamRegex.find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000L)

    private fun isFresh(bundle: StreamBundle): Boolean {
        val now = System.currentTimeMillis()
        if (now - bundle.fetchedAt >= BUNDLE_TTL_MS) return false
        // Don't serve a cached bundle whose URLs expire within 5 minutes (would die mid-song).
        val earliest = bundle.streams.mapNotNull { streamExpiryMs(it.url) }.minOrNull()
        return earliest == null || earliest - now > 5L * 60L * 1000L
    }

    private suspend fun getBundle(song: Song): StreamBundle? {
        val key = song.id
        bundleCache[key]?.let {
            if (isFresh(it)) {
                Log.d(LOG_TAG, "stream source=CACHE song=${song.id} ageMs=${System.currentTimeMillis() - it.fetchedAt}")
                return it
            }
        }

        val deferred = synchronized(inFlightLock) {
            inFlight[key] ?: repoScope.async(start = CoroutineStart.LAZY) {
                try {
                    val t0 = System.currentTimeMillis()
                    fetchBundleWithFullRescue(song, allowMirrorRescue = false).also {
                        Log.d(LOG_TAG, "stream source=FRESH song=${song.id} ok=${it != null} tookMs=${System.currentTimeMillis() - t0}")
                    }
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

    private fun inferUserAgentForStreamUrl(url: String): String {
        val low = url.lowercase()
        return when {
            low.contains("c=ios") ->
                "com.google.ios.youtube/20.14.2 (iPhone16,2; U; CPU iOS 18_4_1 like Mac OS X;)"
            low.contains("c=android_vr") ->
                "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
            low.contains("c=android_testsuite") ->
                "com.google.android.youtube/19.29.37 (Linux; U; Android 14) gzip"
            low.contains("c=android") ->
                "com.google.android.youtube/19.45.38 (Linux; U; Android 14; en_US) gzip"
            else ->
                MusifyStreamHeaderRegistry.DEFAULT_USER_AGENT
        }
    }

    private enum class ProbeOutcome { OK, HARD_REJECT, TRANSIENT_ERROR }

    /** Owns the OkHttp calls of one probe batch. A call registered after cancelAll() is cancelled immediately. */
    private class ProbeSession {
        private val calls = java.util.concurrent.CopyOnWriteArrayList<okhttp3.Call>()
        private val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val isCancelled: Boolean get() = cancelled.get()
        fun register(call: okhttp3.Call) {
            calls.add(call)
            if (cancelled.get()) call.cancel() // closes the register-after-cleanup race
        }
        fun cancelAll() {
            cancelled.set(true) // set BEFORE iterating so late registrations see it
            calls.forEach { runCatching { it.cancel() } }
        }
    }

    private fun probeStreamHttp(
        stream: CandidateStream,
        session: ProbeSession? = null
    ): ProbeOutcome {
        if (session?.isCancelled == true) return ProbeOutcome.TRANSIENT_ERROR
        return try {
            val reqBuilder = Request.Builder()
                .url(stream.url)
                .header("User-Agent", stream.userAgent)
                .header("Range", "bytes=0-32767")
                .get()
            if (stream.userAgent.contains("Mozilla", ignoreCase = true) &&
                stream.url.contains("googlevideo.com", ignoreCase = true)
            ) {
                reqBuilder.header("Origin", "https://music.youtube.com")
                reqBuilder.header("Referer", "https://music.youtube.com/")
            }
            val call = probeClient.newCall(reqBuilder.build())
            session?.register(call)
            call.execute().use { resp ->
                val code = resp.code
                if (code == 403 || code == 404 || code == 410 || code == 400) {
                    return ProbeOutcome.HARD_REJECT
                }
                if (code != 206 && code !in 200..299) {
                    return ProbeOutcome.TRANSIENT_ERROR
                }
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                if (ct.contains("text/html") || ct.contains("application/json")) {
                    return ProbeOutcome.HARD_REJECT
                }
                // Confirm at least 16 KB flows within probe timeout (catches severely throttled streams!)
                val probeBuf = ByteArray(8192)
                val input = resp.body?.byteStream() ?: return ProbeOutcome.TRANSIENT_ERROR
                var totalRead = 0
                while (totalRead < 16_384) {
                    val n = input.read(probeBuf)
                    if (n <= 0) break
                    totalRead += n
                }
                if (totalRead >= 4096) ProbeOutcome.OK else ProbeOutcome.TRANSIENT_ERROR
            }
        } catch (_: Exception) {
            ProbeOutcome.TRANSIENT_ERROR
        }
    }

    private fun filterPlayableStreams(
        bundle: StreamBundle?,
        excludeUrls: Set<String> = emptySet(),
        verifyHttpOk: Boolean
    ): StreamBundle? {
        if (bundle == null) return null
        var list = if (excludeUrls.isNotEmpty()) {
            bundle.streams.filterNot { it.url in excludeUrls }
        } else {
            bundle.streams
        }
        if (list.isEmpty()) return null
        if (verifyHttpOk) {
            val prioritized = list.sortedWith(
                compareByDescending<CandidateStream> { it.isProgressive }
                    .thenByDescending { it.bitrateKbps }
            )
            // Probe the best candidates in PARALLEL (was: one at a time, up to 6 x 16 s worst case).
            val verified = mutableListOf<CandidateStream>()
            val rejected = mutableSetOf<CandidateStream>()
            val batch = prioritized.take(6)
            val session = ProbeSession()
            val futures = mutableListOf<java.util.concurrent.Future<*>>()
            var submitted = 0
            val completion = java.util.concurrent.ExecutorCompletionService<Pair<CandidateStream, ProbeOutcome>>(probeExecutor)
            try {
                for (cand in batch) {
                    try {
                        futures += completion.submit { cand to probeStreamHttp(cand, session) }
                        submitted++
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        // Pool saturated by concurrent resolutions: leave this candidate "unknown", don't block.
                    }
                }
                val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(2_200)
                var graceDeadline = Long.MAX_VALUE
                var pending = submitted
                val topCand = batch.firstOrNull()
                while (pending > 0) {
                    val waitNs = minOf(deadline, graceDeadline) - System.nanoTime()
                    if (waitNs <= 0) break
                    val done = completion.poll(waitNs, TimeUnit.NANOSECONDS) ?: break
                    pending--
                    val (cand, outcome) = try { done.get() } catch (_: Exception) { continue }
                    when (outcome) {
                        ProbeOutcome.OK -> {
                            verified.add(cand)
                            // Fast-start: if our #1 top-ranked stream passed immediately, start right away!
                            if (cand == topCand) break
                            if (graceDeadline == Long.MAX_VALUE) {
                                graceDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(120)
                            }
                            if (verified.size >= 2) break
                        }
                        ProbeOutcome.HARD_REJECT -> rejected.add(cand)
                        ProbeOutcome.TRANSIENT_ERROR -> Unit // availability unknown, NOT rejected
                    }
                }
            } finally {
                // Never leave stragglers running (also runs if the calling coroutine's thread is interrupted).
                session.cancelAll()
                futures.forEach { it.cancel(true) }
            }
            verified.sortBy { prioritized.indexOf(it) }
            val chosen = pickStreamsAfterProbe(batch, verified, rejected) ?: return null
            list = chosen
        }
        list.forEach { MusifyStreamHeaderRegistry.register(it.url, it.userAgent) }
        return StreamBundle(
            fetchedAt = bundle.fetchedAt,
            song = bundle.song,
            streams = list,
            description = bundle.description,
            viewCount = bundle.viewCount,
            uploadDate = bundle.uploadDate,
            related = bundle.related
        )
    }

    /**
     * 3-Layer Fast & Reliable Stream Resolution Engine:
     * 1. NewPipeExtractor v0.27.1 PRIMARY (full signature & n-param deobfuscation, fast start,
     *    auto-matched User-Agent per stream client `c=` parameter).
     * 2. Verified Multi-Client Innertube Fallback (tests each client's streams inside the loop so
     *    a 403/throttled client never blocks working clients).
     * 3. Verified Mirror Video-ID Rescue for unavailable/region-locked tracks.
     */
    private suspend fun fetchBundleWithFullRescue(
        song: Song,
        excludeUrls: Set<String> = emptySet(),
        verifyHttpOk: Boolean = false,
        skipNewPipe: Boolean = false,
        allowMirrorRescue: Boolean = true
    ): StreamBundle? {
        val pinnedVid = verifiedPinStore?.getPinned(song.id)?.videoId?.takeIf { it.length == 11 }
        val cleanId = pinnedVid ?: extractVideoId(song.youtubeUrl) ?: song.id.takeIf { it.length == 11 }
        val targetSong = if (pinnedVid != null && pinnedVid != song.id) {
            song.copy(youtubeUrl = "https://www.youtube.com/watch?v=$pinnedVid")
        } else {
            song
        }

        // Layer 1: NewPipeExtractor v0.27.1 FIRST (skipped automatically on retries after a NewPipe failure!)
        if (!skipNewPipe) {
            val direct = filterPlayableStreams(fetchBundleViaNewPipe(targetSong), excludeUrls, verifyHttpOk = true)
            if (direct != null) {
                cacheBundle(song.id, direct)
                return direct
            }
        }

        // Layer 2: Verified Multi-Client Innertube Fallback (ANDROID_VR / TVHTML5 / IOS / ANDROID_MUSIC)
        if (!cleanId.isNullOrBlank()) {
            val innertube = fetchBundleViaInnertube(cleanId, song, excludeUrls = excludeUrls, verifyHttpOk = true)
            if (innertube != null) {
                cacheBundle(song.id, innertube)
                return innertube
            }
        }

        // Layer 3: Automatic Mirror Video-ID Rescue (strictly verified same-song match only)
        if (allowMirrorRescue) {
            val rescued = rescueUnplayableSongViaMirror(song, cleanId, excludeUrls)
            if (rescued != null) {
                cacheBundle(song.id, rescued)
                return rescued
            }
        }

        return null
    }

    private fun cacheBundle(cacheKey: String, bundle: StreamBundle) {
        bundleCache[cacheKey] = bundle
        pruneCache()
    }

    private fun fetchBundleViaNewPipe(song: Song, overrideUrl: String? = null): StreamBundle? {
        return try {
            val targetUrl = overrideUrl
                ?: song.youtubeUrl.ifBlank { "https://www.youtube.com/watch?v=${song.id}" }
            val info = StreamInfo.getInfo(ServiceList.YouTube, targetUrl)
            val usableAudio = info.audioStreams.filter { it.isUrl && it.content.isNotBlank() }
            val progressiveAudio = usableAudio.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            val chosenAudio = progressiveAudio.ifEmpty { usableAudio }

            val mappedStreams = mutableListOf<CandidateStream>()
            chosenAudio.forEach { st ->
                mappedStreams.add(
                    CandidateStream(
                        url = st.content,
                        bitrateKbps = if (st.averageBitrate > 0) st.averageBitrate else 128,
                        codecName = st.format?.name.orEmpty().ifBlank { "M4A" },
                        mimeType = st.format?.mimeType.orEmpty(),
                        ext = st.format?.suffix.orEmpty(),
                        isProgressive = st.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP,
                        userAgent = inferUserAgentForStreamUrl(st.content)
                    )
                )
            }
            info.videoStreams
                .filter { it.isUrl && it.content.isNotBlank() && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                .take(2)
                .forEach { vst ->
                    mappedStreams.add(
                        CandidateStream(
                            url = vst.content,
                            bitrateKbps = 96,
                            codecName = "M4A",
                            mimeType = vst.format?.mimeType.orEmpty().ifBlank { "video/mp4" },
                            ext = "m4a",
                            isProgressive = true,
                            userAgent = inferUserAgentForStreamUrl(vst.content)
                        )
                    )
                }
            if (mappedStreams.isEmpty()) return null

            val related = info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter {
                    it.duration in YouTubeMetadataNormalizer.MIN_SONG_DURATION_SEC..YouTubeMetadataNormalizer.MAX_SONG_DURATION_SEC &&
                        !YouTubeMetadataNormalizer.isUnwantedVideoOrMix(
                            url = it.url,
                            title = it.name.orEmpty(),
                            channel = it.uploaderName,
                            durationSec = it.duration,
                            fromYouTubeMusicSongs = false
                        )
                }
                .map { it.toSong(song.artist) }
                .filter { it.id != song.id }
                .distinctBy { it.id }
                .distinctBy {
                    val normTitle = TrackVersionMatcher.normalizeCoreText(it.title)
                    val normArtist = TrackVersionMatcher.normalizeCoreText(it.artist.substringBefore(",").substringBefore("&"))
                    val markers = TrackVersionMatcher.extractVersionMarkers(it.title).sorted().joinToString(",")
                    "$normTitle|$normArtist|$markers|${it.durationSec / 10L}"
                }
                .take(25)

            val upgradedSongThumb = upgradeArtworkUrl(song.thumbnailUrl, 1200)
            val streamBestThumb = pickBestThumbnailUrl(info.thumbnails, song.id)
            val bestThumb = when {
                upgradedSongThumb.contains("googleusercontent.com", ignoreCase = true) -> upgradedSongThumb
                streamBestThumb.contains("googleusercontent.com", ignoreCase = true) -> streamBestThumb
                streamBestThumb.isNotBlank() -> streamBestThumb
                upgradedSongThumb.isNotBlank() -> upgradedSongThumb
                else -> "https://i.ytimg.com/vi/${song.id}/sddefault.jpg"
            }

            val enriched = song.copy(
                title = song.title.ifBlank { YouTubeMetadataNormalizer.normalize(info.name ?: "Track", info.uploaderName).title },
                artist = song.artist.ifBlank { YouTubeMetadataNormalizer.normalize(info.name ?: "Track", info.uploaderName).artist },
                durationSec = if (info.duration > 0) info.duration else song.durationSec,
                thumbnailUrl = bestThumb
            )

            StreamBundle(
                fetchedAt = System.currentTimeMillis(),
                song = enriched,
                streams = mappedStreams,
                description = runCatching { info.description?.content ?: "" }.getOrDefault(""),
                viewCount = info.viewCount,
                uploadDate = info.textualUploadDate ?: "Unknown",
                related = related
            )
        } catch (_: Exception) {
            null
        }
    }

    private data class InnertubeClientSpec(
        val name: String,
        val idHeader: String,
        val version: String,
        val ua: String,
        val host: String = "www.youtube.com"
    )

    private fun fetchBundleViaInnertube(
        videoId: String,
        originalSong: Song,
        excludeUrls: Set<String> = emptySet(),
        verifyHttpOk: Boolean = true
    ): StreamBundle? {
        val clients = listOf(
            InnertubeClientSpec(
                name = "ANDROID_VR",
                idHeader = "28",
                version = "1.65.10",
                ua = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
            ),
            InnertubeClientSpec(
                name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                idHeader = "85",
                version = "2.0",
                ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:131.0) Gecko/20100101 Firefox/131.0"
            ),
            InnertubeClientSpec(
                name = "IOS",
                idHeader = "5",
                version = "20.14.2",
                ua = "com.google.ios.youtube/20.14.2 (iPhone16,2; U; CPU iOS 18_4_1 like Mac OS X;)"
            ),
            InnertubeClientSpec(
                name = "ANDROID_MUSIC",
                idHeader = "21",
                version = "8.10.52",
                ua = "com.google.android.apps.youtube.music/8.10.52 (Linux; U; Android 14; en_US) gzip",
                host = "music.youtube.com"
            ),
            InnertubeClientSpec(
                name = "WEB_EMBEDDED_PLAYER",
                idHeader = "56",
                version = "1.20260401.01.00",
                ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:131.0) Gecko/20100101 Firefox/131.0"
            )
        )

        val health = clientHealthStore
        val orderedClients = if (health != null) {
            val rankedNames = health.rankClients(clients.map { it.name })
            val byName = clients.associateBy { it.name }
            rankedNames.mapNotNull { byName[it] }
        } else {
            clients
        }

        for (spec in orderedClients) {
            var specSucceeded = false
            try {
                val payload = JsonObject().apply {
                    addProperty("videoId", videoId)
                    addProperty("contentCheckOk", true)
                    addProperty("racyCheckOk", true)
                    add("context", JsonObject().apply {
                        add("client", JsonObject().apply {
                            addProperty("clientName", spec.name)
                            addProperty("clientVersion", spec.version)
                            addProperty("hl", "en")
                            addProperty("gl", "IN")
                            when (spec.name) {
                                "IOS" -> {
                                    addProperty("deviceMake", "Apple")
                                    addProperty("deviceModel", "iPhone16,2")
                                    addProperty("osName", "iPhone")
                                    addProperty("osVersion", "18.4.1.22E252")
                                }
                                "ANDROID_VR" -> {
                                    addProperty("androidSdkVersion", 32)
                                    addProperty("osName", "Android")
                                    addProperty("osVersion", "12L")
                                    addProperty("deviceMake", "Oculus")
                                    addProperty("deviceModel", "Quest 3")
                                }
                                "ANDROID_MUSIC" -> {
                                    addProperty("androidSdkVersion", 34)
                                    addProperty("osName", "Android")
                                    addProperty("osVersion", "14")
                                }
                            }
                        })
                        if (spec.name == "TVHTML5_SIMPLY_EMBEDDED_PLAYER" || spec.name == "WEB_EMBEDDED_PLAYER") {
                            add("thirdParty", JsonObject().apply {
                                addProperty("embedUrl", "https://music.youtube.com/")
                            })
                        }
                    })
                }

                val req = Request.Builder()
                    .url("https://${spec.host}/youtubei/v1/player?prettyPrint=false")
                    .header("User-Agent", spec.ua)
                    .header("Content-Type", "application/json")
                    .header("Origin", "https://${spec.host}")
                    .header("Referer", "https://${spec.host}/")
                    .header("X-YouTube-Client-Name", spec.idHeader)
                    .header("X-YouTube-Client-Version", spec.version)
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string() ?: return@use
                    val root = JsonParser.parseString(body).asJsonObject
                    val status = root.getAsJsonObject("playabilityStatus")?.get("status")?.asString
                    if (!status.equals("OK", ignoreCase = true)) {
                        specSucceeded = true
                        return@use
                    }

                    val streamingData = root.getAsJsonObject("streamingData") ?: return@use
                    val parsed = mutableListOf<CandidateStream>()

                    parseInnertubeFormats(
                        array = streamingData.getAsJsonArray("adaptiveFormats"),
                        audioOnlyRequired = true,
                        isProgressive = false,
                        clientUa = spec.ua,
                        out = parsed
                    )
                    parseInnertubeFormats(
                        array = streamingData.getAsJsonArray("formats"),
                        audioOnlyRequired = false,
                        isProgressive = true,
                        clientUa = spec.ua,
                        out = parsed
                    )

                    if (parsed.isEmpty()) return@use

                    val details = root.getAsJsonObject("videoDetails")
                    val durSec = details?.get("lengthSeconds")?.asString?.toLongOrNull() ?: originalSong.durationSec
                    val desc = details?.get("shortDescription")?.asString.orEmpty()
                    val views = details?.get("viewCount")?.asString?.toLongOrNull() ?: 0L

                    val enriched = originalSong.copy(
                        durationSec = if (durSec > 0L) durSec else originalSong.durationSec
                    )
                    val candidateBundle = StreamBundle(
                        fetchedAt = System.currentTimeMillis(),
                        song = enriched,
                        streams = parsed,
                        description = desc,
                        viewCount = views,
                        uploadDate = "Unknown",
                        related = emptyList()
                    )
                    val verified = filterPlayableStreams(candidateBundle, excludeUrls, verifyHttpOk)
                    if (verified != null) {
                        specSucceeded = true
                        health?.recordSuccess(spec.name)
                        return verified
                    }
                }
            } catch (_: Exception) {
            }
            if (!specSucceeded) {
                health?.recordFailure(spec.name)
            }
        }
        return null
    }

    private fun parseInnertubeFormats(
        array: JsonArray?,
        audioOnlyRequired: Boolean,
        isProgressive: Boolean,
        clientUa: String,
        out: MutableList<CandidateStream>
    ) {
        if (array == null) return
        for (el in array) {
            if (!el.isJsonObject) continue
            val obj = el.asJsonObject
            val mime = obj.get("mimeType")?.asString.orEmpty()
            val isAudio = mime.startsWith("audio/", ignoreCase = true)
            val isMuxedWithAudio = !audioOnlyRequired &&
                mime.startsWith("video/", ignoreCase = true) &&
                obj.has("audioChannels")
            if (!isAudio && !isMuxedWithAudio) continue

            val url = obj.get("url")?.asString.orEmpty()
            if (url.isBlank()) continue

            val bitrateBps = obj.get("averageBitrate")?.asInt
                ?: obj.get("bitrate")?.asInt
                ?: 128_000
            val kbps = if (isAudio) {
                (bitrateBps / 1000).coerceAtLeast(32)
            } else {
                96
            }
            val isOpus = mime.contains("opus", ignoreCase = true) || mime.contains("webm", ignoreCase = true)
            out.add(
                CandidateStream(
                    url = url,
                    bitrateKbps = kbps,
                    codecName = if (isOpus) "WEBMA_OPUS" else "M4A",
                    mimeType = mime.substringBefore(";").trim(),
                    ext = if (isOpus) "webm" else "m4a",
                    isProgressive = isProgressive,
                    userAgent = clientUa
                )
            )
        }
    }

    private suspend fun rescueUnplayableSongViaMirror(song: Song, brokenVideoId: String?, excludeUrls: Set<String> = emptySet()): StreamBundle? {
        val cleanTitle = cleanTrackTitle(song.title)
            .replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val cleanArtist = song.artist.substringBefore(",").substringBefore("&").trim()
        if (cleanTitle.isBlank()) return null

        val hasKnownArtist = cleanArtist.length >= 2 &&
            !cleanArtist.equals("Unknown Artist", ignoreCase = true) &&
            !cleanArtist.equals("Musify Artist", ignoreCase = true) &&
            !cleanArtist.equals("Various Artists", ignoreCase = true)

        val queries = if (hasKnownArtist) {
            listOf(
                "$cleanTitle $cleanArtist",
                "$cleanTitle $cleanArtist official audio"
            )
        } else {
            listOf("$cleanTitle official audio", cleanTitle)
        }.filter { it.isNotBlank() }.distinct()

        val seenMirrorIds = mutableSetOf<String>()
        if (!brokenVideoId.isNullOrBlank()) seenMirrorIds.add(brokenVideoId)
        seenMirrorIds.add(song.id)

        for (q in queries) {
            val candidates = searchMusicOnly(q)
                .filter { it.id !in seenMirrorIds && it.id.length == 11 }
                .map { cand ->
                    val eval = TrackVersionMatcher.evaluateCandidate(
                        queryTitle = song.title,
                        queryArtist = song.artist,
                        expectedDurationSec = song.durationSec,
                        candidate = StreamCandidateMeta(cand.id, cand.title, cand.artist, cand.durationSec)
                    )
                    val titleSim = TrackVersionMatcher.tokenSimilarity(song.title, cand.title)
                    val artistSim = TrackVersionMatcher.tokenSimilarity(cleanArtist, cand.artist)
                    val durOk = song.durationSec <= 0L || cand.durationSec <= 0L ||
                        kotlin.math.abs(song.durationSec - cand.durationSec) <= 22L
                    Triple(cand, eval, Pair(titleSim, if (hasKnownArtist) artistSim else 1.0) to durOk)
                }
                .filter { (_, eval, simsAndDur) ->
                    val (sims, durOk) = simsAndDur
                    val (titleSim, artistSim) = sims
                    // Strict dual-identity gate: BOTH title AND artist AND duration must match so an unrelated song NEVER plays!
                    !eval.tributeMismatch &&
                        !eval.versionMismatch &&
                        !eval.severeDurationMismatch &&
                        durOk &&
                        titleSim >= 0.72 &&
                        artistSim >= 0.35 &&
                        eval.score >= 0.68
                }
                .sortedByDescending { (_, eval, _) -> eval.score }
                .map { (cand, _, _) -> cand }
                .take(3)

            for (mirror in candidates) {
                seenMirrorIds.add(mirror.id)
                val mirrorUrl = "https://www.youtube.com/watch?v=${mirror.id}"

                val np = filterPlayableStreams(fetchBundleViaNewPipe(song, overrideUrl = mirrorUrl), excludeUrls, verifyHttpOk = true)
                if (np != null) return np

                val itube = fetchBundleViaInnertube(mirror.id, song, excludeUrls = excludeUrls, verifyHttpOk = true)
                if (itube != null) return itube
            }
        }
        return null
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
        MusifyStreamHeaderRegistry.register(chosen.url, chosen.userAgent)
        return ResolvedAudio(
            song = bundle.song,
            streamUrl = chosen.url,
            credits = credits,
            relatedSongs = bundle.related,
            containerMime = chosen.mimeType,
            containerExt = chosen.ext
        )
    }

    private fun resolveSongFromUrl(url: String): Song? {
        if (YouTubeMetadataNormalizer.isUnwantedVideoOrMix(url = url, title = "track", durationSec = 0L)) return null
        return try {
            val info = StreamInfo.getInfo(ServiceList.YouTube, url)
            val desc = runCatching { info.description?.content.orEmpty() }.getOrDefault("")
            if (!YouTubeMetadataNormalizer.isValidMusicTrack(
                    url = info.url,
                    title = info.name.orEmpty(),
                    channel = info.uploaderName,
                    description = desc,
                    durationSec = info.duration,
                    fromYouTubeMusicSongs = url.contains("music.youtube.com", ignoreCase = true)
                )
            ) return null
            val videoId = extractVideoId(info.url) ?: info.id
            Song(
                id = videoId,
                title = YouTubeMetadataNormalizer.normalize(info.name ?: "Musify Audio", info.uploaderName).title,
                artist = YouTubeMetadataNormalizer.normalize(info.name ?: "Musify Audio", info.uploaderName).artist,
                durationSec = info.duration,
                thumbnailUrl = pickBestThumbnailUrl(info.thumbnails, videoId),
                youtubeUrl = info.url,
                tags = extractTags(info.name ?: "", info.uploaderName ?: "", "")
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun isFlac(stream: CandidateStream): Boolean =
        stream.codecName.contains("FLAC", ignoreCase = true)

    private fun isOpus(stream: CandidateStream): Boolean =
        stream.codecName.contains("OPUS", ignoreCase = true)

    private fun flacFirst(streams: List<CandidateStream>): List<CandidateStream> {
        val flacStreams = streams.filter { isFlac(it) }
        return flacStreams.ifEmpty { streams }
    }

    private fun closestTo(streams: List<CandidateStream>, targetKbps: Int): CandidateStream? {
        val pool = flacFirst(streams)
        return pool.minWithOrNull(
            compareBy<CandidateStream> { abs(it.bitrateKbps - targetKbps) }
                .thenBy { if (isFlac(it)) 0 else if (isOpus(it)) 1 else 2 }
        )
    }

    private fun pickAudioStream(streams: List<CandidateStream>, quality: AudioQuality): CandidateStream? {
        if (streams.isEmpty()) return null
        return when (quality) {
            AudioQuality.LOW -> {
                // Data Saver floor: never pick low-grade 16-48 kbps when clean >= 64 kbps Opus is available
                val cleanLow = streams.filter { it.bitrateKbps >= 64 }
                val pool = cleanLow.ifEmpty { streams }
                closestTo(pool, 96)
            }
            AudioQuality.NORMAL -> closestTo(streams, 128)
            AudioQuality.HIGH, AudioQuality.AUTO -> closestTo(streams, 160)
            AudioQuality.VERY_HIGH -> {
                val pool = flacFirst(streams)
                pool.maxWithOrNull(
                    compareBy<CandidateStream> { if (isFlac(it)) 2 else if (isOpus(it)) 1 else 0 }
                        .thenBy { it.bitrateKbps }
                )
            }
            AudioQuality.LOSSLESS_DAC -> {
                streams.firstOrNull { isFlac(it) }
                    ?: streams.maxWithOrNull(
                        compareBy<CandidateStream> { it.bitrateKbps }.thenBy { if (isOpus(it)) 1 else 0 }
                    )
            }
        }
    }

    private fun parseCredits(
        title: String,
        artist: String,
        description: String,
        audioStream: CandidateStream,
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
            ?: "Musify"

        val rawRelease = lines.firstOrNull { it.startsWith("Released on:", ignoreCase = true) }
            ?.substringAfter(":", "")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: uploadDate
        val cleanRelease = rawRelease.substringBefore("T").trim()

        val rawCodec = audioStream.codecName
        val codecLabel = when {
            rawCodec.contains("FLAC", ignoreCase = true) -> "FLAC"
            rawCodec.contains("OPUS", ignoreCase = true) -> "Opus"
            rawCodec.contains("M4A", ignoreCase = true) || rawCodec.contains("AAC", ignoreCase = true) -> "AAC / M4A"
            rawCodec.isNotBlank() -> rawCodec
            else -> "AAC / Opus"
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
            bitrateKbps = audioStream.bitrateKbps.coerceAtLeast(32),
            viewCount = viewCount,
            rawDescription = normalized.take(600)
        )
    }

    private fun pickBestThumbnailUrl(thumbnails: List<Image>, videoId: String): String {
        val valid = thumbnails.filter { !it.url.isNullOrBlank() }
        val googleArt = valid
            .filter { it.url.contains("googleusercontent.com", ignoreCase = true) }
            .maxByOrNull { it.width.coerceAtLeast(0) * it.height.coerceAtLeast(0) }
        if (googleArt != null) {
            return upgradeArtworkUrl(googleArt.url, 1200)
        }
        val largest = valid.maxByOrNull { it.width.coerceAtLeast(0) * it.height.coerceAtLeast(0) }
            ?: valid.lastOrNull()
        val raw = largest?.url?.takeIf { it.isNotBlank() }
            ?: "https://i.ytimg.com/vi/$videoId/sddefault.jpg"
        return upgradeArtworkUrl(raw, 1200)
    }

    private fun StreamInfoItem.toSong(contextQuery: String, fromYtmMusicSongs: Boolean = false): Song {
        val videoId = extractVideoId(url) ?: url.hashCode().toString()
        val thumb = pickBestThumbnailUrl(thumbnails, videoId)
        val meta = YouTubeMetadataNormalizer.normalize(
            rawTitle = name ?: "Untitled Track",
            rawChannel = uploaderName,
            artistIsStructuredFromYtm = fromYtmMusicSongs
        )
        return Song(
            id = videoId,
            title = meta.title,
            artist = meta.artist,
            album = meta.album ?: "Musify",
            durationSec = duration.coerceAtLeast(0L),
            thumbnailUrl = thumb,
            youtubeUrl = url,
            tags = extractTags(meta.title, meta.artist, contextQuery)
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

    suspend fun importYouTubePlaylist(playlistUrl: String): Pair<String, List<Song>>? = withContext(Dispatchers.IO) {
        val clean = playlistUrl.trim()
        if (clean.isBlank()) return@withContext null
        runCatching {
            val info = PlaylistInfo.getInfo(ServiceList.YouTube, clean)
            val title = info.name?.trim().takeUnless { it.isNullOrBlank() } ?: "Imported Playlist"
            val tracks = info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { YouTubeMetadataNormalizer.isValidMusicTrack(url = it.url, title = it.name.orEmpty(), channel = it.uploaderName, durationSec = it.duration, fromYouTubeMusicSongs = clean.contains("music.youtube.com", ignoreCase = true)) }
                .map { it.toSong(title) }
                .distinctBy { it.id }
            if (tracks.isEmpty()) null else title to tracks
        }.getOrNull()
    }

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
        const val BUNDLE_TTL_MS = 20L * 60L * 1000L
        const val WEB_REMIX_VERSION = "1.20260101.01.00"
        const val WEB_REMIX_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val YTM_SONGS_SEARCH_PARAM = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
        const val MAX_CACHED_BUNDLES = 40
    }
}

/**
 * Decide which probed candidates to hand to the player.
 * - verified streams win;
 * - otherwise every candidate NOT proven dead (timeouts / unfinished probes) is still worth trying,
 *   even if some other candidate returned 403/404 — a rejection of one stream says nothing about the rest;
 * - null only when every probed candidate was positively rejected.
 */
internal fun <T> pickStreamsAfterProbe(batch: List<T>, verified: List<T>, rejected: Set<T>): List<T>? {
    if (verified.isNotEmpty()) return verified
    val unknown = batch.filter { it !in rejected }
    return if (unknown.isEmpty()) null else unknown.take(2)
}
