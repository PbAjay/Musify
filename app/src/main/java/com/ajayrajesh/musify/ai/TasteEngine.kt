package com.ajayrajesh.musify.ai

import com.ajayrajesh.musify.model.ArtistSeed
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.MixPreset
import com.ajayrajesh.musify.model.OnboardingPreferences
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.TasteProfile
import java.util.Calendar
import kotlin.math.exp

/**
 * Multi-stage on-device personal music taste analyzer for Musify.
 * Adapts live on every single play, incorporates new-user artist & style picks,
 * and builds varied multi-artist mixes instead of single-singer playlists.
 */
class TasteEngine {

    enum class LearningStage(val label: String) {
        COLD_START("Fresh Start"),
        FAST_INITIAL("Instant Taste Match"),
        MEDIUM_ADAPTIVE("Adaptive Taste Engine"),
        HIGH_PRECISION("Deep Personal AI")
    }

    enum class TimeMood(val label: String, val preferredTags: Set<String>, val defaultQuery: String) {
        MORNING(
            "Morning Boost",
            setOf("melody", "acoustic", "fresh", "pop", "devotional", "classical", "feel good", "piano"),
            "Fresh Morning Melody Hit Songs"
        ),
        AFTERNOON(
            "Afternoon Groove",
            setOf("pop", "hits", "trending", "mass", "kuthu", "dance", "hip hop", "workout"),
            "Trending Hit Songs Official Audio"
        ),
        EVENING(
            "Evening Drive",
            setOf("romantic", "melody", "indie", "r&b", "rock", "malayalam", "tamil", "hindi"),
            "Soulful Evening Drive Songs"
        ),
        LATE_NIGHT(
            "Late Night Vibes",
            setOf("lofi", "lo-fi", "chill", "sad", "melody", "acoustic", "ambient", "slowed", "anime"),
            "Late Night Chill Lo-Fi Melody Songs"
        )
    }

    fun getLearningStage(historySize: Int): LearningStage = when {
        historySize <= 0 -> LearningStage.COLD_START
        historySize <= 5 -> LearningStage.FAST_INITIAL
        historySize <= 24 -> LearningStage.MEDIUM_ADAPTIVE
        else -> LearningStage.HIGH_PRECISION
    }

    fun currentTimeMood(nowMs: Long = System.currentTimeMillis()): TimeMood {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        return when (cal.get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> TimeMood.MORNING
            in 12..16 -> TimeMood.AFTERNOON
            in 17..21 -> TimeMood.EVENING
            else -> TimeMood.LATE_NIGHT
        }
    }

