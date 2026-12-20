package com.ajayrajesh.musify.search

/** Pure policy for keeping type-ahead suggestions predictable and inexpensive. */
object SearchSuggestionPolicy {
    const val DEBOUNCE_MILLIS: Long = 220L
    const val MAX_SUGGESTIONS: Int = 7
    const val MIN_QUERY_LENGTH_FOR_ARTIST_HINTS: Int = 3

    fun artistHints(query: String): List<String> {
        val normalized = query.trim()
        if (normalized.length < MIN_QUERY_LENGTH_FOR_ARTIST_HINTS) return emptyList()
        return listOf("$normalized mix", "$normalized top songs")
    }

    fun merge(remote: List<String>, query: String): List<String> =
        (remote + artistHints(query)).distinct().take(MAX_SUGGESTIONS)
}
