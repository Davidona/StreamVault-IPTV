package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Movie
import org.junit.Test

class ReleaseOrderTest {

    @Test
    fun datedFirstThenYearOnlyThenUndated() {
        val movies = listOf(
            Movie(id = 1, name = "Undated", addedAt = 1_700_000_000_000L),
            Movie(id = 2, name = "Year only", year = "2024", addedAt = 1L),
            Movie(id = 3, name = "Full date", releaseDate = "2024-03-15", addedAt = 1L),
            Movie(id = 4, name = "Older full date", releaseDate = "1999-01-01", addedAt = 2L),
            Movie(id = 5, name = "Undated, added earlier", addedAt = 5L)
        )

        val sorted = movies.sortedWith(releaseOrder(Movie::releaseDate, Movie::year, Movie::addedAt))

        assertThat(sorted.map { it.id }).containsExactly(3L, 4L, 2L, 1L, 5L).inOrder()
    }
}
