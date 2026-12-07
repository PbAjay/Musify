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
    val audioCodec: String = "M4A / Opus",
    val bitrateKbps: Int = 128,
    val viewCount: Long = 0L,
    val rawDescription: String = ""
)

data class ResolvedAudio(
    val song: Song,
    val streamUrl: String,
    val credits: TrackCredits,
    val relatedSongs: List<Song> = emptyList()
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
    val totalPlays: Int = 0,
    val totalMinutesListened: Long = 0L,
    val recommendedQueries: List<String> = emptyList()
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

enum class AudioQuality(val label: String, val targetBitrate: Int) {
    HIGH("Ultra High (Best Available)", 320),
    BALANCED("Balanced (128 kbps)", 128),
    SAVER("Data Saver (64 kbps)", 64)
}

enum class SpatialAudioMode(val label: String, val shortBadge: String, val description: String) {
    ADAPTIVE_ATMOS(
        "Spatial AI (Adaptive)",
        "Spatial AI",
        "Automatically separates beats, vocals & instruments per song"
    ),
    CONCERT_3D(
        "3D Atmos Dome",
        "3D Atmos",
        "Wide surround stage with airy treble & deep room presence"
    ),
    DEEP_BASS(
        "Sub-Bass & Punch",
        "Bass Punch",
        "Tactile low-end kick & clean percussion separation"
    ),
    CRYSTAL_VOCAL(
        "Crystal Vocals & Acoustic",
        "Crystal Hi-Fi",
        "Forward vocal clarity & sparkling acoustic instrument detail"
    ),
    OFF(
        "Studio Flat (Off)",
        "DSP Off",
        "Unprocessed source audio stream"
    )
}

enum class RepeatModeState {
    OFF, ALL, ONE
}

data class UserSettings(
    val listenerName: String = "Listener",
    val gmailProfile: String = "",
    val youtubeApiKey: String = "",
    val audioQuality: AudioQuality = AudioQuality.HIGH,
    val autoQueueRecommendations: Boolean = true,
    val personalAiEnabled: Boolean = true,
    val spatialAudioMode: SpatialAudioMode = SpatialAudioMode.ADAPTIVE_ATMOS
)

data class PlayerUiState(
    val currentSong: Song? = null,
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

data class CuratedMix(
    val title: String,
    val subtitle: String,
    val query: String,
    val accentHex: Long
)

data class UpdateInfo(
    val versionName: String,
    val versionCode: Int,
    val title: String,
    val changelog: String,
    val apkUrl: String,
    val sizeBytes: Long
)
