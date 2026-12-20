package com.ajayrajesh.musify.data

/**
 * Clean-room Cross-Platform Safe Filename Sanitizer & Multi-Platform Music URL Classifier
 * (inspired by `streamrip`'s `filepath_utils.py` & `parse_url.py`).
 *
 * - Guarantees exported FLAC/WAV/M3U8/backup filenames never contain path traversal (`..`),
 *   control characters, Windows/Android-forbidden characters, or exceed 255 UTF-8 bytes.
 * - Classifies pasted music URLs cleanly across YouTube, YouTube Music, Spotify, Apple Music,
 *   Deezer, SoundCloud, and Tidal so Musify can route links intelligently.
 */
enum class MusicPlatform {
    YOUTUBE_MUSIC,
    YOUTUBE,
    SPOTIFY,
    APPLE_MUSIC,
    DEEZER,
    SOUNDCLOUD,
    TIDAL,
    UNKNOWN
}

enum class MusicUrlKind {
    TRACK,
    PLAYLIST,
    ALBUM,
    ARTIST,
    UNKNOWN
}

data class ParsedMusicUrl(
    val platform: MusicPlatform,
    val kind: MusicUrlKind,
    val mediaId: String,
    val normalizedUrl: String
)

object SafeFilenameAndUrlParser {
    private val illegalCharsRegex = Regex("""[<>:"/\\|?*\u0000-\u001F]""")
    private val reservedNames = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    )

    /** Sanitizes [rawName] safely for Android/FAT/ext4 storage within [maxUtf8Bytes]. */
    fun sanitizeFilename(rawName: String, extension: String = "", maxUtf8Bytes: Int = 200): String {
        val extClean = extension.trim().trimStart('.').replace(Regex("""[^a-zA-Z0-9]"""), "")
        val suffix = if (extClean.isNotEmpty()) ".$extClean" else ""

        var base = rawName
            .replace("..", "_")
            .replace(illegalCharsRegex, "_")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '.', '_')

        if (base.isEmpty() || base.uppercase() in reservedNames) {
            base = "Musify_Track"
        }

        val budget = (maxUtf8Bytes.coerceIn(24, 250) - suffix.toByteArray(Charsets.UTF_8).size).coerceAtLeast(12)
        val truncated = truncateUtf8(base, budget).trimEnd(' ', '.', '_')
        return (truncated.ifBlank { "Musify_Track" }) + suffix
    }

    private fun truncateUtf8(text: String, maxBytes: Int): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text
        val sb = StringBuilder()
        var used = 0
        for (ch in text) {
            val chBytes = ch.toString().toByteArray(Charsets.UTF_8).size
            if (used + chBytes > maxBytes) break
            sb.append(ch)
            used += chBytes
        }
        return sb.toString()
    }

    /** Classifies any pasted music URL into its platform, kind, and ID without network calls. */
    fun parseMusicUrl(rawUrl: String): ParsedMusicUrl? {
        val url = rawUrl.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return null
        }
        val lower = url.lowercase()

        // YouTube / YouTube Music
        if (lower.contains("youtube.com/") || lower.contains("youtu.be/")) {
            val platform = if (lower.contains("music.youtube.com")) MusicPlatform.YOUTUBE_MUSIC else MusicPlatform.YOUTUBE
            val listMatch = Regex("""[?&]list=([A-Za-z0-9_-]+)""").find(url)
            if (listMatch != null && (lower.contains("/playlist") || !lower.contains("v="))) {
                return ParsedMusicUrl(platform, MusicUrlKind.PLAYLIST, listMatch.groupValues[1], url)
            }
            val vidMatch = Regex("""(?:[?&]v=|youtu\.be/)([A-Za-z0-9_-]{11})""").find(url)
            if (vidMatch != null) {
                return ParsedMusicUrl(platform, MusicUrlKind.TRACK, vidMatch.groupValues[1], url)
            }
            return ParsedMusicUrl(platform, MusicUrlKind.UNKNOWN, "", url)
        }

        // Spotify
        Regex("""open\.spotify\.com/(?:intl-[a-z-]+/)?(track|playlist|album|artist)/([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
            .find(url)?.let { m ->
                val kind = when (m.groupValues[1].lowercase()) {
                    "track" -> MusicUrlKind.TRACK
                    "playlist" -> MusicUrlKind.PLAYLIST
                    "album" -> MusicUrlKind.ALBUM
                    "artist" -> MusicUrlKind.ARTIST
                    else -> MusicUrlKind.UNKNOWN
                }
                return ParsedMusicUrl(MusicPlatform.SPOTIFY, kind, m.groupValues[2], url)
            }

        // Apple Music
        if (lower.contains("music.apple.com/")) {
            val kind = when {
                lower.contains("/playlist/") -> MusicUrlKind.PLAYLIST
                lower.contains("/album/") -> MusicUrlKind.ALBUM
                lower.contains("/artist/") -> MusicUrlKind.ARTIST
                else -> MusicUrlKind.TRACK
            }
            val id = url.substringAfterLast('/').substringBefore('?')
            return ParsedMusicUrl(MusicPlatform.APPLE_MUSIC, kind, id, url)
        }

        // Deezer
        Regex("""deezer\.com/(?:[a-z]{2}/)?(track|playlist|album|artist)/(\d+)""", RegexOption.IGNORE_CASE)
            .find(url)?.let { m ->
                val kind = when (m.groupValues[1].lowercase()) {
                    "track" -> MusicUrlKind.TRACK
                    "playlist" -> MusicUrlKind.PLAYLIST
                    "album" -> MusicUrlKind.ALBUM
                    "artist" -> MusicUrlKind.ARTIST
                    else -> MusicUrlKind.UNKNOWN
                }
                return ParsedMusicUrl(MusicPlatform.DEEZER, kind, m.groupValues[2], url)
            }

        // SoundCloud
        if (lower.contains("soundcloud.com/")) {
            val kind = if (lower.contains("/sets/")) MusicUrlKind.PLAYLIST else MusicUrlKind.TRACK
            val slug = url.substringAfter("soundcloud.com/").substringBefore('?')
            return ParsedMusicUrl(MusicPlatform.SOUNDCLOUD, kind, slug, url)
        }

        // Tidal
        Regex("""tidal\.com/(?:browse/)?(track|playlist|album|artist)/([A-Za-z0-9-]+)""", RegexOption.IGNORE_CASE)
            .find(url)?.let { m ->
                val kind = when (m.groupValues[1].lowercase()) {
                    "track" -> MusicUrlKind.TRACK
                    "playlist" -> MusicUrlKind.PLAYLIST
                    "album" -> MusicUrlKind.ALBUM
                    "artist" -> MusicUrlKind.ARTIST
                    else -> MusicUrlKind.UNKNOWN
                }
                return ParsedMusicUrl(MusicPlatform.TIDAL, kind, m.groupValues[2], url)
            }

        return ParsedMusicUrl(MusicPlatform.UNKNOWN, MusicUrlKind.UNKNOWN, "", url)
    }
}
