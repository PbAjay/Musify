package com.ajayrajesh.musify.model

import com.ajayrajesh.musify.audio.reconstruction.ReconstructionQualityLevel
import java.util.UUID

data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "Musify Audio",
    val durationSec: Long = 0L,
    val thumbnailUrl: String = "",
    val youtubeUrl: String = "",
    val tags: List<String> = emptyList(),
    val localUri: String = ""
)

data class TrackCredits(
    val title: String = "",
    val artist: String = "",
    val composer: String = "Not listed",
    val lyricist: String = "Not listed",
    val producer: String = "Not listed",
    val label: String = "Musify",
    val releaseDate: String = "Unknown",
    val audioCodec: String = "FLAC / PCM",
    val bitrateKbps: Int = 128,
    val viewCount: Long = 0L,
    val rawDescription: String = ""
)

data class ResolvedAudio(
    val song: Song,
    val streamUrl: String,
    val credits: TrackCredits,
    val relatedSongs: List<Song> = emptyList(),
    val containerMime: String = "",
    val containerExt: String = ""
)

data class Playlist(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val songs: List<Song> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

data class ListeningRecord(
    val song: Song,
    val playedAt: Long = System.currentTimeMillis(),
    val listenedMs: Long = 0L,
    val completed: Boolean = false,
    val skippedEarly: Boolean = false
)

data class TasteProfile(
    val topArtists: List<Pair<String, Int>> = emptyList(),
    val topGenres: List<Pair<String, Int>> = emptyList(),
    val topEmotions: List<Pair<String, Int>> = emptyList(),
    val topDirectors: List<Pair<String, Int>> = emptyList(),
    val totalPlays: Int = 0,
    val totalMinutesListened: Long = 0L,
    val recommendedQueries: List<String> = emptyList()
)

data class ArtistSeed(
    val name: String,
    val region: String,
    val imageUrl: String,
    val accentHex: Long
)

data class OnboardingPreferences(
    val completed: Boolean = false,
    val favoriteArtists: List<String> = emptyList(),
    val favoriteStyles: List<String> = emptyList()
)

data class LyricLine(
    val timeMs: Long,
    val text: String
)

data class LyricsData(
    val syncedLines: List<LyricLine> = emptyList(),
    val plainLyrics: String = "",
    val isInstrumental: Boolean = false,
    val source: String = "LRCLIB"
)

enum class AudioQuality(
    val label: String,
    val subtitle: String,
    val targetBitrate: Int,
    val approxMbPerMinute: Float
) {
    AUTO("Automatic", "Wi-Fi: Highest Available • Mobile: High Bitrate", 160, 1.2f),
    LOW("Low", "Data Saver • ~1 MB per 3–4 min song", 40, 0.30f),
    NORMAL("Medium", "Balanced stream • lightweight data use", 70, 0.5f),
    HIGH("High", "High bitrate stream • Adaptive DSP", 128, 1.0f),
    VERY_HIGH("Very High", "Highest available stream • Adaptive DSP", 160, 1.2f),
    LOSSLESS_DAC("Lossless", "Full-track 24-bit / 44.1 kHz FLAC reconstruction • Highest source + Neural/DSP", 320, 10.5f);

    fun linkedEnhancerLevel(): EnhancerLevel = when (this) {
        LOW -> EnhancerLevel.X1
        NORMAL -> EnhancerLevel.X10
        HIGH, AUTO -> EnhancerLevel.X100
        VERY_HIGH -> EnhancerLevel.X1000
        LOSSLESS_DAC -> EnhancerLevel.X10000
    }
}

enum class SpatialAudioMode(val label: String, val shortBadge: String, val description: String) {
    MUSIFY_AI(
        "Musify AI (Adaptive)",
        "Musify AI",
        "Unified PCM analysis, adaptive mastering & dynamic tonal balance"
    ),
    CONCERT_3D(
        "3D Atmos Dome",
        "3D Atmos",
        "Wide spatial stage with room ambience around you"
    ),
    DEEP_BASS(
        "Sub-Bass & Punch",
        "Bass Punch",
        "Heavy low end and tight sub-bass punch"
    ),
    CRYSTAL_VOCAL(
        "Crystal Vocals & Acoustic",
        "Crystal Hi-Fi",
        "Forward vocals, acoustic detail & clean separation"
    ),
    OFF(
        "Studio Quality",
        "Studio Flat",
        "Original Track Audio"
    )
}

enum class EnhancerLevel(
    val label: String,
    val multiplier: Int,
    val intensity: Float,
    val description: String
) {
    X1("Subtle", 1, 0.40f, "Gentle adaptive clarity & headroom control"),
    X10("Balanced", 10, 0.70f, "Everyday balanced Neural Sound Engine processing"),
    X100("Detailed", 100, 1.00f, "Full-spectrum adaptive clarity, dynamics & staging"),
    X1000("Studio Pro", 1000, 1.18f, "High-precision adaptive restoration & transient control"),
    X10000("Reference", 10000, 1.30f, "Full Neural Sound Engine policy (clip-protected)")
}

enum class AudioFxPreset(
    val label: String,
    val subtitle: String,
    val speed: Float,
    val pitch: Float,
    val reverbMix: Float,
    val orbital8D: Boolean,
    val lofiWarmth: Float,
    val orbitalSpeakerFlow: Boolean = false,
    val orbitalSpeed: Float = 0.16f,
    val spatialDimension: Int = 8
) {
    ORIGINAL("Original", "Pure studio tempo & acoustics", 1.0f, 1.0f, 0.0f, false, 0.0f, false, 0.16f, 8),
    ORBITAL_8D("8D Binaural", "True ITD + head-shadow 360° orbit", 1.0f, 1.0f, 0.24f, true, 0.0f, false, 0.16f, 8),
    HOLO_128D("128D Holographic", "4-stem counter-orbit dome + overhead elevation", 1.0f, 1.0f, 0.28f, true, 0.0f, false, 0.18f, 128),
    BUS_8D_FLOW("128D Bus / PA Flow", "Deep L↔R cabin sweep + counter highs + solid sub-bass", 1.0f, 1.0f, 0.22f, true, 0.0f, true, 0.20f, 128),
    SLOWED_REVERB("Slowed + Reverb", "Dreamy 0.84× pitch-down & lush hall", 0.84f, 0.86f, 0.62f, false, 0.15f, false, 0.16f, 8),
    NIGHTCORE("Nightcore", "High-energy 1.22× sped-up boost", 1.22f, 1.18f, 0.12f, false, 0.0f, false, 0.16f, 8),
    LOFI_VINYL("Lo-Fi Tape", "Warm analog roll-off & midnight chill", 0.94f, 0.95f, 0.34f, false, 0.75f, false, 0.16f, 8),
    CONCERT_HALL("Arena Hall", "Expansive live stadium reverb", 1.0f, 1.0f, 0.54f, false, 0.0f, false, 0.16f, 32),
    CUSTOM("Custom FX", "Manual 8D-128D, speed, pitch & reverb", 1.0f, 1.0f, 0.0f, false, 0.0f, false, 0.16f, 8)
}

data class AudioFxState(
    val preset: AudioFxPreset = AudioFxPreset.ORIGINAL,
    val speed: Float = 1.0f,
    val pitch: Float = 1.0f,
    val reverbMix: Float = 0.0f,
    val orbital8D: Boolean = false,
    val lofiWarmth: Float = 0.0f,
    val orbitalSpeakerFlow: Boolean = false,
    val orbitalSpeed: Float = 0.16f,
    val spatialDimension: Int = 8
)

enum class RepeatModeState {
    OFF, ALL, ONE
}

data class UserSettings(
    val listenerName: String = "Listener",
    val gmailProfile: String = "",
    val youtubeApiKey: String = "",
    val wifiQuality: AudioQuality = AudioQuality.LOSSLESS_DAC,
    val cellularQuality: AudioQuality = AudioQuality.HIGH,
    val autoAdjustQuality: Boolean = true,
    val dataSaverMode: Boolean = false,
    val privateSession: Boolean = false,
    val normalizeVolume: Boolean = true,
    val gaplessPlayback: Boolean = true,
    val autoQueueRecommendations: Boolean = true,
    val personalAiEnabled: Boolean = true,
    val spatialAudioMode: SpatialAudioMode = SpatialAudioMode.MUSIFY_AI,
    val dacHighRes24BitEnabled: Boolean = true,
    val enhancerLevel: EnhancerLevel = EnhancerLevel.X10000,
    val crossfadeSeconds: Int = 3,
    val encryptedVaultDownloads: Boolean = true,
    val vaultPinHash: String = "",
    val reconstructionQuality: ReconstructionQualityLevel = ReconstructionQualityLevel.BEST_AVAILABLE_LOSSLESS,
    val remoteNeuralServerUrl: String = "",
    val remoteNeuralApiToken: String = ""
)

data class CrossfadeUiState(
    val isActive: Boolean = false,
    val outgoingSong: Song? = null,
    val incomingSong: Song? = null,
    val progress: Float = 0f,
    val durationMs: Long = 0L
)

data class PlayerUiState(
    val currentSong: Song? = null,
    val playingFromContext: String = "Musify",
    val queue: List<Song> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isLoadingStream: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatModeState = RepeatModeState.OFF,
    val currentCredits: TrackCredits? = null,
    val sleepTimerRemainingSec: Long? = null,
    val sleepAfterCurrentTrack: Boolean = false,
    val crossfade: CrossfadeUiState = CrossfadeUiState()
)

data class HomeSection(
    val title: String,
    val subtitle: String,
    val songs: List<Song>
)

data class MixPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val query: String,
    val category: String,
    val accentHex: Long,
    val secondaryHex: Long,
    val artistName: String = "",
    val artistImageUrl: String = "",
    val strictArtistOnly: Boolean = false
)

