package com.ajayrajesh.musify.data

import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Clean-room Strict Track Version / Remix / Tribute Guard & Local Stream Pin Store.
 *
 * - Prevents studio tracks from resolving to random live clips, slowed+reverb edits, karaoke
 *   instrumentals, or tribute covers unless the user explicitly searched for that version.
 * - Provides [VerifiedStreamPinStore] so a user can tap "Wrong version? Switch stream" and
 *   permanently pin their preferred videoId locally on-device (zero cloud or telemetry).
 */
data class StreamCandidateMeta(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationSec: Long
)

data class TrackMatchEvaluation(
    val candidate: StreamCandidateMeta,
    val score: Double,
    val versionMismatch: Boolean,
    val tributeMismatch: Boolean,
    val severeDurationMismatch: Boolean
)

data class PinnedStreamVersion(
    val trackId: String,
    val videoId: String,
    val label: String,
    val pinnedAtMs: Long
)

object TrackVersionMatcher {

    private val parensRegex = Regex("""[\(\[][^\)\]]*[\)\]]""")
    private val nonWordRegex = Regex("""[^\p{L}\p{N}\s]""")
    private val whitespaceRegex = Regex("""\s+""")

    private val versionMarkerPatterns: Map<String, Regex> = mapOf(
        "live" to Regex("""(?i)\b(live|concert|tour|stage|session|tiny\s+desk|mtv\s+unplugged|npr)\b"""),
        "remix" to Regex("""(?i)\b(remix|rmx|bootleg|mashup|flip|rework|vip\s+mix)\b"""),
        "acoustic" to Regex("""(?i)\b(acoustic|unplugged|stripped|piano\s+version|guitar\s+version)\b"""),
        "slowed" to Regex("""(?i)\b(slowed|reverb|chopped|screwed|daycore)\b"""),
        "sped_up" to Regex("""(?i)\b(sped\s*up|speed\s*up|nightcore|fast\s+version)\b"""),
        "instrumental" to Regex("""(?i)\b(instrumental|karaoke|backing\s+track|off\s+vocal|minus\s+one)\b"""),
        "cover" to Regex("""(?i)\b(cover|tribute|parody|reimagined)\b"""),
        "8d" to Regex("""(?i)\b(8d|16d|3d\s+audio|binaural\s+edit)\b"""),
        "lofi" to Regex("""(?i)\b(lo[\s-]?fi|chillhop\s+flip)\b"""),
        "orchestral" to Regex("""(?i)\b(orchestral|symphonic|symphony\s+version)\b"""),
        "demo" to Regex("""(?i)\b(demo|rough\s+mix|early\s+take)\b""")
    )

    private val tributeArtistPatterns: List<Regex> = listOf(
        Regex("""(?i)\btribute\s+to\b"""),
        Regex("""(?i)\bkaraoke\b"""),
        Regex("""(?i)\bcovers?\s+band\b"""),
        Regex("""(?i)\binstrumental\s+hits\b"""),
        Regex("""(?i)\bpiano\s+tribute\b"""),
        Regex("""(?i)\b8d\s+tunes?\b""")
    )

    fun normalizeCoreText(raw: String): String {
        val noParens = raw.replace(parensRegex, " ")
        return noParens
            .lowercase()
            .replace(nonWordRegex, " ")
            .replace(whitespaceRegex, " ")
            .trim()
    }

    fun extractVersionMarkers(title: String): Set<String> {
        if (title.isBlank()) return emptySet()
        val found = LinkedHashSet<String>()
        for ((key, regex) in versionMarkerPatterns) {
            if (regex.containsMatchIn(title)) {
                found.add(key)
            }
        }
        return found
    }

    /**
     * Returns `true` when [candidateTitle] introduces an unwanted alternate version marker
     * (e.g., `live`, `slowed`, `karaoke`, `remix`) that was NOT requested in [queryTitle],
     * or drops a marker that WAS explicitly requested.
     */
    fun hasVersionMismatch(queryTitle: String, candidateTitle: String): Boolean {
        val queryMarkers = extractVersionMarkers(queryTitle)
        val candMarkers = extractVersionMarkers(candidateTitle)
        return queryMarkers != candMarkers
    }

    /**
     * Detects karaoke / tribute channels unless the requested artist itself contains those words.
     */
    fun isTributeOrKaraokeArtist(candidateArtist: String, queryArtist: String): Boolean {
        if (candidateArtist.isBlank()) return false
        for (pattern in tributeArtistPatterns) {
            if (pattern.containsMatchIn(candidateArtist) && !pattern.containsMatchIn(queryArtist)) {
                return true
            }
        }
        return false
    }

    fun hasSevereDurationMismatch(expectedDurationSec: Long, candidateDurationSec: Long): Boolean {
        if (expectedDurationSec <= 0L || candidateDurationSec <= 0L) return false
        val diff = abs(expectedDurationSec - candidateDurationSec)
        val pct = diff.toDouble() / expectedDurationSec.toDouble()
        return diff > 35L && pct > 0.22
    }

