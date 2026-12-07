package com.ajayrajesh.musify.data

import com.ajayrajesh.musify.model.AudioQuality
import com.ajayrajesh.musify.model.ResolvedAudio
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.TrackCredits
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class YouTubeMusicRepository {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val streamCache = LinkedHashMap<String, Pair<Long, ResolvedAudio>>()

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
                "?part=snippet&type=video&videoCategoryId=10&maxResults=20" +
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
    ): ResolvedAudio? = withContext(Dispatchers.IO) {
        val cacheKey = "${song.id}_${quality.name}"
        val cached = streamCache[cacheKey]
        if (cached != null && (System.currentTimeMillis() - cached.first) < 25 * 60 * 1000L) {
            return@withContext cached.second
        }

        try {
            val targetUrl = song.youtubeUrl.ifBlank { "https://www.youtube.com/watch?v=${song.id}" }
            val info = StreamInfo.getInfo(ServiceList.YouTube, targetUrl)
            val bestAudio = pickBestAudioStream(info.audioStreams, quality) ?: return@withContext null

            val rawDesc = runCatching { info.description?.content() ?: "" }.getOrDefault("")
            val credits = parseCredits(
                title = cleanTrackTitle(info.name ?: song.title),
                artist = cleanArtistName(info.uploaderName ?: song.artist),
                description = rawDesc,
                audioStream = bestAudio,
                viewCount = info.viewCount,
                uploadDate = info.textualUploadDate ?: "Unknown"
            )

            val related = info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { it.duration in 60..720 }
                .take(12)
                .map { it.toSong(song.artist) }

            val bestThumb = info.thumbnails.lastOrNull()?.url?.takeIf { it.isNotBlank() }
                ?: song.thumbnailUrl.ifBlank { "https://i.ytimg.com/vi/${song.id}/hqdefault.jpg" }

            val enrichedSong = song.copy(
                title = cleanTrackTitle(info.name ?: song.title),
                artist = cleanArtistName(info.uploaderName ?: song.artist),
                durationSec = if (info.duration > 0) info.duration else song.durationSec,
                thumbnailUrl = bestThumb
            )

            val resolved = ResolvedAudio(
                song = enrichedSong,
                streamUrl = bestAudio.content,
                credits = credits,
                relatedSongs = related
            )
            streamCache[cacheKey] = System.currentTimeMillis() to resolved
            resolved
        } catch (_: Exception) {
            null
        }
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

    private fun pickBestAudioStream(
        streams: List<AudioStream>,
        quality: AudioQuality
    ): AudioStream? {
        val valid = streams.filter { it.isUrl && it.content.isNotBlank() }
        if (valid.isEmpty()) return null

        return when (quality) {
            AudioQuality.LOSSLESS_DAC, AudioQuality.VERY_HIGH -> valid.maxWithOrNull(
                compareBy<AudioStream> { it.averageBitrate }
                    .thenBy { if (it.format?.name?.contains("OPUS", true) == true) 1 else 0 }
            )
            AudioQuality.HIGH, AudioQuality.AUTO -> valid.minByOrNull { kotlin.math.abs(it.averageBitrate - 160) }
            AudioQuality.NORMAL -> valid.minByOrNull { kotlin.math.abs(it.averageBitrate - 96) }
            AudioQuality.LOW -> valid.minByOrNull { it.averageBitrate }
        }
    }

    private fun parseCredits(
        title: String,
        artist: String,
        description: String,
        audioStream: AudioStream,
        viewCount: Long,
        uploadDate: String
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

        return TrackCredits(
            title = title,
            artist = artist,
            composer = findCredit("Composer", "Music Director", "Music by", "Music"),
            lyricist = findCredit("Lyricist", "Lyrics by", "Lyrics", "Writer"),
            producer = findCredit("Producer", "Music Producer", "Arranged by", "Mastering", "Mixing"),
            label = labelLine,
            releaseDate = cleanRelease,
            audioCodec = audioStream.format?.name ?: "AAC / OPUS",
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
            "workout", "sad", "romantic", "party", "retro", "classical", "synthwave", "r&b", "swag", "mass"
        )
        return knownGenres.filter { combined.contains(it) }
    }
}