data class SearchArtistMix(
    val artistName: String,
    val artistImageUrl: String,
    val mixTitle: String,
    val subtitle: String,
    val tracks: List<Song>
)

data class ArtistProfileData(
    val artistName: String,
    val portraitUrl: String = "",
    val topSongs: List<Song> = emptyList(),
    val similarArtists: List<String> = emptyList(),
    val isLoading: Boolean = false
)

data class ListeningStatsSummary(
    val weekRangeLabel: String,
    val minutesThisWeek: Long,
    val streamsThisWeek: Int,
    val topSong: Song?,
    val topSongPlays: Int,
    val topArtist: String?,
    val topArtistArtUrl: String,
    val topSongs: List<Pair<Song, Int>>
)

data class PastWeekSummary(
    val rangeLabel: String,
    val minutes: Long,
    val topSongTitle: String?
)

data class DataUsageSnapshot(
    val todayBytes: Long = 0L,
    val monthBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val wifiBytes: Long = 0L,
    val cellularBytes: Long = 0L,
    val sessionBytes: Long = 0L,
    val lastResetEpochMs: Long = System.currentTimeMillis()
)

data class UpdateInfo(
    val versionName: String,
    val versionCode: Int,
    val title: String,
    val changelog: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val expectedSha256: String = ""
)

