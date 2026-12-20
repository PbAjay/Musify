package com.ajayrajesh.musify.player

import com.ajayrajesh.musify.model.Song
import com.google.gson.Gson
import java.io.File

/**
 * Clean-room Persistent Queue + Smart Resume Store & Auto-Queue Tombstone Guard
 * (inspired by Levyra's `PersistentQueueEngine`, `SmartResume`, and `AutoQueueTombstones`).
 *
 * - Atomically snapshots the active queue, current track index, exact playback position,
 *   and context label so users can resume right where they left off after app restart.
 * - Remembers tracks manually dismissed from Up Next in a bounded tombstone set so Autoplay
 *   and AI recommendations never re-queue a track the user just removed.
 */
data class SavedPlaybackSession(
    val currentSong: Song,
    val queue: List<Song>,
    val currentIndex: Int,
    val positionMs: Long,
    val contextLabel: String,
    val savedAtMs: Long
)

class PersistentQueueAndTombstoneStore(
    private val sessionFile: File? = null,
    private val maxTombstones: Int = 200
) {
    private val lock = Any()
    private val gson = Gson()
    private val dismissedTrackIds = LinkedHashSet<String>()

    fun saveSession(
        currentSong: Song,
        queue: List<Song>,
        currentIndex: Int,
        positionMs: Long,
        contextLabel: String
    ) {
        val file = sessionFile ?: return
        val cappedQueue = queue.take(80)
        val safeIdx = currentIndex.coerceIn(0, (cappedQueue.size - 1).coerceAtLeast(0))
        val snapshot = SavedPlaybackSession(
            currentSong = currentSong,
            queue = cappedQueue,
            currentIndex = safeIdx,
            positionMs = positionMs.coerceAtLeast(0L),
            contextLabel = contextLabel.ifBlank { "Musify" },
            savedAtMs = System.currentTimeMillis()
        )
        synchronized(lock) {
            try {
                file.parentFile?.mkdirs()
                val json = gson.toJson(snapshot)
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(json, Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(json, Charsets.UTF_8)
                    tmp.delete()
                }
            } catch (_: Exception) {
                // Never interrupt audio playback.
            }
        }
    }

    fun loadSession(): SavedPlaybackSession? {
        val file = sessionFile ?: return null
        if (!file.exists() || file.length() <= 0L || file.length() > MAX_SESSION_BYTES) return null
        synchronized(lock) {
            return runCatching {
                val parsed = gson.fromJson(file.readText(Charsets.UTF_8), SavedPlaybackSession::class.java)
                if (parsed?.currentSong?.id.isNullOrBlank()) null else parsed
            }.getOrNull()
        }
    }

    fun clearSession() {
        val file = sessionFile ?: return
        synchronized(lock) { runCatching { file.delete() } }
    }

    /** Marks a track ID as manually dismissed from the queue so Autoplay skips it. */
    fun markDismissed(songId: String) {
        val clean = songId.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            dismissedTrackIds.remove(clean)
            dismissedTrackIds.add(clean)
            while (dismissedTrackIds.size > maxTombstones) {
                val eldest = dismissedTrackIds.firstOrNull() ?: break
                dismissedTrackIds.remove(eldest)
            }
        }
    }

    /** Clears tombstone if the user explicitly plays the track again manually. */
    fun clearDismissed(songId: String) {
        val clean = songId.trim()
        if (clean.isEmpty()) return
        synchronized(lock) { dismissedTrackIds.remove(clean) }
    }

    fun isDismissed(songId: String): Boolean = synchronized(lock) {
        songId.trim() in dismissedTrackIds
    }

    fun filterAllowedForAutoQueue(candidates: List<Song>): List<Song> = synchronized(lock) {
        if (dismissedTrackIds.isEmpty()) candidates
        else candidates.filterNot { it.id in dismissedTrackIds }
    }

    companion object {
        private const val MAX_SESSION_BYTES = 512L * 1024L
    }
}
