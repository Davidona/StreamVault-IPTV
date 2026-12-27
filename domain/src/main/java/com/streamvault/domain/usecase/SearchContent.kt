package com.streamvault.domain.usecase

import com.streamvault.domain.manager.ProviderSyncStateReader
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.CatalogCompleteness
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.repository.SearchIndexProgress
import com.streamvault.domain.repository.SearchIndexStatus
import com.streamvault.domain.repository.SearchRepository
import com.streamvault.domain.repository.SearchRepositoryResult
import com.streamvault.domain.util.shouldRethrowDomainFlowFailure
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.launch

enum class SearchContentScope {
    ALL,
    LIVE,
    MOVIES,
    SERIES
}

data class SearchContentResult(
    val channels: List<Channel> = emptyList(),
    val movies: List<Movie> = emptyList(),
    val series: List<Series> = emptyList(),
    val isPartialResult: Boolean = false,
    val catalogCompleteness: CatalogCompleteness = CatalogCompleteness.COMPLETE,
    val searchFailed: Boolean = false,
    /** More results may still arrive for this query. */
    val isSearching: Boolean = false
)

class SearchContent @Inject constructor(
    private val searchRepository: SearchRepository,
    private val providerSyncStateReader: ProviderSyncStateReader,
    private val searchIndexStatus: SearchIndexStatus
) {
    private companion object {
        const val SEARCH_RESPONSE_TIMEOUT_MS = 2_500L
    }

    private val logger = Logger.getLogger("SearchContent")

    /** Outcome of one repository query: [failed] after an error, [pending] while the real result is still awaited. */
    private data class SearchOutcome(
        val result: SearchRepositoryResult = SearchRepositoryResult(),
        val failed: Boolean = false,
        val pending: Boolean = false
    )

    private data class IndexingGeneration(val generation: Int, val lastActive: Boolean?)

    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(
        providerId: Long,
        query: String,
        scope: SearchContentScope = SearchContentScope.ALL,
        maxResultsPerSection: Int = 120,
        /** What a combined source hides in Movies and Series of this provider, see [SearchRepository.searchContent]. */
        hiddenCombinedMovieCategoryIds: Set<Long> = emptySet(),
        hiddenCombinedSeriesCategoryIds: Set<Long> = emptySet()
    ): Flow<SearchContentResult> {
        val normalizedQuery = query.trim()
        if (normalizedQuery.length < minimumQueryLength(normalizedQuery)) {
            return flowOf(SearchContentResult())
        }

        val indexingFlow = providerSyncStateReader.observeBackgroundIndexingActive(providerId)
            .distinctUntilChanged()
        // The generation advances each time background indexing goes from active to inactive, so the search
        // is re-run once the index has caught up with the data the user is looking for.
        val searchFlow = indexingFlow
            .scan(IndexingGeneration(0, null)) { acc, active ->
                IndexingGeneration(
                    generation = if (acc.lastActive == true && !active) acc.generation + 1 else acc.generation,
                    lastActive = active
                )
            }
            .map { it.generation }
            // The search is also re-run when the upgraded index is complete and finds more.
            .combine(searchIndexStatus.progress.map { it is SearchIndexProgress.Ready }) { generation, ready -> generation to ready }
            .distinctUntilChanged()
            .flatMapLatest {
                contentSearchFlow(
                    providerId, normalizedQuery, scope, maxResultsPerSection,
                    hiddenCombinedMovieCategoryIds, hiddenCombinedSeriesCategoryIds
                )
            }

        return combine(searchFlow, indexingFlow) { outcome, indexWorkActive ->
            val result = outcome.result
            val searchDegraded = outcome.failed
            // A partial sync has ended: its warnings stay until the next one.
            val indexingActive = providerSyncStateReader.currentSyncState(providerId) is SyncState.Syncing
            SearchContentResult(
                channels = result.channels,
                movies = result.movies,
                series = result.series,
                searchFailed = searchDegraded,
                isSearching = outcome.pending || result.isSearching,
                isPartialResult = searchDegraded || outcome.pending || result.isSearching ||
                    indexingActive || indexWorkActive ||
                    result.catalogCompleteness != CatalogCompleteness.COMPLETE,
                catalogCompleteness = when {
                    outcome.pending -> CatalogCompleteness.PARTIAL
                    // A failed search says nothing about the catalog; see contentSearchFlow for one without results.
                    searchDegraded -> result.catalogCompleteness
                    indexingActive || indexWorkActive -> CatalogCompleteness.INDEXING
                    else -> result.catalogCompleteness
                }
            )
        }
    }

    /** One character is a whole word in ideographic, kana and Hangul scripts; elsewhere it is too broad. */
    private fun minimumQueryLength(query: String): Int =
        if (query.codePoints().anyMatch(::isWordPerCharacterScript)) 1 else 2

    private fun isWordPerCharacterScript(codePoint: Int): Boolean =
        when (Character.UnicodeScript.of(codePoint)) {
            Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA,
            Character.UnicodeScript.HANGUL -> true
            else -> false
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun contentSearchFlow(
        providerId: Long,
        query: String,
        scope: SearchContentScope,
        maxResultsPerSection: Int,
        hiddenCombinedMovieCategoryIds: Set<Long>,
        hiddenCombinedSeriesCategoryIds: Set<Long>
    ): Flow<SearchOutcome> {
        // What this search has shown so far, kept on screen when the rest of it fails.
        var lastResult: SearchRepositoryResult? = null
        return channelFlow {
            // A slow query is not a failed one: after the budget, show the partial/loading state and keep
            // waiting for the real result instead of reporting an empty failure.
            val pendingNotice = launch {
                delay(SEARCH_RESPONSE_TIMEOUT_MS)
                logger.warning("Search is slow for provider $providerId; still waiting for query '$query'")
                send(SearchOutcome(pending = true))
            }
            // Stays collected: locks, favorites and a portal's answer change the results after the first value.
            searchRepository.searchContent(
                providerId = providerId,
                query = query,
                includeLive = scope == SearchContentScope.ALL || scope == SearchContentScope.LIVE,
                includeMovies = scope == SearchContentScope.ALL || scope == SearchContentScope.MOVIES,
                includeSeries = scope == SearchContentScope.ALL || scope == SearchContentScope.SERIES,
                maxResultsPerSection = maxResultsPerSection,
                hiddenCombinedMovieCategoryIds = hiddenCombinedMovieCategoryIds,
                hiddenCombinedSeriesCategoryIds = hiddenCombinedSeriesCategoryIds
            ).collect { result ->
                pendingNotice.cancel()
                lastResult = result
                send(SearchOutcome(result = result))
            }
            pendingNotice.cancel()
        }
            .catch { error ->
                if (error.shouldRethrowDomainFlowFailure()) throw error
                logger.log(Level.WARNING, "Unified content search failed", error)
                val shown = lastResult?.copy(isSearching = false)
                    ?: SearchRepositoryResult(catalogCompleteness = CatalogCompleteness.PARTIAL)
                emit(SearchOutcome(result = shown, failed = true))
            }
    }
}
