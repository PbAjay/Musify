
package com.ajayrajesh.musify.ai

import com.ajayrajesh.musify.data.YouTubeMetadataNormalizer
import com.ajayrajesh.musify.model.ArtistSeed
import com.ajayrajesh.musify.model.DetectedEmotion
import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.MixPreset
import com.ajayrajesh.musify.model.OnboardingPreferences
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.RecommendationResult
import com.ajayrajesh.musify.model.Song
import com.ajayrajesh.musify.model.TasteProfile
import java.util.Calendar
import kotlin.math.exp
import kotlin.math.ln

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
            setOf("melody", "acoustic", "fresh", "pop", "devotional", "classical", "feel good", "piano", "flute", "calm"),
            "Fresh Morning Melody Hit Songs"
        ),
        AFTERNOON(
            "Afternoon Groove",
            setOf("pop", "hits", "trending", "mass", "kuthu", "dance", "hip hop", "workout", "high energy"),
            "Trending Hit Songs"
        ),
        EVENING(
            "Evening Drive",
            setOf("romantic", "melody", "indie", "r&b", "rock", "malayalam", "tamil", "hindi", "guitar", "emotional"),
            "Soulful Evening Drive Songs"
        ),
        LATE_NIGHT(
            "Late Night Vibes",
            setOf("lofi", "lo-fi", "chill", "sad", "melody", "acoustic", "ambient", "slowed", "anime", "piano", "emotional"),
            "Late Night Chill Lo-Fi Melody Songs"
        )
    }

    fun getLearningStage(historySize: Int): LearningStage = when {
        historySize <= 0 -> LearningStage.COLD_START
        historySize <= 5 -> LearningStage.FAST_INITIAL
        historySize <= 24 -> LearningStage.MEDIUM_ADAPTIVE
        else -> LearningStage.HIGH_PRECISION
    }

    fun getQualityLearningStage(history: List<ListeningRecord>): LearningStage {
        val uniqueSongs = history.map { it.song.id }.distinct().size
        val uniqueArtists = history.map { primaryArtist(it.song.artist).lowercase() }.filter { it.isNotBlank() }.distinct().size
        return when {
            uniqueSongs <= 0 -> LearningStage.COLD_START
            uniqueSongs <= 5 || uniqueArtists < 2 -> LearningStage.FAST_INITIAL
            uniqueSongs <= 20 || uniqueArtists < 5 -> LearningStage.MEDIUM_ADAPTIVE
            else -> LearningStage.HIGH_PRECISION
        }
    }

    fun computeConfidence(history: List<ListeningRecord>, likedSongs: List<Song>): Float {
        val uniqueSongs = (history.map { it.song.id } + likedSongs.map { it.id }).distinct().size
        val uniqueArtists = (history.map { primaryArtist(it.song.artist).lowercase() } +
            likedSongs.map { primaryArtist(it.artist).lowercase() }).filter { it.isNotBlank() }.distinct().size
        val songFactor = (uniqueSongs / 30f).coerceIn(0f, 1f)
        val diversityFactor = (uniqueArtists / 10f).coerceIn(0f, 1f)
        return (0.15f + 0.45f * songFactor + 0.40f * diversityFactor).coerceIn(0.15f, 0.98f)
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
        val stage = getQualityLearningStage(history)
        val activeMood = currentTimeMood(now)

        val artistScores = mutableMapOf<String, Double>()
        val genreScores = mutableMapOf<String, Double>()
        val emotionScores = mutableMapOf<String, Double>()
        val directorScores = mutableMapOf<String, Double>()
        val songPlayCounts = mutableMapOf<String, Int>()
        var totalMs = 0L

        onboarding.favoriteArtists.forEach { artist ->
            val clean = artist.trim()
            if (clean.isNotBlank()) {
                artistScores[clean] = (artistScores[clean] ?: 0.0) + 12.0
            }
        }
        onboarding.favoriteStyles.forEach { style ->
            val clean = style.trim().lowercase()
            if (clean.isNotBlank()) {
                genreScores[clean] = (genreScores[clean] ?: 0.0) + 12.0
                emotionScores[clean] = (emotionScores[clean] ?: 0.0) + 8.0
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

        history.forEachIndexed { index, record ->
            val cappedMs = if (record.song.durationSec > 0L) {
                record.listenedMs.coerceIn(0L, record.song.durationSec * 1000L)
            } else {
                record.listenedMs.coerceIn(0L, 600_000L)
            }
            totalMs += cappedMs

            val ageHours = ((now - record.playedAt).coerceAtLeast(0L)) / (1000.0 * 60.0 * 60.0)
            val recencyWeight = 0.65 + 2.4 * exp(-ageHours / 36.0)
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
                val primaryFactor = if (artistIdx == 0) 1.0 else 0.7
                artistScores[artist] = (artistScores[artist] ?: 0.0) + engagementScore * primaryFactor
                // Only score verified structured composer/director credits (never assume singer == director)
                for (tag in record.song.tags) {
                    val lowTag = tag.trim()
                    if (lowTag.startsWith("composer:", ignoreCase = true) || lowTag.startsWith("director:", ignoreCase = true)) {
                        val creditName = lowTag.substringAfter(":").trim()
                        if (creditName.length >= 2) {
                            directorScores[creditName] = (directorScores[creditName] ?: 0.0) + engagementScore * 1.15
                        }
                    }
                }
            }

            val signals = extractRichSignals(record.song)
            for (tag in signals.typeAndGenre) {
                val moodAlignment = if (tag.lowercase() in activeMood.preferredTags) 1.25 else 1.0
                genreScores[tag] = (genreScores[tag] ?: 0.0) + engagementScore * moodAlignment
            }
            for (emo in signals.emotions) {
                emotionScores[emo] = (emotionScores[emo] ?: 0.0) + engagementScore * 1.2
            }
        }

        for (song in likedSongs) {
            extractArtists(song.artist).forEachIndexed { idx, artist ->
                val bonus = if (idx == 0) 13.0 else 8.0
                artistScores[artist] = (artistScores[artist] ?: 0.0) + bonus
                for (tag in song.tags) {
                    val lowTag = tag.trim()
                    if (lowTag.startsWith("composer:", ignoreCase = true) || lowTag.startsWith("director:", ignoreCase = true)) {
                        val creditName = lowTag.substringAfter(":").trim()
                        if (creditName.length >= 2) {
                            directorScores[creditName] = (directorScores[creditName] ?: 0.0) + bonus
                        }
                    }
                }
            }
            val signals = extractRichSignals(song)
            for (tag in signals.typeAndGenre) {
                genreScores[tag] = (genreScores[tag] ?: 0.0) + 9.0
            }
            for (emo in signals.emotions) {
                emotionScores[emo] = (emotionScores[emo] ?: 0.0) + 9.0
            }
        }

        val knownSearchGenres = setOf(
            "malayalam", "tamil", "hindi", "telugu", "kannada", "english",
            "melody", "lo-fi", "lofi", "phonk", "hip hop", "rap", "pop",
            "rock", "indie", "acoustic", "mass", "kuthu", "romantic", "chill",
            "classical", "anime", "piano", "instrumental", "r&b", "bgm"
        )
        recentSearches.take(8).forEachIndexed { idx, rawQuery ->
            val q = rawQuery.trim().lowercase()
            if (!q.contains("http", ignoreCase = true) && q.length in 3..38) {
                val searchRecency = (1.0 - idx * 0.08).coerceAtLeast(0.4)
                for (g in knownSearchGenres) {
                    if (q.contains(g)) {
                        val canon = if (g == "lofi") "lo-fi" else g
                        genreScores[canon] = (genreScores[canon] ?: 0.0) + (5.5 * searchRecency)
                    }
                }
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

        val topEmotions = emotionScores.entries
            .filter { it.value > 0.5 }
            .sortedByDescending { it.value }
            .take(6)
            .map { it.key to it.value.toInt().coerceAtLeast(1) }

        val topDirectors = directorScores.entries
            .filter { it.value > 0.5 }
            .sortedByDescending { it.value }
            .take(6)
            .map { it.key to it.value.toInt().coerceAtLeast(1) }

        val recommendedQueries = buildSmartQueries(
            topArtists = topArtists,
            topGenres = topGenres,
            topEmotions = topEmotions,
            topDirectors = topDirectors,
            activeMood = activeMood,
            stage = stage,
            latestSong = history.firstOrNull()?.song
        )

        return TasteProfile(
            topArtists = topArtists,
            topGenres = topGenres,
            topEmotions = topEmotions,
            topDirectors = topDirectors,
            totalPlays = history.size,
            totalMinutesListened = totalMs / 60_000L,
            recommendedQueries = recommendedQueries
        )
    }

    /**
     * TasteEngine 2.0 Multi-Signal Cross-Artist Similarity & Diversity Ranker.
     * Prevents single-artist domination (e.g., playing one song finds similar style/genre/emotion/energy
     * across OTHER artists, enforces max 2 consecutive songs per artist, and attaches explainable reasons).
     */
    fun rankUpcomingWithReasons(
        candidates: List<Song>,
        currentSong: Song?,
        history: List<ListeningRecord>,
        likedSongs: List<Song>,
        onboarding: OnboardingPreferences = OnboardingPreferences(),
        nowMs: Long = System.currentTimeMillis(),
        maxConsecutiveSameArtist: Int = 1,
        recentExclusionCount: Int = 30,
        vibeVectors: Map<String, AudioVibeVector> = emptyMap()
    ): List<RecommendationResult> {
        if (candidates.isEmpty()) return emptyList()

        val profile = analyze(history, likedSongs, emptyList(), onboarding)
        val confidence = computeConfidence(history, likedSongs)
        val artistRankMap = profile.topArtists.associate { it.first.lowercase() to it.second }
        val genreRankMap = profile.topGenres.associate { it.first.lowercase() to it.second }
        val emotionRankMap = profile.topEmotions.associate { it.first.lowercase() to it.second }
        val directorRankMap = profile.topDirectors.associate { it.first.lowercase() to it.second }
        val likedIds = likedSongs.mapTo(mutableSetOf()) { it.id }
        val activeMood = currentTimeMood(nowMs)
        val liveEmotion = detectCurrentEmotion(history, currentSong)

        val recentPlayedIds = history.take(recentExclusionCount).mapTo(mutableSetOf()) { it.song.id }
        val completedArtistAffinity = mutableMapOf<String, Double>()
        val skippedArtistCounts = mutableMapOf<String, Int>()
        for (rec in history) {
            val allArtists = splitAllArtists(rec.song.artist)
            for (art in allArtists) {
                if (rec.skippedEarly) {
                    skippedArtistCounts[art] = (skippedArtistCounts[art] ?: 0) + 1
                } else if (rec.completed || rec.listenedMs >= 45_000L) {
                    completedArtistAffinity[art] = (completedArtistAffinity[art] ?: 0.0) + if (rec.completed) 1.5 else 0.8
                }
            }
        }
        for (liked in likedSongs) {
            for (art in splitAllArtists(liked.artist)) {
                completedArtistAffinity[art] = (completedArtistAffinity[art] ?: 0.0) + 2.2
            }
        }
        val heavilySkippedArtists = skippedArtistCounts.filterValues { it >= 2 }.keys

        val currentSignals = currentSong?.let { extractRichSignals(it) }
        val currentGenres = currentSignals?.typeAndGenre.orEmpty()
        val currentEmotions = currentSignals?.emotions.orEmpty()
        val currentArtist = currentSong?.let { primaryArtist(it.artist).lowercase() }.orEmpty()
        val currentDirectors = currentSong?.tags.orEmpty().mapNotNull { t ->
            val lt = t.lowercase()
            when {
                lt.startsWith("composer:") -> t.substringAfter(":").trim().lowercase()
                lt.startsWith("director:") -> t.substringAfter(":").trim().lowercase()
                else -> null
            }
        }.filter { it.isNotBlank() }.toSet()
        val currentVibeVec = currentSong?.let { s ->
            vibeVectors[s.id] ?: estimateAudioVibeVector(s, currentSignals)
        }
        val liveVibeQuery = buildLiveVibeQuery(activeMood, liveEmotion, currentVibeVec)
        val recentArtistCounts = history.take(20)
            .groupingBy { primaryArtist(it.song.artist).lowercase() }
            .eachCount()

        val scored = candidates
            .distinctBy { it.id }
            .filterNot { it.id == currentSong?.id }
            .map { candidate ->
                val candArtistLower = primaryArtist(candidate.artist).lowercase()
                val candSignals = extractRichSignals(candidate)

                // 1. Genre & musical style similarity (cross-artist)
                var genreScore = 0.0
                var sharedGenre: String? = null
                for (tag in candSignals.typeAndGenre) {
                    genreScore += ln(1.0 + (genreRankMap[tag] ?: 0).toDouble()) * 5.2
                    if (tag in currentGenres) {
                        genreScore += 13.0
                        if (sharedGenre == null) sharedGenre = tag
                    }
                    if (tag in activeMood.preferredTags) genreScore += 4.5
                }

                // 2. Multi-emotion & live mood alignment
                var emotionScore = 0.0
                var sharedEmotion: String? = null
                for (emo in candSignals.emotions) {
                    emotionScore += ln(1.0 + (emotionRankMap[emo] ?: 0).toDouble()) * 5.6
                    if (emo in currentEmotions) {
                        emotionScore += 13.5
                        if (sharedEmotion == null) sharedEmotion = emo
                    }
                }
                if (liveEmotion.label.lowercase().split(" ").any { w -> w.length >= 4 && candSignals.emotions.any { it.contains(w) } }) {
                    emotionScore += 6.5
                }

                // 3. Controlled multi-artist, co-artist & composer score (learns ALL artists & completion rate)
                val candAllArtists = splitAllArtists(candidate.artist)
                val bestCoArtistCompletion = candAllArtists.maxOfOrNull { a -> completedArtistAffinity[a] ?: 0.0 } ?: 0.0
                val rawArtistPref = ln(1.0 + (artistRankMap[candArtistLower] ?: 0).toDouble()) * 3.8 +
                    ln(1.0 + bestCoArtistCompletion) * 5.2
                val candidateDirectors = candidate.tags.mapNotNull { t ->
                    val lt = t.lowercase()
                    when {
                        lt.startsWith("composer:") -> t.substringAfter(":").trim().lowercase()
                        lt.startsWith("director:") -> t.substringAfter(":").trim().lowercase()
                        else -> null
                    }
                }.filter { it.isNotBlank() }
                val matchedDirectorHits = candidateDirectors.maxOfOrNull { d -> directorRankMap[d] ?: 0 }
                    ?: (directorRankMap[candArtistLower] ?: 0)
                val sharesCurrentDirector = currentDirectors.isNotEmpty() &&
                    (candidateDirectors.any { it in currentDirectors } || candArtistLower in currentDirectors)
                val rawDirectorPref = ln(1.0 + matchedDirectorHits.toDouble()) * 4.2 +
                    if (sharesCurrentDirector) 10.0 else 0.0
                var artistScore = rawArtistPref + rawDirectorPref

                // 4. Cross-artist musical similarity, VibeAttributesFilter affinity & discovery boost
                val candVibeVec = vibeVectors[candidate.id] ?: estimateAudioVibeVector(candidate, candSignals)
                val vibeAffinity = VibeAttributesFilter.targetAffinityScore(candVibeVec, liveVibeQuery).toDouble()
                var similarityScore = vibeAffinity * 14.0
                var diversityScore = 0.0
                val isSameAsCurrent = currentArtist.isNotBlank() && candArtistLower == currentArtist
                val hasMusicalMatch = sharedGenre != null || sharedEmotion != null

                val currentLangTags = currentGenres.filter { it in LANGUAGE_TAGS }.toSet()
                val candLangTags = candSignals.typeAndGenre.filter { it in LANGUAGE_TAGS }.toSet()
                val sharesLanguage = currentLangTags.isNotEmpty() && candLangTags.any { it in currentLangTags }
                val conflictsLanguage = currentLangTags.isNotEmpty() && candLangTags.isNotEmpty() && !sharesLanguage

                if (sharesLanguage) {
                    similarityScore += 14.0
                } else if (conflictsLanguage) {
                    // Strongly demote off-language unrelated tracks so they don't hijack Up Next
                    similarityScore -= 14.0
                }

                if (!isSameAsCurrent && hasMusicalMatch) {
                    // Strong boost for DIFFERENT artist sharing the same musical vibe/style!
                    similarityScore += 16.0
                    diversityScore += 9.5
                } else if (isSameAsCurrent) {
                    // Mild penalty only (the diversity scheduler already enforces maxConsecutiveSameArtist = 1),
                    // so related same-artist tracks are NEVER pushed below zero-relevance unrelated songs!
                    diversityScore -= 4.5
                } else if (!hasMusicalMatch && !sharesLanguage && rawArtistPref < 1.0 && rawDirectorPref < 1.0) {
                    // Unrelated track with zero genre, emotion, language, artist, or director link
                    similarityScore -= 10.0
                }

                // Fresh artist discovery bonus if not heavily played recently
                val recentArtCount = recentArtistCounts[candArtistLower] ?: 0
                if (recentArtCount == 0 && hasMusicalMatch) {
                    diversityScore += 6.0
                } else {
                    diversityScore -= recentArtCount * 6.5
                }

                // 5. Engagement & safety adjustments
                var total = genreScore + emotionScore + artistScore + similarityScore + diversityScore
                if (candidate.id in likedIds) total += 6.5
                if (candidate.id in recentPlayedIds) total -= 45.0
                if (candArtistLower in heavilySkippedArtists) total -= 28.0

                val reason = when {
                    !isSameAsCurrent && sharedGenre != null && sharedEmotion != null ->
                        "Matches $sharedGenre & $sharedEmotion vibe from a fresh artist"
                    !isSameAsCurrent && sharedGenre != null ->
                        "Similar $sharedGenre style to your current track"
                    !isSameAsCurrent && sharedEmotion != null ->
                        "Matches your $sharedEmotion listening mood"
                    rawDirectorPref > rawArtistPref && rawDirectorPref > 2.0 ->
                        "Selected through your preferred composer & sound style"
                    recentArtCount == 0 ->
                        "Discovery pick tailored to your ${liveEmotion.label} vibe"
                    else ->
                        "Recommended for your ${activeMood.label} session"
                }

                RecommendationResult(
                    song = candidate,
                    totalScore = total.toFloat(),
                    genreScore = genreScore.toFloat(),
                    emotionScore = emotionScore.toFloat(),
                    artistScore = artistScore.toFloat(),
                    similarityScore = similarityScore.toFloat(),
                    diversityScore = diversityScore.toFloat(),
                    confidence = confidence,
                    recommendationReason = reason
                )
            }
            .sortedByDescending { it.totalScore }

        // Two-pass greedy diversity scheduler:
        // Enforces maxConsecutiveSameArtist AND caps any single artist to max 2 appearances
        // within the first 12 upcoming tracks so one artist/director never dominates Up Next.
        val remaining = scored.toMutableList()
        val diversified = mutableListOf<RecommendationResult>()
        val artistTotalCounts = mutableMapOf<String, Int>()
        var lastArtist = currentArtist
        var consecutiveCount = if (currentArtist.isNotBlank()) 1 else 0

        while (remaining.isNotEmpty()) {
            val perArtistWindowCap = if (diversified.size < 12) 2 else 4
            var pickIdx = remaining.indexOfFirst { item ->
                val art = primaryArtist(item.song.artist).lowercase()
                val totalForArt = artistTotalCounts[art] ?: 0
                art.isBlank() ||
                    ((art != lastArtist || consecutiveCount < maxConsecutiveSameArtist) && totalForArt < perArtistWindowCap)
            }
            if (pickIdx < 0) {
                // Relax total cap while still respecting maxConsecutiveSameArtist
                pickIdx = remaining.indexOfFirst { item ->
                    val art = primaryArtist(item.song.artist).lowercase()
                    art.isBlank() || art != lastArtist || consecutiveCount < maxConsecutiveSameArtist
                }
            }
            if (pickIdx < 0) {
                // Only keep a minimal safety tail if the queue has fewer than 4 tracks total
                if (diversified.size < 4) {
                    pickIdx = 0
                } else {
                    break
                }
            }
            val chosen = remaining.removeAt(pickIdx)
            diversified.add(chosen)
            val art = primaryArtist(chosen.song.artist).lowercase()
            if (art.isNotBlank()) {
                artistTotalCounts[art] = (artistTotalCounts[art] ?: 0) + 1
            }
            if (art.isNotBlank() && art == lastArtist) {
                consecutiveCount++
            } else {
                lastArtist = art
                consecutiveCount = if (art.isNotBlank()) 1 else 0
            }
        }
        return diversified
    }

    fun rankUpcomingCandidates(
        candidates: List<Song>,
        currentSong: Song?,
        history: List<ListeningRecord>,
        likedSongs: List<Song>,
        onboarding: OnboardingPreferences = OnboardingPreferences(),
        nowMs: Long = System.currentTimeMillis()
    ): List<Song> {
        return rankUpcomingWithReasons(
            candidates = candidates,
            currentSong = currentSong,
            history = history,
            likedSongs = likedSongs,
            onboarding = onboarding,
            nowMs = nowMs
        ).map { it.song }
    }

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
        val latestSignals = latestSong?.let { extractRichSignals(it) }
        val latestEmotion = latestSignals?.emotions?.firstOrNull()
        val latestGenre = latestSignals?.typeAndGenre?.firstOrNull()

        val genres = profile.topGenres.map { it.first }
        val emotions = profile.topEmotions.map { it.first }
        val directors = profile.topDirectors.map { it.first }
        val artists = profile.topArtists.map { it.first }

        val shift = if (genres.isNotEmpty()) history.size % genres.size else 0
        val rotatedGenres = if (genres.isNotEmpty()) {
            genres.drop(shift) + genres.take(shift)
        } else emptyList()

        val g1 = latestGenre ?: rotatedGenres.getOrNull(0)
        val g2 = rotatedGenres.getOrNull(1) ?: rotatedGenres.getOrNull(0)
        val e1 = latestEmotion ?: emotions.firstOrNull()
        val d1 = directors.firstOrNull() ?: artists.firstOrNull()

        val vibeLabel = listOfNotNull(
            e1?.replaceFirstChar { it.uppercase() },
            g1?.replaceFirstChar { it.uppercase() }
        ).distinct().joinToString(" & ").ifBlank { mood.label }

        val songRefText = latestSong?.let {
            val shortTitle = it.title.substringBefore("(").substringBefore("[").trim().take(24)
            "From \"$shortTitle\""
        } ?: stage.label

        mixes.add(
            MixPreset(
                id = "ai_vibe_mix_${history.size}",
                title = "AI $vibeLabel Mix",
                subtitle = "$songRefText • Multi-artist ${stage.label.lowercase()}",
                query = buildString {
                    if (e1 != null) append("$e1 ")
                    if (g1 != null) append("$g1 ")
                    if (g2 != null && g2 != g1) append("$g2 ")
                    append("songs")
                }.trim(),
                category = "Today's AI",
                accentHex = 0xFF7C4DFF,
                secondaryHex = 0xFF1E1438
            )
        )

        val typeOrGenre = g2 ?: g1 ?: "melody"
        val prettyType = typeOrGenre.replaceFirstChar { it.uppercase() }
        mixes.add(
            MixPreset(
                id = "ai_type_genre_${history.size}",
                title = "$prettyType & Soundscape",
                subtitle = "Type, genre & instrument picks • ${history.size.coerceAtLeast(1)} plays",
                query = "$prettyType ${e1 ?: "vibe"} songs mix",
                category = "Today's AI",
                accentHex = 0xFF00BFA5,
                secondaryHex = 0xFF0E2925
            )
        )

        val moodTitle = if (d1 != null) {
            "AI ${mood.label} • $d1 & Co."
        } else {
            "AI ${mood.label}"
        }
        mixes.add(
            MixPreset(
                id = "ai_director_mood_${history.size}",
                title = moodTitle,
                subtitle = "Director, emotion & ${mood.label.lowercase()} blend",
                query = if (d1 != null) {
                    "${mood.label.lowercase()} ${g1 ?: "songs"} $d1 mix"
                } else {
                    mood.defaultQuery
                },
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
            query = "Feel Good Upbeat Hit Songs Mix",
            category = "Moods",
            accentHex = 0xFFFFB300,
            secondaryHex = 0xFF332406
        ),
        MixPreset(
            id = "mood_high_energy",
            title = "Mass & High Energy",
            subtitle = "Heavy beats, workout & hype tracks",
            query = "Mass High Energy Workout Beat Songs Mix",
            category = "Moods",
            accentHex = 0xFFFF3D00,
            secondaryHex = 0xFF361006
        ),
        MixPreset(
            id = "mood_soulful_melody",
            title = "Soulful Melody",
            subtitle = "Romantic & acoustic favorites",
            query = "Soulful Romantic Melody Hit Songs Mix",
            category = "Moods",
            accentHex = 0xFFE040FB,
            secondaryHex = 0xFF2D0F33
        ),
        MixPreset(
            id = "mood_focus_study",
            title = "Deep Focus & Study",
            subtitle = "Instrumental & distraction-free flow",
            query = "Deep Focus Lo-Fi Study Beats Instrumental Mix",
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

    fun buildArtistRadioPresets(
        history: List<ListeningRecord>,
        likedSongs: List<Song>,
        onboarding: OnboardingPreferences = OnboardingPreferences()
    ): List<MixPreset> {
        val profile = analyze(history, likedSongs, emptyList(), onboarding)
        val palette = listOf(
            0xFF8B5CF6L to 0xFF3B82F6L,
            0xFF6366F1L to 0xFF312E81L,
            0xFFE11D48L to 0xFF881337L,
            0xFF10B981L to 0xFF065F46L,
            0xFFEC4899L to 0xFF831843L,
            0xFF0284C7L to 0xFF1E3A8AL,
            0xFFD97706L to 0xFF92400EL,
            0xFF7C3AEDL to 0xFF4C1D95L,
            0xFFDC2626L to 0xFF7F1D1DL,
            0xFF0D9488L to 0xFF134E4AL
        )

        val defaultArtists = listOf(
            "Anirudh Ravichander",
            "A.R. Rahman",
            "Arijit Singh",
            "Sushin Shyam",
            "Jakes Bejoy",
            "Shreya Ghoshal",
            "The Weeknd",
            "Shakira",
            "Lil Peep",
            "ARJN"
        )

        val mergedNames = buildList {
            profile.topArtists.map { it.first }.forEach { add(it) }
            onboarding.favoriteArtists.forEach { add(it) }
            defaultArtists.forEach { add(it) }
        }
            .map { it.trim() }
            .filter {
                it.length >= 2 &&
                    !it.equals("Unknown Artist", ignoreCase = true) &&
                    !it.equals("Release", ignoreCase = true)
            }
            .distinctBy { it.lowercase() }
            .take(14)

        val seedPhotoMap = ONBOARDING_ARTISTS.associate { it.name.lowercase() to it.imageUrl }

        return mergedNames.mapIndexed { idx, artist ->
            val (c1, c2) = palette[idx % palette.size]
            val idSlug = artist.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
            MixPreset(
                id = "artist_radio_$idSlug",
                title = "$artist Radio",
                subtitle = "Only $artist tracks • Artist Radio",
                query = "$artist best hit songs",
                category = "Artist Radio",
                accentHex = c1,
                secondaryHex = c2,
                artistName = artist,
                artistImageUrl = seedPhotoMap[artist.lowercase()].orEmpty(),
                strictArtistOnly = true
            )
        }
    }

    fun buildInstantPrefixMatches(
        prefix: String,
        history: List<ListeningRecord>,
        likedSongs: List<Song>,
        playlists: List<Playlist>
    ): List<Song> {
        val q = prefix.trim().lowercase()
        if (q.isBlank()) return emptyList()

        val orderedPool = buildList {
            history.forEach { add(it.song) }
            likedSongs.forEach { add(it) }
            playlists.forEach { pl -> pl.songs.forEach { add(it) } }
        }.distinctBy { it.id }

        return orderedPool.mapNotNull { song ->
            val title = song.title.lowercase()
            val artist = song.artist.lowercase()
            val score = when {
                title.startsWith(q) -> 100
                artist.startsWith(q) -> 90
                title.split(" ").any { it.startsWith(q) } -> 80
                artist.split(" ").any { it.startsWith(q) } -> 72
                q.length >= 2 && title.contains(q) -> 55
                q.length >= 2 && artist.contains(q) -> 45
                else -> 0
            }
            if (score > 0) song to score else null
        }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(6)
    }

    fun detectSearchArtistCandidate(
        rawQuery: String,
        results: List<Song>,
        artistStudioNames: Collection<String> = emptyList()
    ): String? {
        val cleaned = rawQuery.trim()
            .replace(
                Regex("\\b(songs|song|mix|playlist|radio|hits|hit|best|top|official|audio|music|all|tracks)\\b", RegexOption.IGNORE_CASE),
                ""
            )
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.length < 2 || results.isEmpty()) return null

        val lowerClean = cleaned.lowercase().replace(".", " ")
        val phoneticClean = YouTubeMetadataNormalizer.canonicalizePhonetic(cleaned)
        val tokens = phoneticClean.split(" ").filter { it.length >= 2 }

        // 1. Explicitly check saved Artist Studio collection + known catalog first via phonetic matching
        val studioPool = (artistStudioNames + ONBOARDING_ARTISTS.map { it.name })
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase() }
        val knownSeed = studioPool.firstOrNull { studioArtist ->
            val sp = YouTubeMetadataNormalizer.canonicalizePhonetic(studioArtist)
            sp == phoneticClean || sp.contains(phoneticClean) || phoneticClean.contains(sp)
        }

        // 2. Match against actual returned songs using phonetic equality (handles Adithya == Aditya)
        val matchedArtists = results.flatMap { extractArtists(it.artist) }
            .filter { artist ->
                !artist.equals("Unknown Artist", ignoreCase = true) &&
                    !artist.equals("Musify Artist", ignoreCase = true)
            }
            .filter { artist ->
                val aLower = artist.lowercase().replace(".", " ")
                val aPhonetic = YouTubeMetadataNormalizer.canonicalizePhonetic(artist)
                aLower == lowerClean ||
                    aPhonetic == phoneticClean ||
                    aPhonetic.contains(phoneticClean) ||
                    phoneticClean.contains(aPhonetic) ||
                    (tokens.isNotEmpty() && tokens.all { aPhonetic.contains(it) })
            }

        val canonical = matchedArtists
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key

        if (canonical != null && matchedArtists.size >= 2) {
            return canonical
        }
        if (knownSeed != null) return knownSeed
        if (canonical != null) return canonical

        // 3. If the user typed a 1–3 word name and >= 40% of top results share one primary artist,
        //    that artist is almost certainly the searched artist (even for obscure/new indie artists!)
        val dominantArtist = results.take(10)
            .map { primaryArtist(it.artist) }
            .filter { it.length >= 2 && !it.equals("Unknown Artist", true) && !it.equals("Musify Artist", true) }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
        if (dominantArtist != null && dominantArtist.value >= 4 && tokens.size in 1..3) {
            return dominantArtist.key
        }

        val explicitMixIntent = Regex("\\b(mix|playlist|radio|songs|hits)\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(rawQuery)
        if (explicitMixIntent && cleaned.length in 2..32) {
            return cleaned.split(" ").joinToString(" ") { w ->
                w.replaceFirstChar { ch -> ch.uppercase() }
            }
        }
        return null
    }

    private fun buildSmartQueries(
        topArtists: List<Pair<String, Int>>,
        topGenres: List<Pair<String, Int>>,
        topEmotions: List<Pair<String, Int>>,
        topDirectors: List<Pair<String, Int>>,
        activeMood: TimeMood,
        stage: LearningStage,
        latestSong: Song?
    ): List<String> = buildList {
        val g1 = topGenres.getOrNull(0)?.first
        val g2 = topGenres.getOrNull(1)?.first
        val e1 = topEmotions.getOrNull(0)?.first
        val d1 = topDirectors.getOrNull(0)?.first ?: topArtists.getOrNull(0)?.first
        val d2 = topDirectors.getOrNull(1)?.first ?: topArtists.getOrNull(1)?.first

        if (e1 != null && g1 != null) add("$e1 $g1 songs")
        if (g1 != null && g2 != null && g1 != g2) add("$g1 $g2 songs")
        if (g1 != null) add("$g1 trending songs 2026")
        if (d1 != null && g1 != null) add("$d1 $g1 songs")
        if (d2 != null && e1 != null) add("$d2 $e1 songs")

        if (latestSong != null) {
            val latestSig = extractRichSignals(latestSong)
            val lEmo = latestSig.emotions.firstOrNull()
            val lGen = latestSig.typeAndGenre.firstOrNull()
            if (lEmo != null || lGen != null) {
                add("${lEmo.orEmpty()} ${lGen.orEmpty()} songs".trim())
            }
        }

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

    private data class SongSignals(
        val typeAndGenre: Set<String>,
        val emotions: Set<String>
    ) {
        fun allTags(): Set<String> = typeAndGenre + emotions
    }

    private fun extractRichSignals(song: Song): SongSignals {
        val typeGenre = linkedSetOf<String>()
        val emotions = linkedSetOf<String>()

        for (t in song.tags) {
            val clean = t.trim().lowercase()
            if (clean.isNotBlank() && !clean.contains(":")) typeGenre.add(clean)
        }

        val haystack = "${song.title} ${song.artist} ${song.album} ${song.tags.joinToString(" ")}".lowercase()

        // Detect regional language directly from Unicode script in title/artist/album
        if (haystack.any { it in 'ഀ'..'ൿ' }) typeGenre.add("malayalam")
        if (haystack.any { it in '஀'..'௿' }) typeGenre.add("tamil")
        if (haystack.any { it in 'ऀ'..'ॿ' }) typeGenre.add("hindi")
        if (haystack.any { it in 'ఀ'..'౿' }) typeGenre.add("telugu")
        if (haystack.any { it in 'ಀ'..'೿' }) typeGenre.add("kannada")

        // Infer musical style & language from known composers & regional/indie artists
        val artistStyleMap = listOf(
            listOf("sushin shyam", "vishnu vijay", "jakes bejoy", "hesham abdul wahab", "rex vijayan", "gopi sundar", "shaan rahman", "bijibal", "m. jayachandran", "vineeth sreenivasan", "dabzee", "fejo", "vedan", "thirumaLi", "lil payyan", "hanumankind") to listOf("malayalam", "indie"),
            listOf("anirudh", "santhosh narayanan", "sai abhyankkar", "yuvan shankar raja", "harris jayaraj", "g. v. prakash", "dhee", "paal dabba", "saurav srisan", "pradeep kumar", "sid sriram", "a. r. rahman", "ar rahman", "ilayaraja", "sean roldan", "govind vasantha") to listOf("tamil", "melody"),
            listOf("arijit singh", "pritam", "amit trivedi", "vishal mishra", "anuv jain", "aditya rikhari", "prateek kuhad", "shreya ghoshal", "sonu nigam", "darshan raval", "jubin nautiyal", "atif aslam") to listOf("hindi", "melody")
        )
        for ((names, tags) in artistStyleMap) {
            if (names.any { n -> haystack.contains(n.lowercase()) }) {
                typeGenre.addAll(tags)
            }
        }

        val genreKeywords = listOf(
            "malayalam" to "malayalam",
            "tamil" to "tamil",
            "hindi" to "hindi",
            "telugu" to "telugu",
            "kannada" to "kannada",
            "english" to "english",
            "lofi" to "lo-fi",
            "lo-fi" to "lo-fi",
            "melody" to "melody",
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
            "guitar" to "guitar",
            "flute" to "flute",
            "violin" to "violin",
            "drums" to "drums",
            "synth" to "synth",
            "instrumental" to "instrumental",
            "classical" to "classical",
            "indie" to "indie",
            "folk" to "folk",
            "jazz" to "jazz",
            "rock" to "rock",
            "r&b" to "r&b",
            "pop" to "pop"
        )

        val emotionKeywords = listOf(
            "romantic" to "romantic",
            "love" to "romantic",
            "chembarathi" to "romantic",
            "sad" to "emotional",
            "heartbreak" to "emotional",
            "emotional" to "emotional",
            "chill" to "chill",
            "slowed" to "chill",
            "reverb" to "chill",
            "calm" to "calm",
            "peaceful" to "calm",
            "ambient" to "calm",
            "relax" to "calm",
            "high energy" to "high energy",
            "energetic" to "high energy",
            "workout" to "high energy",
            "gym" to "high energy",
            "party" to "high energy",
            "dance" to "high energy",
            "cinematic" to "cinematic",
            "score" to "cinematic",
            "motivational" to "motivational",
            "inspiring" to "motivational"
        )

        for ((needle, tag) in genreKeywords) {
            if (haystack.contains(needle)) typeGenre.add(tag)
        }
        for ((needle, emo) in emotionKeywords) {
            if (haystack.contains(needle)) emotions.add(emo)
        }

        if (emotions.isEmpty()) {
            if ("melody" in typeGenre || "acoustic" in typeGenre) emotions.add("romantic")
            else if ("lo-fi" in typeGenre || "piano" in typeGenre || "flute" in typeGenre) emotions.add("chill")
            else if ("mass" in typeGenre || "kuthu" in typeGenre || "phonk" in typeGenre || "hip hop" in typeGenre) emotions.add("high energy")
        }

        return SongSignals(typeAndGenre = typeGenre, emotions = emotions)
    }

    private fun isKnownComposerOrDirector(name: String): Boolean {
        val lower = name.lowercase()
        val known = listOf(
            "rahman", "anirudh", "sushin", "jakes bejoy", "sai abhyankkar", "ilaiyaraaja",
            "harris jayaraj", "yuvan", "pritam", "arijit", "vidyasagar", "deepak dev",
            "ouseppachan", "rex vijayan", "santhosh narayanan", "g. v. prakash", "gv prakash",
            "mithoon", "vishal mishra", "amit trivedi"
        )
        return known.any { lower.contains(it) }
    }

    private val LANGUAGE_TAGS = setOf(
        "malayalam", "tamil", "hindi", "telugu", "kannada", "punjabi",
        "english", "korean", "k-pop", "spanish", "arabic", "bengali", "marathi"
    )

    private fun extractArtists(artistField: String): List<String> =
        artistField
            .split(",", "&", " feat.", " ft.", " x ", " X ")
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }

    private fun primaryArtist(artistField: String): String =
        extractArtists(artistField).firstOrNull().orEmpty()

    companion object {
        val ONBOARDING_ARTISTS: List<ArtistSeed> = listOf(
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
            "Piano" to "Soft keys & emotional melodies",
            "Guitar" to "Acoustic & electric riffs",
            "Flute" to "Airy classical & folk winds",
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

    /**
     * Live Emotion Detection from recent listening history, current track, and time of day.
     */
    fun detectCurrentEmotion(
        history: List<ListeningRecord>,
        currentSong: Song? = null
    ): DetectedEmotion {
        val recent = buildList {
            if (currentSong != null) add(currentSong)
            history.take(8).forEach { add(it.song) }
        }
        val text = recent.joinToString(" ") { "${it.title} ${it.artist} ${it.tags.joinToString(" ")}" }.lowercase()
        val scores = mutableMapOf(
            DetectedEmotion.EUPHORIC to 0,
            DetectedEmotion.ROMANTIC to 0,
            DetectedEmotion.MELANCHOLIC to 0,
            DetectedEmotion.FOCUS to 0,
            DetectedEmotion.ENERGETIC to 0,
            DetectedEmotion.CHILL to 1
        )
        fun bump(e: DetectedEmotion, vararg kws: String) {
            kws.forEach { if (text.contains(it)) scores[e] = (scores[e] ?: 0) + 3 }
        }
        bump(DetectedEmotion.EUPHORIC, "mass", "swag", "party", "kuthu", "dance", "edm", "banger", "remix")
        bump(DetectedEmotion.ROMANTIC, "love", "romantic", "melody", "soul", "prema", "kaadhal", "ishq", "dil")
        bump(DetectedEmotion.MELANCHOLIC, "sad", "rain", "heartbreak", "alone", "emotional", "unplugged", "acoustic")
        bump(DetectedEmotion.FOCUS, "lofi", "lo-fi", "piano", "instrumental", "study", "focus", "ambient", "classical")
        bump(DetectedEmotion.ENERGETIC, "phonk", "workout", "gym", "rap", "hip hop", "drive", "rock", "bass")

        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        when (hour) {
            in 22..23, in 0..4 -> scores[DetectedEmotion.MELANCHOLIC] = (scores[DetectedEmotion.MELANCHOLIC] ?: 0) + 2
            in 5..9 -> scores[DetectedEmotion.FOCUS] = (scores[DetectedEmotion.FOCUS] ?: 0) + 2
            in 17..21 -> scores[DetectedEmotion.ENERGETIC] = (scores[DetectedEmotion.ENERGETIC] ?: 0) + 1
        }
        return scores.maxByOrNull { it.value }?.key ?: DetectedEmotion.CHILL
    }

    /**
     * 100% Dynamic Taste AI Mix Generator — zero hardcoded/pre-fixed mixes.
     * Builds fresh custom mixes from the user's selected languages, favorite artists,
     * detected live emotion, and listening history.
     */
    fun buildDynamicMixes(
        languages: List<String>,
        favoriteArtists: List<String>,
        history: List<ListeningRecord>,
        likedSongs: List<Song>,
        emotion: DetectedEmotion
    ): List<MixPreset> {
        val activeLangs = languages.ifEmpty { listOf("Malayalam", "Tamil", "Hindi", "English") }
        val primaryLang = activeLangs.first()
        val topArtists = (favoriteArtists + history.take(15).map { it.song.artist.substringBefore(",").trim() } +
            likedSongs.take(10).map { it.artist.substringBefore(",").trim() })
            .filter { it.length >= 2 && !it.equals("Unknown Artist", ignoreCase = true) }
            .distinct()

        val result = mutableListOf<MixPreset>()
        // 1. Live Emotion Mix
        result.add(
            MixPreset(
                id = "ai_emotion_${emotion.name.lowercase()}",
                title = "${emotion.label} Mix",
                subtitle = "${emotion.tagline} • $primaryLang",
                query = "$primaryLang ${emotion.queryHint}",
                category = "Mood",
                accentHex = emotion.accentHex,
                secondaryHex = emotion.secondaryHex
            )
        )
        // 2. Language-driven Dynamic Mixes
        val palettes = listOf(
            0xFF9327FFL to 0xFF3B0764L,
            0xFFEC4899L to 0xFF4C0519L,
            0xFF6366F1L to 0xFF1E1B4BL,
            0xFF0EA5E9L to 0xFF0F172AL
        )
        activeLangs.take(4).forEachIndexed { idx, lang ->
            val (c1, c2) = palettes[idx % palettes.size]
            result.add(
                MixPreset(
                    id = "ai_lang_${lang.lowercase()}",
                    title = "$lang Taste AI Mix",
                    subtitle = "Freshly generated $lang picks for you",
                    query = "$lang trending hit songs 2026",
                    category = lang,
                    accentHex = c1,
                    secondaryHex = c2
                )
            )
        }
        // 3. Top Artist Fusion Mixes
        topArtists.take(4).forEachIndexed { idx, artist ->
            val (c1, c2) = palettes[(idx + 1) % palettes.size]
            result.add(
                MixPreset(
                    id = "ai_artist_${artist.lowercase().replace(" ", "_")}",
                    title = "$artist & Similar",
                    subtitle = "Custom Taste AI blend around $artist",
                    query = "$artist best hit songs",
                    category = "Artist",
                    accentHex = c1,
                    secondaryHex = c2,
                    artistName = artist,
                    strictArtistOnly = false
                )
            )
        }
        return result.distinctBy { it.id }
    }


    /**
     * Infers a normalized 8-D [AudioVibeVector] from a song's extracted musical signals so
     * [VibeAttributesFilter] can score every candidate even before PCM decoding.
     */
    private fun splitAllArtists(rawArtist: String): List<String> =
        rawArtist.split(Regex(",|&|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bx\\b", RegexOption.IGNORE_CASE))
            .map { it.trim().lowercase() }
            .filter { it.length >= 2 && it != "unknown artist" && it != "musify artist" }
            .distinct()

    private fun estimateAudioVibeVector(song: Song, signals: SongSignals? = null): AudioVibeVector {
        val sig = signals ?: extractRichSignals(song)
        val tokens = (sig.typeAndGenre + sig.emotions + song.tags.map { it.lowercase() }).toSet()

        fun hasAny(vararg keys: String): Boolean = keys.any { k -> tokens.any { it.contains(k) } }

        val highEnergy = hasAny("mass", "kuthu", "workout", "gym", "edm", "dance", "party", "rap", "hip hop", "rock", "high energy", "energetic")
        val chill = hasAny("chill", "lofi", "lo-fi", "sleep", "calm", "soft", "late night", "ambient", "study", "focus", "peaceful")
        val melodic = hasAny("melody", "romantic", "soulful", "acoustic", "unplugged", "classical", "sad", "emotional", "ballad")
        val bassHeavy = hasAny("bass", "edm", "hip hop", "rap", "trap", "mass", "kuthu", "club", "phonk")

        val energy = when {
            highEnergy && !chill -> 0.86f
            chill -> 0.30f
            melodic -> 0.46f
            else -> 0.58f
        }
        val bpmNorm = when {
            highEnergy && !chill -> 0.66f
            chill -> 0.28f
            melodic -> 0.40f
            else -> 0.50f
        }
        val bassDensity = when {
            bassHeavy -> 0.84f
            highEnergy -> 0.72f
            melodic -> 0.36f
            else -> 0.50f
        }
        val vocalProminence = when {
            melodic -> 0.84f
            hasAny("instrumental", "piano", "flute", "bgm") -> 0.15f
            else -> 0.62f
        }
        val brightness = when {
            highEnergy -> 0.74f
            chill -> 0.32f
            melodic -> 0.54f
            else -> 0.52f
        }
        return AudioVibeVector(
            bpmNorm = bpmNorm,
            energy = energy,
            bassDensity = bassDensity,
            midWarmth = if (melodic || chill) 0.70f else 0.52f,
            trebleSparkle = brightness,
            vocalProminence = vocalProminence,
            dynamicRange = if (melodic) 0.68f else 0.46f,
            brightness = brightness
        )
    }

    /**
     * Bridges [TasteEngine]'s time-of-day mood, live detected emotion, and current track vibe
     * into a [VibeAttributeQuery] evaluated by [VibeAttributesFilter].
     */
    fun buildLiveVibeQuery(
        activeMood: TimeMood,
        liveEmotion: DetectedEmotion,
        currentVibe: AudioVibeVector?
    ): VibeAttributeQuery {
        val basePreset = when {
            liveEmotion.label.contains("Energy", true) || liveEmotion.label.contains("Hype", true) ->
                VibeMoodPreset.HIGH_ENERGY_GYM.attributes
            liveEmotion.label.contains("Late", true) || liveEmotion.label.contains("Calm", true) || liveEmotion.label.contains("Sad", true) ->
                VibeMoodPreset.LATE_NIGHT_LOFI.attributes
            liveEmotion.label.contains("Romantic", true) || liveEmotion.label.contains("Soul", true) ->
                VibeMoodPreset.ACOUSTIC_VOCAL.attributes
            activeMood == TimeMood.LATE_NIGHT -> VibeMoodPreset.LATE_NIGHT_LOFI.attributes
            activeMood == TimeMood.MORNING -> VibeMoodPreset.ACOUSTIC_VOCAL.attributes
            activeMood == TimeMood.AFTERNOON -> VibeMoodPreset.HIGH_ENERGY_GYM.attributes
            else -> VibeMoodPreset.CHILL_FOCUS.attributes
        }
        // Keep soft target attraction (no rigid min/max cutoffs that could empty a queue),
        // anchored 60% to the currently playing song's vibe and 40% to the session mood preset.
        return if (currentVibe != null) {
            VibeAttributeQuery(
                targetEnergy = currentVibe.energy * 0.6f + (basePreset.targetEnergy ?: 0.55f) * 0.4f,
                targetBpmNorm = currentVibe.bpmNorm * 0.6f + (basePreset.targetBpmNorm ?: 0.50f) * 0.4f,
                targetBass = currentVibe.bassDensity * 0.6f + (basePreset.targetBass ?: 0.50f) * 0.4f,
                targetBrightness = currentVibe.brightness * 0.6f + (basePreset.targetBrightness ?: 0.50f) * 0.4f,
                targetVocalProminence = currentVibe.vocalProminence * 0.6f + (basePreset.targetVocalProminence ?: 0.60f) * 0.4f
            )
        } else {
            VibeAttributeQuery(
                targetEnergy = basePreset.targetEnergy,
                targetBpmNorm = basePreset.targetBpmNorm,
                targetBass = basePreset.targetBass,
                targetBrightness = basePreset.targetBrightness,
                targetVocalProminence = basePreset.targetVocalProminence
            )
        }
    }
}