    fun analyze(
        history: List<ListeningRecord>,
        likedSongs: List<Song>,
        recentSearches: List<String>,
        onboarding: OnboardingPreferences = OnboardingPreferences()
    ): TasteProfile {
        val now = System.currentTimeMillis()
        val stage = getLearningStage(history.size)
        val activeMood = currentTimeMood(now)

        val artistScores = mutableMapOf<String, Double>()
        val genreScores = mutableMapOf<String, Double>()
        val songPlayCounts = mutableMapOf<String, Int>()
        var totalMs = 0L

        // Seed scores from new-user onboarding choices
        onboarding.favoriteArtists.forEach { artist ->
            val clean = artist.trim()
            if (clean.isNotBlank()) {
                artistScores[clean] = (artistScores[clean] ?: 0.0) + 14.0
            }
        }
        onboarding.favoriteStyles.forEach { style ->
            val clean = style.trim().lowercase()
            if (clean.isNotBlank()) {
                genreScores[clean] = (genreScores[clean] ?: 0.0) + 12.0
            }
        }

        for (record in history) {
            songPlayCounts[record.song.id] = (songPlayCounts[record.song.id] ?: 0) + 1
        }

        val stageMultiplier = when (stage) {
            LearningStage.COLD_START -> 1.0
            LearningStage.FAST_INITIAL -> 2.35
            LearningStage.MEDIUM_ADAPTIVE -> 1.45
            LearningStage.HIGH_PRECISION -> 1.0
        }

        // Note: history is stored newest-first (index 0 = most recent play)
        history.forEachIndexed { index, record ->
            val cappedMs = if (record.song.durationSec > 0L) {
                record.listenedMs.coerceIn(0L, record.song.durationSec * 1000L)
            } else {
                record.listenedMs.coerceIn(0L, 600_000L)
            }
            totalMs += cappedMs

            val ageHours = ((now - record.playedAt).coerceAtLeast(0L)) / (1000.0 * 60.0 * 60.0)
            val recencyWeight = 0.65 + 2.4 * exp(-ageHours / 36.0)

            // Strong boost for the 5 most recent tracks so every play shifts the AI immediately
            val sessionBoost = when {
                index == 0 -> 2.2
                index < 5 -> 1.55
                else -> 1.0
            }

            val durationMs = (record.song.durationSec * 1000L).coerceAtLeast(1L)
            val completionRatio = if (record.song.durationSec > 0L) {
                (cappedMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
            } else {
                if (record.completed) 1.0 else if (record.skippedEarly) 0.12 else 0.55
            }

            val repeatCount = songPlayCounts[record.song.id] ?: 1
            val replayBonus = (repeatCount - 1).coerceAtMost(4) * 1.75

            val engagementScore = when {
                record.skippedEarly || completionRatio < 0.18 -> -4.5 * recencyWeight
                record.completed || completionRatio >= 0.75 -> (6.5 + replayBonus) * recencyWeight * sessionBoost
                completionRatio >= 0.35 -> (3.5 + replayBonus * 0.5) * recencyWeight * sessionBoost
                else -> 1.5 * recencyWeight
            } * stageMultiplier

            val artists = extractArtists(record.song.artist)
            artists.forEachIndexed { artistIdx, artist ->
                val primaryFactor = if (artistIdx == 0) 1.0 else 0.6
                artistScores[artist] = (artistScores[artist] ?: 0.0) + engagementScore * primaryFactor
            }

            val inferredTags = extractRichSignals(record.song)
            for (tag in inferredTags) {
                val moodAlignment = if (tag.lowercase() in activeMood.preferredTags) 1.25 else 1.0
                genreScores[tag] = (genreScores[tag] ?: 0.0) + engagementScore * moodAlignment
            }
        }

        for (song in likedSongs) {
            extractArtists(song.artist).forEachIndexed { idx, artist ->
                val bonus = if (idx == 0) 14.0 else 8.0
                artistScores[artist] = (artistScores[artist] ?: 0.0) + bonus
            }
            for (tag in extractRichSignals(song)) {
                genreScores[tag] = (genreScores[tag] ?: 0.0) + 9.0
            }
        }

        recentSearches.take(8).forEachIndexed { idx, rawQuery ->
            val q = rawQuery.trim()
            if (!q.contains("http", ignoreCase = true) && q.length in 3..38) {
                val searchRecency = (1.0 - idx * 0.08).coerceAtLeast(0.4)
                val normalized = q.lowercase()
                genreScores[normalized] = (genreScores[normalized] ?: 0.0) + (6.0 * searchRecency)
            }
        }

        val topArtists = artistScores.entries
            .filter { it.value > 0.5 }
            .sortedByDescending { it.value }
            .take(10)
            .map { it.key to it.value.toInt().coerceAtLeast(1) }

        val topGenres = genreScores.entries
            .filter { it.value > 0.5 }
            .sortedByDescending { it.value }
            .take(10)
            .map { it.key to it.value.toInt().coerceAtLeast(1) }

        val recommendedQueries = buildSmartQueries(
            topArtists = topArtists,
            topGenres = topGenres,
            activeMood = activeMood,
            stage = stage
        )

        return TasteProfile(
            topArtists = topArtists,
            topGenres = topGenres,
            totalPlays = history.size,
            totalMinutesListened = totalMs / 60_000L,
            recommendedQueries = recommendedQueries
        )
    }

    /**
     * Re-ranks upcoming tracks using personal taste, current song vibe, and anti-repetition,
     * so AI Taste Queue produces a noticeably different, personalized sequence from Normal Queue.
     */
    fun rankUpcomingCandidates(
        candidates: List<Song>,
        currentSong: Song?,
        history: List<ListeningRecord>,
        likedSongs: List<Song>,
        onboarding: OnboardingPreferences = OnboardingPreferences(),
        nowMs: Long = System.currentTimeMillis()
    ): List<Song> {
        if (candidates.isEmpty()) return emptyList()

        val profile = analyze(history, likedSongs, emptyList(), onboarding)
        val artistRankMap = profile.topArtists.associate { it.first.lowercase() to it.second }
        val genreRankMap = profile.topGenres.associate { it.first.lowercase() to it.second }
        val likedIds = likedSongs.mapTo(mutableSetOf()) { it.id }
        val activeMood = currentTimeMood(nowMs)
        // history is newest-first: take(8) are the 8 most recently played songs
        val recentPlayedIds = history.take(8).mapTo(mutableSetOf()) { it.song.id }
        val heavilySkippedArtists = history
            .filter { it.skippedEarly }
            .groupingBy { primaryArtist(it.song.artist).lowercase() }
            .eachCount()
            .filterValues { it >= 2 }
            .keys

        val currentSignals = currentSong?.let { extractRichSignals(it).map(String::lowercase).toSet() }.orEmpty()
        val currentArtist = currentSong?.let { primaryArtist(it.artist).lowercase() }.orEmpty()
        val recentArtistCounts = history.take(18)
            .groupingBy { primaryArtist(it.song.artist).lowercase() }
            .eachCount()

        return candidates
            .distinctBy { it.id }
            .filterNot { it.id == currentSong?.id }
            .sortedByDescending { candidate ->
                var score = 0.0
                val candArtistLower = primaryArtist(candidate.artist).lowercase()
                val candSignals = extractRichSignals(candidate).map(String::lowercase)

                score += (artistRankMap[candArtistLower] ?: 0) * 2.5
                for (sig in candSignals) {
                    score += (genreRankMap[sig] ?: 0) * 1.8
                    if (sig in currentSignals) score += 9.5
                    if (sig in activeMood.preferredTags) score += 5.0
                }

                // Match the musical character, but deliberately rotate artists.
                if (currentArtist.isNotBlank() && candArtistLower == currentArtist) score -= 16.0
                if (candArtistLower.isNotBlank()) {
                    score -= (recentArtistCounts[candArtistLower] ?: 0) * 5.0
                }
                if (candArtistLower != currentArtist && candSignals.any { it in currentSignals }) score += 7.5

                if (candidate.id in likedIds) score += 8.0
                if (candidate.id in recentPlayedIds) score -= 30.0
                if (candArtistLower in heavilySkippedArtists) score -= 22.0

                score
            }
    }

    /**
     * Builds dynamic multi-artist, multi-vibe AI mixes that rotate and adapt after every single play.
     * Never locks a mix to just one singer.
     */
    fun buildPersonalMixes(
        history: List<ListeningRecord>,
        likedSongs: List<Song>,
        recentSearches: List<String> = emptyList(),
        onboarding: OnboardingPreferences = OnboardingPreferences()
    ): List<MixPreset> {
        val profile = analyze(history, likedSongs, recentSearches, onboarding)
        val stage = getLearningStage(history.size)
        val mood = currentTimeMood()
        val mixes = mutableListOf<MixPreset>()

        val latestSong = history.firstOrNull()?.song
        val latestArtist = latestSong?.let { primaryArtist(it.artist) }?.takeIf { it.isNotBlank() }

        val artists = profile.topArtists.map { it.first }
        val genres = profile.topGenres.map { it.first }

        // Rotate artist combinations based on play count so mixes refresh after every song
        val shift = if (artists.isNotEmpty()) history.size % artists.size else 0
        val rotatedArtists = if (artists.isNotEmpty()) {
            artists.drop(shift) + artists.take(shift)
        } else emptyList()

        val a1 = rotatedArtists.getOrNull(0)
        val a2 = rotatedArtists.getOrNull(1)
        val a3 = rotatedArtists.getOrNull(2)
        val g1 = genres.getOrNull(0)
        val g2 = genres.getOrNull(1)

        // Mix 1: Multi-artist Live Session Blend (updates right after the song you just played)
        val blendNames = listOfNotNull(a1, a2, a3, latestArtist).distinct().take(3)
        if (blendNames.isNotEmpty()) {
            val subtitleLead = if (latestSong != null) "Inspired by \"${latestSong.title}\"" else stage.label
            val queryArtists = if (blendNames.size >= 2) blendNames.take(2).joinToString(" ") else ""
            val vibeSuffix = listOfNotNull(g1, g2).joinToString(" ").ifBlank { "multi artist hits" }
            mixes.add(
                MixPreset(
                    id = "ai_live_blend_${history.size}",
                    title = "AI Live Blend • ${blendNames.take(2).joinToString(" & ")}",
                    subtitle = "$subtitleLead • Multi-artist mix",
                    query = "$vibeSuffix multi artist mix $queryArtists".trim(),
                    category = "Today's AI",
                    accentHex = 0xFF7C4DFF,
                    secondaryHex = 0xFF1E1438
                )
            )
        }

        // Mix 2: Genre / Instrument / Style Discovery Mix
        if (g1 != null) {
            val prettyVibe = g1.replaceFirstChar { it.uppercase() }
            val secondaryTag = g2?.replaceFirstChar { it.uppercase() }
            val title = if (secondaryTag != null && secondaryTag != prettyVibe) {
                "$prettyVibe & $secondaryTag Radio"
            } else {
                "Your $prettyVibe Discovery"
            }
            val artistHint = listOfNotNull(a2, a3).firstOrNull().orEmpty()
            mixes.add(
                MixPreset(
                    id = "ai_style_wave_${history.size}",
                    title = title,
                    subtitle = "Fresh tracks matched to your taste • ${history.size.coerceAtLeast(1)} plays",
                    query = "$prettyVibe ${secondaryTag.orEmpty()} $artistHint hit songs 2026".trim(),
                    category = "Today's AI",
                    accentHex = 0xFF00BFA5,
                    secondaryHex = 0xFF0E2925
                )
            )
        }

        // Mix 3: Time-of-Day Mood + Diverse Artists (never single-singer)
        val moodArtists = listOfNotNull(a1, a3, latestArtist).distinct().take(2)
        val moodQuery = if (moodArtists.size >= 2) {
            "${moodArtists.joinToString(" ")} ${mood.label.lowercase()} multi artist mix"
        } else {
            mood.defaultQuery
        }
        mixes.add(
            MixPreset(
                id = "ai_mood_now_${history.size}",
                title = "AI ${mood.label}",
                subtitle = if (moodArtists.isNotEmpty()) "Blending ${moodArtists.joinToString(", ")} & more" else "Curated for right now",
                query = moodQuery,
                category = "Today's AI",
                accentHex = 0xFFFF5252,
                secondaryHex = 0xFF2E1216
            )
        )

        return mixes
    }

    fun buildMoodPresets(): List<MixPreset> = listOf(
        MixPreset(
            id = "mood_late_night_chill",
            title = "Late Night Chill",
            subtitle = "Soft melodies, lo-fi & midnight calm",
            query = "Late Night Chill Lo-Fi Melody Songs",
            category = "Moods",
            accentHex = 0xFF536DFE,
            secondaryHex = 0xFF141B3A
        ),
        MixPreset(
            id = "mood_feel_good",
            title = "Feel-Good Vibes",
            subtitle = "Uplifting hits & bright energy",
            query = "Feel Good Upbeat Hit Songs",
            category = "Moods",
            accentHex = 0xFFFFB300,
            secondaryHex = 0xFF332406
        ),
        MixPreset(
            id = "mood_high_energy",
            title = "Mass & High Energy",
            subtitle = "Heavy beats, workout & hype tracks",
            query = "Mass High Energy Workout Beat Songs",
            category = "Moods",
            accentHex = 0xFFFF3D00,
            secondaryHex = 0xFF361006
        ),
        MixPreset(
            id = "mood_soulful_melody",
            title = "Soulful Melody",
            subtitle = "Romantic & acoustic favorites",
            query = "Soulful Romantic Melody Hit Songs",
            category = "Moods",
            accentHex = 0xFFE040FB,
            secondaryHex = 0xFF2D0F33
        ),
        MixPreset(
            id = "mood_focus_study",
            title = "Deep Focus & Study",
            subtitle = "Instrumental & distraction-free flow",
            query = "Deep Focus Lo-Fi Study Beats Instrumental",
            category = "Moods",
            accentHex = 0xFF00E5FF,
            secondaryHex = 0xFF082B30
        ),
        MixPreset(
            id = "mood_anime_ost",
            title = "Anime & Cinematic OST",
            subtitle = "Iconic anime openings, piano & scores",
            query = "Best Anime Opening Emotional Piano OST Songs",
            category = "Moods",
            accentHex = 0xFFEC4899,
            secondaryHex = 0xFF2B0E20
        )
    )

    fun getHeavyRotation(history: List<ListeningRecord>, likedSongs: List<Song>): List<Song> {
        val songScore = mutableMapOf<String, Double>()
        val songMap = mutableMapOf<String, Song>()
        val now = System.currentTimeMillis()

        for (record in history) {
            songMap[record.song.id] = record.song
            val ageDays = ((now - record.playedAt).coerceAtLeast(0L)) / (1000.0 * 60.0 * 60.0 * 24.0)
            val decay = exp(-ageDays / 21.0).coerceAtLeast(0.3)
            val delta = when {
                record.completed -> 5.0 * decay
                record.skippedEarly -> -2.0
                else -> 2.5 * decay
            }
            songScore[record.song.id] = (songScore[record.song.id] ?: 0.0) + delta
        }
        for (song in likedSongs) {
            songMap[song.id] = song
            songScore[song.id] = (songScore[song.id] ?: 0.0) + 6.5
        }
        return songScore.entries
            .filter { it.value > 0.0 }
            .sortedByDescending { it.value }
            .mapNotNull { songMap[it.key] }
            .take(15)
    }

    private fun buildSmartQueries(
        topArtists: List<Pair<String, Int>>,
        topGenres: List<Pair<String, Int>>,
        activeMood: TimeMood,
        stage: LearningStage
    ): List<String> = buildList {
        val a1 = topArtists.getOrNull(0)?.first
        val a2 = topArtists.getOrNull(1)?.first
        val a3 = topArtists.getOrNull(2)?.first
        val g1 = topGenres.getOrNull(0)?.first
        val g2 = topGenres.getOrNull(1)?.first

        // Do not let the latest track dominate every mix. Similarity is derived from
        // learned style signals below; artist names are supporting hints, not the query anchor.
        if (a1 != null && a2 != null) add("$a1 $a2 ${g1.orEmpty()} mix".trim())
        if (g1 != null) add("$g1 trending songs 2026")
        if (g1 != null && g2 != null) add("$g1 $g2 multi artist mix")
        if (a2 != null && a3 != null) add("$a2 $a3 hit songs")
        else if (g2 != null) add("$g2 hits songs")

        if (stage != LearningStage.FAST_INITIAL || isEmpty()) {
            add(activeMood.defaultQuery)
        }

        if (isEmpty()) {
            add("Top Trending Songs 2026")
            add("Malayalam Hit Songs")
            add("Tamil Hit Songs")
            add("Chill Lo-Fi Beats Music")
        }
    }.distinct().take(8)

    private fun extractRichSignals(song: Song): List<String> {
        val signals = linkedSetOf<String>()
        for (t in song.tags) {
            val clean = t.trim().lowercase()
            if (clean.isNotBlank()) signals.add(clean)
        }

        val haystack = "${song.title} ${song.artist} ${song.album}".lowercase()
        val keywordMap = listOf(
            "malayalam" to "malayalam",
            "tamil" to "tamil",
            "hindi" to "hindi",
            "telugu" to "telugu",
            "kannada" to "kannada",
            "english" to "english",
            "lofi" to "lo-fi",
            "lo-fi" to "lo-fi",
            "slowed" to "chill",
            "reverb" to "chill",
            "chill" to "chill",
            "melody" to "melody",
            "romantic" to "romantic",
            "love" to "romantic",
            "sad" to "sad",
            "mass" to "mass",
            "kuthu" to "kuthu",
            "phonk" to "phonk",
            "rap" to "hip hop",
            "hip hop" to "hip hop",
            "acoustic" to "acoustic",
            "unplugged" to "acoustic",
            "bgm" to "bgm",
            "ost" to "bgm",
            "anime" to "anime",
            "piano" to "piano",
            "instrumental" to "instrumental",
            "classical" to "classical",
            "devotional" to "devotional",
            "party" to "party",
            "workout" to "workout",
            "gym" to "workout",
            "energetic" to "high energy",
            "high energy" to "high energy",
            "fast beat" to "high energy",
            "dance" to "dance",
            "party" to "dance",
            "emotional" to "emotional",
            "heartbreak" to "emotional",
            "cinematic" to "cinematic",
            "score" to "cinematic",
            "bgm" to "cinematic",
            "peaceful" to "calm",
            "ambient" to "calm",
            "relax" to "calm",
            "motivational" to "motivational",
            "inspiring" to "motivational",
            "indie" to "indie",
            "folk" to "folk",
            "jazz" to "jazz",
            "rock" to "rock",
            "r&b" to "r&b"
        )

        for ((needle, tag) in keywordMap) {
            if (haystack.contains(needle)) {
                signals.add(tag)
            }
        }
        return signals.toList()
    }

    private fun extractArtists(artistField: String): List<String> =
        artistField
            .split(",", "&", " feat.", " ft.", " x ", " X ")
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }

