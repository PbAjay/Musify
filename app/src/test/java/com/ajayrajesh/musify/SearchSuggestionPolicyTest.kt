package com.ajayrajesh.musify

import com.ajayrajesh.musify.search.SearchSuggestionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSuggestionPolicyTest {
    @Test
    fun shortQueriesDoNotGenerateArtistHints() {
        assertTrue(SearchSuggestionPolicy.artistHints("ab").isEmpty())
    }

    @Test
    fun artistHintsUseTrimmedQuery() {
        assertEquals(
            listOf("Adele mix", "Adele top songs"),
            SearchSuggestionPolicy.artistHints("  Adele  ")
        )
    }

    @Test
    fun mergeRemovesDuplicatesAndCapsSuggestionCount() {
        val remote = (1..10).map { "Suggestion $it" } + "Artist mix"
        val merged = SearchSuggestionPolicy.merge(remote, "Artist")
        assertEquals(SearchSuggestionPolicy.MAX_SUGGESTIONS, merged.size)
        assertEquals(merged.size, merged.distinct().size)
    }

    @Test
    fun failedRemoteLookupCanFallBackToLocalArtistHints() {
        assertEquals(
            listOf("Radiohead mix", "Radiohead top songs"),
            SearchSuggestionPolicy.merge(emptyList(), "Radiohead")
        )
    }
}
