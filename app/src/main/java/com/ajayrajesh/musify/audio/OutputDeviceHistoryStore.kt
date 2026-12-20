package com.ajayrajesh.musify.audio

import com.ajayrajesh.musify.audio.studio.CrossfeedLevel
import java.io.File

/**
 * Clean-room Local Output Device History & Per-Device DSP Recall Store
 * (inspired by Spotifast's `device_history.rs`).
 *
 * - Stores strictly non-PII device route labels (e.g., `"USB DAC"`, `"TWS Earbuds"`,
 *   `"Phone Speaker"`) with frequency-weighted ordering and optional remembered AutoEQ
 *   profile & crossfeed level per route.
 * - Zero hardware MAC addresses, zero network sync, zero telemetry.
 */
data class DeviceRoutePreference(
    val routeLabel: String,
    val useCount: Int,
    val lastUsedMs: Long,
    val preferredAutoEqId: String? = null,
    val preferredCrossfeed: CrossfeedLevel = CrossfeedLevel.OFF
)

class OutputDeviceHistoryStore(
    private val storageFile: File? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()
    private val entries = LinkedHashMap<String, DeviceRoutePreference>()

    init {
        loadSafely()
    }

    fun recordRouteUsed(routeLabel: String): DeviceRoutePreference? {
        val clean = sanitize(routeLabel) ?: return null
        val now = clockMs()
        synchronized(lock) {
            val prev = entries[clean]
            val updated = DeviceRoutePreference(
                routeLabel = clean,
                useCount = ((prev?.useCount ?: 0) + 1).coerceAtMost(MAX_COUNT),
                lastUsedMs = now,
                preferredAutoEqId = prev?.preferredAutoEqId,
                preferredCrossfeed = prev?.preferredCrossfeed ?: CrossfeedLevel.OFF
            )
            entries[clean] = updated
            trimToLimit()
            persistSafely()
            return updated
        }
    }

    fun saveDspForRoute(
        routeLabel: String,
        autoEqProfileId: String?,
        crossfeedLevel: CrossfeedLevel
    ) {
        val clean = sanitize(routeLabel) ?: return
        val cleanEq = autoEqProfileId?.let { sanitize(it) }
        val now = clockMs()
        synchronized(lock) {
            val prev = entries[clean]
            entries[clean] = DeviceRoutePreference(
                routeLabel = clean,
                useCount = (prev?.useCount ?: 1).coerceAtLeast(1),
                lastUsedMs = now,
                preferredAutoEqId = cleanEq,
                preferredCrossfeed = crossfeedLevel
            )
            trimToLimit()
            persistSafely()
        }
    }

    fun getPreference(routeLabel: String): DeviceRoutePreference? {
        val clean = sanitize(routeLabel) ?: return null
        synchronized(lock) { return entries[clean] }
    }

    /** Returns remembered output routes ordered by frequency then recency. */
    fun recentRoutes(limit: Int = 8): List<DeviceRoutePreference> = synchronized(lock) {
        entries.values
            .sortedWith(
                compareByDescending<DeviceRoutePreference> { it.useCount }
                    .thenByDescending { it.lastUsedMs }
            )
            .take(limit.coerceIn(1, MAX_ENTRIES))
    }

    private fun trimToLimit() {
        while (entries.size > MAX_ENTRIES) {
            val oldest = entries.values.minByOrNull { it.lastUsedMs }?.routeLabel ?: break
            entries.remove(oldest)
        }
    }

    private fun sanitize(raw: String): String? {
        val clean = raw.trim().replace("\t", " ").replace("\n", " ").replace("\r", " ")
        return clean.takeIf { it.isNotEmpty() && it.length <= 64 }
    }

    private fun loadSafely() {
        val file = storageFile ?: return
        if (!file.exists() || file.length() <= 0L || file.length() > MAX_FILE_BYTES) return
        try {
            val lines = file.readLines(Charsets.UTF_8)
            synchronized(lock) {
                for (line in lines) {
                    val p = line.split('\t')
                    if (p.size != 5) continue
                    val label = sanitize(p[0]) ?: continue
                    val cnt = p[1].toIntOrNull()?.coerceIn(1, MAX_COUNT) ?: 1
                    val ts = p[2].toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    val eqId = p[3].takeIf { it.isNotBlank() }?.let { sanitize(it) }
                    val cf = runCatching { CrossfeedLevel.valueOf(p[4]) }.getOrDefault(CrossfeedLevel.OFF)
                    entries[label] = DeviceRoutePreference(label, cnt, ts, eqId, cf)
                }
            }
        } catch (_: Exception) {
            // Degrade cleanly.
        }
    }

    private fun persistSafely() {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            val payload = buildString {
                for (rec in entries.values) {
                    append(rec.routeLabel).append('\t')
                    append(rec.useCount).append('\t')
                    append(rec.lastUsedMs).append('\t')
                    append(rec.preferredAutoEqId.orEmpty()).append('\t')
                    append(rec.preferredCrossfeed.name).append('\n')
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
        private const val MAX_ENTRIES = 32
        private const val MAX_COUNT = 100_000
        private const val MAX_FILE_BYTES = 32L * 1024L
    }
}
