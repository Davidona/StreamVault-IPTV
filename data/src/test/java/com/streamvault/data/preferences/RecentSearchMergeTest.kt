package com.streamvault.data.preferences

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RecentSearchMergeTest {
    @Test
    fun `repeats across scopes and letter cases collapse to the most recent spelling`() {
        val merged = mergeRecentSearchQueries(listOf("News", "movies", "news", "Movies", "sport"), limit = 6)
        assertThat(merged).containsExactly("News", "movies", "sport").inOrder()
    }

    @Test
    fun `result is capped at the limit keeping the newest`() {
        val merged = mergeRecentSearchQueries(listOf("a1", "b2", "c3", "d4"), limit = 2)
        assertThat(merged).containsExactly("a1", "b2").inOrder()
    }
}
