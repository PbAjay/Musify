package com.ajayrajesh.musify.data

import com.ajayrajesh.musify.model.Song

object TrackMetadataCleaner {

    data class Parsed(val title: String, val artist: String?, val album: String?)

    private val BRACKET_NOISE = Regex(
        """[(\[{][^)\]}]*\b(official|lyric\w*|video|audio|full song|hd|4k|hq|visualizer|remaster\w*)\b[^)\]}]*[)\]}]""",
        RegexOption.IGNORE_CASE
    )
    private val SONG_SUFFIX = Regex(
        """\b(full\s+)?(video|audio|lyrical|lyric)\s+song\b|\bofficial\b|\bfull\s+video\b""",
        RegexOption.IGNORE_CASE
    )
    private val LANGUAGES = Regex(
        """\b(malayalam|tamil|telugu|hindi|kannada|bengali|punjabi|marathi|english|dubbed|movie|film)\b""",
        RegexOption.IGNORE_CASE
    )
    private val LABEL_CHANNEL = Regex(
        """\b(songs|music|records|audio|entertainment|films?|movies|cinemas?|studios?|series|hi-?fi|vevo|official|network)\b""",
        RegexOption.IGNORE_CASE
    )
    private val NON_MUSIC = Regex(
        """#shorts|\b(reaction|interview|trailer|teaser|podcast|jukebox|non-?stop|full movie|live stream|making of|behind the scenes|\d+\s*hours?)\b""",
        RegexOption.IGNORE_CASE
    )
    private val SEPARATORS = Regex("""\s*[|‖•]\s*""")
    private val SPACES = Regex("""\s{2,}""")

    /** "Oh My Sweety Video Song | Lucky The Racer Malayalam" -> title "Oh My Sweety", album "Lucky The Racer". */
    fun parse(rawTitle: String, channel: String): Parsed {
        val base = BRACKET_NOISE.replace(rawTitle, " ")
        val parts = SEPARATORS.split(base).map { it.trim() }.filter { it.isNotEmpty() }
        var title = parts.firstOrNull() ?: rawTitle
        val album = parts.drop(1)
            .map { tidy(LANGUAGES.replace(SONG_SUFFIX.replace(it, " "), " ")) }
            .firstOrNull { it.length >= 3 && !it.contains("feat", true) }
        var artist: String? = null
        val dash = title.split(" - ")
        if (dash.size == 2) {
            artist = tidy(dash[0])
            title = dash[1]
        }
        title = tidy(SONG_SUFFIX.replace(title, " ")).ifBlank { tidy(rawTitle) }
        if (artist == null && !isLabelChannel(channel)) {
            artist = cleanChannel(channel).takeIf { it.isNotBlank() }
        }
        return Parsed(title, artist, album)
    }

    fun cleanChannel(name: String): String =
        name.replace(" - Topic", "", true).replace("VEVO", "", true).trim()
            .ifBlank { "Unknown Artist" }

    fun isLabelChannel(channel: String): Boolean = LABEL_CHANNEL.containsMatchIn(channel)

    fun isNonMusic(title: String): Boolean = NON_MUSIC.containsMatchIn(title)

    fun looksLikeVideoUpload(title: String, channel: String): Boolean =
        isLabelChannel(channel) ||
            title.contains("|") ||
            SONG_SUFFIX.containsMatchIn(title) ||
            BRACKET_NOISE.containsMatchIn(title)

    fun titlesMatch(a: String, b: String): Boolean {
        val ta = tokens(a)
        val tb = tokens(b)
        if (ta.isEmpty() || tb.isEmpty()) return false
        return ta.intersect(tb).size.toDouble() / minOf(ta.size, tb.size) >= 0.6
    }

    /** Drops shorts, reactions, long mixes and duplicates before they reach the queue. */
    fun sanitizeQueue(songs: List<Song>): List<Song> =
        songs.filter { (it.durationSec == 0L || it.durationSec in 60..900) && !isNonMusic(it.title) }
            .distinctBy { tokens(parse(it.title, it.artist).title).sorted().joinToString(" ") }

    private fun tokens(s: String): Set<String> =
        s.lowercase().replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
            .split(' ').filter { it.isNotEmpty() }.toSet()

    private fun tidy(s: String): String =
        SPACES.replace(s, " ").trim(' ', '-', '–', ':', ',', '|')
}
