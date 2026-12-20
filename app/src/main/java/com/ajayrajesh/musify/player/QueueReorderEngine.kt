package com.ajayrajesh.musify.player

/**
 * Clean-room Queue Reordering Engine for Musify v1.6.2 (inspired by queue index-tracking math).
 *
 * Guarantees that dragging or nudging any queue item updates `currentIndex` with zero drift
 * whether the moved track is before, after, or IS the currently playing track.
 */
data class ReorderedQueueResult<T>(
    val queue: List<T>,
    val currentIndex: Int
)

object QueueReorderEngine {

    fun indexAfterMove(currentIndex: Int, fromIndex: Int, toIndex: Int): Int {
        if (fromIndex == toIndex) return currentIndex
        return when {
            currentIndex == fromIndex -> toIndex
            fromIndex < currentIndex && toIndex >= currentIndex -> currentIndex - 1
            fromIndex > currentIndex && toIndex <= currentIndex -> currentIndex + 1
            else -> currentIndex
        }
    }

    fun <T> moveItem(
        queue: List<T>,
        currentIndex: Int,
        fromIndex: Int,
        toIndex: Int
    ): ReorderedQueueResult<T> {
        if (queue.isEmpty() || fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) {
            return ReorderedQueueResult(queue, currentIndex)
        }
        val mutable = queue.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        val nextCurrent = indexAfterMove(currentIndex, fromIndex, toIndex).coerceIn(0, mutable.lastIndex)
        return ReorderedQueueResult(mutable, nextCurrent)
    }
}