    fun tokenSimilarity(a: String, b: String): Double {
        val na = normalizeCoreText(a)
        val nb = normalizeCoreText(b)
        if (na.isEmpty() || nb.isEmpty()) return 0.0
        if (na == nb) return 1.0
        val ta = na.split(' ').filter { it.isNotBlank() }.toSet()
        val tb = nb.split(' ').filter { it.isNotBlank() }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val inter = ta.intersect(tb).size.toDouble()
        val union = ta.union(tb).size.toDouble()
        val jaccard = inter / union
        val minLen = min(na.length, nb.length)
        val maxLen = max(na.length, nb.length).coerceAtLeast(1)
        val lenRatio = minLen.toDouble() / maxLen.toDouble()
        val containment = if ((na.contains(nb) || nb.contains(na)) && minLen >= 6 && lenRatio >= 0.60) {
            (0.65 + 0.25 * lenRatio).coerceAtMost(0.88)
        } else {
            0.0
        }
        return max(jaccard, containment).coerceIn(0.0, 1.0)
    }

    /**
     * Evaluates a stream candidate against the requested track, strictly penalizing version
     * mismatches, tribute channels, and large duration discrepancies.
     */
    fun evaluateCandidate(
        queryTitle: String,
        queryArtist: String,
        expectedDurationSec: Long,
        candidate: StreamCandidateMeta
    ): TrackMatchEvaluation {
        val titleSim = tokenSimilarity(queryTitle, candidate.title)
        val artistSim = tokenSimilarity(queryArtist, candidate.artist)
        val versionMismatch = hasVersionMismatch(queryTitle, candidate.title)
        val tributeMismatch = isTributeOrKaraokeArtist(candidate.artist, queryArtist)
        val severeDuration = hasSevereDurationMismatch(expectedDurationSec, candidate.durationSec)

        val durationScore = if (expectedDurationSec > 0L && candidate.durationSec > 0L) {
            val diff = abs(expectedDurationSec - candidate.durationSec)
            when {
                diff <= 3L -> 1.0
                diff <= 10L -> 0.85
                diff <= 20L -> 0.55
                diff <= 35L -> 0.25
                else -> 0.0
            }
        } else {
            0.70
        }

        var score = titleSim * 0.52 + artistSim * 0.28 + durationScore * 0.20
        if (versionMismatch) score = min(score * 0.45, 0.42)
        if (tributeMismatch) score = min(score * 0.25, 0.20)
        if (severeDuration) score = min(score * 0.55, 0.45)

        return TrackMatchEvaluation(
            candidate = candidate,
            score = score.coerceIn(0.0, 1.0),
            versionMismatch = versionMismatch,
            tributeMismatch = tributeMismatch,
            severeDurationMismatch = severeDuration
        )
    }

    fun rankCandidates(
        queryTitle: String,
        queryArtist: String,
        expectedDurationSec: Long,
        candidates: List<StreamCandidateMeta>
    ): List<TrackMatchEvaluation> =
        candidates
            .map { evaluateCandidate(queryTitle, queryArtist, expectedDurationSec, it) }
            .sortedByDescending { it.score }
}

/**
 * Local atomic store for user-verified stream pins ("Wrong version? Pick another stream").
 * Strictly on-device, zero network sharing, zero telemetry.
 */
class VerifiedStreamPinStore(
    private val storageFile: File? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()
    private val pins = LinkedHashMap<String, PinnedStreamVersion>()

    init {
        loadSafely()
    }

    fun getPinned(trackId: String): PinnedStreamVersion? {
        val key = sanitize(trackId) ?: return null
        synchronized(lock) {
            return pins[key]
        }
    }

    fun pin(trackId: String, videoId: String, label: String = "Verified Studio Version"): PinnedStreamVersion? {
        val cleanTrack = sanitize(trackId) ?: return null
        val cleanVid = sanitize(videoId) ?: return null
        val cleanLabel = sanitize(label) ?: "Verified Version"
        val record = PinnedStreamVersion(cleanTrack, cleanVid, cleanLabel, clockMs())
        synchronized(lock) {
            while (pins.size >= MAX_ENTRIES) {
                val oldest = pins.entries.firstOrNull()?.key ?: break
                pins.remove(oldest)
            }
            pins[cleanTrack] = record
            persistSafely()
        }
        return record
    }

    fun unpin(trackId: String) {
        val key = sanitize(trackId) ?: return
        synchronized(lock) {
            if (pins.remove(key) != null) {
                persistSafely()
            }
        }
    }

    fun allPins(): List<PinnedStreamVersion> = synchronized(lock) { pins.values.toList() }

    private fun sanitize(raw: String): String? {
        val clean = raw.trim().replace("\t", " ").replace("\n", " ").replace("\r", " ")
        return clean.takeIf { it.isNotEmpty() && it.length <= 128 }
    }

    private fun loadSafely() {
        val file = storageFile ?: return
        if (!file.exists() || file.length() <= 0L || file.length() > MAX_FILE_BYTES) return
        try {
            val lines = file.readLines(Charsets.UTF_8)
            synchronized(lock) {
                for (line in lines) {
                    val parts = line.split('\t')
                    if (parts.size != 4) continue
                    val tid = sanitize(parts[0]) ?: continue
                    val vid = sanitize(parts[1]) ?: continue
                    val lbl = sanitize(parts[2]) ?: "Verified Version"
                    val ts = parts[3].toLongOrNull() ?: 0L
                    pins[tid] = PinnedStreamVersion(tid, vid, lbl, ts)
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
                for (pin in pins.values) {
                    append(pin.trackId).append('\t')
                    append(pin.videoId).append('\t')
                    append(pin.label).append('\t')
                    append(pin.pinnedAtMs).append('\n')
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
        private const val MAX_ENTRIES = 500
        private const val MAX_FILE_BYTES = 128L * 1024L
    }
}
