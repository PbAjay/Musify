package com.ajayrajesh.musify.ai

import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.MixPreset
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.TasteProfile
import java.util.Calendar
import kotlin.math.exp

/**
 * Multi-stage on-device personal music taste analyzer for Musify 1.3.1.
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
            setOf("melody", "acoustic", "fresh", "pop", "devotional", "classical", "feel good"),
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
            setOf("lofi", "lo-fi", "chill", "sad", "melody", "acoustic", "ambient", "slowed"),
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
        recentSearches: List<String>
    ): TasteProfile {
        val now = System.currentTimeMillis()
        val stage = getLearningStage(history.size)
        val activeMood = currentTimeMood(now)

        val artistScores = mutableMapOf<String, Double>()
        val genreScores = mutableMapOf<String, Double>()
        val songPlayCounts = mutableMapOf<String, Int>()
        var totalMs = 0L

        for (record in history) {
            songPlayCounts[record.song.id] = (songPlayCounts[record.song.id] ?: 0) + 1
        }

        val stageMultiplier = when (stage) {
            LearningStage.COLD_START -> 1.0
            LearningStage.FAST_INITIAL -> 2.35
            LearningStage.MEDIUM_ADAPTIVE -> 1.45
            LearningStage.HIGH_PRECISION -> 1.0
        }

        history.forEachIndexed { index, record ->
            val effectiveMs = record.listenedMs.coerceAtLeast(if (record.skippedEarly) 5_000L else 30_000L)
            totalMs += effectiveMs

            val ageHours = ((now - record.playedAt).coerceAtLeast(0L)) / (1000.0 * 60.0 * 60.0)
            val recencyWeight = 0.65 + 2.2 * exp(-ageHours / 48.0)

            val isRecentSession = index >= (history.size - 5).coerceAtLeast(0)
            val sessionBoost = if (isRecentSession) 1.35 else 1.0

            val durationMs = (record.song.durationSec * 1000L).coerceAtLeast(1L)
            val completionRatio = if (record.song.durationSec > 0L) {
                (effectiveMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.5)
            } else {
                if (record.completed) 1.0 else if (record.skippedEarly) 0.12 else 0.55
            }

            val repeatCount = songPlayCounts[record.song.id] ?: 1
            val replayBonus = (repeatCount - 1).coerceAtMost(4) * 1.75

            val engagementScore = when {
                record.skippedEarly || completionRatio < 0.18 -> -4.5 * recencyWeight
                record.completed || completionRatio >= 0.80 -> (6.5 + replayBonus) * recencyWeight * sessionBoost
                completionRatio >= 0.45 -> (3.5 + replayBonus * 0.5) * recencyWeight * sessionBoost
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
            .take(8)
            .map { it.key to it.value.toInt().coerceAtLeast(1) }

        val topGenres = genreScores.entries
            .filter { it.value > 0.5 }
            .sortedByDescending { it.value }
            .take(8)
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

    fun rankUpcomingCandidates(
        candidates: List<Song>,
        currentSong: Song?,
        history: List<ListeningRecord>,
        likedSongs: List<Song>,
        nowMs: Long = System.currentTimeMillis()
    ): List<Song> {
        if (candidates.isEmpty()) return emptyList()

        val profile = analyze(history, likedSongs, emptyList())
        val artistRankMap = profile.topArtists.toMap()
        val genreRankMap = profile.topGenres.toMap()
        val likedIds = likedSongs.mapTo(mutableSetOf()) { it.id }
        val activeMood = currentTimeMood(nowMs)

        val recentPlayedIds = history.takeLast(8).mapTo(mutableSetOf()) { it.song.id }
        val heavilySkippedArtists = history
            .filter { it.skippedEarly }
            .groupingBy { primaryArtist(it.song.artist).lowercase() }
            .eachCount()
            .filterValues { it >= 2 }
            .keys

        val currentSignals = currentSong?.let { extractRichSignals(it).map(String::lowercase).toSet() }.orEmpty()
        val currentArtist = currentSong?.let { primaryArtist(it.artist).lowercase() }.orEmpty()

        return candidates
            .distinctBy { it.id }
            .filterNot { it.id == currentSong?.id }
            .sortedByDescending { candidate ->
                var score = 0.0
                val candArtist = primaryArtist(candidate.artist)
                val candArtistLower = candArtist.lowercase()
                val candSignals = extractRichSignals(candidate).map(String::lowercase)

                score += (artistRankMap[candArtist] ?: 0) * 2.2
                for (sig in candSignals) {
                    score += (genreRankMap[sig] ?: 0) * 1.5
                    if (sig in currentSignals) score += 8.0
                    if (sig in activeMood.preferredTags) score += 4.5
                }

                if (currentArtist.isNotBlank() && candArtistLower == currentArtist) {
                    score += 6.5
                }

                if (candidate.id in likedIds) score += 7.0
                if (candidate.id in recentPlayedIds) score -= 25.0
                if (candArtistLower in heavilySkippedArtists) score -= 18.0

                score
            }
    }

    fun buildPersonalMixes(
        history: List<ListeningRecord>,
        likedSongs: List<Song>,
        recentSearches: List<String> = emptyList()
    ): List<MixPreset> {
        val profile = analyze(history, likedSongs, recentSearches)
        val stage = getLearningStage(history.size)
        val mood = currentTimeMood()
        val mixes = mutableListOf<MixPreset>()

        val topArtist = profile.topArtists.firstOrNull()?.first
        val secondArtist = profile.topArtists.getOrNull(1)?.first
        val topVibe = profile.topGenres.firstOrNull()?.first

        if (topArtist != null) {
            mixes.add(
                MixPreset(
                    id = "ai_daily_mix_1",
                    title = "Today's AI Mix • $topArtist",
                    subtitle = "${stage.label} • Tailored to your plays",
                    query = if (topVibe != null) "$topArtist $topVibe songs" else "$topArtist hit songs",
                    category = "Today's AI",
                    accentHex = 0xFF7C4DFF,
                    secondaryHex = 0xFF1E1438
                )
            )
        }

        if (topVibe != null) {
            val prettyVibe = topVibe.replaceFirstChar { it.uppercase() }
            mixes.add(
                MixPreset(
                    id = "ai_vibe_mix_2",
                    title = "Your $prettyVibe Wave",
                    subtitle = "Matched from your ${history.size.coerceAtLeast(1)} recent plays",
                    query = if (secondArtist != null) "$prettyVibe $secondArtist songs" else "$prettyVibe best songs 2026",
                    category = "Today's AI",
                    accentHex = 0xFF00BFA5,
                    secondaryHex = 0xFF0E2925
                )
            )
        }

        mixes.add(
            MixPreset(
                id = "ai_mood_now_3",
                title = "AI ${mood.label}",
                subtitle = if (topArtist != null) "Blended with $topArtist & ${mood.label.lowercase()}" else "Curated for right now",
                query = if (topArtist != null) "$topArtist ${mood.label.lowercase()} songs" else mood.defaultQuery,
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
            id = "mood_rainy_nostalgia",
            title = "Rainy Day & Nostalgia",
            subtitle = "Classic comfort & emotional tracks",
            query = "Rainy Day Evergreen Melody Songs",
            category = "Moods",
            accentHex = 0xFF69F0AE,
            secondaryHex = 0xFF0D2B1D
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

        if (a1 != null && g1 != null) add("$a1 $g1 songs")
        if (a1 != null) add("$a1 best songs")
        if (a2 != null) add("$a2 hit songs")
        if (g1 != null) add("$g1 trending songs 2026")
        if (a3 != null && g2 != null) add("$a3 $g2 mix")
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
    }.distinct().take(6)

    private fun extractRichSignals(song: Song): List<String> {
        val signals = linkedSetOf<String>()
        for (t in song.tags) {
            val clean = t.trim().lowercase()
            if (clean.isNotBlank()) signals.add(clean)
        }

        val haystack = "${song.title} ${song.artist} ${song.album}".lowercase()
        val keywordMap = mapOf(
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
            "classical" to "classical",
            "devotional" to "devotional",
            "party" to "party",
            "workout" to "workout",
            "gym" to "workout"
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
}
