package com.streamvault.feature.catalog.presentation.dashboard

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Series
import org.junit.Test

class HomeHeroTest {
    private fun history(type: ContentType = ContentType.MOVIE, id: Long = 1L) =
        PlaybackHistory(contentId = id, contentType = type, providerId = 1L, title = "Watched", streamUrl = "u")

    private fun pick(
        continueWatching: List<PlaybackHistory> = emptyList(),
        movies: List<Movie> = emptyList(),
        series: List<Series> = emptyList(),
        seriesFor: (PlaybackHistory) -> Series? = { null }
    ) = pickHomeHero(continueWatching, movies, series, seriesFor)

    @Test
    fun `resume wins over a fresh pick`() {
        val target = pick(listOf(history()), movies = listOf(Movie(id = 5, name = "Fresh")))

        assertThat(target).isInstanceOf(HomeHeroTarget.Resume::class.java)
    }

    @Test
    fun `a live history row is never promoted`() {
        val target = pick(listOf(history(ContentType.LIVE)), movies = listOf(Movie(id = 5, name = "Fresh")))

        assertThat(target).isEqualTo(HomeHeroTarget.FreshMovie(Movie(id = 5, name = "Fresh")))
    }

    @Test
    fun `fresh pick skips adult and protected titles and prefers movies over series`() {
        val movies = listOf(Movie(id = 1, name = "Adult", isAdult = true), Movie(id = 2, name = "Protected", isUserProtected = true))
        val shows = listOf(Series(id = 3, name = "Show"))

        assertThat(pick(movies = movies, series = shows)).isEqualTo(HomeHeroTarget.FreshSeries(shows.first()))
    }

    @Test
    fun `an episode resume carries its series`() {
        val show = Series(id = 9, name = "Show")
        val target = pick(listOf(history(ContentType.SERIES_EPISODE, id = 9))) { show }

        assertThat((target as HomeHeroTarget.Resume).series).isEqualTo(show)
    }

    @Test
    fun `nothing to promote gives no hero`() {
        assertThat(pick()).isNull()
    }
}
