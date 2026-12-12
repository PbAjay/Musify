package com.ajayrajesh.musify.model

import java.util.UUID

data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "Musify Audio",
    val durationSec: Long = 0L,
    val thumbnailUrl: String = "",
    val youtubeUrl: String = "",
    val tags: List<String> = emptyList()
)

data class TrackCredits(
    val title: String = "",
    val artist: String = "",
    val composer: String = "Not listed",
    val lyricist: String = "Not listed",
    val producer: String = "Not listed",
    val label: String = "YouTube Music",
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
    AUTO("Automatic", "Wi-Fi: Lossless/FLAC • Mobile: High FLAC/DSP", 160, 1.2f),
    LOW("Low", "Data Saver • ~1 MB per 3–4 min song", 40, 0.30f),
    NORMAL("Medium", "Balanced stream • lightweight data use", 70, 0.5f),
    HIGH("High", "Clear, full sound • FLAC preferred", 128, 1.0f),
    VERY_HIGH("Very High", "High-bitrate stream • FLAC preferred", 160, 1.2f),
    LOSSLESS_DAC("Lossless", "FLAC priority + 24-bit DAC DSP pipeline", 160, 1.2f)
}

enum class SpatialAudioMode(val label: String, val shortBadge: String, val description: String) {
    FLAC_DAC_24BIT(
        "Hi-Res 24-bit DAC (FLAC)",
        "24-bit FLAC",
        "FLAC-first reference sound: tight bass, open air & 24-bit DSP clarity"
    ),
    ADAPTIVE_ATMOS(
        "Spatial AI (Adaptive)",
        "Spatial AI",
        "Adapts EQ, emotion & stage per track, genre & mood"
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
        "Studio Flat (Off)",
        "DSP Off",
        "Unprocessed source audio stream"
    )
}

enum class EnhancerLevel(
    val label: String,
    val multiplier: Int,
    val intensity: Float,
    val description: String
) {
    X1("1× • Low", 1, 0.35f, "Light enhancement with subtle clarity & bass"),
    X10("10× • Medium", 10, 0.70f, "Balanced enhancement for everyday listening"),
    X100("100× • High", 100, 1.05f, "Stronger bass, crisp highs & wide stereo punch"),
    X1000("1000× • Lossless", 1000, 1.45f, "Peak 1000× Top Notch FLAC-tuned DSP with soft limiter guard")
}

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
    val spatialAudioMode: SpatialAudioMode = SpatialAudioMode.FLAC_DAC_24BIT,
    val dacHighRes24BitEnabled: Boolean = true,
    val enhancerLevel: EnhancerLevel = EnhancerLevel.X10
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
    val sleepAfterCurrentTrack: Boolean = false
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

data class WrappedTrackItem(
    val song: Song,
    val playCount: Int,
    val minutes: Long
)

data class WrappedArtistItem(
    val name: String,
    val playCount: Int,
    val artworkUrl: String,
    val trackCount: Int = 0,
    val daysListened: Int = 0,
    val firstStreamMs: Long = 0L,
    val sharePercent: Float = 0f,
    val listeningPower: Int = 0,
    val topSongTitle: String = "",
    val topSongArtUrl: String = "",
    val topSong: Song? = null
)

data class WrappedGenreItem(
    val name: String,
    val playCount: Int,
    val sampleSong: Song? = null
)

data class WrappedPlaylistItem(
    val id: String,
    val name: String,
    val playCount: Int,
    val coverUrls: List<String> = emptyList()
)

data class WrappedArchiveSnapshot(
    val year: Int = 2026,
    val generatedAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long = System.currentTimeMillis() + 90L * 24 * 60 * 60 * 1000,
    val totalMinutes: Long = 0L,
    val totalStreams: Int = 0,
    val uniqueTracks: Int = 0,
    val uniqueArtists: Int = 0,
    val topSong: Song? = null,
    val topSongPlays: Int = 0,
    val topArtist: String? = null,
    val topArtistArtUrl: String = "",
    val topArtistPlays: Int = 0,
    val topSongs: List<WrappedTrackItem> = emptyList(),
    val topArtists: List<WrappedArtistItem> = emptyList(),
    val dominantVibe: String = "Fresh Start",
    val isTemporarySeason: Boolean = true,
    val firstPlayMs: Long = 0L,
    val firstSong: Song? = null,
    val genreCount: Int = 0,
    val topGenres: List<WrappedGenreItem> = emptyList(),
    val listeningAge: Int = 0,
    val playlistCount: Int = 0,
    val topPlaylists: List<WrappedPlaylistItem> = emptyList(),
    val firstYear: Int = 2026,
    val firstYearSong: Song? = null,
    val firstYearArtist: String = "",
    val firstYearMinutes: Long = 0L,
    val firstYearSongStillInRotation: Boolean = false,
    val topSongsForPlaylist: List<Song> = emptyList()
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
    val sizeBytes: Long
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
    val downloadedAt: Long = System.currentTimeMillis()
)
