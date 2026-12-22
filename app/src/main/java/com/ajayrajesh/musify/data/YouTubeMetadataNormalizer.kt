package com.ajayrajesh.musify.data

/**
 * Cleans raw music titles & artist fields, strictly rejects non-music videos / YouTube Mixes /
 * 1-hour jukeboxes, and provides phonetic matching so spelling variants (e.g. "Adithya" vs
 * "Aditya") resolve cleanly to real artists instead of "Unknown Artist".
 */
object YouTubeMetadataNormalizer {

    data class Result(
        val title: String,
        val artist: String,
        val album: String?
    )

    const val MIN_SONG_DURATION_SEC = 45L
    const val MAX_SONG_DURATION_SEC = 720L // 12 minutes max — allows long studio tracks while blocking 1h/2h mixes

    private val multiSpace = Regex("""\s{2,}""")
    private val vevoRegex = Regex("""\bVEVO\b""", RegexOption.IGNORE_CASE)
    private val vevoSuffixRegex = Regex("""(?<=\p{L})VEVO$""", RegexOption.IGNORE_CASE)
    private val camelCaseGap = Regex("""(?<=\p{Ll})(?=\p{Lu})""")
    private val bracketRegex = Regex("""\(([^()]*)\)|\[([^\[\]]*)\]""")
    private val fromRegex = Regex("""^from\s+["“'‘]?(.+?)["”'’]?$""", RegexOption.IGNORE_CASE)
    private val pipeRegex = Regex("""\s*\|\s*""")
    private val dashSplitRegex = Regex("""^(.{2,60}?)\s+[-–—]\s+(.{2,})$""")
    private val trailingChannelNoiseRegex = Regex(
        """\s*[-–—|]?\s*\b(topic|official\s*channel|official\s*music|official|music\s*channel|vevo)\s*$""",
        RegexOption.IGNORE_CASE
    )

    private val mixUrlRegex = Regex("""[?&]list=(RD|OLAK5uy_mix)[A-Za-z0-9_-]*""", RegexOption.IGNORE_CASE)
    private val hoursRegex = Regex("""\b\d+\s*(hours?|hrs?|min(ute)?s?\s*(mix|non[- ]?stop|jukebox))\b""", RegexOption.IGNORE_CASE)
    private val unwantedMixOrVideoRegex = Regex(
        """\b(jukebox|non[- ]?stop|mega\s*mix|mashup\s*mix|dj\s*mix|full\s*album|back\s*to\s*back|""" +
            """compilation|audio\s*jukebox|video\s*jukebox|best\s*of\s*\d{4}|top\s*\d{1,3}\s*songs|""" +
            """auto[- ]?generated\s*by\s*youtube|video\s*song|official\s*music\s*video|official\s*video|""" +
            """music\s*video|full\s*video\s*song|full\s*video|lyrical\s*video|lyric\s*video|""" +
            """teaser|trailer|promo\s*video|whatsapp\s*status|shorts|podcast|interview|""" +
            """reaction|making\s*of|behind\s*the\s*scenes|full\s*movie|live\s*concert|""" +
            """slowed\s*and\s*reverb\s*mix|1\s*hour|2\s*hour|3\s*hour)\b""",
        RegexOption.IGNORE_CASE
    )
    private val strictYtmBlockRegex = Regex(
        """\b(jukebox|non[- ]?stop|mega\s*mix|mashup|full\s*album|1\s*hour|2\s*hour|3\s*hour|compilation|video\s*song|official\s*video|music\s*video|lyrical\s*video|teaser|trailer|podcast|interview|status)\b""",
        RegexOption.IGNORE_CASE
    )
    private val bracketMixRegex = Regex(
        """[(\[]\s*(mix|radio|non[- ]?stop|jukebox|mashup|full\s*album|video\s*song|music\s*video|official\s*video)\s*[)\]]|\s[-–—]\s*(mix|radio|non[- ]?stop|jukebox)\s*$""",
        RegexOption.IGNORE_CASE
    )

