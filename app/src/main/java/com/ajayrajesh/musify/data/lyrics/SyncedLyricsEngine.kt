package com.ajayrajesh.musify.data.lyrics

import com.ajayrajesh.musify.model.LyricLine
import com.ajayrajesh.musify.model.LyricsData
import java.io.File
import kotlin.math.abs

/**
 * Clean-room Synced-First Multi-Provider Lyrics Engine & Per-Track `±ms` Offset Store.
 *
 * Key engineering guarantees:
 * 1. **Synced-First Waterfall:** Never stops when an early provider returns plain-only text
 *    while later providers might have line-synced or word-synced lyrics (`WORD_SYNCED > LINE_SYNCED > PLAIN`).
 * 2. **Plausibility Guard & Timestamp Stripping:** Rejects candidates with fewer than 3 timed
 *    lines or final timestamps running >30 s past track length, and strips individual out-of-range
 *    lines so playback never desyncs.
 * 3. **Word-Level `<mm:ss.xx>` + TTML Parser:** Supports standard LRC, enhanced word-synced LRC,
 *    and Apple/TTML `<p begin="..." end="...">` bodies cleanly in pure Kotlin.
 * 4. **Zero Telemetry:** Offset preferences persist strictly locally in private app storage.
 */
enum class LyricsTimingTier(val rank: Int) {
    NONE(0),
    PLAIN(1),
    LINE_SYNCED(2),
    WORD_SYNCED(3)
}

