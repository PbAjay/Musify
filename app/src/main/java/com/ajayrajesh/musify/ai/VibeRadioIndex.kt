package com.ajayrajesh.musify.ai

import com.ajayrajesh.musify.model.ListeningRecord
import com.ajayrajesh.musify.model.Playlist
import com.ajayrajesh.musify.model.Song
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Clean-room On-Device Quantized Int8 Cosine Vector Index & Completion-Weighted Vibe Radio.
 *
 * - Stores normalized 8-D DSP audio feature vectors quantized to signed `ByteArray` (`[-127, 127]`),
 *   cutting RAM/storage by 4x vs float32 while preserving cosine similarity ordering for fast
 *   offline "Play Similar Vibe" recommendations.
 * - Combines favorites (+3), playlist tracks (+2), history (+1), and **completion-rate bonuses**
 *   (penalizing early skips) to pick high-affinity seed tracks without any cloud server.
 */
data class AudioVibeVector(
    val bpmNorm: Float,         // normalized [0..1] for 50..200 BPM
    val energy: Float,          // [0..1]
    val bassDensity: Float,     // [0..1]
    val midWarmth: Float,       // [0..1]
    val trebleSparkle: Float,   // [0..1]
    val vocalProminence: Float, // [0..1]
    val dynamicRange: Float,    // [0..1]
    val brightness: Float       // [0..1]
) {
    fun toFloatArray(): FloatArray = floatArrayOf(
        safe(bpmNorm), safe(energy), safe(bassDensity), safe(midWarmth),
        safe(trebleSparkle), safe(vocalProminence), safe(dynamicRange), safe(brightness)
    )

    private fun safe(v: Float): Float = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f

    companion object {
        const val DIMENSIONS = 8

        fun fromRawMetrics(
            bpm: Float,
            energy: Float,
            bassDensity: Float,
            midWarmth: Float,
            trebleSparkle: Float,
            vocalProminence: Float,
            dynamicRangeDb: Float,
            brightness: Float
        ): AudioVibeVector = AudioVibeVector(
            bpmNorm = ((bpm - 50f) / 150f).coerceIn(0f, 1f),
            energy = energy.coerceIn(0f, 1f),
            bassDensity = bassDensity.coerceIn(0f, 1f),
            midWarmth = midWarmth.coerceIn(0f, 1f),
            trebleSparkle = trebleSparkle.coerceIn(0f, 1f),
            vocalProminence = vocalProminence.coerceIn(0f, 1f),
            dynamicRange = (dynamicRangeDb / 24f).coerceIn(0f, 1f),
            brightness = brightness.coerceIn(0f, 1f)
        )
    }
}

data class VibeNeighbor(
    val trackId: String,
    val similarity: Float
)

data class ScoredSeedTrack(
    val song: Song,
    val score: Double
)

