package com.streamvault.data.repository

import android.database.sqlite.SQLiteException
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.SearchDao
import com.streamvault.data.local.dao.SearchHitEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodVariantPreferenceMode
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SearchRepositoryResult
import com.streamvault.domain.repository.SeriesRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class SearchRepositoryImplTest {
    private val searchDao: SearchDao = mock()
    private val channelRepository: ChannelRepository = mock()
    private val movieRepository: MovieRepository = mock()
    private val seriesRepository: SeriesRepository = mock()

    private val preferences: PreferencesRepository = mock {
        on { vodDuplicateHandlingMode } doReturn(flowOf(VodDuplicateHandlingMode.SHOW_ALL))
        on { vodVariantPreferenceMode } doReturn(flowOf(VodVariantPreferenceMode.BALANCED))
        on { vodVariantSelections } doReturn(flowOf(emptyMap()))
        on { vodVariantObservations } doReturn(flowOf(emptyMap()))
        on { preferredAudioLanguage } doReturn(flowOf(null))
        on { parentalControlLevel } doReturn(flowOf(0))
        on { getHiddenCategoryIds(any(), any()) } doReturn(flowOf(emptySet()))
    }

    private val repository = SearchRepositoryImpl(
        searchDao = searchDao,
        channelRepository = channelRepository,
        movieRepository = movieRepository,
        seriesRepository = seriesRepository,
        providerDao = mock(),
        stalkerIndexJobDao = mock(),
        providerSnapshotDao = mock(),
        vodRepository = mock(),
        preferencesRepository = preferences
    )

    @Test
    fun `empty unified FTS result falls back to the bounded section searches`() = runTest {
        whenever(searchDao.searchAll(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), eq(LIMIT), any()))
            .thenReturn(flowOf(emptyList()))
        whenever(channelRepository.searchChannels(PROVIDER_ID, "missing"))
            .thenReturn(flowOf(listOf(Channel(id = 7L, name = "Substring missing match"))))
        whenever(movieRepository.searchMovies(PROVIDER_ID, "missing")).thenReturn(flowOf(emptyList()))
        whenever(seriesRepository.searchSeries(PROVIDER_ID, "missing")).thenReturn(flowOf(emptyList()))

        val result = repository.searchContent(
            providerId = PROVIDER_ID,
            query = "missing",
            includeLive = true,
            includeMovies = true,
            includeSeries = true,
            maxResultsPerSection = LIMIT
        ).first()

        assertThat(result.channels.map { it.id }).containsExactly(7L)
        assertThat(result.movies).isEmpty()
        assertThat(result.series).isEmpty()
        verify(channelRepository).searchChannels(PROVIDER_ID, "missing")
    }

    @Test
    fun `a section whose short-query FTS cap was saturated falls back to the provider-filtered section search`() = runTest {
        whenever(searchDao.searchAll(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), eq(LIMIT), any()))
            .thenReturn(flowOf(listOf(hit(contentType = "LIVE", contentId = 5L, title = "UK One", matchRank = 0))))
        val cap = SearchDao.SHORT_QUERY_FTS_CANDIDATE_CAP
        whenever(searchDao.countChannelFtsCandidates(any(), eq(cap))).thenReturn(10)
        whenever(searchDao.countMovieFtsCandidates(any(), eq(cap))).thenReturn(cap)
        whenever(searchDao.countSeriesFtsCandidates(any(), eq(cap))).thenReturn(0)
        whenever(channelRepository.getChannelsByIds(listOf(5L))).thenReturn(flowOf(listOf(Channel(id = 5L, name = "UK One"))))
        whenever(movieRepository.searchMovies(PROVIDER_ID, "uk")).thenReturn(flowOf(listOf(Movie(id = 9L, name = "UK Movie"))))

        val result = repository.searchContent(
            providerId = PROVIDER_ID,
            query = "uk",
            includeLive = true,
            includeMovies = true,
            includeSeries = true,
            maxResultsPerSection = LIMIT
        ).first()

        assertThat(result.channels.map { it.id }).containsExactly(5L)
        assertThat(result.movies.map { it.id }).containsExactly(9L)
        verify(channelRepository, never()).searchChannels(any(), any())
        verify(movieRepository).searchMovies(PROVIDER_ID, "uk")
    }

    @Test
    fun `unified FTS failure falls back to legacy section search`() = runTest {
        whenever(searchDao.searchAll(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), eq(LIMIT), any()))
            .thenReturn(flow { throw SQLiteException("fts unavailable") })
        whenever(channelRepository.searchChannels(PROVIDER_ID, "star"))
            .thenReturn(flowOf(listOf(Channel(id = 1L, name = "Star News"))))
        whenever(movieRepository.searchMovies(PROVIDER_ID, "star"))
            .thenReturn(flowOf(listOf(Movie(id = 2L, name = "Star Movie"))))
        whenever(seriesRepository.searchSeries(PROVIDER_ID, "star"))
            .thenReturn(flowOf(listOf(Series(id = 3L, name = "Star Series"))))

        val result = repository.searchContent(
            providerId = PROVIDER_ID,
            query = "star",
            includeLive = true,
            includeMovies = true,
            includeSeries = true,
            maxResultsPerSection = LIMIT
        ).first()

        assertThat(result.channels.map { it.id }).containsExactly(1L)
        assertThat(result.movies.map { it.id }).containsExactly(2L)
        assertThat(result.series.map { it.id }).containsExactly(3L)
    }

    @Test
    fun `unified FTS hits hydrate only matching ids and preserve ranking order`() = runTest {
        whenever(searchDao.searchAll(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), eq(LIMIT), any()))
            .thenReturn(
                flowOf(
                    listOf(
                        hit(contentType = "MOVIE", contentId = 20L, title = "Star B", matchRank = 1),
                        hit(contentType = "MOVIE", contentId = 10L, title = "Star A", matchRank = 0)
                    )
                )
            )
        whenever(movieRepository.getMoviesByIds(listOf(10L, 20L)))
            .thenReturn(
                flowOf(
                    listOf(
                        Movie(id = 20L, name = "Star B"),
                        Movie(id = 10L, name = "Star A")
                    )
                )
            )

        val result = repository.searchContent(
            providerId = PROVIDER_ID,
            query = "star",
            includeLive = true,
            includeMovies = true,
            includeSeries = true,
            maxResultsPerSection = LIMIT
        ).first()

        assertThat(result.channels).isEmpty()
        assertThat(result.movies.map { it.id }).containsExactly(10L, 20L).inOrder()
        assertThat(result.series).isEmpty()
        verify(channelRepository, never()).getChannelsByIds(any())
        verify(seriesRepository, never()).getSeriesByIds(any())
    }

    @Test
    fun `unified search uses the case-insensitive DAO path for mixed-case navbar queries`() = runTest {
        whenever(searchDao.searchAll(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), eq(LIMIT), any()))
            .thenReturn(flowOf(emptyList()))
        whenever(channelRepository.searchChannels(PROVIDER_ID, "NeWs")).thenReturn(flowOf(emptyList()))
        whenever(movieRepository.searchMovies(PROVIDER_ID, "NeWs")).thenReturn(flowOf(emptyList()))
        whenever(seriesRepository.searchSeries(PROVIDER_ID, "NeWs")).thenReturn(flowOf(emptyList()))

        repository.searchContent(
            providerId = PROVIDER_ID,
            query = " NeWs ",
            includeLive = true,
            includeMovies = true,
            includeSeries = true,
            maxResultsPerSection = LIMIT
        ).first()

        verify(searchDao).searchAll(
            providerId = eq(PROVIDER_ID),
            ftsQuery = eq("news*"),
            rawQuery = eq("NeWs"),
            prefixLike = eq("NeWs%"),
            limitPerSection = eq(LIMIT),
            vodLimitPerSection = eq(LIMIT),
            ftsCandidateCap = any()
        )
    }

    @Test
    fun groupsRankedVodHitsBeforeTakingTheSectionLimit() = runTest {
        whenever(preferences.vodDuplicateHandlingMode).thenReturn(flowOf(VodDuplicateHandlingMode.GROUPED))
        whenever(searchDao.searchMovies(eq(PROVIDER_ID), any(), any(), any(), eq(24), any())).thenReturn(flowOf(listOf(
            hit("MOVIE", 1L, "AR-SUBS - Temple Grandin (2010)", 0),
            hit("MOVIE", 2L, "EN - Temple Grandin (2010)", 1),
            hit("MOVIE", 3L, "NF - Temple Grandin", 1),
            hit("MOVIE", 4L, "Other Grandin", 2)
        )))
        whenever(movieRepository.getMoviesByIds(listOf(1L, 2L, 3L, 4L))).thenReturn(flowOf(listOf(
            Movie(1L, "AR-SUBS - Temple Grandin (2010)", providerId = PROVIDER_ID, tmdbId = 33602L),
            Movie(2L, "EN - Temple Grandin (2010)", providerId = PROVIDER_ID, tmdbId = 33602L),
            Movie(3L, "NF - Temple Grandin", providerId = PROVIDER_ID, tmdbId = 33602L),
            Movie(4L, "Other Grandin", providerId = PROVIDER_ID)
        )))

        val result = repository.searchContent(PROVIDER_ID, "grandin", false, true, false, 2).first()
        assertThat(result.movies).hasSize(2)
        assertThat(result.movies.first().variants.map { it.rawMovieId }).containsExactly(1L, 2L, 3L)
        assertThat(result.movies.last().id).isEqualTo(4L)
    }

    @Test
    fun `arabic exact matches arrive before the variant scan and stay on top`() = runTest {
        val scanDone = CompletableDeferred<Unit>()
        stubArabicSearch(hits = listOf(hit(contentType = "MOVIE", contentId = 1L, title = "احمد", matchRank = 0)))
        whenever(movieRepository.getMoviesByIds(listOf(1L))).thenReturn(flowOf(listOf(Movie(id = 1L, name = "احمد"))))
        whenever(movieRepository.searchMovies(PROVIDER_ID, "احمد")).thenReturn(
            flow {
                scanDone.await()
                emit(listOf(Movie(id = 2L, name = "أحمد"), Movie(id = 1L, name = "احمد")))
            }
        )

        val results = mutableListOf<SearchRepositoryResult>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { searchArabic().toList(results) }

        assertThat(results.single().movies.map { it.id }).containsExactly(1L)
        assertThat(results.single().isPending).isTrue()

        scanDone.complete(Unit)

        assertThat(results.last().movies.map { it.id }).containsExactly(1L, 2L).inOrder()
    }

    @Test
    fun `arabic search with no match says so only after the scan`() = runTest {
        stubArabicSearch(hits = emptyList())
        whenever(movieRepository.searchMovies(PROVIDER_ID, "احمد")).thenReturn(flowOf(emptyList()))

        val results = searchArabic().take(2).toList()

        assertThat(results.map { it.isPending }).containsExactly(true, false).inOrder()
        assertThat(results.last().mayGrow).isFalse()
    }

    @Test
    fun `arabic matches the parental filter removes do not leave the search pending`() = runTest {
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(3))
        stubArabicSearch(hits = listOf(hit(contentType = "MOVIE", contentId = 1L, title = "احمد", matchRank = 0)))
        val adult = Movie(id = 1L, name = "احمد", isAdult = true)
        whenever(movieRepository.getMoviesByIds(listOf(1L))).thenReturn(flowOf(listOf(adult)))
        whenever(movieRepository.searchMovies(PROVIDER_ID, "احمد")).thenReturn(flowOf(listOf(adult)))

        val last = searchArabic().take(2).toList().last()

        assertThat(last.movies).isEmpty()
        assertThat(last.isPending).isFalse()
    }

    @Test
    fun `arabic search falls back to the scan when the index fails`() = runTest {
        whenever(searchDao.searchAll(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), eq(LIMIT), any()))
            .thenReturn(flow { throw SQLiteException("fts unavailable") })
        whenever(channelRepository.searchChannels(PROVIDER_ID, "احمد")).thenReturn(flowOf(emptyList()))
        whenever(seriesRepository.searchSeries(PROVIDER_ID, "احمد")).thenReturn(flowOf(emptyList()))
        whenever(movieRepository.searchMovies(PROVIDER_ID, "احمد")).thenReturn(flowOf(listOf(Movie(id = 2L, name = "أحمد"))))

        assertThat(searchArabic().take(2).toList().last().movies.map { it.id }).containsExactly(2L)
    }

    private fun stubArabicSearch(hits: List<SearchHitEntity>) {
        whenever(searchDao.searchAll(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), eq(LIMIT), any())).thenReturn(flowOf(hits))
        whenever(channelRepository.searchChannels(PROVIDER_ID, "احمد")).thenReturn(flowOf(emptyList()))
        whenever(seriesRepository.searchSeries(PROVIDER_ID, "احمد")).thenReturn(flowOf(emptyList()))
    }

    private fun searchArabic() = repository.searchContent(
        providerId = PROVIDER_ID,
        query = "احمد",
        includeLive = true,
        includeMovies = true,
        includeSeries = true,
        maxResultsPerSection = LIMIT
    )

    private fun hit(
        contentType: String,
        contentId: Long,
        title: String,
        matchRank: Int
    ): SearchHitEntity =
        SearchHitEntity(
            contentType = contentType,
            contentId = contentId,
            title = title,
            sectionRank = 0,
            matchRank = matchRank
        )

    private companion object {
        const val PROVIDER_ID = 99L
        const val LIMIT = 120
    }
}
