package com.streamvault.feature.catalog.presentation.search

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import org.junit.Test

class SearchTabCountsTest {

    private val results = SearchResultSet(
        channels = List(3) { Channel(id = it.toLong(), name = "Channel $it") },
        movies = listOf(
            Movie(id = 10, name = "Old", releaseDate = "1985-01-01"),
            Movie(id = 11, name = "New", releaseDate = "2021-05-01")
        ),
        series = listOf(Series(id = 20, name = "Show"))
    )

    @Test
    fun `a tab keeps only its own section and All keeps every section`() {
        assertThat(results.scopedTo(SearchTab.ALL)).isEqualTo(results)
        assertThat(results.scopedTo(SearchTab.LIVE).total).isEqualTo(3)
        assertThat(results.scopedTo(SearchTab.MOVIES).movies).hasSize(2)
        assertThat(results.scopedTo(SearchTab.MOVIES).channels).isEmpty()
        assertThat(results.scopedTo(SearchTab.SERIES).series).hasSize(1)
    }

    @Test
    fun `counts cover every tab and All is the sum of the sections`() {
        val counts = results.tabCounts { SearchRefinements() }

        assertThat(counts).containsExactly(
            SearchTab.ALL, 6,
            SearchTab.LIVE, 3,
            SearchTab.MOVIES, 2,
            SearchTab.SERIES, 1
        )
    }

    @Test
    fun `each tab counts under its own filters, so a chip matches the page it opens`() {
        val moviesOnly2020s = SearchRefinements(filters = SearchFilters(decades = setOf(2020)))

        val counts = results.tabCounts { tab -> if (tab == SearchTab.MOVIES) moviesOnly2020s else SearchRefinements() }

        assertThat(counts[SearchTab.MOVIES]).isEqualTo(1)
        assertThat(counts[SearchTab.LIVE]).isEqualTo(3)
        // The All tab has its own, empty, filters.
        assertThat(counts[SearchTab.ALL]).isEqualTo(6)
    }
}
