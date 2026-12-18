package com.streamvault.feature.catalog.presentation.dashboard

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.AppHomeDashboardShelf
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
    ) = pickHomeHero(continueWatching, movies, series, seriesFor = seriesFor)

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

    private fun shelves(vararg shelf: AppHomeDashboardShelf) = shelf.toSet()

    @Test
    fun `a hidden continue watching shelf never supplies the hero`() {
        val fresh = Movie(id = 5, name = "Fresh")
        val target = pickHomeHero(
            listOf(history()), listOf(fresh), emptyList(),
            visibleShelves = shelves(AppHomeDashboardShelf.RECENT_MOVIES)
        ) { null }

        assertThat(target).isEqualTo(HomeHeroTarget.FreshMovie(fresh))
    }

    @Test
    fun `hidden recent shelves give no hero`() {
        val target = pickHomeHero(
            emptyList(), listOf(Movie(id = 5, name = "Fresh")), listOf(Series(id = 3, name = "Show")),
            visibleShelves = shelves(AppHomeDashboardShelf.FAVORITE_CHANNELS)
        ) { null }

        assertThat(target).isNull()
    }

    @Test
    fun `a blocked movie in progress is skipped for the next resume`() {
        val target = pickHomeHero(
            listOf(history(id = 1), history(id = 2)), emptyList(), emptyList(),
            blockedMovieIds = setOf(1L)
        ) { null }

        assertThat((target as HomeHeroTarget.Resume).history.contentId).isEqualTo(2L)
    }

    @Test
    fun `an adult or protected series in progress is never the hero`() {
        val adult = Series(id = 9, name = "Adult", isAdult = true)
        val protectedShow = Series(id = 8, name = "Protected", isUserProtected = true)
        val rows = listOf(history(ContentType.SERIES_EPISODE, 9), history(ContentType.SERIES_EPISODE, 8), history(ContentType.SERIES_EPISODE, 7))

        assertThat(pick(rows.take(2)) { if (it.contentId == 9L) adult else protectedShow }).isNull()
        assertThat(pick(rows.take(1)) { null }).isNull()
        assertThat(pick(rows) { if (it.contentId == 9L) adult else if (it.contentId == 8L) protectedShow else Series(id = 7, name = "Ok") })
            .isInstanceOf(HomeHeroTarget.Resume::class.java)
    }
}