    private fun primaryArtist(artistField: String): String =
        extractArtists(artistField).firstOrNull().orEmpty()

    companion object {
        /**
         * Curated Indian & International artists with Creative Commons / Wikimedia Commons portraits
         * (with graceful monogram avatars if offline).
         */
        val ONBOARDING_ARTISTS: List<ArtistSeed> = listOf(
            // Indian Artists
            ArtistSeed("A.R. Rahman", "Indian", "https://commons.wikimedia.org/wiki/Special:FilePath/A._R._Rahman.jpg?width=300", 0xFF6366F1),
            ArtistSeed("Anirudh Ravichander", "Indian", "https://commons.wikimedia.org/wiki/Special:FilePath/Anirudh_Ravichander.jpg?width=300", 0xFF8B5CF6),
            ArtistSeed("Arijit Singh", "Indian", "https://commons.wikimedia.org/wiki/Special:FilePath/Arijit_Singh.jpg?width=300", 0xFFE11D48),
            ArtistSeed("Shreya Ghoshal", "Indian", "https://commons.wikimedia.org/wiki/Special:FilePath/Shreya_Ghoshal.jpg?width=300", 0xFFEC4899),
            ArtistSeed("Sushin Shyam", "Indian", "", 0xFF10B981),
            ArtistSeed("Sai Abhyankkar", "Indian", "", 0xFFA855F7),
            ArtistSeed("ARJN", "Indian", "", 0xFF059669),
            ArtistSeed("Hanumankind", "Indian", "https://commons.wikimedia.org/wiki/Special:FilePath/2025_cover_photo_Hanumankind.jpg?width=300", 0xFFEA580C),
            ArtistSeed("Jakes Bejoy", "Indian", "", 0xFF0284C7),
            ArtistSeed("Vineeth Sreenivasan", "Indian", "", 0xFF14B8A6),
            ArtistSeed("Sid Sriram", "Indian", "", 0xFFD97706),
            ArtistSeed("K.S. Chithra", "Indian", "https://commons.wikimedia.org/wiki/Special:FilePath/K._S._Chithra.jpg?width=300", 0xFFCA8A04),
            // International / Foreign Artists
            ArtistSeed("The Weeknd", "Global", "https://commons.wikimedia.org/wiki/Special:FilePath/The_Weeknd.jpg?width=300", 0xFFDC2626),
            ArtistSeed("Billie Eilish", "Global", "https://commons.wikimedia.org/wiki/Special:FilePath/Billie_Eilish_portrait.jpg?width=300", 0xFF16A34A),
            ArtistSeed("Taylor Swift", "Global", "https://commons.wikimedia.org/wiki/Special:FilePath/Taylor_Swift_(52792258594).jpg?width=300", 0xFF9333EA),
            ArtistSeed("Ed Sheeran", "Global", "https://commons.wikimedia.org/wiki/Special:FilePath/Ed_Sheeran-6886_(cropped).jpg?width=300", 0xFF2563EB),
            ArtistSeed("Drake", "Global", "https://commons.wikimedia.org/wiki/Special:FilePath/Drake_July_2016.jpg?width=300", 0xFFEA580C),
            ArtistSeed("Kendrick Lamar", "Global", "https://commons.wikimedia.org/wiki/Special:FilePath/Kendrick_Lamar_-_2018.jpg?width=300", 0xFF475569),
            ArtistSeed("Bruno Mars", "Global", "https://commons.wikimedia.org/wiki/Special:FilePath/Bruno_Mars,_Las_Vegas_2010.jpg?width=300", 0xFFD97706),
            ArtistSeed("Sabrina Carpenter", "Global", "", 0xFFF43F5E),
            ArtistSeed("Coldplay", "Global", "https://commons.wikimedia.org/wiki/Special:FilePath/ColdplayBBC071221_(cropped).jpg?width=300", 0xFF0EA5E9),
            ArtistSeed("Yoasobi", "Global", "", 0xFFDB2777)
        )

        val ONBOARDING_STYLES: List<Pair<String, String>> = listOf(
            "Melody" to "Soulful & emotional tunes",
            "Lo-Fi" to "Chill beats & midnight study",
            "Anime" to "Anime OSTs, J-Pop & openings",
            "Instrumental" to "Piano, strings & pure BGM",
            "Acoustic" to "Unplugged guitars & soft vocals",
            "Mass & Beats" to "High-energy cinema & bass",
            "Phonk" to "Heavy gym & drift bass",
            "Hip Hop & Rap" to "Bars, trap & street anthems",
            "Indie" to "Independent bands & fresh sounds",
            "Pop & R&B" to "Global charts & smooth grooves",
            "Classical" to "Timeless ragas & evergreens",
            "Romantic" to "Love ballads & duets"
        )
    }
}
