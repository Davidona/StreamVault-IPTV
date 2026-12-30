package com.streamvault.app.tv

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Series
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SeriesRepository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class TvSurfaceParentalGateRulesTest {
    private val preferences: PreferencesRepository = mock()
    private val categories: CategoryRepository = mock()
    private val movies: MovieRepository = mock()
    private val series: SeriesRepository = mock()
    private val gate = TvSurfaceParentalGate(preferences, categories, mock(), movies, series)

    private fun givenProvider(
        level: Int,
        hiddenChannels: Set<Long> = emptySet(),
        hiddenCategories: Map<ContentType, Set<Long>> = emptyMap(),
        categoryRows: List<Category> = emptyList()
    ) {
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(level))
        whenever(preferences.getHiddenChannelIds(PROVIDER)).thenReturn(flowOf(hiddenChannels))
        whenever(preferences.getHiddenCategoryIds(any(), any())).thenReturn(flowOf(emptySet()))
        hiddenCategories.forEach { (type, ids) ->
            whenever(preferences.getHiddenCategoryIds(PROVIDER, type)).thenReturn(flowOf(ids))
        }
        whenever(categories.getCategories(PROVIDER)).thenReturn(flowOf(categoryRows))
    }

    private fun history(id: Long, type: ContentType, providerId: Long = PROVIDER, seriesId: Long? = null) =
        PlaybackHistory(
            contentId = id,
            contentType = type,
            providerId = providerId,
            title = "t$id",
            streamUrl = "https://example.com/$id",
            seriesId = seriesId
        )

    @Test
    fun `empty channel list does not read any preferences`() = runTest {
        assertThat(gate.filterChannels(PROVIDER, emptyList())).isEmpty()
        assertThat(gate.filterHistory(PROVIDER, emptyList())).isEmpty()
        verifyNoInteractions(preferences)
    }

    @Test
    fun `channels from another provider are never published`() = runTest {
        givenProvider(level = 0)
        val foreign = Channel(id = 1L, name = "X", providerId = 99L)

        assertThat(gate.filterChannels(PROVIDER, listOf(foreign))).isEmpty()
        assertThat(gate.allowsChannel(foreign.copy(providerId = PROVIDER))).isTrue()
    }

    @Test
    fun `channel in a hidden live category is dropped even when protection is off`() = runTest {
        givenProvider(level = 0, hiddenCategories = mapOf(ContentType.LIVE to setOf(7L)))
        val inHidden = Channel(id = 1L, name = "A", providerId = PROVIDER, categoryId = 7L)
        val other = Channel(id = 2L, name = "B", providerId = PROVIDER, categoryId = 8L)

        assertThat(gate.filterChannels(PROVIDER, listOf(inHidden, other))).containsExactly(other)
    }

    @Test
    fun `a locked category is published only with protection off and an adult one never`() = runTest {
        val rows = listOf(
            Category(id = 7L, name = "Adult", type = ContentType.LIVE, isAdult = true),
            Category(id = 8L, name = "Mine", type = ContentType.LIVE, isUserProtected = true)
        )
        val a = Channel(id = 1L, name = "A", providerId = PROVIDER, categoryId = 7L)
        val b = Channel(id = 2L, name = "B", providerId = PROVIDER, categoryId = 8L)

        givenProvider(level = 1, categoryRows = rows)
        assertThat(gate.filterChannels(PROVIDER, listOf(a, b))).isEmpty()

        givenProvider(level = 0, categoryRows = rows)
        assertThat(gate.filterChannels(PROVIDER, listOf(a, b))).containsExactly(b)
        // Playing it is still up to the parental level.
        assertThat(gate.allowsChannel(a)).isTrue()
    }

    @Test
    fun `missing category row is not a lock for channels`() = runTest {
        givenProvider(level = 2)
        val orphan = Channel(id = 1L, name = "A", providerId = PROVIDER, categoryId = 404L)
        val uncategorized = Channel(id = 2L, name = "B", providerId = PROVIDER, categoryId = null)

        assertThat(gate.filterChannels(PROVIDER, listOf(orphan, uncategorized))).containsExactly(orphan, uncategorized)
    }

    @Test
    fun `adult flag on channel is dropped at any protection level above zero`() = runTest {
        givenProvider(level = 1)
        val adult = Channel(id = 1L, name = "A", providerId = PROVIDER, isAdult = true)

        assertThat(gate.allowsChannel(adult)).isFalse()
    }

    @Test
    fun `live and vod history rows never reach the home surfaces`() = runTest {
        givenProvider(level = 0)

        assertThat(
            gate.filterHistory(
                PROVIDER,
                listOf(history(1L, ContentType.LIVE), history(2L, ContentType.VOD))
            )
        ).isEmpty()
    }

    @Test
    fun `history from another provider is dropped`() = runTest {
        givenProvider(level = 0)
        whenever(movies.getMovie(1L)).thenReturn(Movie(id = 1L, name = "M", providerId = PROVIDER))

        assertThat(gate.filterHistory(PROVIDER, listOf(history(1L, ContentType.MOVIE, providerId = 99L)))).isEmpty()
    }

    @Test
    fun `movie whose catalog row belongs to another provider is dropped`() = runTest {
        givenProvider(level = 0)
        whenever(movies.getMovie(1L)).thenReturn(Movie(id = 1L, name = "M", providerId = 99L))

        assertThat(gate.allowsHistory(history(1L, ContentType.MOVIE))).isFalse()
    }

    @Test
    fun `adult or protected movies are dropped even with protection off`() = runTest {
        givenProvider(level = 0)
        whenever(movies.getMovie(1L)).thenReturn(Movie(id = 1L, name = "A", providerId = PROVIDER, isAdult = true))
        whenever(movies.getMovie(2L)).thenReturn(Movie(id = 2L, name = "P", providerId = PROVIDER, isUserProtected = true))
        whenever(movies.getMovie(3L)).thenReturn(Movie(id = 3L, name = "OK", providerId = PROVIDER))

        val allowed = gate.filterHistory(
            PROVIDER,
            listOf(history(1L, ContentType.MOVIE), history(2L, ContentType.MOVIE), history(3L, ContentType.MOVIE))
        )

        assertThat(allowed.map { it.contentId }).containsExactly(3L)
    }

    @Test
    fun `movie in a hidden movie category is dropped`() = runTest {
        givenProvider(level = 0, hiddenCategories = mapOf(ContentType.MOVIE to setOf(10L)))
        whenever(movies.getMovie(1L)).thenReturn(Movie(id = 1L, name = "M", providerId = PROVIDER, categoryId = 10L))

        assertThat(gate.allowsHistory(history(1L, ContentType.MOVIE))).isFalse()
    }

    @Test
    fun `movie in a unified vod category inherits the vod category lock`() = runTest {
        givenProvider(
            level = 0,
            categoryRows = listOf(Category(id = 10L, name = "Locked", type = ContentType.VOD, isUserProtected = true))
        )
        whenever(movies.getMovie(1L)).thenReturn(Movie(id = 1L, name = "M", providerId = PROVIDER, categoryId = 10L))

        assertThat(gate.allowsHistory(history(1L, ContentType.MOVIE))).isFalse()
    }

    @Test
    fun `movie in a vod category hidden under vod is dropped`() = runTest {
        givenProvider(
            level = 0,
            hiddenCategories = mapOf(ContentType.VOD to setOf(10L)),
            categoryRows = listOf(Category(id = 10L, name = "Films", type = ContentType.VOD))
        )
        whenever(movies.getMovie(1L)).thenReturn(Movie(id = 1L, name = "M", providerId = PROVIDER, categoryId = 10L))

        assertThat(gate.allowsHistory(history(1L, ContentType.MOVIE))).isFalse()
    }

    @Test
    fun `movie with a missing category row is dropped unlike live channels`() = runTest {
        givenProvider(level = 1)
        whenever(movies.getMovie(1L)).thenReturn(Movie(id = 1L, name = "M", providerId = PROVIDER, categoryId = 404L))

        // A missing category row is only tolerated for live channels, not catalogue items.
        assertThat(gate.allowsHistory(history(1L, ContentType.MOVIE))).isFalse()
    }

    @Test
    fun `episode history resolves its series through the stored series id`() = runTest {
        givenProvider(level = 0)
        whenever(series.getSeriesById(5L)).thenReturn(Series(id = 5L, name = "S", providerId = PROVIDER))

        assertThat(gate.allowsHistory(history(100L, ContentType.SERIES_EPISODE, seriesId = 5L))).isTrue()
    }

    @Test
    fun `episode history without a series id falls back to the episode lookup`() = runTest {
        givenProvider(level = 0)
        whenever(series.getEpisodeById(100L)).thenReturn(
            Episode(id = 100L, title = "e", episodeNumber = 1, seasonNumber = 1, seriesId = 6L, providerId = PROVIDER)
        )
        whenever(series.getSeriesById(6L)).thenReturn(Series(id = 6L, name = "S", providerId = PROVIDER))

        assertThat(gate.allowsHistory(history(100L, ContentType.SERIES_EPISODE))).isTrue()
    }

    @Test
    fun `episode lookup from another provider is rejected`() = runTest {
        givenProvider(level = 0)
        whenever(series.getEpisodeById(100L)).thenReturn(
            Episode(id = 100L, title = "e", episodeNumber = 1, seasonNumber = 1, seriesId = 6L, providerId = 99L)
        )

        assertThat(gate.allowsHistory(history(100L, ContentType.SERIES_EPISODE))).isFalse()
    }

    @Test
    fun `episode whose series is adult is dropped`() = runTest {
        givenProvider(level = 0)
        whenever(series.getSeriesById(5L)).thenReturn(Series(id = 5L, name = "S", providerId = PROVIDER, isAdult = true))

        assertThat(gate.allowsHistory(history(100L, ContentType.SERIES_EPISODE, seriesId = 5L))).isFalse()
    }

    @Test
    fun `series history whose catalogue row is gone is dropped`() = runTest {
        givenProvider(level = 0)
        whenever(series.getSeriesById(5L)).thenReturn(null)

        assertThat(gate.allowsHistory(history(5L, ContentType.SERIES))).isFalse()
    }

    @Test
    fun `non positive series id on an episode falls through to the episode lookup`() = runTest {
        givenProvider(level = 0)
        whenever(series.getEpisodeById(100L)).thenReturn(null)

        assertThat(gate.allowsHistory(history(100L, ContentType.SERIES_EPISODE, seriesId = 0L))).isFalse()
    }

    @Test
    fun `recommended movies leave out adult locked and hidden titles at every level`() = runTest {
        val rows = listOf(
            Category(id = 7L, name = "Mine", type = ContentType.MOVIE, isUserProtected = true),
            Category(id = 8L, name = "Films", type = ContentType.MOVIE),
            Category(id = 9L, name = "Hidden", type = ContentType.MOVIE)
        )
        val movieList = listOf(
            Movie(id = 1L, name = "Adult", providerId = PROVIDER, categoryId = 8L, isAdult = true),
            Movie(id = 2L, name = "Locked title", providerId = PROVIDER, categoryId = 8L, isUserProtected = true),
            Movie(id = 3L, name = "Locked category", providerId = PROVIDER, categoryId = 7L),
            Movie(id = 4L, name = "Hidden category", providerId = PROVIDER, categoryId = 9L),
            Movie(id = 5L, name = "OK", providerId = PROVIDER, categoryId = 8L)
        )

        for (level in 0..3) {
            givenProvider(level = level, hiddenCategories = mapOf(ContentType.MOVIE to setOf(9L)), categoryRows = rows)

            assertThat(gate.filterMovies(PROVIDER, movieList).map { it.id }).containsExactly(5L)
        }
    }

    @Test
    fun `fresh series leave out adult locked and hidden titles`() = runTest {
        givenProvider(
            level = 1,
            hiddenCategories = mapOf(ContentType.SERIES to setOf(9L)),
            categoryRows = listOf(
                Category(id = 7L, name = "Mine", type = ContentType.SERIES, isUserProtected = true),
                Category(id = 8L, name = "Shows", type = ContentType.SERIES),
                Category(id = 9L, name = "Hidden", type = ContentType.SERIES)
            )
        )
        val shows = listOf(
            Series(id = 1L, name = "Adult", providerId = PROVIDER, categoryId = 8L, isAdult = true),
            Series(id = 2L, name = "Locked category", providerId = PROVIDER, categoryId = 7L),
            Series(id = 3L, name = "Hidden category", providerId = PROVIDER, categoryId = 9L),
            Series(id = 4L, name = "OK", providerId = PROVIDER, categoryId = 8L)
        )

        assertThat(gate.filterSeries(PROVIDER, shows).map { it.id }).containsExactly(4L)
    }

    @Test
    fun `items the provider did not flag are recognised by title category and genre at every level`() = runTest {
        val movieRows = listOf(
            Category(id = 7L, name = "VIP \uD83D\uDD1E", type = ContentType.MOVIE),
            Category(id = 8L, name = "Films", type = ContentType.MOVIE),
            Category(id = 17L, name = "Brazzers", type = ContentType.SERIES),
            Category(id = 27L, name = "OnlyFans", type = ContentType.LIVE)
        )
        val movieList = listOf(
            Movie(id = 1L, name = "Plain name", providerId = PROVIDER, categoryId = 7L),
            Movie(id = 2L, name = "Brazzers Clip", providerId = PROVIDER, categoryId = null),
            Movie(id = 3L, name = "Plain name", providerId = PROVIDER, categoryId = 8L, genre = "Drama, Erotic"),
            Movie(id = 4L, name = "Plain name", providerId = PROVIDER, categoryId = null, categoryName = "XXX"),
            Movie(id = 5L, name = "Young Adult", providerId = PROVIDER, categoryId = 8L, genre = "Comedy")
        )
        val shows = listOf(
            Series(id = 1L, name = "Plain name", providerId = PROVIDER, categoryId = 17L),
            Series(id = 2L, name = "Sex Education", providerId = PROVIDER)
        )
        val channelList = listOf(
            Channel(id = 1L, name = "One", providerId = PROVIDER, categoryId = 27L),
            Channel(id = 2L, name = "Dorcel TV", providerId = PROVIDER),
            Channel(id = 3L, name = "Adult Swim", providerId = PROVIDER)
        )
        whenever(movies.getMovie(any())).thenAnswer { call -> movieList.first { it.id == call.getArgument<Long>(0) } }

        for (level in 0..3) {
            givenProvider(level = level, categoryRows = movieRows)

            assertThat(gate.filterMovies(PROVIDER, movieList).map { it.id }).containsExactly(5L)
            assertThat(gate.filterHistory(PROVIDER, movieList.map { history(it.id, ContentType.MOVIE) }).map { it.contentId })
                .containsExactly(5L)
            assertThat(gate.filterSeries(PROVIDER, shows).map { it.id }).containsExactly(2L)
            assertThat(gate.filterChannels(PROVIDER, channelList).map { it.id }).containsExactly(3L)
        }
    }

    private companion object {
        const val PROVIDER = 5L
    }
}