class QuantizedVibeRadioIndex(
    private val storageFile: File? = null
) {
    private val lock = Any()
    private val vectors = LinkedHashMap<String, ByteArray>()

    init {
        loadSafely()
    }

    fun upsert(trackId: String, vector: AudioVibeVector) {
        val key = sanitizeKey(trackId) ?: return
        val quantized = quantizeUnitVector(vector.toFloatArray())
        synchronized(lock) {
            while (vectors.size >= MAX_ENTRIES && !vectors.containsKey(key)) {
                val oldest = vectors.entries.firstOrNull()?.key ?: break
                vectors.remove(oldest)
            }
            vectors[key] = quantized
            persistSafely()
        }
    }

    fun contains(trackId: String): Boolean {
        val key = sanitizeKey(trackId) ?: return false
        synchronized(lock) { return vectors.containsKey(key) }
    }

    fun size(): Int = synchronized(lock) { vectors.size }

    fun querySimilarToTrack(
        seedTrackId: String,
        limit: Int = 15,
        excludeIds: Set<String> = emptySet()
    ): List<VibeNeighbor> {
        val key = sanitizeKey(seedTrackId) ?: return emptyList()
        val seedVec = synchronized(lock) { vectors[key]?.copyOf() } ?: return emptyList()
        return queryByQuantizedVector(seedVec, limit, excludeIds + key)
    }

    fun querySimilar(
        target: AudioVibeVector,
        limit: Int = 15,
        excludeIds: Set<String> = emptySet()
    ): List<VibeNeighbor> {
        val qVec = quantizeUnitVector(target.toFloatArray())
        return queryByQuantizedVector(qVec, limit, excludeIds)
    }

    private fun queryByQuantizedVector(
        queryVec: ByteArray,
        limit: Int,
        excludeIds: Set<String>
    ): List<VibeNeighbor> {
        val safeLimit = limit.coerceIn(1, 100)
        val snapshot = synchronized(lock) { vectors.entries.map { it.key to it.value } }
        val results = ArrayList<VibeNeighbor>(snapshot.size)
        for ((id, candidate) in snapshot) {
            if (id in excludeIds) continue
            val sim = quantizedCosineSimilarity(queryVec, candidate)
            results.add(VibeNeighbor(id, sim))
        }
        return results.sortedByDescending { it.similarity }.take(safeLimit)
    }

    private fun sanitizeKey(raw: String): String? {
        val clean = raw.trim().replace("\t", "").replace("\n", "").replace("\r", "")
        return clean.takeIf { it.isNotEmpty() && it.length <= 96 }
    }

    private fun loadSafely() {
        val file = storageFile ?: return
        if (!file.exists() || file.length() <= 0L || file.length() > MAX_FILE_BYTES) return
        try {
            val lines = file.readLines(Charsets.UTF_8)
            synchronized(lock) {
                for (line in lines) {
                    val parts = line.split('\t')
                    if (parts.size != 2) continue
                    val key = sanitizeKey(parts[0]) ?: continue
                    val nums = parts[1].split(',')
                    if (nums.size != AudioVibeVector.DIMENSIONS) continue
                    val arr = ByteArray(AudioVibeVector.DIMENSIONS)
                    var valid = true
                    for (i in 0 until AudioVibeVector.DIMENSIONS) {
                        val b = nums[i].toIntOrNull()?.coerceIn(-127, 127)
                        if (b == null) {
                            valid = false
                            break
                        }
                        arr[i] = b.toByte()
                    }
                    if (valid) vectors[key] = arr
                }
            }
        } catch (_: Exception) {
            // Degrade gracefully.
        }
    }

    private fun persistSafely() {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            val payload = buildString {
                for ((id, vec) in vectors) {
                    append(id).append('\t')
                    for (i in vec.indices) {
                        if (i > 0) append(',')
                        append(vec[i].toInt())
                    }
                    append('\n')
                }
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(payload, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Never interrupt playback.
        }
    }

    companion object {
        private const val MAX_ENTRIES = 2_000
        private const val MAX_FILE_BYTES = 256L * 1024L

        fun quantizeUnitVector(raw: FloatArray): ByteArray {
            var normSq = 0.0
            for (v in raw) {
                if (v.isFinite()) normSq += v.toDouble() * v.toDouble()
            }
            val invNorm = if (normSq > 1e-12) 1.0 / sqrt(normSq) else 0.0
            return ByteArray(raw.size) { i ->
                val v = if (raw[i].isFinite()) raw[i].toDouble() * invNorm else 0.0
                (v * 127.0).roundToInt().coerceIn(-127, 127).toByte()
            }
        }

        fun quantizedCosineSimilarity(a: ByteArray, b: ByteArray): Float {
            if (a.size != b.size || a.isEmpty()) return 0f
            var dot = 0.0
            var na = 0.0
            var nb = 0.0
            for (i in a.indices) {
                val va = a[i].toDouble()
                val vb = b[i].toDouble()
                dot += va * vb
                na += va * va
                nb += vb * vb
            }
            val denom = sqrt(na * nb)
            return if (denom > 1e-9) (dot / denom).toFloat().coerceIn(-1f, 1f) else 0f
        }
    }
}

/**
 * Completion-weighted smart seed selector for Vibe Radio & auto-recommendations.
 */
object CompletionWeightedSeedRanker {

    fun selectSmartSeeds(
        likedSongs: List<Song>,
        playlists: List<Playlist>,
        history: List<ListeningRecord>,
        limit: Int = 25
    ): List<ScoredSeedTrack> {
        val scores = LinkedHashMap<String, Pair<Song, Double>>()

        fun addScore(song: Song, delta: Double) {
            if (song.id.isBlank()) return
            val existing = scores[song.id]
            scores[song.id] = song to ((existing?.second ?: 0.0) + delta)
        }

        for (s in likedSongs) addScore(s, 3.0)
        for (p in playlists) {
            for (s in p.songs) addScore(s, 2.0)
        }

        val bySongHistory = history.groupBy { it.song.id }
        for ((_, records) in bySongHistory) {
            val song = records.first().song
            val plays = records.size
            val completed = records.count { it.completed }
            val skipped = records.count { it.skippedEarly }
            val completionRate = completed.toDouble() / plays.toDouble()
            val completionBonus = completionRate * 2.5
            val skipPenalty = (skipped.toDouble() / plays.toDouble()) * 2.0
            val engagement = 1.0 + minOf(plays.toDouble() * 0.25, 2.0) + completionBonus - skipPenalty
            addScore(song, engagement)
        }

        return scores.values
            .map { (song, score) -> ScoredSeedTrack(song, score) }
            .sortedByDescending { it.score }
            .take(limit.coerceIn(1, 100))
    }
}