data class TimedLyricWord(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

data class RichLyricLine(
    val timeMs: Long,
    val text: String,
    val words: List<TimedLyricWord> = emptyList()
)

data class LyricsProviderCandidate(
    val providerName: String,
    val syncedLrc: String = "",
    val plainLyrics: String = "",
    val ttmlXml: String = "",
    val isInstrumental: Boolean = false
)

data class ResolvedLyricsResult(
    val lyricsData: LyricsData,
    val richLines: List<RichLyricLine>,
    val timingTier: LyricsTimingTier,
    val providerName: String
)

fun interface SyncedLyricsProvider {
    suspend fun fetch(query: LyricsLookupQuery): LyricsProviderCandidate?
}

data class LyricsLookupQuery(
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L
)

object SyncedLyricsEngine {
    const val MIN_SYNCED_LINES = 3
    const val MAX_OVERRUN_MS = 30_000L

    private val lineStampRegex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val offsetHeaderRegex = Regex("""(?i)^\s*\[offset:\s*([+-]?\d+)\s*]""")
    private val metadataTagRegex = Regex("""(?i)^\s*\[(?:ar|ti|al|au|by|re|ve|length):.*]""")
    private val wordStampRegex = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val ttmlLineRegex = Regex(
        """<p\b[^>]*\bbegin\s*=\s*["']([^"']+)["'](?:[^>]*\bend\s*=\s*["']([^"']+)["'])?[^>]*>(.*?)</p>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val xmlTagRegex = Regex("""<[^>]+>""")
    private val parenSuffixRegex = Regex("""\s*[\(\[][^\)\]]*[\)\]]\s*""")

    /**
     * Generates clean search phrasings from most specific to broadest so tracks titled like
     * `"Kesariya (From \"Brahmastra\") [Official Video]"` still match synced lyrics reliably.
     */
    fun buildQueryPhrasings(query: LyricsLookupQuery): List<LyricsLookupQuery> {
        val out = LinkedHashSet<LyricsLookupQuery>()
        val cleanTitle = query.title.trim()
        val cleanArtist = query.artist.trim()
        val cleanAlbum = query.album.trim()

        if (cleanAlbum.isNotEmpty() && !cleanAlbum.equals("Musify Audio", ignoreCase = true)) {
            out.add(query.copy(title = cleanTitle, artist = cleanArtist, album = cleanAlbum))
        }
        out.add(query.copy(title = cleanTitle, artist = cleanArtist, album = ""))

        val simplifiedTitle = simplifyTitleForLyrics(cleanTitle)
        if (simplifiedTitle.isNotEmpty() && !simplifiedTitle.equals(cleanTitle, ignoreCase = true)) {
            out.add(query.copy(title = simplifiedTitle, artist = cleanArtist, album = ""))
        }

        val primaryArtist = cleanArtist.split(",", "&", "feat.", "ft.", " x ", ignoreCase = true)
            .firstOrNull()
            ?.trim()
            .orEmpty()
        if (primaryArtist.isNotEmpty() && !primaryArtist.equals(cleanArtist, ignoreCase = true)) {
            val bestTitle = simplifiedTitle.ifBlank { cleanTitle }
            out.add(query.copy(title = bestTitle, artist = primaryArtist, album = ""))
        }
        return out.toList()
    }

    fun simplifyTitleForLyrics(rawTitle: String): String {
        var s = rawTitle.replace(parenSuffixRegex, " ")
        s = s.replace(Regex("""(?i)\b(feat\.?|ft\.?|official\s+video|official\s+audio|lyric\s+video|full\s+song|hd|4k)\b.*"""), "")
        return s.replace(Regex("""\s+"""), " ").trim(' ', '-', '|')
    }

    /**
     * Synced-first waterfall across [providers]:
     * - Returns immediately only when a valid `WORD_SYNCED` result is found (or an instrumental flag).
     * - Keeps the best `LINE_SYNCED` or `PLAIN` candidate seen so far while continuing to query
     *   remaining providers for higher timing precision.
     */
    suspend fun fetchSyncedFirst(
        query: LyricsLookupQuery,
        providers: List<SyncedLyricsProvider>
    ): ResolvedLyricsResult? {
        var best: ResolvedLyricsResult? = null
        for (provider in providers) {
            val candidate = try {
                provider.fetch(query)
            } catch (_: Exception) {
                null
            } ?: continue

            val evaluated = evaluateCandidate(candidate, query.durationMs) ?: continue
            if (best == null || evaluated.timingTier.rank > best.timingTier.rank) {
                best = evaluated
            }
            if (best.timingTier == LyricsTimingTier.WORD_SYNCED || best.lyricsData.isInstrumental) {
                return best
            }
        }
        return best
    }

    fun evaluateCandidate(
        candidate: LyricsProviderCandidate,
        durationMs: Long
    ): ResolvedLyricsResult? {
        if (candidate.isInstrumental) {
            return ResolvedLyricsResult(
                lyricsData = LyricsData(isInstrumental = true, source = candidate.providerName),
                richLines = emptyList(),
                timingTier = LyricsTimingTier.LINE_SYNCED,
                providerName = candidate.providerName
            )
        }

        // 1. Try TTML if supplied.
        if (candidate.ttmlXml.isNotBlank()) {
            val ttmlLines = parseTtml(candidate.ttmlXml, durationMs)
            if (isSyncedPlausible(ttmlLines, durationMs)) {
                return buildResolved(candidate.providerName, ttmlLines, candidate.plainLyrics, hasWords = false)
            }
        }

        // 2. Try LRC / Enhanced Word-Synced LRC if supplied.
        if (candidate.syncedLrc.isNotBlank()) {
            val cleanedLrc = validateAndStripLrc(candidate.syncedLrc, durationMs)
            val parsed = parseLrcWithOptionalWords(cleanedLrc)
            if (isSyncedPlausible(parsed, durationMs)) {
                val hasWordTimings = parsed.any { it.words.size >= 2 }
                return buildResolved(candidate.providerName, parsed, candidate.plainLyrics, hasWords = hasWordTimings)
            }
        }

        // 3. Fall back to plain lyrics (still eligible, but lower rank than synced).
        val cleanPlain = stripWordTags(candidate.plainLyrics).trim()
        if (cleanPlain.length >= 20) {
            return ResolvedLyricsResult(
                lyricsData = LyricsData(
                    syncedLines = emptyList(),
                    plainLyrics = cleanPlain,
                    isInstrumental = false,
                    source = candidate.providerName
                ),
                richLines = emptyList(),
                timingTier = LyricsTimingTier.PLAIN,
                providerName = candidate.providerName
            )
        }
        return null
    }

    /**
     * Strips any LRC lines whose every timestamp exceeds [durationMs] to prevent player desyncs.
     */
    fun validateAndStripLrc(lrcText: String, durationMs: Long): String {
        if (durationMs <= 0L || lrcText.isBlank()) return lrcText
        val out = ArrayList<String>()
        for (line in lrcText.lineSequence()) {
            val stamps = lineStampRegex.findAll(line).map { parseStampMatchToMs(it) }.toList()
            if (stamps.isNotEmpty() && stamps.min() > durationMs) {
                continue
            }
            out.add(line)
        }
        return out.joinToString("\n")
    }

    fun stripWordTags(text: String): String =
        text.replace(wordStampRegex, "").replace(Regex("""[ \t]{2,}"""), " ")

    /** Extracts an embedded LRC `[offset:+/-ms]` header tag (BlackCandy-inspired convention). */
    fun extractLrcOffsetMs(lrcText: String): Long {
        if (lrcText.isBlank()) return 0L
        for (line in lrcText.lineSequence().take(12)) {
            val m = offsetHeaderRegex.find(line) ?: continue
            return m.groupValues[1].toLongOrNull()?.coerceIn(-10_000L, 10_000L) ?: 0L
        }
        return 0L
    }

    fun parseLrcWithOptionalWords(lrcText: String): List<RichLyricLine> {
        if (lrcText.isBlank()) return emptyList()
        val headerOffsetMs = extractLrcOffsetMs(lrcText)
        val result = ArrayList<RichLyricLine>()
        for (rawLine in lrcText.lineSequence()) {
            if (metadataTagRegex.matches(rawLine) || offsetHeaderRegex.containsMatchIn(rawLine)) continue
            val matches = lineStampRegex.findAll(rawLine).toList()
            if (matches.isEmpty()) continue
            val bodyStart = matches.last().range.last + 1
            val rawBody = if (bodyStart <= rawLine.length) rawLine.substring(bodyStart).trim() else ""
            if (rawBody.isEmpty()) continue

            val words = parseEnhancedWords(rawBody, headerOffsetMs)
            val plainLineText = stripWordTags(rawBody).trim()
            if (plainLineText.isEmpty()) continue

            for (m in matches) {
                val timeMs = (parseStampMatchToMs(m) + headerOffsetMs).coerceAtLeast(0L)
                result.add(RichLyricLine(timeMs = timeMs, text = plainLineText, words = words))
            }
        }
        return result.sortedBy { it.timeMs }
    }

    fun parseTtml(ttmlXml: String, durationMs: Long = 0L): List<RichLyricLine> {
        if (ttmlXml.isBlank()) return emptyList()
        val lines = ArrayList<RichLyricLine>()
        for (m in ttmlLineRegex.findAll(ttmlXml)) {
            val beginMs = parseClockToMs(m.groupValues[1]) ?: continue
            if (durationMs > 0L && beginMs > durationMs) continue
            val text = decodeXmlEntities(m.groupValues[3].replace(xmlTagRegex, " "))
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (text.isNotEmpty()) {
                lines.add(RichLyricLine(timeMs = beginMs, text = text))
            }
        }
        return lines.sortedBy { it.timeMs }
    }

    fun isSyncedPlausible(lines: List<RichLyricLine>, durationMs: Long): Boolean {
        if (lines.size < MIN_SYNCED_LINES) return false
        if (durationMs > 0L) {
            val lastMs = lines.maxOf { it.timeMs }
            if (lastMs > durationMs + MAX_OVERRUN_MS) return false
        }
        return true
    }

    /** Computes the active line index after applying a per-track [offsetMs] shift. */
    fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long, offsetMs: Long = 0L): Int {
        if (lines.isEmpty()) return -1
        val adjusted = (positionMs + offsetMs).coerceAtLeast(0L)
        var lo = 0
        var hi = lines.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= adjusted) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    private fun buildResolved(
        providerName: String,
        richLines: List<RichLyricLine>,
        fallbackPlain: String,
        hasWords: Boolean
    ): ResolvedLyricsResult {
        val simpleLines = richLines.map { LyricLine(timeMs = it.timeMs, text = it.text) }
        val plain = fallbackPlain.trim().ifBlank { richLines.joinToString("\n") { it.text } }
        return ResolvedLyricsResult(
            lyricsData = LyricsData(
                syncedLines = simpleLines,
                plainLyrics = plain,
                isInstrumental = false,
                source = providerName
            ),
            richLines = richLines,
            timingTier = if (hasWords) LyricsTimingTier.WORD_SYNCED else LyricsTimingTier.LINE_SYNCED,
            providerName = providerName
        )
    }

    private fun parseEnhancedWords(rawBody: String, offsetMs: Long = 0L): List<TimedLyricWord> {
        val matches = wordStampRegex.findAll(rawBody).toList()
        if (matches.size < 2) return emptyList()
        val words = ArrayList<TimedLyricWord>(matches.size)
        for (i in matches.indices) {
            val startMs = (parseStampMatchToMs(matches[i]) + offsetMs).coerceAtLeast(0L)
            val segStart = matches[i].range.last + 1
            val segEnd = if (i + 1 < matches.size) matches[i + 1].range.first else rawBody.length
            val nextStartMs = if (i + 1 < matches.size) (parseStampMatchToMs(matches[i + 1]) + offsetMs).coerceAtLeast(0L) else startMs + 500L
            val wordText = rawBody.substring(segStart, segEnd).trim()
            if (wordText.isNotEmpty()) {
                words.add(
                    TimedLyricWord(
                        startMs = startMs,
                        endMs = maxOf(startMs + 50L, nextStartMs),
                        text = wordText
                    )
                )
            }
        }
        return words
    }

    private fun parseStampMatchToMs(m: MatchResult): Long {
        val min = m.groupValues[1].toLongOrNull() ?: 0L
        val sec = m.groupValues[2].toLongOrNull() ?: 0L
        val fracRaw = m.groupValues[3]
        val ms = when (fracRaw.length) {
            0 -> 0L
            1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
            2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
            else -> fracRaw.take(3).toLongOrNull() ?: 0L
        }
        return (min * 60_000L) + (sec * 1_000L) + ms
    }

    private fun parseClockToMs(raw: String): Long? {
        val s = raw.trim()
        if (s.endsWith("ms", ignoreCase = true)) {
            return s.dropLast(2).toDoubleOrNull()?.toLong()?.coerceAtLeast(0L)
        }
        if (s.endsWith("s", ignoreCase = true)) {
            return s.dropLast(1).toDoubleOrNull()?.let { (it * 1_000.0).toLong().coerceAtLeast(0L) }
        }
        val parts = s.split(":")
        return when (parts.size) {
            1 -> parts[0].toDoubleOrNull()?.let { (it * 1_000.0).toLong().coerceAtLeast(0L) }
            2 -> {
                val min = parts[0].toLongOrNull() ?: return null
                val sec = parts[1].toDoubleOrNull() ?: return null
                (min * 60_000L + (sec * 1_000.0).toLong()).coerceAtLeast(0L)
            }
            3 -> {
                val hr = parts[0].toLongOrNull() ?: return null
                val min = parts[1].toLongOrNull() ?: return null
                val sec = parts[2].toDoubleOrNull() ?: return null
                (hr * 3_600_000L + min * 60_000L + (sec * 1_000.0).toLong()).coerceAtLeast(0L)
            }
            else -> null
        }
    }

    private fun decodeXmlEntities(input: String): String =
        input.replace("&amp;", "&")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
}

/**
 * Local atomic per-track lyrics timing offset store (`[-10,000 ms, +10,000 ms]`).
 * Positive offset advances lyrics earlier; negative offset delays them.
 */
class LyricsOffsetStore(
    private val storageFile: File? = null
) {
    private val lock = Any()
    private val offsets = LinkedHashMap<String, Long>()

    init {
        loadSafely()
    }

    fun getOffsetMs(trackId: String): Long {
        val key = sanitizeId(trackId) ?: return 0L
        synchronized(lock) {
            return offsets[key] ?: 0L
        }
    }

    fun setOffsetMs(trackId: String, offsetMs: Long): Long {
        val key = sanitizeId(trackId) ?: return 0L
        val clamped = offsetMs.coerceIn(-MAX_ABS_OFFSET_MS, MAX_ABS_OFFSET_MS)
        synchronized(lock) {
            if (abs(clamped) < 1L) {
                offsets.remove(key)
            } else {
                while (offsets.size >= MAX_ENTRIES) {
                    val oldest = offsets.entries.firstOrNull()?.key ?: break
                    offsets.remove(oldest)
                }
                offsets[key] = clamped
            }
            persistSafely()
        }
        return clamped
    }

    fun nudgeOffsetMs(trackId: String, deltaMs: Long): Long =
        setOffsetMs(trackId, getOffsetMs(trackId) + deltaMs)

    fun clearOffset(trackId: String) {
        setOffsetMs(trackId, 0L)
    }

    private fun sanitizeId(raw: String): String? {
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
                    val id = sanitizeId(parts[0]) ?: continue
                    val ms = parts[1].toLongOrNull()?.coerceIn(-MAX_ABS_OFFSET_MS, MAX_ABS_OFFSET_MS) ?: continue
                    if (ms != 0L) offsets[id] = ms
                }
            }
        } catch (_: Exception) {
            // Degrade safely to empty offsets.
        }
    }

    private fun persistSafely() {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            val payload = buildString {
                for ((id, ms) in offsets) {
                    append(id).append('\t').append(ms).append('\n')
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
        const val MAX_ABS_OFFSET_MS = 10_000L
        private const val MAX_ENTRIES = 500
        private const val MAX_FILE_BYTES = 128L * 1024L
    }
}
