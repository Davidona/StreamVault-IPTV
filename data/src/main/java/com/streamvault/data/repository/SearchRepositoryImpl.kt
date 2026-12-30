package com.streamvault.data.repository

import android.database.sqlite.SQLiteException
import android.util.Log
import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.SearchDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.dao.StalkerIndexJobDao
import com.streamvault.data.local.dao.SearchHitEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.util.MAX_VOD_GROUP_MEMBERS
import com.streamvault.data.util.buildPresentedMovies
import com.streamvault.data.util.buildPresentedSeries
import com.streamvault.data.util.observeVodPresentationSettings
import com.streamvault.data.util.ftsCandidateCap
import com.streamvault.data.util.requiresNormalizedSearch
import com.streamvault.data.util.toFtsPrefixQuery
import com.streamvault.data.util.toSqlPrefixLikePattern
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.CatalogCompleteness
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.isHiddenInCombined
import com.streamvault.domain.model.LiveChannelGroupingMode
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.StalkerIndexState
import com.streamvault.domain.model.VodCatalogItem
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.SearchRepository
import com.streamvault.domain.repository.SearchRepositoryResult
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.repository.VodRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.withTimeoutOrNull

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class SearchRepositoryImpl @Inject constructor(
    private val searchDao: SearchDao,
    private val channelRepository: ChannelRepository,
    private val movieRepository: MovieRepository,
    private val seriesRepository: SeriesRepository,
    private val providerDao: ProviderDao,
    private val stalkerIndexJobDao: StalkerIndexJobDao,
    private val providerSnapshotDao: ProviderSnapshotDao,
    private val vodRepository: VodRepository,
    private val preferencesRepository: PreferencesRepository,
    private val favoriteDao: FavoriteDao,
    private val foldedSearch: FoldedCatalogSearch
) : SearchRepository {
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
        val normalizedQuery = query.trim()
        val ftsQuery = normalizedQuery.toFtsPrefixQuery()
        // "C+" or "E!" leave one letter for FTS; those are matched as written instead.
        if (maxResultsPerSection <= 0 || ftsQuery == null && normalizedQuery.length < MIN_SUBSTRING_QUERY_LENGTH) {
            return flowOf(SearchRepositoryResult())
        }

        suspend fun matches(vodCandidateLimit: Int, hidden: HiddenContent): Flow<SearchRepositoryResult> =
            if (ftsQuery == null) {
                searchByName(
                    providerId, normalizedQuery, includeLive, includeMovies, includeSeries,
                    maxResultsPerSection, vodCandidateLimit, hidden
                )
            } else {
                searchCatalog(
                    providerId, normalizedQuery, ftsQuery, includeLive, includeMovies, includeSeries,
                    maxResultsPerSection, vodCandidateLimit, hidden, foldedSearch.isReady()
                )
            }

        return flow {
            val hidden = hiddenContent(
                providerId, includeLive, includeMovies, includeSeries,
                hiddenCombinedMovieCategoryIds, hiddenCombinedSeriesCategoryIds
            )
            if (!includeMovies && !includeSeries) {
                emitAll(matches(maxResultsPerSection, hidden))
                return@flow
            }

            val settings = preferencesRepository.observeVodPresentationSettings().first()

            // Each accepted group accounts for at most this many ranked VOD hits.
            val candidateLimit = if (settings.duplicateHandlingMode == VodDuplicateHandlingMode.SHOW_ALL) {
                maxResultsPerSection
            } else {
                (maxResultsPerSection.toLong() * MAX_VOD_GROUP_MEMBERS).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            }
            emitAll(matches(candidateLimit, hidden).map { result ->
                val movies = result.movies.filterNot(hidden::hides)
                val series = result.series.filterNot(hidden::hides)
                result.copy(
                    channels = result.channels.take(maxResultsPerSection),
                    movies = buildPresentedMovies(movies, settings).take(maxResultsPerSection),
                    series = buildPresentedSeries(series, settings).take(maxResultsPerSection)
                )
            })
        }
    }

    private fun searchByName(
        providerId: Long,
        query: String,
        includeLive: Boolean,
        includeMovies: Boolean,
        includeSeries: Boolean,
        maxResultsPerSection: Int,
        vodCandidateLimit: Int,
        hidden: HiddenContent
    ): Flow<SearchRepositoryResult> {
        // Hidden rows are dropped after the query, so read further than the cap when something can be dropped.
        fun limit(included: Boolean, cap: Int, hides: Boolean) =
            if (!included) 0 else if (hides) maxOf(cap, FILTERED_HIT_LIMIT) else cap
        val prefixLike = query.toSqlPrefixLikePattern()
        return searchDao.searchNameSubstring(
            providerId = providerId,
            rawQuery = query,
            prefixLike = prefixLike,
            containsLike = "%$prefixLike",
            liveLimit = if (includeLive) hidden.liveReadLimit(maxResultsPerSection) else 0,
            movieLimit = limit(includeMovies, vodCandidateLimit, hidden.hidesVod),
            seriesLimit = limit(includeSeries, vodCandidateLimit, hidden.hidesVod)
        ).take(1).flatMapLatest { hits ->
            hydrateHits(
                providerId, hidden.shown(hits, maxResultsPerSection, vodCandidateLimit),
                includeLive, includeMovies, includeSeries, hidden
            )
        }.map { result ->
            result.copy(catalogCompleteness = catalogCompleteness(providerId, includeMovies, includeSeries))
        }
    }

    private fun searchCatalog(
        providerId: Long,
        normalizedQuery: String,
        ftsQuery: String,
        includeLive: Boolean,
        includeMovies: Boolean,
        includeSeries: Boolean,
        maxResultsPerSection: Int,
        vodCandidateLimit: Int,
        hidden: HiddenContent,
        foldedIndexReady: Boolean
    ): Flow<SearchRepositoryResult> {
        val startedAtNanos = System.nanoTime()
        val scopeLabel = searchScopeLabel(includeLive, includeMovies, includeSeries)
        // Hidden rows are dropped after the query, so read further than the cap when something can be dropped.
        val liveHitLimit = hidden.liveReadLimit(maxResultsPerSection)
        val vodHitLimit = if (hidden.hidesVod) maxOf(vodCandidateLimit, FILTERED_HIT_LIMIT) else vodCandidateLimit
        // Which rows match is read once, so the list does not change under the user. What each row says (lock,
        // favorite) is read from the database for as long as the results are shown.
        fun readHits(candidateCap: Int): Flow<List<SearchHitEntity>> = searchHits(
            providerId = providerId,
            ftsQuery = ftsQuery,
            rawQuery = normalizedQuery,
            prefixLike = normalizedQuery.toSqlPrefixLikePattern(),
            includeLive = includeLive,
            includeMovies = includeMovies,
            includeSeries = includeSeries,
            maxResultsPerSection = liveHitLimit,
            vodCandidateLimit = vodHitLimit,
            cap = candidateCap
        ).take(1)
        fun List<SearchHitEntity>.visible(): List<SearchHitEntity> =
            hidden.shown(this, maxResultsPerSection, vodCandidateLimit)
        val hitsFlow = readHits(ftsQuery.ftsCandidateCap())
        val indexResults = hitsFlow
            .map { hits: List<SearchHitEntity> ->
                logFtsLookup(
                    providerId = providerId,
                    queryLength = normalizedQuery.length,
                    scopeLabel = scopeLabel,
                    startedAtNanos = startedAtNanos,
                    hits = hits
                )
                SearchLookupState.FtsResult(hits) as SearchLookupState
            }
            .catch { error ->
                if (error is SQLiteException) {
                    Log.w(
                        TAG,
                        "Unified FTS search failed; using section search. " +
                            "provider=$providerId scope=$scopeLabel queryLength=${normalizedQuery.length}",
                        error
                    )
                    logFallback(
                        providerId = providerId,
                        queryLength = normalizedQuery.length,
                        scopeLabel = scopeLabel,
                        startedAtNanos = startedAtNanos
                    )
                    emit(SearchLookupState.FtsUnavailable)
                } else {
                    throw error
                }
            }
            .flatMapLatest { lookupState ->
                when (lookupState) {
                    SearchLookupState.FtsUnavailable -> legacySearchContent(
                        providerId = providerId,
                        query = normalizedQuery,
                        includeLive = includeLive,
                        includeMovies = includeMovies,
                        includeSeries = includeSeries,
                        maxResultsPerSection = vodCandidateLimit,
                        hidden = hidden
                    ).onEach { result ->
                        logSearchResult(
                            source = "legacy-fallback",
                            providerId = providerId,
                            queryLength = normalizedQuery.length,
                            scopeLabel = scopeLabel,
                            startedAtNanos = startedAtNanos,
                            result = result
                        )
                    }
                    is SearchLookupState.FtsResult -> {
                        val hits = lookupState.hits
                        val saturated = if (hits.isEmpty()) emptySet() else saturatedSections(
                            ftsQuery, includeLive, includeMovies, includeSeries
                        )
                        if (saturated.any(hidden::hidesSection)) {
                            // The capped candidates may all be hidden: read this provider's hits without the cap.
                            readHits(SearchDao.UNBOUNDED_FTS_CANDIDATES).flatMapLatest { all ->
                                hydrateHits(providerId, all.visible(), includeLive, includeMovies, includeSeries, hidden)
                            }
                        } else if (saturated.isNotEmpty()) {
                            // The short-query FTS cap kept the lowest docids of every provider, so a saturated
                            // section may have lost this provider's matches: search just those sections the
                            // provider-filtered way and hydrate the rest from the unified hits.
                            val liveSaturated = LIVE_TYPE in saturated
                            val movieSaturated = MOVIE_TYPE in saturated
                            val seriesSaturated = SERIES_TYPE in saturated
                            combine(
                                hydrateHits(
                                    providerId,
                                    hits.visible(),
                                    includeLive && !liveSaturated,
                                    includeMovies && !movieSaturated,
                                    includeSeries && !seriesSaturated,
                                    hidden
                                ),
                                legacySearchContent(
                                    providerId = providerId,
                                    query = normalizedQuery,
                                    includeLive = includeLive && liveSaturated,
                                    includeMovies = includeMovies && movieSaturated,
                                    includeSeries = includeSeries && seriesSaturated,
                                    maxResultsPerSection = vodCandidateLimit,
                                    hidden = hidden
                                )
                            ) { fromHits, fromSections ->
                                SearchRepositoryResult(
                                    channels = if (liveSaturated) fromSections.channels else fromHits.channels,
                                    movies = if (movieSaturated) fromSections.movies else fromHits.movies,
                                    series = if (seriesSaturated) fromSections.series else fromHits.series
                                )
                            }.onEach { result ->
                                logSearchResult(
                                    source = "unified-fts-capped-section-fallback",
                                    providerId = providerId,
                                    queryLength = normalizedQuery.length,
                                    scopeLabel = scopeLabel,
                                    startedAtNanos = startedAtNanos,
                                    result = result
                                )
                            }
                        } else if (hits.isEmpty()) {
                            // FTS found nothing (e.g. a CJK substring that is not a token prefix): reuse the
                            // section searches, whose channel path runs the bounded normalized keyset scan.
                            legacySearchContent(
                                providerId = providerId,
                                query = normalizedQuery,
                                includeLive = includeLive,
                                includeMovies = includeMovies,
                                includeSeries = includeSeries,
                                maxResultsPerSection = vodCandidateLimit,
                                hidden = hidden
                            ).onEach { result ->
                                logSearchResult(
                                    source = "unified-fts-empty-fallback",
                                    providerId = providerId,
                                    queryLength = normalizedQuery.length,
                                    scopeLabel = scopeLabel,
                                    startedAtNanos = startedAtNanos,
                                    result = result
                                )
                            }
                        } else {
                            hydrateHits(providerId, hits.visible(), includeLive, includeMovies, includeSeries, hidden)
                                .onEach { result ->
                                    logSearchResult(
                                        source = "unified-fts",
                                        providerId = providerId,
                                        queryLength = normalizedQuery.length,
                                        scopeLabel = scopeLabel,
                                        startedAtNanos = startedAtNanos,
                                        result = result
                                    )
                                }
                        }
                    }
                }
            }
        val catalogResults = if (foldedIndexReady) {
            foldedResults(
                providerId = providerId,
                query = normalizedQuery,
                includeLive = includeLive,
                includeMovies = includeMovies,
                includeSeries = includeSeries,
                liveLimit = maxResultsPerSection,
                vodLimit = vodCandidateLimit,
                hidden = hidden
            ).onEach { result ->
                logSearchResult(
                    source = "folded-index",
                    providerId = providerId,
                    queryLength = normalizedQuery.length,
                    scopeLabel = scopeLabel,
                    startedAtNanos = startedAtNanos,
                    result = result
                )
            }
        } else if (normalizedQuery.requiresNormalizedSearch()) {
            exactThenVariantResults(
                exactHits = hitsFlow.map { it.visible() },
                providerId = providerId,
                query = normalizedQuery,
                includeLive = includeLive,
                includeMovies = includeMovies,
                includeSeries = includeSeries,
                maxResultsPerSection = vodCandidateLimit,
                hidden = hidden
            ).onEach { result ->
                logSearchResult(
                    source = "exact-then-variants",
                    providerId = providerId,
                    queryLength = normalizedQuery.length,
                    scopeLabel = scopeLabel,
                    startedAtNanos = startedAtNanos,
                    result = result
                )
            }
        } else {
            indexResults
        }
        val localResults = catalogResults
            .map { result ->
                result.copy(
                    catalogCompleteness = catalogCompleteness(
                        providerId = providerId,
                        includeMovies = includeMovies,
                        includeSeries = includeSeries
                    )
                )
            }

        return flow {
            val provider = providerDao.getById(providerId)
            if (provider?.type != ProviderType.STALKER_PORTAL || (!includeMovies && !includeSeries)) {
                emitAll(localResults)
                return@flow
            }

            // The user can turn portal search off; a fully indexed catalog does not need it.
            if (!preferencesRepository.vodPortalSearch.first() ||
                catalogCompleteness(providerId, includeMovies, includeSeries) == CatalogCompleteness.COMPLETE
            ) {
                emitAll(localResults)
                return@flow
            }

            emitAll(
                combine(
                    localResults,
                    searchPortalVod(
                        providerId = providerId,
                        query = normalizedQuery,
                        includeMovies = includeMovies,
                        includeSeries = includeSeries,
                        maxResultsPerSection = vodCandidateLimit
                    )
                        // Read the stored rows: they carry the locks that the portal's answer does not.
                        .flatMapLatest { portal ->
                            hydrateIds(providerId, emptyList(), portal.movieIds, portal.seriesIds, hidden)
                                .map { it.copy(isSearching = portal.pending) }
                        }
                ) { local, remote -> mergeVodSearchResults(local, remote, vodCandidateLimit) }
            )
        }
    }

    /**
     * Title matches of all spellings from the folded index, best match first. A section without one that may be shown
     * then falls back to text inside words, groups, genres and categories. That scan is slower, so what is found shows
     * meanwhile. As in the exact search, which rows match is read once and what each row says stays live.
     */
    private fun foldedResults(
        providerId: Long,
        query: String,
        includeLive: Boolean,
        includeMovies: Boolean,
        includeSeries: Boolean,
        liveLimit: Int,
        vodLimit: Int,
        hidden: HiddenContent
    ): Flow<SearchRepositoryResult> = flow {
        // Hidden rows are dropped after the query, so read further than the cap when something can be dropped.
        val liveRead = hidden.liveReadLimit(liveLimit)
        val vodRead = if (hidden.hidesVod) maxOf(vodLimit, FILTERED_HIT_LIMIT) else vodLimit
        suspend fun visible(type: ContentType, ids: List<Long>): List<Long> {
            if (ids.isEmpty() || !hidden.hidesSection(type.name)) return ids
            val shown = foldedSearch.hits(type, ids).filterNot(hidden::hides).mapTo(HashSet()) { it.contentId }
            return ids.filter(shown::contains)
        }
        suspend fun visibleChannels(ids: List<Long>): List<Long> {
            if (ids.isEmpty() || ids.size <= liveLimit && !hidden.hidesLive) return ids
            val hits = foldedSearch.hits(ContentType.LIVE, ids).associateBy { it.contentId }
            return hidden.shown(ids.mapNotNull(hits::get), liveLimit, vodLimit).map { it.contentId }
        }
        val titles = FoundIds(
            channels = if (!includeLive) emptyList() else
                visibleChannels(foldedSearch.channelIds(providerId, null, query, liveRead).first()),
            movies = if (!includeMovies) emptyList() else
                visible(ContentType.MOVIE, foldedSearch.movieIds(providerId, null, query, vodRead).first()).take(vodLimit),
            series = if (!includeSeries) emptyList() else
                visible(ContentType.SERIES, foldedSearch.seriesIds(providerId, null, query, vodRead).first()).take(vodLimit)
        )
        val nothingFound = titles.channels.isEmpty() && titles.movies.isEmpty() && titles.series.isEmpty()
        // A Latin search has only ever left the titles when no section had a match.
        val fallback = nothingFound || foldedSearch.searchesBeyondTitleWords(query)
        val channelFallback = fallback && includeLive && titles.channels.isEmpty()
        val movieFallback = fallback && includeMovies && titles.movies.isEmpty()
        val seriesFallback = fallback && includeSeries && titles.series.isEmpty()
        if (!channelFallback && !movieFallback && !seriesFallback) {
            emit(titles to false)
            return@flow
        }
        // Also when nothing is found yet, so a portal's results do not wait for the scan.
        emit(titles to true)
        emit(
            FoundIds(
                channels = if (!channelFallback) titles.channels else
                    visibleChannels(foldedSearch.channelIdsContaining(providerId, null, query, liveRead)),
                movies = if (!movieFallback) titles.movies else visible(
                    ContentType.MOVIE,
                    foldedSearch.movieFallbackIds(providerId, null, query, vodRead) {
                        visible(ContentType.MOVIE, it).isNotEmpty()
                    }
                ).take(vodLimit),
                series = if (!seriesFallback) titles.series else visible(
                    ContentType.SERIES,
                    foldedSearch.seriesFallbackIds(providerId, null, query, vodRead) {
                        visible(ContentType.SERIES, it).isNotEmpty()
                    }
                ).take(vodLimit)
            ) to false
        )
    }.flatMapLatest { (found, isSearching) ->
        hydrateIds(providerId, found.channels, found.movies, found.series, hidden).map { it.copy(isSearching = isSearching) }
    }

    /**
     * The index only matches the stored spelling in Arabic, Greek, Cyrillic and Hebrew, and unifying the
     * variants (أحمد/احمد, ς/σ, ё/е) needs a slow scan. The exact matches are therefore shown at once, and the
     * scan's extra matches follow below them, so the list grows without reordering what is on screen.
     */
    private fun exactThenVariantResults(
        exactHits: Flow<List<SearchHitEntity>>,
        providerId: Long,
        query: String,
        includeLive: Boolean,
        includeMovies: Boolean,
        includeSeries: Boolean,
        maxResultsPerSection: Int,
        hidden: HiddenContent
    ): Flow<SearchRepositoryResult> = flow {
        val hits = try {
            exactHits.first()
        } catch (error: SQLiteException) {
            Log.w(TAG, "Unified FTS search failed; using section search. provider=$providerId queryLength=${query.length}", error)
            emptyList()
        }
        val exact = FoundIds(hits.orderedIds(LIVE_TYPE), hits.orderedIds(MOVIE_TYPE), hits.orderedIds(SERIES_TYPE))
        emit(exact to true)
        val variants = legacySearchContent(
            providerId, query, includeLive, includeMovies, includeSeries, maxResultsPerSection, hidden
        ).first()
        fun List<Long>.followedBy(more: List<Long>) = (this + more).distinct().take(maxResultsPerSection)
        val exactChannels = exact.channels.toSet()
        val moreChannels = variants.channels.filter { channel -> channel.allVariantRawIds().none(exactChannels::contains) }
        emit(
            FoundIds(
                channels = exact.channels.followedBy(moreChannels.map(Channel::id)),
                movies = exact.movies.followedBy(variants.movies.map(Movie::id)),
                series = exact.series.followedBy(variants.series.map(Series::id))
            ) to false
        )
    }.flatMapLatest { (found, isSearching) ->
        hydrateIds(providerId, found.channels, found.movies, found.series, hidden).map { it.copy(isSearching = isSearching) }
    }

    private suspend fun catalogCompleteness(
        providerId: Long,
        includeMovies: Boolean,
        includeSeries: Boolean
    ): CatalogCompleteness {
        if (!includeMovies && !includeSeries) return CatalogCompleteness.COMPLETE
        val provider = providerDao.getById(providerId) ?: return CatalogCompleteness.PARTIAL
        if (provider.type != ProviderType.STALKER_PORTAL) return CatalogCompleteness.COMPLETE
        val sections = if (
            providerSnapshotDao.getRuntime(providerId)?.catalogLayout == CatalogLayout.UNIFIED_VOD
        ) {
            listOf(ContentType.MOVIE)
        } else {
            buildList {
                if (includeMovies) add(ContentType.MOVIE)
                if (includeSeries) add(ContentType.SERIES)
            }
        }
        val states = sections.map { section -> stalkerIndexJobDao.get(providerId, section.name)?.state }
        return when {
            states.any { it == StalkerIndexState.TRUNCATED } -> CatalogCompleteness.TRUNCATED
            states.any { it in setOf(StalkerIndexState.QUEUED, StalkerIndexState.RUNNING, StalkerIndexState.RETRY_WAIT) } ->
                CatalogCompleteness.INDEXING
            states.isNotEmpty() && states.all { it == StalkerIndexState.COMPLETE } -> CatalogCompleteness.COMPLETE
            else -> CatalogCompleteness.PARTIAL
        }
    }

    private suspend fun hiddenContent(
        providerId: Long,
        includeLive: Boolean,
        includeMovies: Boolean,
        includeSeries: Boolean,
        hiddenCombinedMovieCategoryIds: Set<Long>,
        hiddenCombinedSeriesCategoryIds: Set<Long>
    ): HiddenContent {
        suspend fun hiddenCategories(included: Boolean, type: ContentType): Set<Long> =
            if (included) preferencesRepository.getHiddenCategoryIds(providerId, type).first() else emptySet()
        return HiddenContent(
            showProtected = AdultContentVisibilityPolicy.showInAggregatedSurfaces(
                preferencesRepository.parentalControlLevel.first()
            ),
            channelIds = if (includeLive) preferencesRepository.getHiddenChannelIds(providerId).first() else emptySet(),
            liveCategoryIds = hiddenCategories(includeLive, ContentType.LIVE),
            movieCategoryIds = hiddenCategories(includeMovies, ContentType.MOVIE),
            seriesCategoryIds = hiddenCategories(includeSeries, ContentType.SERIES),
            groupsVariants = includeLive &&
                preferencesRepository.liveChannelGroupingMode.first() == LiveChannelGroupingMode.GROUPED,
            providerId = providerId,
            combinedMovieCategoryIds = hiddenCombinedMovieCategoryIds,
            combinedSeriesCategoryIds = hiddenCombinedSeriesCategoryIds
        )
    }

    private fun searchPortalVod(
        providerId: Long,
        query: String,
        includeMovies: Boolean,
        includeSeries: Boolean,
        maxResultsPerSection: Int
    ): Flow<PortalSearchHits> = flow {
        val movieIds = linkedSetOf<Long>()
        val seriesIds = linkedSetOf<Long>()
        fun found(pending: Boolean) = PortalSearchHits(
            movieIds = movieIds.take(maxResultsPerSection),
            seriesIds = seriesIds.take(maxResultsPerSection),
            pending = pending
        )
        // Emitted at once, so the local results never wait for the portal.
        emit(found(pending = true))
        var page = 1
        var hasMore: Boolean
        do {
            val result = try {
                withTimeoutOrNull(PORTAL_SEARCH_PAGE_TIMEOUT_MS) { vodRepository.searchVod(providerId, query, page) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                break
            }
            if (result !is Result.Success) break
            result.data.items.forEach { item ->
                when (item) {
                    is VodCatalogItem.MovieItem -> if (includeMovies) movieIds.add(item.movie.id)
                    is VodCatalogItem.SeriesItem -> if (includeSeries) seriesIds.add(item.series.id)
                }
            }
            hasMore = result.data.hasMore
            page = result.data.page + 1
            emit(found(pending = true))
        } while (
            hasMore && page <= MAX_PORTAL_SEARCH_PAGES &&
                ((includeMovies && movieIds.size < maxResultsPerSection) ||
                    (includeSeries && seriesIds.size < maxResultsPerSection))
        )

        emit(found(pending = false))
    }

    private fun mergeVodSearchResults(
        local: SearchRepositoryResult,
        remote: SearchRepositoryResult,
        maxResultsPerSection: Int
    ): SearchRepositoryResult = local.copy(
        movies = (local.movies + remote.movies).distinctBy(Movie::id).take(maxResultsPerSection),
        series = (local.series + remote.series).distinctBy {
            it.id
        }.take(maxResultsPerSection),
        isSearching = local.isSearching || remote.isSearching
    )

    override fun searchChannels(providerId: Long, query: String): Flow<List<Channel>> =
        channelRepository.searchChannels(providerId, query)

    override fun searchMovies(providerId: Long, query: String): Flow<List<Movie>> =
        movieRepository.searchMovies(providerId, query)

    override fun searchSeries(providerId: Long, query: String): Flow<List<Series>> =
        seriesRepository.searchSeries(providerId, query)

    private fun searchHits(
        providerId: Long,
        ftsQuery: String,
        rawQuery: String,
        prefixLike: String,
        includeLive: Boolean,
        includeMovies: Boolean,
        includeSeries: Boolean,
        maxResultsPerSection: Int,
        vodCandidateLimit: Int,
        cap: Int
    ): Flow<List<SearchHitEntity>> {
        return when {
            includeLive && includeMovies && includeSeries ->
                searchDao.searchAll(providerId, ftsQuery, rawQuery, prefixLike, maxResultsPerSection, vodCandidateLimit, ftsCandidateCap = cap)
            includeLive && !includeMovies && !includeSeries ->
                searchDao.searchLive(providerId, ftsQuery, rawQuery, prefixLike, maxResultsPerSection, ftsCandidateCap = cap)
            !includeLive && includeMovies && !includeSeries ->
                searchDao.searchMovies(providerId, ftsQuery, rawQuery, prefixLike, vodCandidateLimit, ftsCandidateCap = cap)
            !includeLive && !includeMovies && includeSeries ->
                searchDao.searchSeries(providerId, ftsQuery, rawQuery, prefixLike, vodCandidateLimit, ftsCandidateCap = cap)
            includeLive || includeMovies || includeSeries ->
                searchDao.searchAll(providerId, ftsQuery, rawQuery, prefixLike, maxResultsPerSection, vodCandidateLimit, ftsCandidateCap = cap)
                    .map { hits ->
                        hits.filter { hit ->
                            (includeLive && hit.contentType == LIVE_TYPE) ||
                                (includeMovies && hit.contentType == MOVIE_TYPE) ||
                                (includeSeries && hit.contentType == SERIES_TYPE)
                        }
                    }
            else -> flowOf(emptyList())
        }
    }

    /** Included sections whose short-query FTS candidate cap was reached (empty for uncapped queries). */
    private suspend fun saturatedSections(
        ftsQuery: String,
        includeLive: Boolean,
        includeMovies: Boolean,
        includeSeries: Boolean
    ): Set<String> {
        val cap = ftsQuery.ftsCandidateCap()
        if (cap == SearchDao.UNBOUNDED_FTS_CANDIDATES) return emptySet()
        return buildSet {
            if (includeLive && searchDao.countChannelFtsCandidates(ftsQuery, cap) >= cap) add(LIVE_TYPE)
            if (includeMovies && searchDao.countMovieFtsCandidates(ftsQuery, cap) >= cap) add(MOVIE_TYPE)
            if (includeSeries && searchDao.countSeriesFtsCandidates(ftsQuery, cap) >= cap) add(SERIES_TYPE)
        }
    }

    private fun hydrateHits(
        providerId: Long,
        hits: List<SearchHitEntity>,
        includeLive: Boolean,
        includeMovies: Boolean,
        includeSeries: Boolean,
        hidden: HiddenContent
    ): Flow<SearchRepositoryResult> {
        val channelIds = hits.orderedIds(LIVE_TYPE).takeIf { includeLive } ?: emptyList()
        val movieIds = hits.orderedIds(MOVIE_TYPE).takeIf { includeMovies } ?: emptyList()
        val seriesIds = hits.orderedIds(SERIES_TYPE).takeIf { includeSeries } ?: emptyList()
        return hydrateIds(providerId, channelIds, movieIds, seriesIds, hidden)
    }

    private fun hydrateIds(
        providerId: Long,
        channelIds: List<Long>,
        movieIds: List<Long>,
        seriesIds: List<Long>,
        hidden: HiddenContent
    ): Flow<SearchRepositoryResult> =
        combine(
            if (channelIds.isEmpty()) {
                flowOf(emptyList())
            } else {
                visibleChannels(channelIds, hidden)
                    .combine(favoriteIds(providerId, ContentType.LIVE)) { channels, favorites ->
                        channels.map { channel ->
                            if (channel.allVariantRawIds().any(favorites::contains)) {
                                channel.copy(isFavorite = true)
                            } else channel
                        }
                    }
            },
            if (movieIds.isEmpty()) {
                flowOf(emptyList())
            } else {
                movieRepository.getMoviesByIds(movieIds)
                    .combine(favoriteIds(providerId, ContentType.MOVIE)) { movies, favorites ->
                        movies.map { if (it.id in favorites) it.copy(isFavorite = true) else it }
                    }
            },
            if (seriesIds.isEmpty()) {
                flowOf(emptyList())
            } else {
                seriesRepository.getSeriesByIds(seriesIds)
                    .combine(favoriteIds(providerId, ContentType.SERIES)) { series, favorites ->
                        series.map { if (it.id in favorites) it.copy(isFavorite = true) else it }
                    }
            }
        ) { channels, movies, series ->
            SearchRepositoryResult(
                channels = channels.reorderByVariantIds(channelIds),
                movies = movies.reorderByIds(movieIds) { it.id },
                series = series.reorderByIds(seriesIds) { it.id }
            )
        }

    /** A variant that did not match can stand for the channel, so the hidden ones are left out here as well. */
    private fun visibleChannels(ids: List<Long>, hidden: HiddenContent): Flow<List<Channel>> =
        if (hidden.liveCategoryIds.isEmpty() && hidden.showProtected) {
            channelRepository.getChannelsByIds(ids)
        } else {
            channelRepository.getVisibleChannelsByIds(ids, hidden.liveCategoryIds, hidden.showProtected)
        }

    private fun favoriteIds(providerId: Long, type: ContentType): Flow<Set<Long>> =
        favoriteDao.getGlobalByType(providerId, type.name)
            .map { favorites -> favorites.mapTo(mutableSetOf()) { it.contentId } }

    private fun legacySearchContent(
        providerId: Long,
        query: String,
        includeLive: Boolean,
        includeMovies: Boolean,
        includeSeries: Boolean,
        maxResultsPerSection: Int,
        hidden: HiddenContent
    ): Flow<SearchRepositoryResult> =
        combine(
            if (includeLive) searchChannels(providerId, query) else flowOf(emptyList()),
            when {
                !includeMovies -> flowOf(emptyList())
                hidden.combinedMovieCategoryIds.isEmpty() -> searchMovies(providerId, query)
                else -> movieRepository.searchMoviesExcludingCombined(
                    providerId, query, hidden.combinedMovieCategoryIds
                )
            },
            when {
                !includeSeries -> flowOf(emptyList())
                hidden.combinedSeriesCategoryIds.isEmpty() -> searchSeries(providerId, query)
                else -> seriesRepository.searchSeriesExcludingCombined(
                    providerId, query, hidden.combinedSeriesCategoryIds
                )
            }
        ) { channels, movies, series ->
            SearchRepositoryResult(
                channels = channels.filterNot(hidden::hides).take(maxResultsPerSection),
                movies = movies.filterNot(hidden::hides).take(maxResultsPerSection),
                series = series.filterNot(hidden::hides).take(maxResultsPerSection)
            )
        }

    private fun List<SearchHitEntity>.orderedIds(contentType: String): List<Long> =
        filter { it.contentType == contentType }
            .sortedWith(compareBy<SearchHitEntity> { it.matchRank }.thenBy { it.title })
            .map { it.contentId }
            .distinct()

    /** A grouped channel stands for all its variants, and the one that matched need not be the selected one. */
    private fun List<Channel>.reorderByVariantIds(ids: List<Long>): List<Channel> {
        val byId = associateBy(Channel::id)
        val byVariantId = flatMap { channel -> channel.allVariantRawIds().map { it to channel } }.toMap()
        return ids.mapNotNull { byId[it] ?: byVariantId[it] }.distinctBy(Channel::id)
    }

    private fun <T> List<T>.reorderByIds(ids: List<Long>, idSelector: (T) -> Long): List<T> {
        val byId = associateBy(idSelector)
        return ids.mapNotNull(byId::get)
    }

    private fun logFtsLookup(
        providerId: Long,
        queryLength: Int,
        scopeLabel: String,
        startedAtNanos: Long,
        hits: List<SearchHitEntity>
    ) {
        val elapsedMs = elapsedMsSince(startedAtNanos)
        if (elapsedMs >= SLOW_FTS_LOG_THRESHOLD_MS) {
            Log.w(
                TAG,
                "Slow unified FTS search (${elapsedMs}ms): provider=$providerId " +
                    "scope=$scopeLabel queryLength=$queryLength hits=${hits.size} " +
                    "liveHits=${hits.countType(LIVE_TYPE)} movieHits=${hits.countType(MOVIE_TYPE)} " +
                    "seriesHits=${hits.countType(SERIES_TYPE)}"
            )
        }
    }

    private fun logFallback(
        providerId: Long,
        queryLength: Int,
        scopeLabel: String,
        startedAtNanos: Long
    ) {
        Log.w(
            TAG,
            "Search fallback activated after ${elapsedMsSince(startedAtNanos)}ms: " +
                "provider=$providerId scope=$scopeLabel queryLength=$queryLength"
        )
    }

    private fun logSearchResult(
        source: String,
        providerId: Long,
        queryLength: Int,
        scopeLabel: String,
        startedAtNanos: Long,
        result: SearchRepositoryResult
    ) {
        val elapsedMs = elapsedMsSince(startedAtNanos)
        if (elapsedMs >= SLOW_TOTAL_LOG_THRESHOLD_MS || source != "unified-fts") {
            Log.i(
                TAG,
                "Search completed via $source in ${elapsedMs}ms: provider=$providerId " +
                    "scope=$scopeLabel queryLength=$queryLength channels=${result.channels.size} " +
                    "movies=${result.movies.size} series=${result.series.size}"
            )
        }
    }

    private fun elapsedMsSince(startedAtNanos: Long): Long =
        (System.nanoTime() - startedAtNanos).coerceAtLeast(0L) / 1_000_000L

    private fun List<SearchHitEntity>.countType(contentType: String): Int =
        count { it.contentType == contentType }

    private fun searchScopeLabel(includeLive: Boolean, includeMovies: Boolean, includeSeries: Boolean): String =
        buildList {
            if (includeLive) add(LIVE_TYPE)
            if (includeMovies) add(MOVIE_TYPE)
            if (includeSeries) add(SERIES_TYPE)
        }.joinToString(separator = "+").ifBlank { "NONE" }

    private companion object {
        const val TAG = "SearchRepository"
        const val LIVE_TYPE = "LIVE"
        const val MOVIE_TYPE = "MOVIE"
        const val SERIES_TYPE = "SERIES"
        const val SLOW_FTS_LOG_THRESHOLD_MS = 250L
        const val SLOW_TOTAL_LOG_THRESHOLD_MS = 500L
        const val MAX_PORTAL_SEARCH_PAGES = 12
        const val FILTERED_HIT_LIMIT = 5_000

        /** Quality and backup copies of one channel that a search reads for each row it can show. */
        const val MAX_CHANNEL_VARIANTS = 12
        const val MIN_SUBSTRING_QUERY_LENGTH = 2
        const val PORTAL_SEARCH_PAGE_TIMEOUT_MS = 15_000L
    }

    private class FoundIds(val channels: List<Long>, val movies: List<Long>, val series: List<Long>)

    /** What one provider's search must leave out, and whether its channel hits are shown as one row per channel. */
    private class HiddenContent(
        val showProtected: Boolean,
        private val channelIds: Set<Long>,
        val liveCategoryIds: Set<Long>,
        private val movieCategoryIds: Set<Long>,
        private val seriesCategoryIds: Set<Long>,
        private val groupsVariants: Boolean,
        private val providerId: Long,
        val combinedMovieCategoryIds: Set<Long>,
        val combinedSeriesCategoryIds: Set<Long>
    ) {
        val hidesLive = !showProtected || channelIds.isNotEmpty() || liveCategoryIds.isNotEmpty()
        val hidesVod = !showProtected || movieCategoryIds.isNotEmpty() || seriesCategoryIds.isNotEmpty() ||
            combinedMovieCategoryIds.isNotEmpty() || combinedSeriesCategoryIds.isNotEmpty()

        fun hidesSection(contentType: String): Boolean = if (contentType == LIVE_TYPE) hidesLive else hidesVod

        /** Variants of one channel take one place, and hidden rows none, so read further than [limit] for either. */
        fun liveReadLimit(limit: Int): Int {
            val candidates = if (groupsVariants) {
                (limit.toLong() * MAX_CHANNEL_VARIANTS).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            } else {
                limit
            }
            return if (hidesLive) maxOf(candidates, FILTERED_HIT_LIMIT) else candidates
        }

        /** The visible ones of [hits], limited per section, with one hit for all variants of a channel. */
        fun shown(hits: List<SearchHitEntity>, liveLimit: Int, vodLimit: Int): List<SearchHitEntity> =
            hits.filterNot(::hides).groupBy { it.contentType }.flatMap { (type, rows) ->
                if (type == LIVE_TYPE) onePerChannel(rows).take(liveLimit) else rows.take(vodLimit)
            }

        private fun onePerChannel(hits: List<SearchHitEntity>): List<SearchHitEntity> =
            if (groupsVariants) hits.distinctBy { it.logicalGroupId.ifBlank { it.contentId } } else hits

        fun hides(hit: SearchHitEntity): Boolean = when (hit.contentType) {
            LIVE_TYPE -> hit.contentId in channelIds ||
                hides(hit.categoryId, liveCategoryIds, hit.isAdult, hit.isUserProtected)
            MOVIE_TYPE -> isHiddenInCombined(providerId, hit.categoryId, combinedMovieCategoryIds) ||
                hides(hit.categoryId, movieCategoryIds, hit.isAdult, hit.isUserProtected)
            else -> isHiddenInCombined(providerId, hit.categoryId, combinedSeriesCategoryIds) ||
                hides(hit.categoryId, seriesCategoryIds, hit.isAdult, hit.isUserProtected)
        }

        fun hides(channel: Channel): Boolean = channel.id in channelIds ||
            hides(channel.categoryId, liveCategoryIds, channel.isAdult, channel.isUserProtected)

        fun hides(movie: Movie): Boolean =
            isHiddenInCombined(providerId, movie.categoryId, combinedMovieCategoryIds) || hides(movie.categoryId, movieCategoryIds, movie.isAdult, movie.isUserProtected)

        fun hides(series: Series): Boolean =
            isHiddenInCombined(providerId, series.categoryId, combinedSeriesCategoryIds) || hides(series.categoryId, seriesCategoryIds, series.isAdult, series.isUserProtected)

        private fun hides(categoryId: Long?, hiddenIds: Set<Long>, isAdult: Boolean, isProtected: Boolean): Boolean =
            categoryId != null && categoryId in hiddenIds || !showProtected && (isAdult || isProtected)
    }

    private data class PortalSearchHits(
        val movieIds: List<Long>,
        val seriesIds: List<Long>,
        val pending: Boolean
    )

    private sealed interface SearchLookupState {
        data class FtsResult(val hits: List<SearchHitEntity>) : SearchLookupState
        data object FtsUnavailable : SearchLookupState
    }
}
