package com.ajayrajesh.musify.ai

import kotlin.math.abs

/**
 * Clean-room Tuneable Audio-Feature Filter & Vibe Mood Presets
 * (inspired by `spotify-master`'s `AudioFeatures` / `TrackAttributes` min/max/target filtering).
 *
 * Bridges directly into Musify's Phase 4 [AudioVibeVector] & [QuantizedVibeRadioIndex] so
 * listeners can launch mood-tuned Vibe Radios 100% locally.
 */
data class VibeAttributeQuery(
    val minEnergy: Float? = null,
    val maxEnergy: Float? = null,
    val targetEnergy: Float? = null,
    val minBpmNorm: Float? = null,
    val maxBpmNorm: Float? = null,
    val targetBpmNorm: Float? = null,
    val minBass: Float? = null,
    val maxBass: Float? = null,
    val targetBass: Float? = null,
    val targetBrightness: Float? = null,
    val targetVocalProminence: Float? = null
) {
    fun toTargetVector(): AudioVibeVector = AudioVibeVector(
        bpmNorm = targetBpmNorm ?: 0.50f,
        energy = targetEnergy ?: 0.55f,
        bassDensity = targetBass ?: 0.50f,
        midWarmth = 0.55f,
        trebleSparkle = targetBrightness ?: 0.50f,
        vocalProminence = targetVocalProminence ?: 0.55f,
        dynamicRange = 0.50f,
        brightness = targetBrightness ?: 0.50f
    )
}

enum class VibeMoodPreset(
    val label: String,
    val subtitle: String,
    val searchSeedQuery: String,
    val attributes: VibeAttributeQuery
) {
    CHILL_FOCUS(
        label = "Chill Focus",
        subtitle = "Warm low-energy groove for study & coding",
        searchSeedQuery = "chill instrumental lofi study beats",
        attributes = VibeAttributeQuery(maxEnergy = 0.55f, targetEnergy = 0.35f, targetBpmNorm = 0.28f, targetBass = 0.42f, targetBrightness = 0.35f)
    ),
    HIGH_ENERGY_GYM(
        label = "High-Energy Gym",
        subtitle = "Punchy bass & fast tempo workout drive",
        searchSeedQuery = "high energy workout bass boosted songs",
        attributes = VibeAttributeQuery(minEnergy = 0.70f, targetEnergy = 0.90f, minBpmNorm = 0.48f, targetBpmNorm = 0.62f, targetBass = 0.88f, targetBrightness = 0.78f)
    ),
    LATE_NIGHT_LOFI(
        label = "Late Night Drift",
        subtitle = "Soft velvet mids & mellow midnight atmosphere",
        searchSeedQuery = "late night chill melody slow songs",
        attributes = VibeAttributeQuery(maxEnergy = 0.48f, targetEnergy = 0.28f, maxBpmNorm = 0.42f, targetBpmNorm = 0.25f, targetBass = 0.45f, targetBrightness = 0.28f)
    ),
    ACOUSTIC_VOCAL(
        label = "Acoustic & Vocals",
        subtitle = "Clear vocal prominence & natural dynamics",
        searchSeedQuery = "acoustic unplugged soulful vocal songs",
        attributes = VibeAttributeQuery(maxEnergy = 0.68f, targetEnergy = 0.48f, targetVocalProminence = 0.88f, targetBass = 0.32f, targetBrightness = 0.56f)
    )
}

object VibeAttributesFilter {

    fun matchesHardBounds(vec: AudioVibeVector, query: VibeAttributeQuery): Boolean {
        if (!vec.energy.isFinite() || !vec.bpmNorm.isFinite() || !vec.bassDensity.isFinite() ||
            !vec.brightness.isFinite() || !vec.vocalProminence.isFinite()
        ) return false
        if (query.minEnergy != null && vec.energy < query.minEnergy) return false
        if (query.maxEnergy != null && vec.energy > query.maxEnergy) return false
        if (query.minBpmNorm != null && vec.bpmNorm < query.minBpmNorm) return false
        if (query.maxBpmNorm != null && vec.bpmNorm > query.maxBpmNorm) return false
        if (query.minBass != null && vec.bassDensity < query.minBass) return false
        if (query.maxBass != null && vec.bassDensity > query.maxBass) return false
        return true
    }

    /** Scores how closely [vec] matches [query]'s target attributes in `[0f..1f]`. */
    fun targetAffinityScore(vec: AudioVibeVector, query: VibeAttributeQuery): Float {
        if (!matchesHardBounds(vec, query)) return 0f
        var sum = 0f
        var count = 0
        fun addTarget(actual: Float, target: Float?) {
            if (target == null) return
            sum += (1f - abs(actual - target)).coerceIn(0f, 1f)
            count++
        }
        addTarget(vec.energy, query.targetEnergy)
        addTarget(vec.bpmNorm, query.targetBpmNorm)
        addTarget(vec.bassDensity, query.targetBass)
        addTarget(vec.brightness, query.targetBrightness)
        addTarget(vec.vocalProminence, query.targetVocalProminence)
        return if (count == 0) 1f else (sum / count.toFloat()).coerceIn(0f, 1f)
    }

    fun rankTracks(
        candidates: Map<String, AudioVibeVector>,
        query: VibeAttributeQuery,
        limit: Int = 20
    ): List<Pair<String, Float>> = candidates.entries
        .mapNotNull { (id, vec) ->
            val score = targetAffinityScore(vec, query)
            if (score > 0f) id to score else null
        }
        .sortedByDescending { it.second }
        .take(limit.coerceIn(1, 100))
}
