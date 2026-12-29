package com.streamvault.data.repository

import kotlinx.coroutines.CompletableDeferred
import android.database.sqlite.SQLiteException
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.FoldedSearchDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.SearchDao
import com.streamvault.data.local.dao.SearchHitEntity
import com.streamvault.data.local.dao.VodLabelNames
import com.streamvault.data.local.entity.FavoriteEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodVariantPreferenceMode
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LiveChannelVariant
import com.streamvault.domain.model.LiveChannelGroupingMode
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.VodCatalogItem
import com.streamvault.domain.model.VodSearchResult
import com.streamvault.domain.model.Series
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SearchRepositoryResult
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.repository.VodRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class SearchRepositoryImplTest {
    private val searchDao: SearchDao = mock()
    private val channelRepository: ChannelRepository = mock()
    private val movieRepository: MovieRepository = mock()
    private val seriesRepository: SeriesRepository = mock()
    private val providerDao: ProviderDao = mock()
    private val vodRepository: VodRepository = mock()
    private val favoriteDao: FavoriteDao = mock {
        on { getGlobalByType(any(), any()) } doReturn(flowOf(emptyList()))
    }

    private val preferences: PreferencesRepository = mock {
        on { vodDuplicateHandlingMode } doReturn(flowOf(VodDuplicateHandlingMode.SHOW_ALL))
        on { vodVariantPreferenceMode } doReturn(flowOf(VodVariantPreferenceMode.BALANCED))
        on { vodVariantSelections } doReturn(flowOf(emptyMap()))
        on { vodVariantObservations } doReturn(flowOf(emptyMap()))
        on { preferredAudioLanguage } doReturn(flowOf(null))
        on { parentalControlLevel } doReturn(flowOf(0))
        on { getHiddenCategoryIds(any(), any()) } doReturn(flowOf(emptySet()))
        on { getHiddenChannelIds(any()) } doReturn(flowOf(emptySet()))
        on { vodPortalSearch } doReturn(flowOf(true))
        on { liveChannelGroupingMode } doReturn(flowOf(LiveChannelGroupingMode.RAW_VARIANTS))
    }

    private val repository = repository(foldedSearchStillFilling())

    private fun repository(foldedSearch: FoldedCatalogSearch) = SearchRepositoryImpl(
        searchDao = searchDao,
        channelRepository = channelRepository,
        movieRepository = movieRepository,
        seriesRepository = seriesRepository,
        providerDao = providerDao,
        stalkerIndexJobDao = mock(),
        providerSnapshotDao = mock(),
        vodRepository = vodRepository,
        preferencesRepository = preferences,
        favoriteDao = favoriteDao,
        foldedSearch = foldedSearch
    )

    @Test
    fun `a name FTS cannot express is matched as written`() = runTest {
        whenever(searchDao.searchNameSubstring(eq(PROVIDER_ID), eq("C+"), eq("C+%"), eq("%C+%"), eq(LIMIT), eq(0), eq(0)))
            .thenReturn(flowOf(listOf(hit(contentType = "LIVE", contentId = 7L, title = "C+ Action", matchRank = 1))))
        whenever(channelRepository.getChannelsByIds(listOf(7L)))
            .thenReturn(flowOf(listOf(Channel(id = 7L, name = "C+ Action"))))

        val result = repository.searchContent(
            providerId = PROVIDER_ID,
            query = "C+",
            includeLive = true,
            includeMovies = false,
            includeSeries = false,
            maxResultsPerSection = LIMIT
        ).first()

        assertThat(result.channels.map { it.id }).containsExactly(7L)
    }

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
        verify(channelRepository, never()).getChannelsByIds(any(), any())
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
    fun `a category hidden by the combined source is left out before the section limit`() = runTest {
        whenever(searchDao.searchMovies(eq(PROVIDER_ID), any(), any(), any(), any(), any())).thenReturn(flowOf(listOf(
            hit("MOVIE", 1L, "Grandin 1", 0).copy(categoryId = 50L),
            hit("MOVIE", 2L, "Grandin 2", 1).copy(categoryId = 60L)
        )))
        whenever(movieRepository.getMoviesByIds(listOf(2L))).thenReturn(
            flowOf(listOf(Movie(id = 2L, name = "Grandin 2", categoryId = 60L, providerId = PROVIDER_ID)))
        )

        val result = repository.searchContent(
            providerId = PROVIDER_ID,
            query = "grandin",
            includeLive = false,
            includeMovies = true,
            includeSeries = false,
            maxResultsPerSection = 1,
            hiddenCombinedMovieCategoryIds = setOf(CombinedVodScope.categoryId(PROVIDER_ID, 50L))
        ).first()

        assertThat(result.movies.map { it.id }).containsExactly(2L)
    }

    @Test
    fun `stalker portal results follow the local ones and are read back from the database`() = runTest {
        val stalker: ProviderEntity = mock { on { type } doReturn(ProviderType.STALKER_PORTAL) }
        whenever(providerDao.getById(PROVIDER_ID)).thenReturn(stalker)
        whenever(searchDao.searchMovies(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), any()))
            .thenReturn(flowOf(emptyList()))
        whenever(movieRepository.searchMovies(PROVIDER_ID, "grandin")).thenReturn(flowOf(emptyList()))
        whenever(vodRepository.searchVod(PROVIDER_ID, "grandin", 1)).thenReturn(
            Result.success(
                VodSearchResult(
                    items = listOf(VodCatalogItem.MovieItem(Movie(id = 5L, name = "Temple Grandin"))),
                    totalCount = 1,
                    page = 1,
                    pageSize = 14,
                    hasMore = false
                )
            )
        )
        whenever(movieRepository.getMoviesByIds(listOf(5L)))
            .thenReturn(flowOf(listOf(Movie(id = 5L, name = "Temple Grandin", isUserProtected = true))))

        val results = repository.searchContent(PROVIDER_ID, "grandin", false, true, false, LIMIT).toList()

        assertThat(results.last().isSearching).isFalse()
        assertThat(results.last().movies.map { it.id }).containsExactly(5L)
        assertThat(results.last().movies.single().isUserProtected).isTrue()
    }

    @Test
    fun `the portal is not asked when portal search is turned off`() = runTest {
        val stalker: ProviderEntity = mock { on { type } doReturn(ProviderType.STALKER_PORTAL) }
        whenever(providerDao.getById(PROVIDER_ID)).thenReturn(stalker)
        whenever(preferences.vodPortalSearch).thenReturn(flowOf(false))
        whenever(searchDao.searchMovies(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), any()))
            .thenReturn(flowOf(emptyList()))
        whenever(movieRepository.searchMovies(PROVIDER_ID, "grandin")).thenReturn(flowOf(emptyList()))

        repository.searchContent(PROVIDER_ID, "grandin", false, true, false, LIMIT).toList()

        verify(vodRepository, never()).searchVod(any(), any(), any())
    }

    @Test
    fun `hidden channels and categories do not use up the section limit`() = runTest {
        whenever(preferences.getHiddenCategoryIds(PROVIDER_ID, ContentType.LIVE)).thenReturn(flowOf(setOf(8L)))
        whenever(searchDao.searchLive(eq(PROVIDER_ID), any(), any(), any(), eq(5_000), any()))
            .thenReturn(
                flowOf(
                    (1L..130L).map { hit("LIVE", it, "News $it", 0).copy(categoryId = 8L) } +
                        hit("LIVE", 500L, "World News", 2).copy(categoryId = 9L)
                )
            )
        whenever(channelRepository.getVisibleChannelsByIds(listOf(500L), setOf(8L), true))
            .thenReturn(flowOf(listOf(Channel(id = 500L, name = "World News", categoryId = 9L))))

        val result = repository.searchContent(PROVIDER_ID, "news", true, false, false, LIMIT).first()

        assertThat(result.channels.map { it.id }).containsExactly(500L)
    }

    @Test
    fun `indexed search results are marked as favorites`() = runTest {
        val favorite: FavoriteEntity = mock { on { contentId } doReturn(10L) }
        whenever(favoriteDao.getGlobalByType(PROVIDER_ID, "MOVIE")).thenReturn(flowOf(listOf(favorite)))
        whenever(searchDao.searchMovies(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), any()))
            .thenReturn(flowOf(listOf(hit("MOVIE", 10L, "Star A", 0), hit("MOVIE", 20L, "Star B", 0))))
        whenever(movieRepository.getMoviesByIds(listOf(10L, 20L)))
            .thenReturn(flowOf(listOf(Movie(id = 10L, name = "Star A"), Movie(id = 20L, name = "Star B"))))

        val result = repository.searchContent(PROVIDER_ID, "star", false, true, false, LIMIT).first()

        assertThat(result.movies.map { it.isFavorite }).containsExactly(true, false).inOrder()
    }

    @Test
    fun `shown results follow lock and favorite changes but keep the same items`() = runTest {
        val hits = MutableStateFlow(listOf(hit("MOVIE", 10L, "Star A", 0)))
        val movies = MutableStateFlow(listOf(Movie(id = 10L, name = "Star A")))
        val favorites = MutableStateFlow(emptyList<FavoriteEntity>())
        whenever(favoriteDao.getGlobalByType(PROVIDER_ID, "MOVIE")).thenReturn(favorites)
        whenever(searchDao.searchMovies(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), any())).thenReturn(hits)
        whenever(movieRepository.getMoviesByIds(listOf(10L))).thenReturn(movies)
        var latest = SearchRepositoryResult()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.searchContent(PROVIDER_ID, "star", false, true, false, LIMIT).collect { latest = it }
        }
        advanceUntilIdle()

        hits.value = emptyList()
        movies.value = listOf(Movie(id = 10L, name = "Star A", isUserProtected = true))
        val favorite: FavoriteEntity = mock { on { contentId } doReturn(10L) }
        favorites.value = listOf(favorite)
        advanceUntilIdle()

        assertThat(latest.movies.map { it.id }).containsExactly(10L)
        assertThat(latest.movies.single().isUserProtected).isTrue()
        assertThat(latest.movies.single().isFavorite).isTrue()
        collector.cancel()
    }

    @Test
    fun `a grouped channel found by a variant that is not selected is kept`() = runTest {
        val grouped = Channel(
            id = 1L,
            name = "Sports 1",
            variants = listOf(variant(1L, "Sports 1 HD"), variant(2L, "Sports 1 4K"))
        )
        whenever(searchDao.searchLive(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), any()))
            .thenReturn(flowOf(listOf(hit("LIVE", 2L, "Sports 1 4K", 0))))
        whenever(channelRepository.getChannelsByIds(listOf(2L))).thenReturn(flowOf(listOf(grouped)))

        val result = repository.searchContent(PROVIDER_ID, "sports 1 4k", true, false, false, LIMIT).first()

        assertThat(result.channels.map { it.id }).containsExactly(1L)
    }

    private fun titleHits(channels: List<Long>, movies: List<Long>, series: List<Long>): FoldedSearchDao = mock {
        on { channelIds(any(), anyOrNull(), any(), any(), any()) } doReturn flowOf(channels)
        on { movieIds(any(), anyOrNull(), any(), any(), any(), any(), any()) } doReturn flowOf(movies)
        on { seriesIds(any(), anyOrNull(), any(), any(), any(), any(), any()) } doReturn flowOf(series)
    }

    private suspend fun searchFolded(dao: FoldedSearchDao, query: String): List<SearchRepositoryResult> {
        whenever(movieRepository.getMoviesByIds(any())).thenAnswer { call ->
            flowOf(call.getArgument<List<Long>>(0).map { Movie(id = it, name = "m$it") })
        }
        whenever(seriesRepository.getSeriesByIds(any())).thenAnswer { call ->
            flowOf(call.getArgument<List<Long>>(0).map { Series(id = it, name = "s$it") })
        }
        whenever(channelRepository.getChannelsByIds(any(), any())).thenAnswer { call ->
            flowOf(call.getArgument<List<Long>>(0).map { Channel(id = it, name = "c$it") })
        }
        return repository(foldedSearchReady(dao))
            .searchContent(PROVIDER_ID, query, true, true, true, LIMIT).toList()
    }

    @Test
    fun `only the sections without a title match fall back, after the title matches are shown`() = runTest {
        val dao = titleHits(channels = emptyList(), movies = listOf(1L), series = emptyList())
        whenever(dao.channelGroupNames(PROVIDER_ID)).thenReturn(emptyList())
        whenever(dao.channelIdsContaining(any(), anyOrNull(), any(), any(), any())).thenReturn(emptyList())
        whenever(dao.seriesIdsContaining(any(), anyOrNull(), any(), any(), any(), any())).thenReturn(emptyList())
        whenever(dao.seriesLabelNames(PROVIDER_ID)).doSuspendableAnswer {
            delay(1_000)
            listOf(VodLabelNames("دراما", null))
        }
        whenever(dao.seriesIdsLabelled(any(), anyOrNull(), any(), any(), any(), any())).thenReturn(listOf(9L))

        val results = searchFolded(dao, "دراما")

        assertThat(results.map { it.movies.map(Movie::id) to it.series.map(Series::id) })
            .containsExactly(listOf(1L) to emptyList<Long>(), listOf(1L) to listOf(9L)).inOrder()
        assertThat(results.map { it.isSearching }).containsExactly(true, false).inOrder()
        verify(dao, never()).movieIdsContaining(any(), anyOrNull(), any(), any(), any(), any())
    }

    @Test
    fun `a latin search with a title match in one section does not scan the others`() = runTest {
        val dao = titleHits(channels = emptyList(), movies = listOf(1L), series = emptyList())

        val result = searchFolded(dao, "lupin").single()

        assertThat(result.movies.map(Movie::id)).containsExactly(1L)
        assertThat(result.isSearching).isFalse()
        verify(dao, never()).channelIdsContaining(any(), anyOrNull(), any(), any(), any())
        verify(dao, never()).seriesLabelNames(any())
    }

    @Test
    fun `arabic exact matches arrive before the variant scan and stay on top`() = runTest {
        val scanDone = CompletableDeferred<Unit>()
        stubArabicSearch(hits = listOf(hit(contentType = "MOVIE", contentId = 1L, title = "احمد", matchRank = 0)))
        whenever(movieRepository.getMoviesByIds(listOf(1L))).thenReturn(flowOf(listOf(Movie(id = 1L, name = "احمد"))))
        val withVariant = MutableStateFlow(listOf(Movie(id = 2L, name = "أحمد"), Movie(id = 1L, name = "احمد")))
        whenever(movieRepository.getMoviesByIds(listOf(1L, 2L))).thenReturn(withVariant)
        whenever(movieRepository.searchMovies(PROVIDER_ID, "احمد")).thenReturn(
            flow {
                scanDone.await()
                emit(listOf(Movie(id = 2L, name = "أحمد"), Movie(id = 1L, name = "احمد")))
            }
        )

        val results = mutableListOf<SearchRepositoryResult>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { searchArabic().toList(results) }

        assertThat(results.single().movies.map { it.id }).containsExactly(1L)
        assertThat(results.single().isSearching).isTrue()

        scanDone.complete(Unit)

        assertThat(results.last().movies.map { it.id }).containsExactly(1L, 2L).inOrder()
        assertThat(results.last().isSearching).isFalse()

        // A lock set while the results are shown reaches a variant match too.
        withVariant.value = withVariant.value.map { it.copy(isUserProtected = true) }

        assertThat(results.last().movies.map { it.isUserProtected }).containsExactly(true, true)
    }

    @Test
    fun `arabic search with no match says so only after the scan`() = runTest {
        stubArabicSearch(hits = emptyList())
        whenever(movieRepository.searchMovies(PROVIDER_ID, "احمد")).thenReturn(flowOf(emptyList()))

        val results = searchArabic().toList()

        assertThat(results.map { it.isSearching }).containsExactly(true, false).inOrder()
    }

    @Test
    fun `arabic matches the parental filter removes do not leave the search pending`() = runTest {
        whenever(preferences.parentalControlLevel).thenReturn(flowOf(3))
        stubArabicSearch(hits = listOf(hit(contentType = "MOVIE", contentId = 1L, title = "احمد", matchRank = 0)))
        val adult = Movie(id = 1L, name = "احمد", isAdult = true)
        whenever(movieRepository.getMoviesByIds(listOf(1L))).thenReturn(flowOf(listOf(adult)))
        whenever(movieRepository.searchMovies(PROVIDER_ID, "احمد")).thenReturn(flowOf(listOf(adult)))

        val last = searchArabic().toList().last()

        assertThat(last.movies).isEmpty()
        assertThat(last.isSearching).isFalse()
    }

    @Test
    fun `arabic search falls back to the scan when the index fails`() = runTest {
        whenever(searchDao.searchAll(eq(PROVIDER_ID), any(), any(), any(), eq(LIMIT), eq(LIMIT), any()))
            .thenReturn(flow { throw SQLiteException("fts unavailable") })
        whenever(channelRepository.searchChannels(PROVIDER_ID, "احمد")).thenReturn(flowOf(emptyList()))
        whenever(seriesRepository.searchSeries(PROVIDER_ID, "احمد")).thenReturn(flowOf(emptyList()))
        whenever(movieRepository.searchMovies(PROVIDER_ID, "احمد")).thenReturn(flowOf(listOf(Movie(id = 2L, name = "أحمد"))))
        whenever(movieRepository.getMoviesByIds(listOf(2L))).thenReturn(flowOf(listOf(Movie(id = 2L, name = "أحمد"))))

        assertThat(searchArabic().toList().last().movies.map { it.id }).containsExactly(2L)
    }

    private fun stubArabicSearch(hits: List<SearchHitEntity>) {
        whenever(searchDao.searchAll(eq(PROVIDER_ID), any(), any(), any(), any(), any(), any())).thenReturn(flowOf(hits))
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

    private fun variant(id: Long, name: String) = LiveChannelVariant(
        rawChannelId = id,
        logicalGroupId = "sports-1",
        providerId = PROVIDER_ID,
        originalName = name,
        canonicalName = "Sports 1",
        streamUrl = "http://test/$id"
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
