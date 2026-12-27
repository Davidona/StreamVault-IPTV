package com.streamvault.domain.usecase

import com.streamvault.domain.model.CatalogCompleteness
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.ProviderSyncStateReader
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.repository.SearchIndexProgress
import com.streamvault.domain.repository.SearchIndexStatus
import com.streamvault.domain.repository.SearchRepository
import com.streamvault.domain.repository.SearchRepositoryResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SearchContentTest {
    private val readyIndex = object : SearchIndexStatus {
        override val progress = flowOf(SearchIndexProgress.Ready)
    }

    @Test
    fun returnsCombinedResultsAcrossAllSections() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(
                channelResults = listOf(Channel(id = 1L, name = "News 1")),
                movieResults = listOf(Movie(id = 2L, name = "Movie 1")),
                seriesResults = listOf(Series(id = 3L, name = "Series 1"))
            ),
            providerSyncStateReader = FakeProviderSyncStateReader(),
            searchIndexStatus = readyIndex
        )

        val result = useCase(providerId = 99L, query = "star").first()

        assertThat(result.channels).hasSize(1)
        assertThat(result.movies).hasSize(1)
        assertThat(result.series).hasSize(1)
    }

    @Test
    fun restrictsResultsToRequestedScope() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(
                channelResults = listOf(Channel(id = 1L, name = "News 1")),
                movieResults = listOf(Movie(id = 2L, name = "Movie 1")),
                seriesResults = listOf(Series(id = 3L, name = "Series 1"))
            ),
            providerSyncStateReader = FakeProviderSyncStateReader(),
            searchIndexStatus = readyIndex
        )

        val result = useCase(
            providerId = 99L,
            query = "star",
            scope = SearchContentScope.MOVIES
        ).first()

        assertThat(result.channels).isEmpty()
        assertThat(result.movies).hasSize(1)
        assertThat(result.series).isEmpty()
    }

    @Test
    fun shortQueriesReturnEmptyResults() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(
                channelResults = listOf(Channel(id = 1L, name = "News 1")),
                movieResults = listOf(Movie(id = 2L, name = "Movie 1")),
                seriesResults = listOf(Series(id = 3L, name = "Series 1"))
            ),
            providerSyncStateReader = FakeProviderSyncStateReader(),
            searchIndexStatus = readyIndex
        )

        val result = useCase(providerId = 99L, query = "a").first()

        assertThat(result.channels).isEmpty()
        assertThat(result.movies).isEmpty()
        assertThat(result.series).isEmpty()
    }

    @Test
    fun doesNotReportIndexingAfterASyncThatEndedWithWarnings() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(movieResults = listOf(Movie(id = 2L, name = "Movie 1"))),
            providerSyncStateReader = FakeProviderSyncStateReader(SyncState.Partial("Some entries were skipped")),
            searchIndexStatus = readyIndex
        )

        val result = useCase(providerId = 99L, query = "movie", scope = SearchContentScope.MOVIES).first()

        assertThat(result.catalogCompleteness).isEqualTo(CatalogCompleteness.COMPLETE)
        assertThat(result.isPartialResult).isFalse()
    }

    @Test
    fun marksSearchPartialWhileProviderSyncIsActive() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(movieResults = listOf(Movie(id = 2L, name = "Movie 1"))),
            providerSyncStateReader = FakeProviderSyncStateReader(SyncState.Syncing("Indexing movies")),
            searchIndexStatus = readyIndex
        )

        val result = useCase(providerId = 99L, query = "movie", scope = SearchContentScope.MOVIES).first()

        assertThat(result.movies).hasSize(1)
        assertThat(result.isPartialResult).isTrue()
    }

    @Test
    fun marksSearchPartialWhileBackgroundIndexJobIsActive() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(movieResults = listOf(Movie(id = 2L, name = "Movie 1"))),
            providerSyncStateReader = FakeProviderSyncStateReader(backgroundIndexingActive = true),
            searchIndexStatus = readyIndex
        )

        val result = useCase(providerId = 99L, query = "movie", scope = SearchContentScope.MOVIES).first()

        assertThat(result.movies).hasSize(1)
        assertThat(result.isPartialResult).isTrue()
    }

    @Test
    fun degradesOnNonCancellationUpstreamFailures() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(
                channelFlow = flow { throw IllegalStateException("channel search failed") }
            ),
            providerSyncStateReader = FakeProviderSyncStateReader(),
            searchIndexStatus = readyIndex
        )

        val result = useCase(providerId = 99L, query = "star").first()

        assertThat(result.searchFailed).isTrue()
        assertThat(result.isPartialResult).isTrue()
    }

    @Test
    fun keepsResultsShownBeforeTheSearchFailed() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(
                searchContentFlow = flow {
                    emit(SearchRepositoryResult(channels = listOf(Channel(id = 1L, name = "News 1")), isSearching = true))
                    throw IllegalStateException("variant scan failed")
                }
            ),
            providerSyncStateReader = FakeProviderSyncStateReader(),
            searchIndexStatus = readyIndex
        )

        val result = useCase(providerId = 99L, query = "star").toList().last()

        assertThat(result.channels.map { it.id }).containsExactly(1L)
        assertThat(result.searchFailed).isTrue()
        assertThat(result.isPartialResult).isTrue()
        assertThat(result.isSearching).isFalse()
        // Nothing is wrong with the catalog, so the screen must not offer to index it.
        assertThat(result.catalogCompleteness).isEqualTo(CatalogCompleteness.COMPLETE)
    }

    @Test
    fun rethrowsErrorsFromUpstream() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(
                channelFlow = flow { throw OutOfMemoryError("boom") }
            ),
            providerSyncStateReader = FakeProviderSyncStateReader(),
            searchIndexStatus = readyIndex
        )

        val thrown = try {
            useCase(providerId = 99L, query = "star").first()
            null
        } catch (error: Error) {
            error
        }

        assertThat(thrown).isNotNull()
    }

    @Test
    fun timeoutShowsPartialStateInsteadOfFailureThenDeliversRealResult() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(
                searchContentFlow = flow {
                    delay(3_000L)
                    emit(SearchRepositoryResult(movies = listOf(Movie(id = 2L, name = "Late Movie"))))
                }
            ),
            providerSyncStateReader = FakeProviderSyncStateReader(),
            searchIndexStatus = readyIndex
        )

        val emissions = useCase(providerId = 99L, query = "movie", scope = SearchContentScope.MOVIES).toList()

        val pending = emissions.first()
        assertThat(pending.movies).isEmpty()
        assertThat(pending.isPartialResult).isTrue()
        assertThat(pending.searchFailed).isFalse()
        val final = emissions.last()
        assertThat(final.movies).hasSize(1)
        assertThat(final.searchFailed).isFalse()
    }

    @Test
    fun openSearchRunsAgainOnceWhenTheIndexIsReady() = runTest {
        var searches = 0
        val index = MutableStateFlow<SearchIndexProgress>(SearchIndexProgress.Running(1))
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(
                searchContentFlow = flow {
                    searches++
                    emit(SearchRepositoryResult())
                }
            ),
            providerSyncStateReader = FakeProviderSyncStateReader(),
            searchIndexStatus = object : SearchIndexStatus {
                override val progress = index
            }
        )
        backgroundScope.launch { useCase(providerId = 99L, query = "movie").collect { } }

        for (state in listOf(1, 2, 99).map(SearchIndexProgress::Running)) {
            index.value = state
            testScheduler.runCurrent()
        }
        assertThat(searches).isEqualTo(1)

        index.value = SearchIndexProgress.Ready
        testScheduler.runCurrent()
        assertThat(searches).isEqualTo(2)
    }

    @Test
    fun singleIdeographicCharacterQueryIsSearched() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(movieResults = listOf(Movie(id = 2L, name = "猫"))),
            providerSyncStateReader = FakeProviderSyncStateReader(),
            searchIndexStatus = readyIndex
        )

        assertThat(useCase(providerId = 99L, query = "猫").first().movies).hasSize(1)
        assertThat(useCase(providerId = 99L, query = "ね").first().movies).hasSize(1)
        assertThat(useCase(providerId = 99L, query = "한").first().movies).hasSize(1)
        assertThat(useCase(providerId = 99L, query = "a").first().movies).isEmpty()
    }

    @Test
    fun deliversPortalResultsThatArriveAfterTheLocalOnes() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(
                searchContentFlow = flow {
                    emit(SearchRepositoryResult(isSearching = true))
                    delay(100L)
                    emit(SearchRepositoryResult(movies = listOf(Movie(id = 2L, name = "Portal Movie"))))
                }
            ),
            providerSyncStateReader = FakeProviderSyncStateReader(),
            searchIndexStatus = readyIndex
        )

        val emissions = useCase(providerId = 99L, query = "portal", scope = SearchContentScope.MOVIES).toList()

        assertThat(emissions.first().isSearching).isTrue()
        assertThat(emissions.last().movies.map { it.id }).containsExactly(2L)
        assertThat(emissions.last().isSearching).isFalse()
    }

    @Test
    fun passesOnLaterChangesToTheResults() = runTest {
        val useCase = SearchContent(
            searchRepository = FakeSearchRepository(
                searchContentFlow = flowOf(
                    SearchRepositoryResult(movies = listOf(Movie(id = 2L, name = "Movie 1"))),
                    SearchRepositoryResult(movies = listOf(Movie(id = 2L, name = "Movie 1", isUserProtected = true)))
                )
            ),
            providerSyncStateReader = FakeProviderSyncStateReader(),
            searchIndexStatus = readyIndex
        )

        val emissions = useCase(providerId = 99L, query = "movie", scope = SearchContentScope.MOVIES).toList()

        assertThat(emissions.last().movies.single().isUserProtected).isTrue()
    }

    @Test
    fun reRunsSearchWhenBackgroundIndexingFinishes() = runTest {
        val indexing = MutableStateFlow(true)
        val repository = FakeSearchRepository(
            searchContentProvider = { call ->
                if (call == 1) SearchRepositoryResult()
                else SearchRepositoryResult(movies = listOf(Movie(id = 2L, name = "Indexed Movie")))
            }
        )
        val useCase = SearchContent(
            searchRepository = repository,
            providerSyncStateReader = FakeProviderSyncStateReader(indexingFlow = indexing),
            searchIndexStatus = readyIndex
        )

        val results = mutableListOf<SearchContentResult>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            useCase(providerId = 99L, query = "movie", scope = SearchContentScope.MOVIES).toList(results)
        }
        advanceUntilIdle()
        assertThat(repository.searchCalls).isEqualTo(1)
        assertThat(results.last().movies).isEmpty()

        indexing.value = false
        advanceUntilIdle()

        assertThat(repository.searchCalls).isEqualTo(2)
        assertThat(results.last().movies).hasSize(1)
        assertThat(results.last().isPartialResult).isFalse()
        job.cancel()
    }
}