data class DownloadedTrack(
    val song: Song,
    val quality: AudioQuality,
    val qualityLabel: String,
    val audioCodec: String,
    val bitrateKbps: Int,
    val fileSizeBytes: Long,
    val mediaStoreUri: String,
    val fileName: String,
    val mimeType: String = "audio/mp4",
    val isEncryptedVault: Boolean = true,
    val downloadedAt: Long = System.currentTimeMillis()
)

data class UserAccount(
    val accountId: String = UUID.randomUUID().toString(),
    val username: String,
    val displayName: String,
    val dob: String,
    val passwordHash: String,
    val recoveryCodeHash: String = "",
    val avatarUri: String = "",
    val languages: List<String> = emptyList(),
    val favoriteArtists: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

data class DevNotification(
    val id: String,
    val title: String,
    val message: String,
    val timestamp: String = ""
)

enum class DetectedEmotion(
    val label: String,
    val tagline: String,
    val queryHint: String,
    val accentHex: Long,
    val secondaryHex: Long
) {
    EUPHORIC("Euphoric & Hype", "High-energy beats matching your momentum", "high energy party mass hit songs", 0xFF9327FF, 0xFFEC4899),
    ROMANTIC("Romantic & Soulful", "Warm melodies tuned to your heart", "romantic soulful melody songs", 0xFFDB2777, 0xFF7C3AED),
    MELANCHOLIC("Late-Night & Deep", "Atmospheric tracks for quiet reflection", "sad emotional acoustic midnight songs", 0xFF4F46E5, 0xFF1E1B4B),
    FOCUS("Deep Focus & Calm", "Distraction-free flow & soft grooves", "chill lofi instrumental focus music", 0xFF0EA5E9, 0xFF312E81),
    ENERGETIC("Drive & Adrenaline", "Punchy bass & cruising rhythm", "night drive bass workout songs", 0xFFEF4444, 0xFF7C3AED),
    CHILL("Chill & Balanced", "Smooth everyday listening vibe", "feel good chill hit songs", 0xFF8B5CF6, 0xFF3B0764)
}

data class RecommendationResult(
    val song: Song,
    val totalScore: Float,
    val genreScore: Float,
    val emotionScore: Float,
    val artistScore: Float,
    val similarityScore: Float,
    val diversityScore: Float,
    val confidence: Float,
    val recommendationReason: String
)

private val GOOGLE_WH_SIZE_REGEX = Regex("""=w\d+-h\d+[^\s]*$""", RegexOption.IGNORE_CASE)
private val GOOGLE_S_SIZE_REGEX = Regex("""=s\d+[^\s]*$""", RegexOption.IGNORE_CASE)
private val ITUNES_SIZE_REGEX = Regex("""/\d+x\d+bb""", RegexOption.IGNORE_CASE)
private val YTIMG_ID_REGEX = Regex("""https?://(?:i\d?\.ytimg\.com|img\.youtube\.com)/vi(?:_webp)?/([A-Za-z0-9_-]{11})/""", RegexOption.IGNORE_CASE)

/**
 * Upgrades low-resolution CDN thumbnail URLs (e.g., 60x60 / 120x120 / 226x226 search thumbnails)
 * into crisp high-resolution cover artwork without breaking local content:// URIs.
 */
fun upgradeArtworkUrl(rawUrl: String, targetSizePx: Int = 1200): String {
    val url = rawUrl.trim()
    if (url.isBlank() || url.startsWith("content://") || url.startsWith("file://")) return url

    // Google / YouTube Music square album covers & artist portraits
    if (url.contains("googleusercontent.com", ignoreCase = true) ||
        url.contains("ggpht.com", ignoreCase = true)
    ) {
        if (GOOGLE_WH_SIZE_REGEX.containsMatchIn(url)) {
            return GOOGLE_WH_SIZE_REGEX.replace(url, "=w${targetSizePx}-h${targetSizePx}-l95-rj")
        }
        if (GOOGLE_S_SIZE_REGEX.containsMatchIn(url)) {
            return GOOGLE_S_SIZE_REGEX.replace(url, "=s${targetSizePx}-l95-rj")
        }
        return if (url.contains("=")) url else "$url=w${targetSizePx}-h${targetSizePx}-l95-rj"
    }

    // iTunes / Apple Music official artwork
    if (url.contains("mzstatic.com", ignoreCase = true) && ITUNES_SIZE_REGEX.containsMatchIn(url)) {
        return ITUNES_SIZE_REGEX.replace(url, "/${targetSizePx}x${targetSizePx}bb")
    }

    // Deezer CDN covers
    if (url.contains("dzcdn.net", ignoreCase = true)) {
        return url
            .replace("250x250", "1000x1000")
            .replace("500x500", "1000x1000")
    }

    return url
}

/**
 * Builds an ordered high-to-safe fallback list of cover URLs for Now Playing & notifications.
 * Guarantees crisp 1200x1200 / 1280x720 artwork when available while safely stepping down on older tracks.
 */
fun buildArtworkFallbackChain(rawUrl: String, videoId: String = ""): List<String> {
    val clean = rawUrl.trim()
    val result = LinkedHashSet<String>()

    if (clean.startsWith("content://") || clean.startsWith("file://")) {
        result.add(clean)
        return result.toList()
    }

    if (clean.contains("googleusercontent.com", ignoreCase = true) ||
        clean.contains("ggpht.com", ignoreCase = true)
    ) {
        result.add(upgradeArtworkUrl(clean, 1200))
        result.add(upgradeArtworkUrl(clean, 544))
        result.add(clean)
        return result.toList()
    }

    val ytMatch = YTIMG_ID_REGEX.find(clean)
    val resolvedId = ytMatch?.groupValues?.getOrNull(1)
        ?: videoId.trim().takeIf { it.length == 11 && it.all { ch -> ch.isLetterOrDigit() || ch == '_' || ch == '-' } }

    if (ytMatch != null && resolvedId != null) {
        result.add("https://i.ytimg.com/vi/$resolvedId/maxresdefault.jpg")
        result.add("https://i.ytimg.com/vi/$resolvedId/sddefault.jpg")
        result.add("https://i.ytimg.com/vi/$resolvedId/hqdefault.jpg")
        result.add(clean)
        return result.toList()
    }

    if (clean.isNotBlank()) {
        result.add(upgradeArtworkUrl(clean, 1200))
        result.add(clean)
    } else if (resolvedId != null) {
        result.add("https://i.ytimg.com/vi/$resolvedId/maxresdefault.jpg")
        result.add("https://i.ytimg.com/vi/$resolvedId/sddefault.jpg")
        result.add("https://i.ytimg.com/vi/$resolvedId/hqdefault.jpg")
    }

    return result.toList()
}

val Song.highResThumbnailUrl: String
    get() = upgradeArtworkUrl(thumbnailUrl, 1200)