    /** Generic "mix" compilations / radio-style titles that the phrase list above doesn't name. */
    private val genericMixTitleRegex = Regex(
        """^\s*(my\s+)?(super\s*)?mix\s*[-–—:|#\d]|\bsuper\s*mix\b|""" +
            """\b(songs?|hits?|playlist|party|lo-?fi|chill|workout|gym|road\s*trip|bollywood|hindi|punjabi|""" +
            """tamil|telugu|malayalam|non-?stop|mega|daily|study|sleep|driving|evergreen|retro|romantic)\s+mix(es)?\b|""" +
            """\bmix(es)?\s+(playlist|vol\.?\s*\d+|volume\s*\d+)\b|\bmixtape\b|""" +
            """\bradio\s*(mix|station)\b|\b(youtube|yt)\s*music\s*mix\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Non-music uploads (vlogs, gameplay, tutorials...) that must never enter a queue even when the
     * candidate carries a "music.youtube.com" URL. Deliberately omits ambiguous single words
     * ("Review", "Scene", "Clip", "News") that are legitimate song titles.
     */
    private val queueNonMusicRegex = Regex(
        """\b(vlog|gameplay|walkthrough|unboxing|prank|lecture|tutorial|how\s+to|full\s+movie|ep(isode)?\s*\d+)\b|""" +
            """\b(movie|product|phone|album|game)\s+review\b""",
        RegexOption.IGNORE_CASE
    )

    /** Rejects DJ remixes, mashups ("Song A X Song B"), instrumentals, karaoke, slowed/reverb, 8D, BGM, and fan edits. */
    private val unwantedVariantTitleRegex = Regex(
        """\s+[xX×]\s+|\b(instrumental|karaoke|ringtone|bgm|8d\s*audio|bass\s*boosted|""" +
            """slowed|reverb|sped\s*up|nightcore|dj\s*remix|dj\s*song|dj\s*mix|mashup|""" +
            """club\s*mix|party\s*mix|trap\s*remix|lofi\s*flip|lo-?fi\s*remix|fan\s*made|""" +
            """song\s*[-–—]\s*(female|male)\s*version)\b""",
        RegexOption.IGNORE_CASE
    )

    /** Rejects DJ uploaders ("DJ VIM", "DJ Hari") and fan lyric/status/remix channels ("Tamil Song lyrics"). */
    private val unwantedChannelOrArtistRegex = Regex(
        """^\s*dj\b|\bdj\s+[a-z0-9]|\b(song\s*lyrics?|lyrics?\s*(video|channel|world|hub|status)?|""" +
            """whatsapp\s*status|status\s*video|karaoke|instrumental|bgm\s*(world|hub|channel)?|""" +
            """mashup|remix(es)?|8d\s*audio|slowed\s*&?\s*reverb|edits?)\b""",
        RegexOption.IGNORE_CASE
    )

    private val coreKeyStripParens = Regex("""\([^)]*\)|\[[^\]]*\]""")
    private val coreKeyStripSuffix = Regex(
        """\s*[-–—|:]\s*(instrumental|karaoke|remix|mix|mashup|female|male|unplugged|acoustic|reprise|slowed|reverb|lofi|lo-?fi|cover|version|song|audio|video|from\b).*$""",
        RegexOption.IGNORE_CASE
    )
    private val coreKeyStripFeat = Regex("""\b(feat\.?|ft\.?|featuring)\b.*$""", RegexOption.IGNORE_CASE)
    private val coreKeyNonAlnum = Regex("""[^\p{L}\p{Nd}]+""")

    /**
     * Canonical core track key for deduplicating duplicate song variants in Queue / Up Next
     * (e.g. "Rathinamo", "Rathinamo (Female Version)", "Rathinamo (Instrumental Version)" -> "rathinamo").
     */
    fun coreTrackKey(title: String): String {
        val cleaned = decodeEntities(title)
            .replace(coreKeyStripParens, " ")
            .replace(coreKeyStripSuffix, " ")
            .replace(coreKeyStripFeat, " ")
            .lowercase()
            .replace(Regex("""\b(song|version|official|audio|video|original|full|hd|4k)\b"""), " ")
            .replace(coreKeyNonAlnum, " ")
            .trim()
        return cleaned
    }

    private val noisePhrases = listOf(
        "official music video", "official video song", "official video", "official audio",
        "official lyric video", "official teaser", "music video", "video song",
        "full video song", "full video", "full song", "audio song", "song video",
        "lyric video", "lyrical video", "lyrics video", "with lyrics", "lyrical", "lyrics",
        "teaser", "trailer", "shorts", "remastered", "visualizer", "hd", "4k", "1080p", "720p"
    )
    private val languagePhrases = listOf(
        "malayalam", "hindi", "tamil", "telugu", "kannada", "punjabi", "bengali", "marathi"
    )

    // ONLY exact record labels / movie studios — NEVER personal names like "aditya"
    // or generic words like "official" / "music" that wipe real artist names!
    private val exactLabelPhrases = listOf(
        "t-series", "t series", "sony music", "sony music south", "sony music india",
        "zee music", "zee music company", "saregama", "saregama music", "saregama malayalam",
        "saregama tamil", "tips official", "tips music", "tips films", "yrf", "yash raj films",
        "aditya music", "lahari music", "think music", "think music india", "think indie",
        "muzik247", "satyam audios", "manorama music", "mathrubhumi music", "eros now",
        "hi-fi songs", "hifi songs", "speed records", "white hill music", "desi melodies",
        "def jam india", "mass appeal india", "warner music", "universal music",
        "vyrloriginals", "vyrl originals", "junglee music", "times music", "shemaroo",
        "sun tv", "asianet", "mazhavil manorama", "123musiq", "millennium audios",
        "goodwill entertainments", "magic frames", "wayfarer films", "prithviraj productions",
        "hombale films", "dharma productions", "red chillies", "geetha arts",
        "money verse records", "record label", "entertainment", "films", "movies",
        "studios", "production", "productions", "cinemas"
    )

    private val noiseRegexes = noisePhrases.map { wordRegex(it) }
    private val languageRegexes = languagePhrases.map { wordRegex(it) }
    private val labelRegexes = exactLabelPhrases.map { wordRegex(it) }


    /**
     * Central music-content validation gate used across search, direct YouTube URLs,
     * imported playlists, related items, and queue admission.
     */
    fun isValidMusicTrack(
        url: String?,
        title: String,
        channel: String? = null,
        description: String? = null,
        durationSec: Long = 0L,
        fromYouTubeMusicSongs: Boolean = false
    ): Boolean {
        if (isUnwantedVideoOrMix(url, title, channel, durationSec, fromYouTubeMusicSongs)) return false
        if (fromYouTubeMusicSongs) return true

        // For non-YTM sources (direct URLs, imported playlists, related items), reject obvious
        // non-music/video uploads while accepting official auto-generated Topic/music tracks.
        val ch = channel.orEmpty()
        val desc = description.orEmpty()
        val hasTopicOrAudioCue = ch.endsWith("- Topic", ignoreCase = true) ||
            desc.contains("Provided to YouTube by", ignoreCase = true) ||
            desc.contains("Auto-generated by YouTube", ignoreCase = true) ||
            url?.contains("music.youtube.com", ignoreCase = true) == true
        if (hasTopicOrAudioCue) return true

        val nonMusicVideoRegex = Regex(
            """\b(vlog|gameplay|walkthrough|review|unboxing|comedy|skit|prank|news|speech|lecture|tutorial|how\s+to|episode|ep\s*\d+|full\s+movie|scene|clip)\b""",
            RegexOption.IGNORE_CASE
        )
        return !nonMusicVideoRegex.containsMatchIn(title)
    }

    /**
     * Final gate for anything about to enter a play queue (AI Up Next, radio, related). Independent of
     * whichever source produced the song, so ranking/AI can never re-admit a mix, video or podcast.
     * Local / downloaded files are always admitted.
     */
    fun isQueueAdmissible(song: com.ajayrajesh.musify.model.Song): Boolean {
        if (song.localUri.isNotBlank()) return true
        if (queueNonMusicRegex.containsMatchIn(song.title)) return false
        return !isUnwantedVideoOrMix(
            url = song.youtubeUrl,
            title = song.title,
            channel = song.artist,
            durationSec = song.durationSec,
            // STRICT: never relax the filter as if the song came from the YTM Songs catalogue;
            // the queue can't know where a candidate originated (search, related, AI, history).
            fromYouTubeMusicSongs = false
        )
    }

    fun isMixOrRadio(url: String?, title: String, durationSec: Long): Boolean {
        return isUnwantedVideoOrMix(url = url, title = title, channel = null, durationSec = durationSec)
    }

    fun isUnwantedVideoOrMix(
        url: String?,
        title: String,
        channel: String? = null,
        durationSec: Long = 0L,
        fromYouTubeMusicSongs: Boolean = false
    ): Boolean {
        if (!url.isNullOrBlank()) {
            if (mixUrlRegex.containsMatchIn(url)) return true
            if (url.contains("start_radio=1", ignoreCase = true)) return true
            if (url.contains("/shorts/", ignoreCase = true)) return true
        }
        if (durationSec > 0L && (durationSec < MIN_SONG_DURATION_SEC || durationSec > MAX_SONG_DURATION_SEC)) {
            return true
        }
        val cleanTitle = decodeEntities(title).trim()
        if (cleanTitle.isBlank()) return true
        if (hoursRegex.containsMatchIn(cleanTitle)) return true
        if (bracketMixRegex.containsMatchIn(cleanTitle)) return true
        if (genericMixTitleRegex.containsMatchIn(cleanTitle)) return true
        if (unwantedVariantTitleRegex.containsMatchIn(cleanTitle)) return true

        val cleanChannel = decodeEntities(channel.orEmpty()).trim()
        if (cleanChannel.isNotBlank() && unwantedChannelOrArtistRegex.containsMatchIn(cleanChannel)) {
            return true
        }

        if (unwantedMixOrVideoRegex.containsMatchIn(cleanTitle)) {
            if (!fromYouTubeMusicSongs) return true
            if (strictYtmBlockRegex.containsMatchIn(cleanTitle)) return true
        }
        return false
    }

    fun normalize(
        rawTitle: String,
        rawChannel: String?,
        artistIsStructuredFromYtm: Boolean = false
    ): Result {
        val cleanedArtistField = cleanChannel(rawChannel.orEmpty())
        val channelIsLabel = if (artistIsStructuredFromYtm) {
            cleanedArtistField.isBlank()
        } else {
            cleanedArtistField.isBlank() || looksLikeLabel(cleanedArtistField)
        }
        var album: String? = null

        var working = decodeEntities(rawTitle).replace(multiSpace, " ").trim()

        working = bracketRegex.replace(working) { m ->
            val inner = m.groupValues[1].ifEmpty { m.groupValues[2] }.trim()
            val from = fromRegex.find(inner)
            when {
                from != null -> {
                    if (album == null) album = tidy(from.groupValues[1])
                    " "
                }
                isNoise(inner) -> " "
                else -> m.value
            }
        }

        val pipeParts = working.split(pipeRegex).filter { it.isNotBlank() }
        if (pipeParts.size > 1) {
            working = pipeParts.first()
            if (album == null) {
                album = stripNoise(pipeParts.drop(1).joinToString(" ")).takeIf { it.isNotBlank() }
            }
        }

        working = if (artistIsStructuredFromYtm) stripNoiseOnly(working) else stripNoise(working)

        var parsedArtist: String? = null
        if (!artistIsStructuredFromYtm) {
            val dash = dashSplitRegex.find(working)
            if (dash != null) {
                val left = tidy(dash.groupValues[1])
                val right = tidy(dash.groupValues[2])
                if (left.isNotBlank() && right.isNotBlank() && !looksLikeLabel(left)) {
                    parsedArtist = left
                    working = right
                }
            }
        }

        val title = tidy(working).ifBlank {
            tidy(decodeEntities(rawTitle)).ifBlank { "Untitled Track" }
        }

        val artist = when {
            artistIsStructuredFromYtm && cleanedArtistField.isNotBlank() -> cleanedArtistField
            !parsedArtist.isNullOrBlank() -> parsedArtist
            !channelIsLabel && cleanedArtistField.isNotBlank() -> cleanedArtistField
            cleanedArtistField.isNotBlank() -> cleanedArtistField
            else -> "Musify Artist"
        }

        if (album.isNullOrBlank() && channelIsLabel && cleanedArtistField.isNotBlank() && cleanedArtistField != artist) {
            album = cleanedArtistField
        }

        return Result(
            title = title,
            artist = artist,
            album = album?.let { tidy(it) }?.takeIf { it.isNotBlank() }
        )
    }

    /**
     * Phonetic / spelling normalizer for South Asian & global artist queries:
     * e.g. "Adithya Rikhari" -> "aditia rikari", "Aditya Rikhari" -> "aditia rikari".
     */
    fun canonicalizePhonetic(input: String): String {
        return input.lowercase()
            .replace(".", " ")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace("th", "t")
            .replace("dh", "d")
            .replace("kh", "k")
            .replace("bh", "b")
            .replace("gh", "g")
            .replace("ph", "f")
            .replace("sh", "s")
            .replace("ch", "c")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("aa", "a")
            .replace("y", "i")
            .replace(Regex("([a-z])\\1+"), "$1")
            .replace(multiSpace, " ")
            .trim()
    }

    private fun isNoise(s: String): Boolean =
        noiseRegexes.any { it.containsMatchIn(s) } || languageRegexes.any { it.containsMatchIn(s) }

    private fun stripNoiseOnly(s: String): String {
        var out = s
        noiseRegexes.forEach { out = it.replace(out, " ") }
        return tidy(out)
    }

    private fun stripNoise(s: String): String {
        var out = s
        noiseRegexes.forEach { out = it.replace(out, " ") }
        languageRegexes.forEach { out = it.replace(out, " ") }
        return tidy(out)
    }

    fun looksLikeLabel(name: String): Boolean {
        val clean = name.trim()
        if (clean.isBlank()) return true
        return labelRegexes.any { it.containsMatchIn(clean) }
    }

    fun cleanChannel(raw: String): String {
        var name = decodeEntities(raw)
            .replace(" - Topic", "", ignoreCase = true)
            .trim()
        if (vevoSuffixRegex.containsMatchIn(name)) {
            name = name.replace(vevoSuffixRegex, "").replace(camelCaseGap, " ")
        }
        name = name.replace(vevoRegex, "")
        val stripped = trailingChannelNoiseRegex.replace(name, "").trim()
        val finalName = if (stripped.length >= 2) stripped else name
        return finalName.replace(multiSpace, " ").trim()
    }

    private fun decodeEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#x27;", "'")

    private fun tidy(s: String): String = s
        .replace(multiSpace, " ")
        .trim(' ', '-', '–', '—', ':', '|', '/', '~', '•', '·', ',')
        .trim()

    private fun wordRegex(phrase: String) = Regex(
        "(?<![\\p{L}\\p{N}])" + Regex.escape(phrase) + "(?![\\p{L}\\p{N}])",
        RegexOption.IGNORE_CASE
    )
}
