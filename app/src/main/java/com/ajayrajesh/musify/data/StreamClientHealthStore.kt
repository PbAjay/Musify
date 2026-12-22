package com.ajayrajesh.musify.data

import java.io.File

/**
 * Clean-room persistent client & source reliability store for Musify v1.6.0.
 *
 * - Keeps track of recent success/failure outcomes per stream client or rescue route.
 * - Reorders candidate routes *within the same quality tier* (healthy first, neutral/decayed
 *   second, active-cooldown failures last) without overriding user quality choices.
 * - Transient failures automatically decay after [failureDecayMs] and self-heal immediately
 *   on the first subsequent success.
 * - Stores strictly local, non-personal route metrics using atomic temp-file replacement.
 * - Zero external dependencies, zero network calls, zero telemetry.
 */
class StreamClientHealthStore(
    private val storageFile: File? = null,
    private val failureDecayMs: Long = DEFAULT_FAILURE_DECAY_MS,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    enum class NetworkScope {
        WIFI,
        CELLULAR,
        ETHERNET,
        OTHER,
        OFFLINE
    }

    data class ClientHealthSnapshot(
        val clientName: String,
        val successCount: Int,
        val failureCount: Int,
        val lastSuccessMs: Long,
        val lastFailureMs: Long,
        val lastOutcomeSuccess: Boolean,
        val inCooldown: Boolean
    )

    private data class MutableRecord(
        var successCount: Int = 0,
        var failureCount: Int = 0,
        var lastSuccessMs: Long = 0L,
        var lastFailureMs: Long = 0L,
        var lastOutcomeSuccess: Boolean = true,
        var cooldownUntilMs: Long = 0L
    )

    private val lock = Any()
    private val records = LinkedHashMap<String, MutableRecord>()
    private var activeScope: NetworkScope = NetworkScope.WIFI

    init {
        loadFromDiskSafely()
    }

    fun recordSuccess(clientName: String) {
        val key = sanitizeKey(clientName) ?: return
        val now = clockMs()
        synchronized(lock) {
            enforceSizeLimit()
            val rec = records.getOrPut(key) { MutableRecord() }
            rec.successCount = (rec.successCount + 1).coerceAtMost(MAX_COUNTER)
            rec.lastSuccessMs = now
            rec.lastOutcomeSuccess = true
            rec.cooldownUntilMs = 0L
            persistToDiskSafely()
        }
    }

    fun recordFailure(clientName: String) {
        val key = sanitizeKey(clientName) ?: return
        val now = clockMs()
        synchronized(lock) {
            enforceSizeLimit()
            val rec = records.getOrPut(key) { MutableRecord() }
            rec.failureCount = (rec.failureCount + 1).coerceAtMost(MAX_COUNTER)
            rec.lastFailureMs = now
            rec.lastOutcomeSuccess = false
            rec.cooldownUntilMs = now + cooldownMs
            persistToDiskSafely()
        }
    }

    fun isInCooldown(clientName: String): Boolean {
        val key = sanitizeKey(clientName) ?: return false
        val now = clockMs()
        synchronized(lock) {
            val rec = records[key] ?: return false
            return !rec.lastOutcomeSuccess && now < rec.cooldownUntilMs
        }
    }

    /**
     * Reorders [candidates] strictly preserving relative priority within each reliability bucket:
     *   0 = recently healthy (latest outcome succeeded)
     *   1 = unknown or decayed past failure TTL
     *   2 = actively failing within failure/cooldown window
     */
    fun rankClients(candidates: List<String>): List<String> {
        if (candidates.size <= 1) return candidates
        val now = clockMs()
        synchronized(lock) {
            return candidates.withIndex()
                .sortedWith(
                    compareBy<IndexedValue<String>> { entry ->
                        bucketFor(sanitizeKey(entry.value), now)
                    }.thenBy { it.index }
                )
                .map { it.value }
        }
    }

    /**
     * Clears transient cooldown windows when the active network route changes (e.g. Wi-Fi <-> 5G),
     * because an endpoint throttled on one network may be healthy on another.
     */
    fun invalidateNetworkScope(newScope: NetworkScope): Boolean {
        synchronized(lock) {
            if (newScope == activeScope) return false
            activeScope = newScope
            if (newScope != NetworkScope.OFFLINE) {
                for (rec in records.values) {
                    rec.cooldownUntilMs = 0L
                    rec.lastFailureMs = 0L
                    rec.lastOutcomeSuccess = true
                }
                persistToDiskSafely()
            }
            return true
        }
    }

    fun currentNetworkScope(): NetworkScope = synchronized(lock) { activeScope }

    fun snapshot(): Map<String, ClientHealthSnapshot> {
        val now = clockMs()
        synchronized(lock) {
            return records.mapValues { (name, rec) ->
                ClientHealthSnapshot(
                    clientName = name,
                    successCount = rec.successCount,
                    failureCount = rec.failureCount,
                    lastSuccessMs = rec.lastSuccessMs,
                    lastFailureMs = rec.lastFailureMs,
                    lastOutcomeSuccess = rec.lastOutcomeSuccess,
                    inCooldown = !rec.lastOutcomeSuccess && now < rec.cooldownUntilMs
                )
            }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            records.clear()
            persistToDiskSafely()
        }
    }

    private fun bucketFor(key: String?, nowMs: Long): Int {
        if (key == null) return 1
        val rec = records[key] ?: return 1
        if (rec.lastOutcomeSuccess && rec.successCount > 0) return 0
        val failureAge = nowMs - rec.lastFailureMs
        if (rec.lastFailureMs > 0L && failureAge in 0L until failureDecayMs) {
            return 2
        }
        return 1
    }

    private fun sanitizeKey(raw: String): String? {
        val clean = raw.trim().uppercase()
        if (clean.isEmpty() || clean.length > 64) return null
        return clean.replace(Regex("[^A-Z0-9_\\-]"), "_")
    }

    private fun enforceSizeLimit(incomingKey: String? = null) {
        if (incomingKey != null && records.containsKey(incomingKey)) return
        while (records.size >= MAX_ENTRIES) {
            val eldest = records.entries.firstOrNull()?.key ?: break
            records.remove(eldest)
        }
    }

    private fun loadFromDiskSafely() {
        val file = storageFile ?: return
        if (!file.exists() || file.length() <= 0L || file.length() > MAX_FILE_BYTES) return
        try {
            val lines = file.readLines(Charsets.UTF_8)
            synchronized(lock) {
                for (line in lines) {
                    val parts = line.split('\t')
                    if (parts.size != 7 || parts[0] != FILE_VERSION_TAG) continue
                    val key = sanitizeKey(parts[1]) ?: continue
                    val sCount = parts[2].toIntOrNull()?.coerceIn(0, MAX_COUNTER) ?: continue
                    val fCount = parts[3].toIntOrNull()?.coerceIn(0, MAX_COUNTER) ?: continue
                    val lastS = parts[4].toLongOrNull()?.coerceAtLeast(0L) ?: continue
                    val lastF = parts[5].toLongOrNull()?.coerceAtLeast(0L) ?: continue
                    val lastOk = parts[6] == "1"
                    records[key] = MutableRecord(
                        successCount = sCount,
                        failureCount = fCount,
                        lastSuccessMs = lastS,
                        lastFailureMs = lastF,
                        lastOutcomeSuccess = lastOk,
                        cooldownUntilMs = if (!lastOk && lastF > 0L) lastF + cooldownMs else 0L
                    )
                    if (records.size >= MAX_ENTRIES) break
                }
            }
        } catch (_: Exception) {
            // Corrupt/unreadable file degrades gracefully to empty in-memory state.
        }
    }

    private fun persistToDiskSafely() {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            val payload = buildString {
                for ((name, rec) in records) {
                    append(FILE_VERSION_TAG).append('\t')
                    append(name).append('\t')
                    append(rec.successCount).append('\t')
                    append(rec.failureCount).append('\t')
                    append(rec.lastSuccessMs).append('\t')
                    append(rec.lastFailureMs).append('\t')
                    append(if (rec.lastOutcomeSuccess) '1' else '0')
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
            // Persistence failure must never interrupt audio playback.
        }
    }

    companion object {
        private const val FILE_VERSION_TAG = "v1"
        private const val MAX_ENTRIES = 64
        private const val MAX_COUNTER = 1_000_000
        private const val MAX_FILE_BYTES = 64L * 1024L
        const val DEFAULT_FAILURE_DECAY_MS = 30L * 60_000L
        const val DEFAULT_COOLDOWN_MS = 5L * 60_000L
    }
}

/**
 * Pure-Kotlin hedged stream racing decision rules.
 *
 * Launches a secondary backup stream probe/lane only when the primary lane stalls or trails a
 * long ETA, and cleanly drops whichever lane is slower once compared.
 */
object HedgedStreamRacePolicy {
    const val HEDGE_AFTER_MS = 6_000L
    const val MIN_ETA_TO_HEDGE_MS = 25_000L
    const val COMPARE_WINDOW_MS = 5_000L
    const val MAX_ACTIVE_HEDGES = 2
    const val SWITCH_MARGIN = 1.15

    fun shouldLaunchHedge(
        elapsedMs: Long,
        receivedBytes: Long,
        totalBytes: Long,
        activeHedges: Int
    ): Boolean {
        if (elapsedMs < HEDGE_AFTER_MS || activeHedges >= MAX_ACTIVE_HEDGES) return false
        if (receivedBytes <= 0L) return true
        if (totalBytes <= receivedBytes) return false
        val rateBytesPerMs = receivedBytes.toDouble() / elapsedMs.toDouble()
        if (rateBytesPerMs <= 0.0) return true
        val remainingBytes = (totalBytes - receivedBytes).toDouble()
        val etaMs = remainingBytes / rateBytesPerMs
        return etaMs >= MIN_ETA_TO_HEDGE_MS.toDouble()
    }

    fun shouldPreferSecondary(
        primaryBytesPerSec: Double,
        secondaryBytesPerSec: Double,
        margin: Double = SWITCH_MARGIN
    ): Boolean {
        if (!secondaryBytesPerSec.isFinite() || secondaryBytesPerSec <= 0.0) return false
        if (!primaryBytesPerSec.isFinite() || primaryBytesPerSec <= 0.0) return true
        return secondaryBytesPerSec >= primaryBytesPerSec * margin
    }
}
