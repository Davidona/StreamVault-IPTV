package com.streamvault.core.ui.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SearchResultsStateTest {
    private val items = listOf("one", "two")
    private val search = Any()

    private fun results(query: String, found: FoundItems<String>?) = searchResults(items, search, query, found)

    @Test
    fun `a blank query shows all at once`() {
        val results = results(" ", FoundItems(search, "tw", listOf("two")))

        assertThat(results.items).isEqualTo(items)
        assertThat(results.isSearching).isFalse()
    }

    @Test
    fun `the whole list shown during the first search is not its result`() {
        val results = results("tw", null)

        assertThat(results.items).isEqualTo(items)
        assertThat(results.isSearching).isTrue()
    }

    @Test
    fun `rows of an earlier query or list are not the result`() {
        assertThat(results("two", FoundItems(search, "o", items)).isSearching).isTrue()
        assertThat(results("two", FoundItems(Any(), "two", listOf("two"))).isSearching).isTrue()
    }

    @Test
    fun `rows of the current query are the result`() {
        val results = results("tw", FoundItems(search, "tw", listOf("two")))

        assertThat(results.items).containsExactly("two")
        assertThat(results.isSearching).isFalse()
    }
}
