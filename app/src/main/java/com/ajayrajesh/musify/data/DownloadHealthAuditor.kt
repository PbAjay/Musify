package com.ajayrajesh.musify.data

import com.ajayrajesh.musify.model.DownloadedTrack

/**
 * Clean-room Offline Download Health & Integrity Auditor
 * (inspired by Levyra's `DownloadHealthRepository`).
 *
 * Verifies every downloaded offline track entry so missing, 0-byte, or unreadable files
 * can be diagnosed and cleaned up in one tap without crashing playback.
 */
data class DownloadHealthReport(
    val totalScanned: Int,
    val healthyTracks: List<DownloadedTrack>,
    val brokenTracks: List<DownloadedTrack>
) {
    val healthyCount: Int get() = healthyTracks.size
    val brokenCount: Int get() = brokenTracks.size
    val allHealthy: Boolean get() = brokenTracks.isEmpty()
}

object DownloadHealthAuditor {
    fun audit(
        tracks: List<DownloadedTrack>,
        isUriPlayable: (String) -> Boolean
    ): DownloadHealthReport {
        val healthy = ArrayList<DownloadedTrack>()
        val broken = ArrayList<DownloadedTrack>()
        for (item in tracks) {
            val ok = item.mediaStoreUri.isNotBlank() &&
                item.fileSizeBytes >= 1_024L &&
                runCatching { isUriPlayable(item.mediaStoreUri) }.getOrDefault(false)
            if (ok) healthy.add(item) else broken.add(item)
        }
        return DownloadHealthReport(
            totalScanned = tracks.size,
            healthyTracks = healthy,
            brokenTracks = broken
        )
    }
}