private class FakeProviderSyncStateReader(
    private val state: SyncState = SyncState.Idle,
    private val backgroundIndexingActive: Boolean = false,
    private val indexingFlow: Flow<Boolean>? = null
) : ProviderSyncStateReader {
    override fun currentSyncState(providerId: Long): SyncState = state
    override fun observeBackgroundIndexingActive(providerId: Long): Flow<Boolean> =
        indexingFlow ?: flowOf(backgroundIndexingActive)
}

private class FakeSearchRepository(
    private val channelResults: List<Channel> = emptyList(),
    private val movieResults: List<Movie> = emptyList(),
    private val seriesResults: List<Series> = emptyList(),
    private val channelFlow: Flow<List<Channel>>? = null,
    private val movieFlow: Flow<List<Movie>>? = null,
    private val seriesFlow: Flow<List<Series>>? = null,
    private val searchContentFlow: Flow<SearchRepositoryResult>? = null,
    private val searchContentProvider: ((Int) -> SearchRepositoryResult)? = null
) : SearchRepository {
    var searchCalls = 0
        private set

    override fun searchContent(
        providerId: Long,
        query: String,
        includeLive: Boolean,
        includeMovies: Boolean,
        includeSeries: Boolean,
        maxResultsPerSection: Int,
        hiddenCombinedMovieCategoryIds: Set<Long>,
        hiddenCombinedSeriesCategoryIds: Set<Long>
    ): Flow<SearchRepositoryResult> {
        searchCalls++
        searchContentProvider?.let { provider -> return flowOf(provider(searchCalls)) }
        searchContentFlow?.let { return it }
        channelFlow?.let { if (includeLive) return it.map { channels -> SearchRepositoryResult(channels = channels) } }
        movieFlow?.let { if (includeMovies) return it.map { movies -> SearchRepositoryResult(movies = movies) } }
        seriesFlow?.let { if (includeSeries) return it.map { series -> SearchRepositoryResult(series = series) } }

        return flowOf(
            SearchRepositoryResult(
                channels = if (includeLive) channelResults.take(maxResultsPerSection) else emptyList(),
                movies = if (includeMovies) movieResults.take(maxResultsPerSection) else emptyList(),
                series = if (includeSeries) seriesResults.take(maxResultsPerSection) else emptyList()
            )
        )
    }

    override fun searchChannels(providerId: Long, query: String): Flow<List<Channel>> =
        channelFlow ?: flowOf(channelResults)

    override fun searchMovies(providerId: Long, query: String): Flow<List<Movie>> =
        movieFlow ?: flowOf(movieResults)

    override fun searchSeries(providerId: Long, query: String): Flow<List<Series>> =
        seriesFlow ?: flowOf(seriesResults)
}
