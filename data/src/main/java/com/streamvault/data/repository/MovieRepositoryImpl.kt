package com.streamvault.data.repository

import android.database.sqlite.SQLiteException
import android.util.Log
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.MovieCategoryHydrationDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.PlaybackHistoryDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.XtreamContentIndexDao
import com.streamvault.data.local.dao.XtreamIndexJobDao
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.catalogSortKey
import com.streamvault.data.local.entity.MovieBrowseEntity
import com.streamvault.data.local.entity.MovieCategoryHydrationEntity
import com.streamvault.data.mapper.toEntity
import com.streamvault.data.mapper.toDomain
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.ProviderCapabilityResolver
import com.streamvault.data.provider.TypedProviderClientFactory
import com.streamvault.data.provider.toLegacyProvider
import com.streamvault.data.remote.stalker.StalkerProvider
import com.streamvault.data.remote.stalker.StalkerRequestCoordinator
import com.streamvault.data.remote.stalker.StalkerRequestDescriptor
import com.streamvault.data.remote.stalker.StalkerResponseMetrics
import com.streamvault.data.remote.stalker.StalkerTrafficCoordinator
import com.streamvault.data.remote.xtream.XtreamStreamUrlResolver
import com.streamvault.data.security.CredentialDecryptionException
import com.streamvault.data.sync.ContentCachePolicy
import com.streamvault.data.sync.CatalogHydrationCommands
import com.streamvault.data.util.VodPresentationSettings
import com.streamvault.data.util.containsCjk
import com.streamvault.data.util.requiresNormalizedSearch
import com.streamvault.data.util.MAX_VOD_GROUP_MEMBERS
import com.streamvault.data.util.findMovieGroups
import com.streamvault.data.util.observeVodPresentationSettings
import com.streamvault.data.util.pageVodGroups
import com.streamvault.data.util.buildPresentedMovies
import com.streamvault.data.util.presentMovieGroup
import com.streamvault.data.util.movieLogicalGroupId
import com.streamvault.data.util.rankSearchResults
import com.streamvault.data.util.toFtsPrefixQuery
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibraryBrowseQuery
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.MovieDetailPresentationHint
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PagedResult
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.contentPolicy
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.Result.Success
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.model.StalkerRequestPriority
import com.streamvault.domain.model.VodDuplicateConfidence
import com.streamvault.domain.model.VodDuplicateHandlingMode
import com.streamvault.domain.model.VodMovieVariant
import com.streamvault.domain.model.VodCategoryHydration
import com.streamvault.domain.model.VodCategoryHydrationRequest
import com.streamvault.domain.model.VodCategoryLoadMode
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import com.streamvault.domain.util.SearchTextNormalizer
import com.streamvault.domain.provider.CapabilityResolution
import com.streamvault.domain.provider.ProviderContentReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.streamvault.domain.util.KeyedMutexRegistry
import com.streamvault.domain.util.BoundedKeySet
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class MovieRepositoryImpl @Inject constructor(
    private val movieDao: MovieDao,
    private val categoryDao: CategoryDao,
    private val providerDao: ProviderDao,
    private val preferencesRepository: PreferencesRepository,
    private val favoriteDao: FavoriteDao,
    private val playbackHistoryDao: PlaybackHistoryDao,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val xtreamStreamUrlResolver: XtreamStreamUrlResolver,
    private val movieCategoryHydrationDao: MovieCategoryHydrationDao,
    private val syncMetadataRepository: SyncMetadataRepository,
    private val xtreamContentIndexDao: XtreamContentIndexDao,
    private val xtreamIndexJobDao: XtreamIndexJobDao,
    private val syncManager: CatalogHydrationCommands,
    private val transactionRunner: DatabaseTransactionRunner,
    private val stalkerRequestCoordinator: StalkerRequestCoordinator,
    private val providerCapabilityResolver: ProviderCapabilityResolver,
    private val typedProviderClientFactory: TypedProviderClientFactory,
    private val vodGroupIndex: VodGroupIndex
) : MovieRepository {
    private companion object {
        const val MAX_BACKGROUND_CATEGORY_REFRESHES = 256
        const val MAX_SQL_HIDDEN_CATEGORY_IDS = 900
        const val TAG = "MovieRepository"
        const val SEARCH_RESULT_LIMIT = 200
        const val SEARCH_OVERSAMPLE_LIMIT = 500
        const val MIN_SEARCH_QUERY_LENGTH = 2
        const val SEARCH_FALLBACK_PAGE_SIZE = 512
        const val BROWSE_WINDOW_BUFFER = 80
        const val XTREAM_CATEGORY_HYDRATION_CONCURRENCY = 1
        const val XTREAM_EMPTY_CATEGORY_RETRY_COOLDOWN_MILLIS = 30_000L
        const val CURSOR_BATCH_SIZE = 40
        const val STALKER_PREVIEW_REQUIRED_COUNT_THRESHOLD = 24
        const val STALKER_PREVIEW_MAX_REMOTE_PAGES = 2
        const val STALKER_INITIAL_CATEGORY_FILL_COUNT = 40
        const val STALKER_INITIAL_CATEGORY_MAX_REMOTE_PAGES = 4
        const val STALKER_COMPLETE_PAGE_BATCH_SIZE = 200
        const val DETAIL_REFRESH_TTL_MILLIS = 14L * 24L * 60L * 60L * 1000L
        const val CACHE_STATE_SUMMARY_ONLY = "SUMMARY_ONLY"
        const val CACHE_STATE_DETAIL_HYDRATED = "DETAIL_HYDRATED"
        val DETAIL_YEAR_REGEX = Regex("""(19|20)\\d{2}""")
    }

    private data class NameCursor(
        val name: String,
        val id: Long
    )

    private data class RatingCursor(
        val rating: Float,
        val name: String,
        val id: Long
    )

    private data class FreshCursor(
        val addedAt: Long,
        val name: String,
        val id: Long
    )

    private data class CursorWindowResult<T>(
        val items: List<T>,
        val totalVisibleCount: Int,
        val exhausted: Boolean
    )

    private val xtreamCategoryLoadLocks = KeyedMutexRegistry<String>()
    private val backgroundRefreshes = BoundedKeySet<String>(MAX_BACKGROUND_CATEGORY_REFRESHES)
    private val repositoryScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO.limitedParallelism(XTREAM_CATEGORY_HYDRATION_CONCURRENCY)
    )
    private val moviePresentationSettingsFlow = preferencesRepository.observeVodPresentationSettings()

    override fun getMovies(providerId: Long): Flow<List<Movie>> =
        preferencesRepository.parentalControlLevel.flatMapLatest { level ->
            if (level >= 3) movieDao.getByProviderUnprotected(providerId)
            else movieDao.getByProvider(providerId)
        }.combine(moviePresentationSettingsFlow) { list, settings ->
            buildPresentedMovies(list.map { it.toDomain() }, settings)
        }.flowOn(Dispatchers.Default)

    override suspend fun getMoviesByTmdbIds(providerId: Long, tmdbIds: List<Long>): List<Movie> {
        val ids = tmdbIds.asSequence().filter { it > 0L }.distinct().toList()
        if (ids.isEmpty()) return emptyList()
        val hideProtected = preferencesRepository.parentalControlLevel.first() >= 3
        val rows = ids.chunked(400).flatMap { movieDao.getByProviderTmdbIdsSync(providerId, it) }
            .asSequence()
            .filterNot { hideProtected && (it.isAdult || it.isUserProtected) }
            .map { it.toDomain() }
            .toList()
        return buildPresentedMovies(rows, moviePresentationSettingsFlow.first())
    }

    override fun getMoviesByCategory(providerId: Long, categoryId: Long): Flow<List<Movie>> =
        flow {
            ensureXtreamCategoryLoaded(providerId, categoryId, fetchIfMissing = true, refreshStaleInBackground = true)
            emitAll(
                preferencesRepository.parentalControlLevel.flatMapLatest { level ->
                    if (level >= 3) movieDao.getByCategoryUnprotected(providerId, categoryId)
                    else movieDao.getByCategory(providerId, categoryId)
                }.combine(moviePresentationSettingsFlow) { list, settings ->
                    buildPresentedMovies(list.map { it.toDomain() }, settings)
                }.flowOn(Dispatchers.Default)
            )
        }

    override fun getMoviesByCategoryPage(
        providerId: Long,
        categoryId: Long,
        limit: Int,
        offset: Int
    ): Flow<List<Movie>> = flow {
        ensureXtreamCategoryLoaded(
            providerId,
            categoryId,
            fetchIfMissing = true,
            refreshStaleInBackground = true,
            requiredCount = offset + limit
        )
        emitAll(
            combine(
                movieDao.getByCategoryPage(providerId, categoryId, limit, offset),
                preferencesRepository.parentalControlLevel
            ) { entities, level: Int ->
                if (level >= 3) {
                    entities.filter { !it.isAdult && !it.isUserProtected }
                } else {
                    entities
                }
            }.map { list -> list.map { it.toDomain() } }
                .combine(moviePresentationSettingsFlow) { movies, settings ->
                    buildPresentedMovies(movies, settings)
                }.flowOn(Dispatchers.Default)
        )
    }

    override fun getMoviesByCategoryPreview(providerId: Long, categoryId: Long, limit: Int): Flow<List<Movie>> =
        flow {
            ensureXtreamCategoryLoaded(
                providerId,
                categoryId,
                fetchIfMissing = true,
                refreshStaleInBackground = true,
                requiredCount = limit
            )
            emitAll(
                combine(
                    movieDao.getByCategoryPreview(providerId, categoryId, limit),
                    preferencesRepository.parentalControlLevel
                ) { entities, level: Int ->
                    if (level >= 3) {
                        entities.filter { !it.isAdult && !it.isUserProtected }
                    } else {
                        entities
                    }
                }.map { list -> list.map { it.toDomain() } }
                    .combine(moviePresentationSettingsFlow) { movies, settings ->
                        buildPresentedMovies(movies, settings).take(limit)
                    }.flowOn(Dispatchers.Default)
            )
        }

    override fun getCategoryPreviewRows(providerId: Long, categoryIds: List<Long>, limitPerCategory: Int): Flow<Map<Long?, List<Movie>>> =
        combine(
            categoryDao.getByProviderAndType(providerId, ContentType.MOVIE.name),
            preferencesRepository.parentalControlLevel
        ) { categories, level ->
            val requestedIds = categoryIds.toSet()
            val filtered = if (level >= 3) categories.filter { !it.isAdult && !it.isUserProtected } else categories
            filtered.filter { it.categoryId in requestedIds } to level
        }.flatMapLatest { (filteredCategories, level) ->
            if (filteredCategories.isEmpty()) {
                flowOf(emptyMap())
            } else channelFlow {
                val provider = loadCompatibilityProvider(providerId)
                // Movies switched off: show stored previews only. The wildcard check below can call
                // the portal, so it is skipped too.
                val hydrationAllowed = provider?.contentPolicy()?.moviesEnabled != false
                val previewCategories = if (hydrationAllowed && provider?.type == ProviderType.STALKER_PORTAL) {
                    val stalkerProvider = createStalkerProvider(providerId)
                    val nonWildcard = filteredCategories.filterNot { category ->
                        stalkerProvider.isWildcardCategory(ContentType.MOVIE, category.categoryId)
                    }
                    if (nonWildcard.isNotEmpty()) nonWildcard else filteredCategories
                } else {
                    filteredCategories
                }
                val allowWildcardHydration = previewCategories.size == filteredCategories.size
                if (previewCategories.isEmpty()) {
                    send(emptyMap())
                    return@channelFlow
                }
                if (hydrationAllowed) previewCategories.forEach { category ->
                    triggerXtreamCategoryHydration(
                        providerId = providerId,
                        categoryId = category.categoryId,
                        fetchIfMissing = true,
                        refreshStaleInBackground = false,
                        requiredCount = limitPerCategory,
                        allowStalkerWildcard = allowWildcardHydration
                    )
                }
                // SQL LIMIT applied per-category — avoids loading the full catalog into memory
                val categoryGroupFlows: List<Flow<Pair<Long?, List<Movie>>>> = previewCategories.map { cat ->
                    movieDao.getByCategoryPreview(providerId, cat.categoryId, limitPerCategory)
                        .map { entities ->
                            val items = if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                            (cat.categoryId as Long?) to items.map { it.toDomain() }
                        }
                }
                combine(
                    combine(categoryGroupFlows) { pairs ->
                        pairs.associate { it.first to it.second }
                    },
                    moviePresentationSettingsFlow
                ) { previews, settings ->
                    previews.mapValues { (_, movies) -> buildPresentedMovies(movies, settings).take(limitPerCategory) }
                }.flowOn(Dispatchers.Default).collect { previews ->
                    send(previews)
                }
            }
        }

    override fun getTopRatedPreview(providerId: Long, limit: Int): Flow<List<Movie>> =
        combine(
            movieDao.getTopRatedPreview(providerId, limit),
            preferencesRepository.parentalControlLevel
        ) { entities, level: Int ->
            if (level >= 3) {
                entities.filter { !it.isAdult && !it.isUserProtected }
            } else {
                entities
            }
        }.map { list -> list.map { it.toDomain() } }
            .combine(moviePresentationSettingsFlow) { movies, settings ->
                buildPresentedMovies(movies, settings).take(limit)
            }.flowOn(Dispatchers.Default)

    override fun getTopRatedPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: Set<Long>,
        limit: Int
    ): Flow<List<Movie>> {
        if (hiddenCategoryIds.isEmpty()) return getTopRatedPreview(providerId, limit)
        // SQLite caps bound variables (999 on older devices); beyond that, over-fetch and filter in memory.
        if (hiddenCategoryIds.size > MAX_SQL_HIDDEN_CATEGORY_IDS) {
            return getTopRatedPreview(providerId, limit * 8).map { movies ->
                movies.filterNot { movie -> movie.categoryId?.let(hiddenCategoryIds::contains) == true }
                    .take(limit)
            }
        }
        return combine(
            movieDao.getTopRatedPreviewExcludingHiddenCategories(
                providerId = providerId,
                hiddenCategoryIds = hiddenCategoryIds.toList(),
                limit = limit
            ),
            preferencesRepository.parentalControlLevel
        ) { entities, level: Int ->
            if (level >= 3) {
                entities.filter { !it.isAdult && !it.isUserProtected }
            } else {
                entities
            }
        }.map { list -> list.map { it.toDomain() } }
            .combine(moviePresentationSettingsFlow) { movies, settings ->
                buildPresentedMovies(movies, settings).take(limit)
            }.flowOn(Dispatchers.Default)
    }

    private fun hiddenMovieCategoryIds(providerId: Long): Flow<Set<Long>> =
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.MOVIE)

    override fun getFreshPreview(providerId: Long, limit: Int): Flow<List<Movie>> =
        combine(
            movieDao.getFreshPreview(providerId, limit),
            preferencesRepository.parentalControlLevel
        ) { entities, level: Int ->
            if (level >= 3) {
                entities.filter { !it.isAdult && !it.isUserProtected }
            } else {
                entities
            }
        }.map { list -> list.map { it.toDomain() } }
            .combine(moviePresentationSettingsFlow) { movies, settings ->
                buildPresentedMovies(movies, settings).take(limit)
            }.flowOn(Dispatchers.Default)

    override fun getFreshPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: Set<Long>,
        limit: Int
    ): Flow<List<Movie>> {
        if (hiddenCategoryIds.isEmpty()) return getFreshPreview(providerId, limit)
        return combine(
            movieDao.getFreshPreviewExcludingHiddenCategories(
                providerId = providerId,
                hiddenCategoryIds = hiddenCategoryIds.toList(),
                limit = limit
            ),
            preferencesRepository.parentalControlLevel
        ) { entities, level: Int ->
            if (level >= 3) {
                entities.filter { !it.isAdult && !it.isUserProtected }
            } else {
                entities
            }
        }.map { list -> list.map { it.toDomain() } }
            .combine(moviePresentationSettingsFlow) { movies, settings ->
                buildPresentedMovies(movies, settings).take(limit)
            }.flowOn(Dispatchers.Default)
    }

    override fun getRecommendations(providerId: Long, limit: Int): Flow<List<Movie>> =
        hiddenMovieCategoryIds(providerId).distinctUntilChanged().flatMapLatest { hidden ->
            combine(
                getTopRatedPreviewExcludingHiddenCategories(providerId, hidden, limit = maxOf(limit * 6, 48)),
                getFreshPreviewExcludingHiddenCategories(providerId, hidden, limit = maxOf(limit * 6, 48)),
                favoriteDao.getAllByType(providerId, ContentType.MOVIE.name),
                playbackHistoryDao.getRecentlyWatchedByProvider(providerId, limit = maxOf(limit * 4, 24))
            ) { topRated, fresh, favorites, history ->
                buildRecommendations(
                    movies = (topRated + fresh).distinctBy { it.id },
                    favoriteIds = favorites.map { it.contentId }.toSet(),
                    recentlyWatchedIds = history
                        .asSequence()
                        .filter { it.contentType == ContentType.MOVIE }
                        .map { it.contentId }
                        .toSet(),
                    limit = limit
                )
            }
        }

    override fun getRelatedContent(providerId: Long, movieId: Long, limit: Int): Flow<List<Movie>> =
        flow {
            val targetMovie = getMovie(movieId) ?: run {
                emit(emptyList())
                return@flow
            }
            val categoryFlow = targetMovie.categoryId?.let { categoryId ->
                getMoviesByCategoryPreview(providerId, categoryId, limit = maxOf(limit * 6, 48))
            } ?: flowOf(emptyList())
            emitAll(
                hiddenMovieCategoryIds(providerId).distinctUntilChanged().flatMapLatest { hidden ->
                    combine(
                        categoryFlow,
                        getTopRatedPreviewExcludingHiddenCategories(providerId, hidden, limit = maxOf(limit * 4, 32))
                    ) { categoryItems, topRated ->
                        buildRelatedContent(
                            target = targetMovie,
                            candidates = (categoryItems + topRated)
                                .distinctBy { it.id }
                                .filterNot { it.id == movieId }
                                .filterNot { movie -> movie.categoryId?.let(hidden::contains) == true },
                            limit = limit
                        )
                    }
                }
            )
        }

    override fun getMoviesByIds(ids: List<Long>): Flow<List<Movie>> =
        combine(
            observeInChunks(ids.distinct()) { chunk -> movieDao.getByIds(chunk) },
            preferencesRepository.parentalControlLevel
        ) { entities, level: Int ->
            entities.filter { level < 3 || (!it.isAdult && !it.isUserProtected) }.map { it.toDomain() }
        }

    override fun getCategories(providerId: Long): Flow<List<Category>> =
        combine(
            categoryDao.getByProviderAndType(providerId, ContentType.MOVIE.name),
            preferencesRepository.parentalControlLevel
        ) { entities: List<CategoryEntity>, level: Int ->
            val mapped = entities.map { it.toDomain() }
            if (level >= 3) {
                mapped.filter { !it.isAdult && !it.isUserProtected }
            } else {
                mapped
            }
        }

    override fun getCategoryItemCounts(providerId: Long): Flow<Map<Long, Int>> =
        movieDao.getCategoryCounts(providerId).map { counts ->
            counts.associate { it.categoryId to it.item_count }
        }

    override fun getLibraryCount(providerId: Long): Flow<Int> =
        movieDao.getCount(providerId)

    override fun browseMovies(query: LibraryBrowseQuery): Flow<PagedResult<Movie>> {
        return flow {
            val normalizedSearch = query.searchQuery.trim()
            val requiresCompleteCategory = (normalizedSearch.length >= MIN_SEARCH_QUERY_LENGTH || normalizedSearch.containsCjk()) ||
                query.filterBy.type != LibraryFilterType.ALL ||
                query.sortBy != LibrarySortBy.LIBRARY ||
                preferencesRepository.vodDuplicateHandlingMode.first() != VodDuplicateHandlingMode.SHOW_ALL
            val browsingProvider = loadCompatibilityProvider(query.providerId)
            // Movies switched off: browse only what is stored, without any hydration request.
            val moviesOn = browsingProvider?.contentPolicy()?.moviesEnabled != false
            if (!moviesOn) {
                // stored rows only
            } else if (browsingProvider?.type == ProviderType.STALKER_PORTAL) {
                query.categoryId?.let { syncManager.prioritizeStalkerIndexCategory(query.providerId, ContentType.MOVIE, it) }
            } else if (requiresCompleteCategory) {
                query.categoryId?.let { requestCategoryHydration(query.providerId, it, VodCategoryHydrationRequest.COMPLETE) }
            }
            query.categoryId?.takeIf { (normalizedSearch.length < MIN_SEARCH_QUERY_LENGTH && !normalizedSearch.containsCjk()) }?.let {
                val provider = loadCompatibilityProvider(query.providerId)
                if (moviesOn && provider?.type == ProviderType.XTREAM_CODES) {
                    ensureXtreamCategoryLoaded(
                        query.providerId,
                        it,
                        fetchIfMissing = true,
                        refreshStaleInBackground = true,
                        requiredCount = browseFetchLimit(query)
                    )
                }
            }
            val browseQuery = if (moviesOn && browsingProvider?.type == ProviderType.STALKER_PORTAL &&
                query.categoryId?.let { createStalkerProvider(query.providerId).isWildcardCategory(ContentType.MOVIE, it) } == true
            ) query.copy(categoryId = null) else query
            emit(fetchMovieBrowseResult(browseQuery))
        }.flowOn(Dispatchers.IO)
    }

    override fun observeCategoryHydration(
        providerId: Long,
        categoryId: Long
    ): Flow<VodCategoryHydration?> = movieCategoryHydrationDao.observe(providerId, categoryId).map { entity ->
        entity?.let {
            VodCategoryHydration(
                lastSuccessfulPage = it.lastSuccessfulPage,
                totalPages = it.totalPages,
                advertisedTotalItems = it.advertisedTotalItems,
                advertisedTotalPages = it.advertisedTotalPages,
                itemCount = it.itemCount,
                isComplete = it.isComplete,
                isTruncated = it.lastStatus == "TRUNCATED",
                hasMovies = it.itemCount > 0,
                isLoading = it.lastStatus == "RUNNING",
                error = it.lastError
            )
        }
    }

    override suspend fun requestCategoryHydration(
        providerId: Long,
        categoryId: Long,
        request: VodCategoryHydrationRequest
    ): Result<Unit> {
        val provider = loadCompatibilityProvider(providerId) ?: return Result.error("Provider not found")
        if (provider.type != ProviderType.STALKER_PORTAL) return Result.success(Unit)
        // Movies switched off: nothing to hydrate, and that is not an error.
        if (!provider.contentPolicy().moviesEnabled) return Result.success(Unit)
        syncManager.prioritizeStalkerIndexCategory(providerId, ContentType.MOVIE, categoryId)
        val effectiveRequest = if (request == VodCategoryHydrationRequest.COMPLETE) {
            VodCategoryHydrationRequest.OPEN
        } else request
        val current = movieCategoryHydrationDao.get(providerId, categoryId)
        val requestedPage = if (effectiveRequest == VodCategoryHydrationRequest.NEXT_PAGE) {
            ((current?.lastSuccessfulPage ?: 0) + 1).coerceAtLeast(1)
        } else null
        if (effectiveRequest == VodCategoryHydrationRequest.OPEN && (current?.lastSuccessfulPage ?: 0) > 0) {
            return Result.success(Unit)
        }
        val result = if (provider.catalogLayout == CatalogLayout.SPLIT && provider.catalogLayoutDetectionVersion > 0) {
            syncManager.hydrateSplitVodCategory(providerId, categoryId, effectiveRequest, ContentType.MOVIE)
        } else {
            val count = movieDao.getCountByCategory(providerId, categoryId).first()
            hydrateStalkerMovieCategoryToCount(
                providerId = providerId,
                categoryId = categoryId,
                provider = provider,
                requiredCount = if (effectiveRequest == VodCategoryHydrationRequest.COMPLETE) Int.MAX_VALUE else count + 1,
                localCount = count,
                hydration = current,
                loadCompletely = effectiveRequest == VodCategoryHydrationRequest.COMPLETE,
                requestedPage = requestedPage
            )
            Result.success(Unit)
        }
        return result
    }

    override fun searchMovies(providerId: Long, query: String): Flow<List<Movie>> =
        query.trim().takeIf { it.length >= MIN_SEARCH_QUERY_LENGTH || it.containsCjk() }?.toFtsPrefixQuery().let { ftsQuery ->
            if (ftsQuery.isNullOrBlank()) {
            flowOf(emptyList())
            } else combine(
                safeMovieSearchFlow(
                    source = movieDao.search(providerId, ftsQuery, SEARCH_RESULT_LIMIT),
                    fallback = { fallbackMovieSearch(providerId, query.trim(), SEARCH_RESULT_LIMIT) },
                    rawQuery = query.trim()
                ),
                preferencesRepository.parentalControlLevel
            ) { entities, level: Int ->
                if (level >= 3) {
                    entities.filter { !it.isAdult && !it.isUserProtected }
                } else {
                    entities
                }
            }.map { list ->
                list.map { it.toDomain() }
                    .rankSearchResults(query) { it.name }
            }.combine(favoriteDao.getGlobalByType(providerId, ContentType.MOVIE.name)) { movies, favorites ->
                val favoriteIds = favorites.map { it.contentId }.toSet()
                movies.map { if (it.id in favoriteIds) it.copy(isFavorite = true) else it }
            }.combine(moviePresentationSettingsFlow) { movies, settings ->
                buildPresentedMovies(movies, settings)
            }.flowOn(Dispatchers.Default)
        }

    override suspend fun getMovie(movieId: Long): Movie? =
        movieDao.getById(movieId)?.toDomain()

    override suspend fun getMovieVariants(movieId: Long): List<VodMovieVariant> =
        movieDao.getById(movieId)
            ?.toDomain()
            ?.let { movie -> attachMoviePresentation(movie).variants }
            .orEmpty()

    override suspend fun hasExplicitMovieVariantSelection(movieId: Long): Boolean {
        val movie = movieDao.getById(movieId)?.toDomain() ?: return true
        if (movie.providerId <= 0L) return true
        val settings = moviePresentationSettingsFlow.first()
        val logicalGroupId = movie.logicalGroupId?.takeIf { it.isNotBlank() }
            ?: movieLogicalGroupId(movie)
        val selectionKey = "${movie.providerId}|$logicalGroupId"
        if (selectionKey in settings.preferredVariants) return true

        val raw = loadPresentationCandidates(movie).filter { it.providerId == movie.providerId }
        val groupedMovie = buildPresentedMovies(
            movies = raw.map { it.toDomain() },
            settings = settings.copy(duplicateHandlingMode = VodDuplicateHandlingMode.GROUPED)
        ).firstOrNull { presented ->
            presented.id == movie.id || presented.variants.any { it.rawMovieId == movie.id }
        }
        val groupMovieIds = groupedMovie?.variants?.map { it.rawMovieId }.orEmpty().toSet() + movie.id
        return settings.preferredVariants.any { (key, selectedMovieId) ->
            key.startsWith("${movie.providerId}|") && selectedMovieId in groupMovieIds
        }
    }

    override suspend fun getMovieDetails(
        providerId: Long,
        movieId: Long,
        knownPresentation: MovieDetailPresentationHint?
    ): Result<Movie> {
        val movieEntity = movieDao.getById(movieId)
            ?: return Result.error("Movie not found")

        val provider = loadCompatibilityProvider(providerId)
            ?: return Result.error("Provider not found")

        // Movies switched off: return the stored movie without a detail fetch.
        if (!provider.contentPolicy().moviesEnabled) {
            return Result.success(attachMoviePresentation(movieEntity.toDomain(), knownPresentation))
        }

        if (provider.type == ProviderType.XTREAM_CODES && movieEntity.hasFreshXtreamDetails()) {
            return Result.success(attachMoviePresentation(movieEntity.toDomain(), knownPresentation))
        }

        val remoteMovieResult = try {
            val capabilitySet = when (val resolution = providerCapabilityResolver.resolve(providerId)) {
                is CapabilityResolution.Available -> resolution.capability
                is CapabilityResolution.ConfigurationError -> return Result.success(
                    attachMoviePresentation(movieEntity.toDomain(), knownPresentation)
                )
                is CapabilityResolution.Restricted -> return Result.success(
                    attachMoviePresentation(movieEntity.toDomain(), knownPresentation)
                )
                is CapabilityResolution.Unsupported -> return Result.success(
                    attachMoviePresentation(movieEntity.toDomain(), knownPresentation)
                )
            }
            val vodSource = when (val resolution = capabilitySet.vodCatalog()) {
                is CapabilityResolution.Available -> resolution.capability
                is CapabilityResolution.ConfigurationError,
                is CapabilityResolution.Restricted,
                is CapabilityResolution.Unsupported -> return Result.success(
                    attachMoviePresentation(movieEntity.toDomain(), knownPresentation)
                )
            }
            vodSource.hydrateVod(
                reference = ProviderContentReference(
                    providerId = providerId,
                    localId = movieEntity.id,
                    streamId = movieEntity.streamId
                ),
                current = movieEntity.toDomain()
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (provider.type == ProviderType.XTREAM_CODES) {
                xtreamContentIndexDao.markDetailHydrationError(
                    providerId = providerId,
                    contentType = ContentType.MOVIE.name,
                    remoteId = movieEntity.streamId.toString(),
                    errorState = "DETAIL_FAILED_RETRYABLE"
                )
            }
            return Result.success(attachMoviePresentation(movieEntity.toDomain(), knownPresentation))
        }

        return when (val remoteResult = remoteMovieResult) {
            is Result.Success -> {
                val remoteMovie = remoteResult.data
                val updatedMovie = movieEntity.copy(
                    name = remoteMovie.name.ifBlank { movieEntity.name },
                    sortName = catalogSortKey(remoteMovie.name.ifBlank { movieEntity.name }),
                    posterUrl = remoteMovie.posterUrl ?: movieEntity.posterUrl,
                    backdropUrl = remoteMovie.backdropUrl ?: movieEntity.backdropUrl,
                    categoryId = remoteMovie.categoryId ?: movieEntity.categoryId,
                    categoryName = remoteMovie.categoryName ?: movieEntity.categoryName,
                    plot = remoteMovie.plot ?: movieEntity.plot,
                    cast = remoteMovie.cast ?: movieEntity.cast,
                    director = remoteMovie.director ?: movieEntity.director,
                    genre = remoteMovie.genre ?: movieEntity.genre,
                    releaseDate = remoteMovie.releaseDate ?: movieEntity.releaseDate,
                    duration = remoteMovie.duration ?: movieEntity.duration,
                    durationSeconds = remoteMovie.durationSeconds.takeIf { it > 0 } ?: movieEntity.durationSeconds,
                    rating = if (remoteMovie.rating > 0f) remoteMovie.rating else movieEntity.rating,
                    year = remoteMovie.year ?: movieEntity.year,
                    tmdbId = remoteMovie.tmdbId ?: movieEntity.tmdbId,
                    youtubeTrailer = remoteMovie.youtubeTrailer ?: movieEntity.youtubeTrailer,
                    cacheState = CACHE_STATE_DETAIL_HYDRATED,
                    detailHydratedAt = System.currentTimeMillis()
                )
                movieDao.update(updatedMovie)
                xtreamContentIndexDao.markDetailHydrated(
                    providerId = providerId,
                    contentType = ContentType.MOVIE.name,
                    remoteId = movieEntity.streamId.toString(),
                    localContentId = movieEntity.id,
                    imageUrl = updatedMovie.posterUrl,
                    detailHydratedAt = updatedMovie.detailHydratedAt
                )
                Result.success(attachMoviePresentation((movieDao.getById(movieEntity.id) ?: updatedMovie).toDomain(), knownPresentation))
            }
            is Result.Error -> {
                if (provider.type == ProviderType.XTREAM_CODES) {
                    xtreamContentIndexDao.markDetailHydrationError(
                        providerId = providerId,
                        contentType = ContentType.MOVIE.name,
                        remoteId = movieEntity.streamId.toString(),
                        errorState = "DETAIL_FAILED_RETRYABLE"
                    )
                }
                Result.success(attachMoviePresentation(movieEntity.toDomain(), knownPresentation))
            }
            is Result.Loading -> Result.error("Unexpected loading state")
        }
    }

    override suspend fun getStreamInfo(movie: Movie): Result<StreamInfo> = try {
        val persistedMovie = movieDao.getById(movie.selectedVariantId ?: movie.id)
            ?: movieDao.getById(movie.id)
        xtreamStreamUrlResolver.resolveAndCommitMetadata(
            url = movie.streamUrl,
            fallbackProviderId = movie.providerId,
            fallbackStreamId = movie.streamId,
            fallbackContentType = ContentType.MOVIE,
            fallbackContainerExtension = movie.containerExtension
        )?.let { resolvedStream ->
            val ext = resolvedStream.containerExtension ?: movie.containerExtension
            Result.success(
                StreamInfo(
                    url = resolvedStream.url,
                    title = movie.name,
                    headers = resolvedStream.headers,
                    userAgent = resolvedStream.userAgent,
                    playbackTransportPolicy = resolvedStream.playbackTransportPolicy,
                    allowInvalidSsl = resolvedStream.allowInvalidSsl,
                    proxyHost = resolvedStream.proxyHost,
                    proxyPort = resolvedStream.proxyPort,
                    streamType = StreamType.fromContainerExtension(ext),
                    containerExtension = ext,
                    expirationTime = resolvedStream.expirationTime,
                    playbackContentKind = PlaybackContentKind.ON_DEMAND,
                    sidecarSubtitles = resolvedStream.sidecarSubtitles
                ).withM3uPlaybackMetadata(persistedMovie?.playbackMetadataJson)
            )
        } ?: Result.error("No stream URL available for movie: ${movie.name}")
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error(e.message ?: "Failed to resolve stream URL for movie: ${movie.name}", e)
    }

    override suspend fun refreshMovies(providerId: Long): Result<Unit> =
        Result.success(Unit) // Handled by ProviderRepository

    private suspend fun attachMoviePresentation(
        movie: Movie,
        knownPresentation: MovieDetailPresentationHint? = null
    ): Movie {
        val settings = moviePresentationSettingsFlow.first()
        if (settings.duplicateHandlingMode == VodDuplicateHandlingMode.SHOW_ALL) {
            return movie
        }
        knownPresentation
            ?.takeIf { hint ->
                hint.providerId == movie.providerId && hint.variants.any { variant -> variant.rawMovieId == movie.id }
            }
            ?.let { hint ->
                return attachPresentedMovie(
                    movie = movie,
                    logicalGroupId = hint.logicalGroupId,
                    variants = hint.variants,
                    duplicateConfidence = hint.duplicateConfidence
                )
            }
        val groupedMovie = buildPresentedMovies(
            movies = loadPresentationCandidates(movie).map { it.toDomain() },
            settings = settings
        ).firstOrNull { presented ->
            presented.id == movie.id || presented.variants.any { variant -> variant.rawMovieId == movie.id }
        } ?: return movie
        return attachPresentedMovie(
            movie = movie,
            logicalGroupId = groupedMovie.logicalGroupId,
            variants = groupedMovie.variants,
            duplicateConfidence = groupedMovie.duplicateConfidence,
            fallbackVariantLabel = groupedMovie.variantLabel
        )
    }

    private suspend fun loadPresentationCandidates(movie: Movie): List<com.streamvault.data.local.entity.MovieEntity> {
        movie.tmdbId?.takeIf { it > 0L }?.let { tmdbId ->
            val tmdbMatches = movieDao.getByProviderAndTmdbIdSync(movie.providerId, tmdbId)
            if (tmdbMatches.isNotEmpty()) {
                return tmdbMatches
            }
        }

        val displayYear = movieDisplayYearForDetail(movie)
        if (displayYear != null) {
            val yearMatches = movieDao.getByProviderAndYearSync(movie.providerId, displayYear.toString())
            val releaseMatches = movieDao.getByProviderAndReleaseYearPrefixSync(movie.providerId, "$displayYear%")
            val narrowed = (yearMatches + releaseMatches + listOfNotNull(movieDao.getById(movie.id))).distinctBy { it.id }
            if (narrowed.isNotEmpty()) {
                return narrowed
            }
        }

        return listOfNotNull(movieDao.getById(movie.id))
    }

    private fun attachPresentedMovie(
        movie: Movie,
        logicalGroupId: String?,
        variants: List<VodMovieVariant>,
        duplicateConfidence: VodDuplicateConfidence,
        fallbackVariantLabel: String? = null
    ): Movie {
        val selectedVariant = variants.firstOrNull { it.rawMovieId == movie.id }
        return movie.copy(
            logicalGroupId = logicalGroupId,
            selectedVariantId = movie.id,
            variants = variants,
            duplicateConfidence = duplicateConfidence,
            variantLabel = selectedVariant?.label ?: fallbackVariantLabel
        )
    }

    private fun movieDisplayYearForDetail(movie: Movie): Int? =
        movie.year?.trim()?.toIntOrNull()
            ?: movie.releaseDate?.filter(Char::isDigit)?.take(4)?.toIntOrNull()
            ?: DETAIL_YEAR_REGEX.find(movie.name)?.value?.toIntOrNull()

    private fun buildRecommendations(
        movies: List<Movie>,
        favoriteIds: Set<Long>,
        recentlyWatchedIds: Set<Long>,
        limit: Int
    ): List<Movie> {
        if (movies.isEmpty()) return emptyList()

        val seedMovies = movies.filter { movie -> movie.id in favoriteIds || movie.id in recentlyWatchedIds }
        val excludedIds = favoriteIds + recentlyWatchedIds

        if (seedMovies.isEmpty()) {
            return movies
                .sortedWith(compareByDescending<Movie> { it.rating }.thenByDescending(::movieReleaseScore).thenBy { it.name.lowercase() })
                .take(limit)
        }

        return movies
            .asSequence()
            .filterNot { movie -> movie.id in excludedIds }
            .map { movie -> movie to recommendationScore(movie, seedMovies, favoriteIds) }
            .filter { (_, score) -> score > 0f }
            .sortedWith(
                compareByDescending<Pair<Movie, Float>> { it.second }
                    .thenByDescending { it.first.rating }
                    .thenByDescending { movieReleaseScore(it.first) }
                    .thenBy { it.first.name.lowercase() }
            )
            .map { it.first }
            .take(limit)
            .toList()
            .ifEmpty {
                movies
                    .filterNot { movie -> movie.id in excludedIds }
                    .sortedWith(compareByDescending<Movie> { it.rating }.thenByDescending(::movieReleaseScore).thenBy { it.name.lowercase() })
                    .take(limit)
            }
    }

    private fun buildRelatedContent(
        target: Movie,
        candidates: List<Movie>,
        limit: Int
    ): List<Movie> {
        return candidates
            .asSequence()
            .map { movie -> movie to relatedScore(target, movie) }
            .filter { (_, score) -> score > 0f }
            .sortedWith(
                compareByDescending<Pair<Movie, Float>> { it.second }
                    .thenByDescending { it.first.rating }
                    .thenByDescending { movieReleaseScore(it.first) }
                    .thenBy { it.first.name.lowercase() }
            )
            .map { it.first }
            .take(limit)
            .toList()
    }

    private fun recommendationScore(candidate: Movie, seedMovies: List<Movie>, favoriteIds: Set<Long>): Float {
        val candidateGenres = metadataTokens(candidate.genre)
        val candidateCast = metadataTokens(candidate.cast)
        val candidateDirector = metadataTokens(candidate.director)
        var score = if (candidate.id in favoriteIds) -2f else 0f

        seedMovies.forEach { seed ->
            score += tokenOverlap(candidateGenres, metadataTokens(seed.genre)) * 4f
            score += tokenOverlap(candidateCast, metadataTokens(seed.cast)) * 2.5f
            score += tokenOverlap(candidateDirector, metadataTokens(seed.director)) * 2f
            if (candidate.categoryId != null && candidate.categoryId == seed.categoryId) {
                score += 1.5f
            }
        }

        score += candidate.rating * 0.35f
        score += movieReleaseScore(candidate) * 0.0001f
        return score
    }

    private fun relatedScore(target: Movie, candidate: Movie): Float {
        val genreScore = tokenOverlap(metadataTokens(target.genre), metadataTokens(candidate.genre)) * 5f
        val castScore = tokenOverlap(metadataTokens(target.cast), metadataTokens(candidate.cast)) * 3f
        val directorScore = tokenOverlap(metadataTokens(target.director), metadataTokens(candidate.director)) * 2f
        val categoryScore = if (target.categoryId != null && target.categoryId == candidate.categoryId) 1.5f else 0f
        val yearScore = if (target.year != null && target.year == candidate.year) 0.75f else 0f

        return genreScore + castScore + directorScore + categoryScore + yearScore + (candidate.rating * 0.25f)
    }

    private fun metadataTokens(value: String?): Set<String> =
        value.orEmpty()
            .lowercase()
            .split(',', '/', '|')
            .flatMap { chunk -> chunk.split(' ') }
            .map { it.trim() }
            .filter { it.length >= 3 }
            .toSet()

    private fun tokenOverlap(left: Set<String>, right: Set<String>): Float {
        if (left.isEmpty() || right.isEmpty()) return 0f
        return left.intersect(right).size.toFloat()
    }

    private fun movieBrowseSource(query: LibraryBrowseQuery): Flow<List<Movie>> {
        val normalizedSearch = query.searchQuery.trim()
        val fetchLimit = browseFetchLimit(query)
        val fastFlow: Flow<List<Movie>>? = when {
            (normalizedSearch.length >= MIN_SEARCH_QUERY_LENGTH || normalizedSearch.containsCjk()) -> {
                val ftsQuery = normalizedSearch.toFtsPrefixQuery() ?: return flowOf(emptyList())
                query.categoryId?.let { categoryId ->
                    combine(
                        safeMovieSearchFlow(
                            source = movieDao.searchByCategory(query.providerId, categoryId, ftsQuery, SEARCH_OVERSAMPLE_LIMIT),
                            fallback = {
                                fallbackMovieSearch(
                                    query.providerId,
                                    normalizedSearch,
                                    SEARCH_OVERSAMPLE_LIMIT,
                                    categoryId
                                )
                            },
                            rawQuery = normalizedSearch
                        ),
                        preferencesRepository.parentalControlLevel
                    ) { entities, level ->
                        if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                    }.map { entities ->
                        entities.map { it.toDomain() }
                            .rankSearchResults(normalizedSearch) { it.name }
                    }
                } ?: combine(
                    safeMovieSearchFlow(
                        source = movieDao.search(query.providerId, ftsQuery, SEARCH_RESULT_LIMIT),
                        fallback = {
                            fallbackMovieSearch(query.providerId, normalizedSearch, SEARCH_RESULT_LIMIT)
                        },
                        rawQuery = normalizedSearch
                    ),
                    preferencesRepository.parentalControlLevel
                ) { entities, level ->
                    if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                }.map { entities ->
                    entities.map { it.toDomain() }
                        .rankSearchResults(normalizedSearch) { it.name }
                }
            }
            query.filterBy.type in setOf(LibraryFilterType.ALL, LibraryFilterType.TOP_RATED, LibraryFilterType.RECENTLY_UPDATED) &&
                query.sortBy in setOf(LibrarySortBy.LIBRARY, LibrarySortBy.TITLE, LibrarySortBy.RELEASE, LibrarySortBy.UPDATED, LibrarySortBy.RATING) -> {
                when {
                    query.sortBy == LibrarySortBy.RATING || query.filterBy.type == LibraryFilterType.TOP_RATED -> {
                        query.categoryId?.let { categoryId ->
                            flow {
                                ensureXtreamCategoryLoaded(query.providerId, categoryId, fetchIfMissing = true, refreshStaleInBackground = true, requiredCount = fetchLimit)
                                emitAll(
                                    combine(
                                        movieDao.getTopRatedByCategoryPreview(query.providerId, categoryId, fetchLimit),
                                        preferencesRepository.parentalControlLevel
                                    ) { entities, level ->
                                        if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                                    }.map { entities -> entities.map { it.toDomain() } }
                                )
                            }
                        } ?: combine(
                            movieDao.getTopRatedPreview(query.providerId, fetchLimit),
                            preferencesRepository.parentalControlLevel
                        ) { entities, level ->
                            if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                        }.map { entities -> entities.map { it.toDomain() } }
                    }
                    query.sortBy == LibrarySortBy.RELEASE -> {
                        query.categoryId?.let { categoryId ->
                            flow {
                                ensureXtreamCategoryLoaded(query.providerId, categoryId, fetchIfMissing = true, refreshStaleInBackground = true, requiredCount = fetchLimit)
                                emitAll(
                                    combine(
                                        movieDao.getReleasedByCategoryPreview(query.providerId, categoryId, fetchLimit),
                                        preferencesRepository.parentalControlLevel
                                    ) { entities, level ->
                                        if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                                    }.map { entities -> entities.map { it.toDomain() } }
                                )
                            }
                        } ?: combine(
                            movieDao.getReleasedPreview(query.providerId, fetchLimit),
                            preferencesRepository.parentalControlLevel
                        ) { entities, level ->
                            if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                        }.map { entities -> entities.map { it.toDomain() } }
                    }
                    query.sortBy == LibrarySortBy.UPDATED || query.filterBy.type == LibraryFilterType.RECENTLY_UPDATED -> {
                        query.categoryId?.let { categoryId ->
                            flow {
                                ensureXtreamCategoryLoaded(query.providerId, categoryId, fetchIfMissing = true, refreshStaleInBackground = true, requiredCount = fetchLimit)
                                emitAll(
                                    combine(
                                        movieDao.getFreshByCategoryPreview(query.providerId, categoryId, fetchLimit),
                                        preferencesRepository.parentalControlLevel
                                    ) { entities, level ->
                                        if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                                    }.map { entities -> entities.map { it.toDomain() } }
                                )
                            }
                        } ?: combine(
                            movieDao.getFreshPreview(query.providerId, fetchLimit),
                            preferencesRepository.parentalControlLevel
                        ) { entities, level ->
                            if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                        }.map { entities -> entities.map { it.toDomain() } }
                    }
                    else -> {
                        query.categoryId?.let { categoryId ->
                            flow {
                                ensureXtreamCategoryLoaded(query.providerId, categoryId, fetchIfMissing = true, refreshStaleInBackground = true, requiredCount = fetchLimit)
                                emitAll(
                                    combine(
                                        movieDao.getByCategoryPage(query.providerId, categoryId, fetchLimit, 0),
                                        preferencesRepository.parentalControlLevel
                                    ) { entities, level ->
                                        if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                                    }.map { entities -> entities.map { it.toDomain() } }
                                )
                            }
                        } ?: combine(
                            movieDao.getByProviderPage(query.providerId, fetchLimit, 0),
                            preferencesRepository.parentalControlLevel
                        ) { entities, level ->
                            if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                        }.map { entities -> entities.map { it.toDomain() } }
                    }
                }
            }
            normalizedSearch.isBlank() &&
                query.filterBy.type == LibraryFilterType.FAVORITES &&
                query.sortBy in setOf(LibrarySortBy.LIBRARY, LibrarySortBy.TITLE) -> {
                query.categoryId?.let { categoryId ->
                    flow {
                        ensureXtreamCategoryLoaded(query.providerId, categoryId, fetchIfMissing = true, refreshStaleInBackground = true, requiredCount = fetchLimit)
                        emitAll(
                            combine(
                                movieDao.getFavoritesByCategoryPage(query.providerId, categoryId, fetchLimit, 0),
                                preferencesRepository.parentalControlLevel
                            ) { entities, level ->
                                if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                            }.map { entities -> entities.map { it.toDomain() } }
                        )
                    }
                } ?: combine(
                    movieDao.getFavoritesByProviderPage(query.providerId, fetchLimit, 0),
                    preferencesRepository.parentalControlLevel
                ) { entities, level ->
                    if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                }.map { entities -> entities.map { it.toDomain() } }
            }
            normalizedSearch.isBlank() &&
                query.filterBy.type == LibraryFilterType.IN_PROGRESS &&
                query.sortBy in setOf(LibrarySortBy.LIBRARY, LibrarySortBy.TITLE) -> {
                query.categoryId?.let { categoryId ->
                    flow {
                        ensureXtreamCategoryLoaded(query.providerId, categoryId, fetchIfMissing = true, refreshStaleInBackground = true, requiredCount = fetchLimit)
                        emitAll(
                            combine(
                                movieDao.getInProgressByCategoryPage(query.providerId, categoryId, fetchLimit, 0),
                                preferencesRepository.parentalControlLevel
                            ) { entities, level ->
                                if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                            }.map { entities -> entities.map { it.toDomain() } }
                        )
                    }
                } ?: combine(
                    movieDao.getInProgressByProviderPage(query.providerId, fetchLimit, 0),
                    preferencesRepository.parentalControlLevel
                ) { entities, level ->
                    if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                }.map { entities -> entities.map { it.toDomain() } }
            }
            normalizedSearch.isBlank() &&
                query.filterBy.type == LibraryFilterType.UNWATCHED &&
                query.sortBy in setOf(LibrarySortBy.LIBRARY, LibrarySortBy.TITLE) -> {
                query.categoryId?.let { categoryId ->
                    flow {
                        ensureXtreamCategoryLoaded(query.providerId, categoryId, fetchIfMissing = true, refreshStaleInBackground = true, requiredCount = fetchLimit)
                        emitAll(
                            combine(
                                movieDao.getUnwatchedByCategoryPage(query.providerId, categoryId, fetchLimit, 0),
                                preferencesRepository.parentalControlLevel
                            ) { entities, level ->
                                if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                            }.map { entities -> entities.map { it.toDomain() } }
                        )
                    }
                } ?: combine(
                    movieDao.getUnwatchedByProviderPage(query.providerId, fetchLimit, 0),
                    preferencesRepository.parentalControlLevel
                ) { entities, level ->
                    if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                }.map { entities -> entities.map { it.toDomain() } }
            }
            normalizedSearch.isBlank() &&
                query.filterBy.type == LibraryFilterType.ALL &&
                query.sortBy == LibrarySortBy.WATCH_COUNT -> {
                query.categoryId?.let { categoryId ->
                    flow {
                        ensureXtreamCategoryLoaded(query.providerId, categoryId, fetchIfMissing = true, refreshStaleInBackground = true, requiredCount = fetchLimit)
                        emitAll(
                            combine(
                                movieDao.getByRecentActivityCategoryPage(query.providerId, categoryId, fetchLimit, 0),
                                preferencesRepository.parentalControlLevel
                            ) { entities, level ->
                                if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                            }.map { entities -> entities.map { it.toDomain() } }
                        )
                    }
                } ?: combine(
                    movieDao.getByRecentActivityProviderPage(query.providerId, fetchLimit, 0),
                    preferencesRepository.parentalControlLevel
                ) { entities, level ->
                    if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                }.map { entities -> entities.map { it.toDomain() } }
            }
            else -> null
        }

        val categoryId = query.categoryId
        return fastFlow ?: flow {
            categoryId?.let {
                ensureXtreamCategoryLoaded(
                    query.providerId,
                    it,
                    fetchIfMissing = true,
                    refreshStaleInBackground = true,
                    requiredCount = fetchLimit
                )
            }
            val source = if (categoryId == null) {
                movieDao.getByProviderPage(query.providerId, fetchLimit, 0)
            } else {
                movieDao.getByCategoryPage(query.providerId, categoryId, fetchLimit, 0)
            }
            emitAll(
                combine(
                    source,
                    preferencesRepository.parentalControlLevel
                ) { entities, level ->
                    if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                }.map { entities -> entities.map { it.toDomain() } }
            )
        }
    }

    private fun movieBrowseTotalCount(query: LibraryBrowseQuery): Flow<Int> {
        val normalizedSearch = query.searchQuery.trim()
        return when {
            (normalizedSearch.length >= MIN_SEARCH_QUERY_LENGTH || normalizedSearch.containsCjk()) -> movieBrowseSource(query).map { it.size }
            normalizedSearch.isBlank() &&
                query.filterBy.type == LibraryFilterType.FAVORITES &&
                query.sortBy in setOf(LibrarySortBy.LIBRARY, LibrarySortBy.TITLE) -> {
                query.categoryId?.let { categoryId ->
                    movieDao.getFavoriteCountByCategory(query.providerId, categoryId)
                } ?: movieDao.getFavoriteCountByProvider(query.providerId)
            }
            normalizedSearch.isBlank() &&
                query.filterBy.type == LibraryFilterType.IN_PROGRESS &&
                query.sortBy in setOf(LibrarySortBy.LIBRARY, LibrarySortBy.TITLE) -> {
                query.categoryId?.let { categoryId ->
                    movieDao.getInProgressCountByCategory(query.providerId, categoryId)
                } ?: movieDao.getInProgressCountByProvider(query.providerId)
            }
            normalizedSearch.isBlank() &&
                query.filterBy.type == LibraryFilterType.UNWATCHED &&
                query.sortBy in setOf(LibrarySortBy.LIBRARY, LibrarySortBy.TITLE) -> {
                query.categoryId?.let { categoryId ->
                    movieDao.getUnwatchedCountByCategory(query.providerId, categoryId)
                } ?: movieDao.getUnwatchedCountByProvider(query.providerId)
            }
            normalizedSearch.isBlank() &&
                query.filterBy.type == LibraryFilterType.ALL &&
                query.sortBy == LibrarySortBy.WATCH_COUNT -> {
                query.categoryId?.let { categoryId ->
                    movieDao.getCountByCategory(query.providerId, categoryId)
                } ?: movieDao.getCount(query.providerId)
            }
            normalizedSearch.isBlank() && query.filterBy.type == LibraryFilterType.TOP_RATED -> {
                query.categoryId?.let { categoryId ->
                    movieDao.getTopRatedCountByCategory(query.providerId, categoryId)
                } ?: movieDao.getTopRatedCountByProvider(query.providerId)
            }
            normalizedSearch.isBlank() && query.filterBy.type == LibraryFilterType.RECENTLY_UPDATED -> {
                query.categoryId?.let { categoryId ->
                    movieDao.getFreshCountByCategory(query.providerId, categoryId)
                } ?: movieDao.getFreshCountByProvider(query.providerId)
            }
            query.filterBy.type in setOf(LibraryFilterType.ALL, LibraryFilterType.TOP_RATED, LibraryFilterType.RECENTLY_UPDATED) &&
                query.sortBy in setOf(LibrarySortBy.LIBRARY, LibrarySortBy.TITLE, LibrarySortBy.RELEASE, LibrarySortBy.UPDATED, LibrarySortBy.RATING) -> {
                query.categoryId?.let { categoryId ->
                    movieDao.getCountByCategory(query.providerId, categoryId)
                } ?: movieDao.getCount(query.providerId)
            }
            else -> movieBrowseSource(query).map { it.size }
        }
    }

    private fun browseFetchLimit(query: LibraryBrowseQuery): Int =
        (query.offset + query.limit + BROWSE_WINDOW_BUFFER).coerceAtMost(SEARCH_RESULT_LIMIT)

    private suspend fun fetchMovieBrowseResult(query: LibraryBrowseQuery): PagedResult<Movie> {
        val normalizedSearch = query.searchQuery.trim()
        val presentationSettings = moviePresentationSettingsFlow.first()
        if ((normalizedSearch.length >= MIN_SEARCH_QUERY_LENGTH || normalizedSearch.containsCjk()) && supportsFastMovieSearchBrowse(query)) {
            return fetchFastMovieSearchBrowseResult(query, normalizedSearch, presentationSettings)
        }

        if ((normalizedSearch.length >= MIN_SEARCH_QUERY_LENGTH || normalizedSearch.containsCjk())) {
            val searchResults = movieBrowseSource(query).first()
            val favoriteIds = favoriteDao.getAllByType(query.providerId, ContentType.MOVIE.name)
                .first()
                .asSequence()
                .filter { it.groupId == null }
                .map { it.contentId }
                .toSet()
            val history = playbackHistoryDao.getByProvider(query.providerId).first()
            val inProgressIds = history
                .asSequence()
                .filter { it.contentType == ContentType.MOVIE }
                .filter { it.resumePositionMs > 0L && (it.totalDurationMs <= 0L || !moviePlaybackComplete(it.resumePositionMs, it.totalDurationMs)) }
                .map { it.contentId }
                .toSet()
            val lastWatchedAtById = history
                .asSequence()
                .filter { it.contentType == ContentType.MOVIE }
                .associate { it.contentId to it.lastWatchedAt }
            val filteredResults = applyMovieBrowseQuery(
                movies = searchResults,
                query = query,
                favoriteIds = favoriteIds,
                inProgressIds = inProgressIds,
                lastWatchedAtById = lastWatchedAtById
            ).let { results -> buildPresentedMovies(results, presentationSettings) }
            val items = filteredResults.drop(query.offset).take(query.limit)

            return PagedResult(
                items = items,
                totalCount = filteredResults.size,
                offset = query.offset,
                limit = query.limit,
                hasMoreRemote = false
            )
        }

        val rawTotalCount = movieBrowseTotalCount(query).first()
        val favoriteIds = favoriteDao.getAllByType(query.providerId, ContentType.MOVIE.name)
            .first()
            .asSequence()
            .filter { it.groupId == null }
            .map { it.contentId }
            .toSet()

        val useCursor = supportsCursorBrowse(query)
        val groupBeforePaging = presentationSettings.duplicateHandlingMode != VodDuplicateHandlingMode.SHOW_ALL &&
            (useCursor || (query.searchQuery.isBlank() && query.filterBy.type == LibraryFilterType.ALL &&
                query.sortBy == LibrarySortBy.RELEASE))
        val cursorWindow = if (groupBeforePaging) {
            fetchGroupedMovieWindow(query, favoriteIds, presentationSettings)
        } else if (useCursor) {
            fetchMovieCursorWindow(query, favoriteIds, presentationSettings)
        } else {
            null
        }
        val items = cursorWindow?.items ?: run {
            val movies = movieBrowseSource(query).first()
            val history = playbackHistoryDao.getByProvider(query.providerId).first()
            val inProgressIds = history
                .asSequence()
                .filter { it.contentType == ContentType.MOVIE }
                .filter { it.resumePositionMs > 0L && (it.totalDurationMs <= 0L || !moviePlaybackComplete(it.resumePositionMs, it.totalDurationMs)) }
                .map { it.contentId }
                .toSet()
            val lastWatchedAtById = history
                .asSequence()
                .filter { it.contentType == ContentType.MOVIE }
                .associate { it.contentId to it.lastWatchedAt }

            applyMovieBrowseQuery(
                movies = movies,
                query = query,
                favoriteIds = favoriteIds,
                inProgressIds = inProgressIds,
                lastWatchedAtById = lastWatchedAtById
            ).let { results -> buildPresentedMovies(results, presentationSettings) }
                .drop(query.offset)
                .take(query.limit)
        }

        val totalCount = if (cursorWindow != null) {
            if (cursorWindow.exhausted) cursorWindow.totalVisibleCount else rawTotalCount
        } else if (presentationSettings.duplicateHandlingMode == VodDuplicateHandlingMode.SHOW_ALL) {
            rawTotalCount
        } else {
            val movies = movieBrowseSource(query).first()
            val history = playbackHistoryDao.getByProvider(query.providerId).first()
            val inProgressIds = history
                .asSequence()
                .filter { it.contentType == ContentType.MOVIE }
                .filter { it.resumePositionMs > 0L && (it.totalDurationMs <= 0L || !moviePlaybackComplete(it.resumePositionMs, it.totalDurationMs)) }
                .map { it.contentId }
                .toSet()
            val lastWatchedAtById = history
                .asSequence()
                .filter { it.contentType == ContentType.MOVIE }
                .associate { it.contentId to it.lastWatchedAt }
            buildPresentedMovies(
                applyMovieBrowseQuery(
                    movies = movies,
                    query = query,
                    favoriteIds = favoriteIds,
                    inProgressIds = inProgressIds,
                    lastWatchedAtById = lastWatchedAtById
                ),
                presentationSettings
            ).size
        }

        val hasMoreRemote = query.categoryId?.let { categoryId ->
                val provider = loadCompatibilityProvider(query.providerId)
            if (provider?.type == ProviderType.STALKER_PORTAL) {
                movieCategoryHydrationDao.get(query.providerId, categoryId)?.let { !it.isComplete } ?: false
            } else {
                false
            }
        } ?: false

        return PagedResult(
            items = items,
            totalCount = totalCount,
            offset = query.offset,
            limit = query.limit,
            hasMoreRemote = hasMoreRemote
        )
    }

    private suspend fun fetchFastMovieSearchBrowseResult(
        query: LibraryBrowseQuery,
        normalizedSearch: String,
        presentationSettings: VodPresentationSettings
    ): PagedResult<Movie> {
        val ftsQuery = normalizedSearch.toFtsPrefixQuery() ?: return PagedResult(
            items = emptyList(),
            totalCount = 0,
            offset = query.offset,
            limit = query.limit
        )
        val includeProtected = if (preferencesRepository.parentalControlLevel.first() >= 3) 0 else 1
        val grouping = presentationSettings.duplicateHandlingMode != VodDuplicateHandlingMode.SHOW_ALL
        val pageLimit = if (grouping) {
            ((query.offset.toLong() + query.limit + 1) * MAX_VOD_GROUP_MEMBERS)
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        } else query.limit + 1
        val rawOffset = if (grouping) 0 else query.offset
        val rows = query.categoryId?.let { categoryId ->
            movieDao.searchByCategoryPage(
                providerId = query.providerId,
                categoryId = categoryId,
                query = ftsQuery,
                rawQuery = normalizedSearch,
                prefixLike = normalizedSearch.toSqlPrefixLikePattern(),
                includeProtected = includeProtected,
                limit = pageLimit,
                offset = rawOffset
            )
        } ?: movieDao.searchPage(
            providerId = query.providerId,
            query = ftsQuery,
            rawQuery = normalizedSearch,
            prefixLike = normalizedSearch.toSqlPrefixLikePattern(),
            includeProtected = includeProtected,
            limit = pageLimit,
            offset = rawOffset
        )
        val favoriteIds = favoriteDao.getAllByType(query.providerId, ContentType.MOVIE.name)
            .first()
            .asSequence()
            .filter { it.groupId == null }
            .map { it.contentId }
            .toSet()
        val hiddenCategories = if (grouping && query.categoryId == null) {
            preferencesRepository.getHiddenCategoryIds(query.providerId, ContentType.MOVIE).first()
        } else emptySet()
        val candidates = rows.filterNot { it.categoryId in hiddenCategories }.map { it.toDomain() }
            .map { if (it.id in favoriteIds) it.copy(isFavorite = true) else it }
        val presented = buildPresentedMovies(candidates, presentationSettings)
        val items = presented.drop(if (grouping) query.offset else 0).take(query.limit)
        val hasMore = if (grouping) presented.size > query.offset + query.limit else rows.size > query.limit

        return PagedResult(
            items = items,
            totalCount = if (grouping && rows.size < pageLimit) presented.size
                else query.offset + items.size + if (hasMore) 1 else 0,
            offset = query.offset,
            limit = query.limit,
            hasMoreRemote = hasMore
        )
    }

    /** Pages over stored duplicate groups. Null when the index is unavailable. */
    private suspend fun indexedMovieWindow(
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        settings: VodPresentationSettings,
        hideProtected: Boolean,
        hiddenCategories: Set<Long>
    ): CursorWindowResult<Movie>? {
        val page = vodGroupIndex.page(
            ContentType.MOVIE,
            VodGroupPageRequest(
                providerId = query.providerId,
                categoryId = query.categoryId,
                hideProtected = hideProtected,
                sortBy = query.sortBy.name,
                hiddenCategoryIds = hiddenCategories,
                includeLikely = settings.duplicateHandlingMode == VodDuplicateHandlingMode.GROUPED,
                offset = query.offset,
                limit = query.limit
            )
        ) ?: return null
        val byId = getMoviesByIds(page.slots.flatMap { it.memberIds }).first().associateBy { it.id }
        val items = page.slots.mapNotNull { slot ->
            val members = slot.memberIds.mapNotNull(byId::get)
                .map { if (it.id in favoriteIds) it.copy(isFavorite = true) else it }
            val confidence = slot.confidence
            when {
                members.isEmpty() -> null
                members.size == 1 || confidence == null -> members.first()
                else -> presentMovieGroup(members, confidence, settings)
            }
        }
        return CursorWindowResult(items = items, totalVisibleCount = page.totalCount, exhausted = true)
    }

    private suspend fun fetchGroupedMovieWindow(
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        settings: VodPresentationSettings
    ): CursorWindowResult<Movie> {
        val hideProtected = preferencesRepository.parentalControlLevel.first() >= 3
        val hiddenCategories = if (query.categoryId == null) {
            preferencesRepository.getHiddenCategoryIds(query.providerId, ContentType.MOVIE).first()
        } else emptySet()
        indexedMovieWindow(query, favoriteIds, settings, hideProtected, hiddenCategories)?.let { return it }
        val orderedRows = movieDao.getGroupingRows(query.providerId, query.categoryId, hideProtected, query.sortBy.name)
            .asSequence()
            .filterNot { it.categoryId in hiddenCategories }
            .map {
                Movie(
                    id = it.id, name = it.name, providerId = query.providerId,
                    tmdbId = it.tmdbId, releaseDate = it.releaseDate, year = it.year, durationSeconds = it.durationSeconds
                )
            }.toList()
        val groups = findMovieGroups(orderedRows, settings.duplicateHandlingMode)
        val (ids, totalCount) = pageVodGroups(orderedRows, Movie::id, groups, query.offset, query.limit)
        val byId = getMoviesByIds(ids).first().associateBy { it.id }
        val ordered = ids.mapNotNull { id ->
            byId[id]?.takeIf {
                (query.sortBy != LibrarySortBy.RATING || it.rating > 0) &&
                    (!hideProtected || !it.isAdult && !it.isUserProtected) && it.categoryId !in hiddenCategories &&
                    (query.categoryId == null || it.categoryId == query.categoryId)
            }?.let { if (id in favoriteIds) it.copy(isFavorite = true) else it }
        }
        return CursorWindowResult(
            items = buildPresentedMovies(ordered, settings),
            totalVisibleCount = totalCount,
            exhausted = true
        )
    }

    private suspend fun fetchMovieCursorWindow(
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        presentationSettings: VodPresentationSettings
    ): CursorWindowResult<Movie> {
        val parentalLevel = preferencesRepository.parentalControlLevel.first()
        val targetVisibleCount = (query.offset + query.limit).coerceAtLeast(query.limit)
        val collected = ArrayList<Movie>(targetVisibleCount)

        val exhausted = when {
            query.filterBy.type == LibraryFilterType.ALL &&
                query.sortBy == LibrarySortBy.LIBRARY -> {
                collectMoviePages<FreshCursor>(query, parentalLevel, collected, favoriteIds,
                    presentationSettings,
                    extractCursor = { FreshCursor(it.addedAt, it.name, it.id) }
                ) { limit, cursor ->
                    loadMovieFreshPage(query, limit, cursor)
                }
            }
            query.filterBy.type == LibraryFilterType.ALL &&
                query.sortBy == LibrarySortBy.TITLE -> {
                collectMoviePages<NameCursor>(query, parentalLevel, collected, favoriteIds,
                    presentationSettings,
                    extractCursor = { NameCursor(it.name, it.id) }
                ) { limit, cursor ->
                    loadMovieNamePage(query, limit, cursor)
                }
            }
            (query.sortBy == LibrarySortBy.RATING || query.filterBy.type == LibraryFilterType.TOP_RATED) -> {
                collectMoviePages<RatingCursor>(query, parentalLevel, collected, favoriteIds,
                    presentationSettings,
                    extractCursor = { RatingCursor(it.rating, it.name, it.id) }
                ) { limit, cursor ->
                    loadMovieRatingPage(query, limit, cursor)
                }
            }
            query.sortBy == LibrarySortBy.UPDATED ||
                query.filterBy.type == LibraryFilterType.RECENTLY_UPDATED -> {
                collectMoviePages<FreshCursor>(query, parentalLevel, collected, favoriteIds,
                    presentationSettings,
                    extractCursor = { FreshCursor(it.addedAt, it.name, it.id) }
                ) { limit, cursor ->
                    loadMovieFreshPage(query, limit, cursor)
                }
            }
            else -> true
        }

        val presented = buildPresentedMovies(collected, presentationSettings)
        return CursorWindowResult(
            items = presented.drop(query.offset).take(query.limit),
            totalVisibleCount = presented.size,
            exhausted = exhausted
        )
    }

    private suspend fun <C> collectMoviePages(
        query: LibraryBrowseQuery,
        parentalLevel: Int,
        collected: MutableList<Movie>,
        favoriteIds: Set<Long>,
        presentationSettings: VodPresentationSettings,
        extractCursor: (MovieBrowseEntity) -> C,
        loadPage: suspend (limit: Int, cursor: C?) -> List<MovieBrowseEntity>
    ): Boolean {
        var cursor: C? = null
        val targetVisibleCount = (query.offset + query.limit).coerceAtLeast(query.limit)
        while (presentedMovieCount(collected, presentationSettings) < targetVisibleCount) {
            val batch = loadPage(CURSOR_BATCH_SIZE, cursor)
            if (batch.isEmpty()) {
                return true
            }
            val visibleBatch = if (parentalLevel >= 3) {
                batch.filterNot { it.isAdult || it.isUserProtected }
            } else {
                batch
            }
            collected += visibleBatch.map { entity ->
                val movie = entity.toDomain()
                if (movie.id in favoriteIds) movie.copy(isFavorite = true) else movie
            }
            if (batch.size < CURSOR_BATCH_SIZE) {
                return true
            }
            cursor = extractCursor(batch.last())
        }
        return false
    }

    private fun presentedMovieCount(
        movies: List<Movie>,
        presentationSettings: VodPresentationSettings
    ): Int = if (presentationSettings.duplicateHandlingMode == VodDuplicateHandlingMode.SHOW_ALL) {
        movies.size
    } else {
        buildPresentedMovies(movies, presentationSettings).size
    }

    private suspend fun loadMovieNamePage(query: LibraryBrowseQuery, limit: Int, cursor: NameCursor?): List<MovieBrowseEntity> {
        val categoryId = query.categoryId
        return if (categoryId == null) {
            if (cursor == null) movieDao.getByProviderCursorPage(query.providerId, limit)
            else movieDao.getByProviderCursorPageAfter(query.providerId, catalogSortKey(cursor.name), cursor.id, limit)
        } else {
            if (cursor == null) movieDao.getByCategoryCursorPage(query.providerId, categoryId, limit)
            else movieDao.getByCategoryCursorPageAfter(query.providerId, categoryId, catalogSortKey(cursor.name), cursor.id, limit)
        }
    }

    private suspend fun loadMovieRatingPage(query: LibraryBrowseQuery, limit: Int, cursor: RatingCursor?): List<MovieBrowseEntity> {
        val categoryId = query.categoryId
        return if (categoryId == null) {
            if (cursor == null) movieDao.getTopRatedCursorPage(query.providerId, limit)
            else movieDao.getTopRatedCursorPageAfter(query.providerId, cursor.rating, cursor.name, cursor.id, limit)
        } else {
            if (cursor == null) movieDao.getTopRatedByCategoryCursorPage(query.providerId, categoryId, limit)
            else movieDao.getTopRatedByCategoryCursorPageAfter(query.providerId, categoryId, cursor.rating, cursor.name, cursor.id, limit)
        }
    }

    private suspend fun loadMovieFreshPage(query: LibraryBrowseQuery, limit: Int, cursor: FreshCursor?): List<MovieBrowseEntity> {
        val categoryId = query.categoryId
        return if (categoryId == null) {
            if (cursor == null) movieDao.getFreshCursorPage(query.providerId, limit)
            else movieDao.getFreshCursorPageAfter(query.providerId, cursor.addedAt, cursor.name, cursor.id, limit)
        } else {
            if (cursor == null) movieDao.getFreshByCategoryCursorPage(query.providerId, categoryId, limit)
            else movieDao.getFreshByCategoryCursorPageAfter(
                query.providerId,
                categoryId,
                cursor.addedAt,
                cursor.name,
                cursor.id,
                limit
            )
        }
    }

    private fun supportsCursorBrowse(query: LibraryBrowseQuery): Boolean {
        if (query.searchQuery.isNotBlank()) return false
        return when {
            query.filterBy.type == LibraryFilterType.ALL &&
                query.sortBy in setOf(
                    LibrarySortBy.LIBRARY,
                    LibrarySortBy.TITLE,
                    LibrarySortBy.UPDATED,
                    LibrarySortBy.RATING
                ) -> true
            else -> false
        }
    }

    private fun applyMovieBrowseQuery(
        movies: List<Movie>,
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        inProgressIds: Set<Long>,
        lastWatchedAtById: Map<Long, Long>
    ): List<Movie> {
        val withFavoriteState = movies.map { movie ->
            movie.copy(isFavorite = movie.id in favoriteIds)
        }
        val filtered = withFavoriteState.filter { movie ->
            movieMatchesFilter(movie, query.filterBy.type, inProgressIds) && movieMatchesSearch(movie, query.searchQuery)
        }

        val sorted = when (query.sortBy) {
            LibrarySortBy.LIBRARY -> filtered
            LibrarySortBy.TITLE -> filtered.sortedBy { it.name.lowercase() }
            LibrarySortBy.RELEASE -> filtered.sortedByDescending(::movieReleaseScore)
            LibrarySortBy.UPDATED -> filtered.sortedByDescending(::movieAddedScore)
            LibrarySortBy.RATING -> filtered.sortedByDescending { it.rating }
            LibrarySortBy.WATCH_COUNT -> filtered.sortedWith(
                compareByDescending<Movie> { lastWatchedAtById[it.id] ?: 0L }
                    .thenBy { it.name }
                    .thenBy { it.id }
            )
        }

        return if (query.searchQuery.isBlank() || query.sortBy != LibrarySortBy.LIBRARY) {
            sorted
        } else {
            sorted.rankSearchResults(query.searchQuery) { it.name }
        }
    }

    private fun supportsFastMovieSearchBrowse(query: LibraryBrowseQuery): Boolean =
        query.filterBy.type == LibraryFilterType.ALL &&
            query.sortBy in setOf(LibrarySortBy.LIBRARY, LibrarySortBy.TITLE)

    private fun movieMatchesFilter(movie: Movie, filterType: LibraryFilterType, inProgressIds: Set<Long>): Boolean = when (filterType) {
        LibraryFilterType.ALL -> true
        LibraryFilterType.FAVORITES -> movie.isFavorite
        LibraryFilterType.IN_PROGRESS -> movie.id in inProgressIds || movieIsInProgress(movie)
        LibraryFilterType.UNWATCHED -> movie.id !in inProgressIds && movie.watchProgress <= 0L
        LibraryFilterType.TOP_RATED -> movie.rating > 0f
        LibraryFilterType.RECENTLY_UPDATED -> movieAddedScore(movie) > 0L
    }

    private fun movieMatchesSearch(movie: Movie, searchQuery: String): Boolean {
        val normalizedQuery = SearchTextNormalizer.normalize(searchQuery.trim())
        if (normalizedQuery.isBlank()) return true
        return sequenceOf(movie.name, movie.genre, movie.categoryName, movie.year)
            .filterNotNull()
            .any { value -> SearchTextNormalizer.normalize(value).contains(normalizedQuery) }
    }

    private fun safeMovieSearchFlow(
        source: Flow<List<MovieBrowseEntity>>,
        fallback: () -> Flow<List<MovieBrowseEntity>>,
        rawQuery: String
    ): Flow<List<MovieBrowseEntity>> = flow {
        if (rawQuery.requiresNormalizedSearch()) {
            // FTS cannot unify Arabic/Greek/Cyrillic spelling variants: FTS is the first pass and the
            // normalized scan is bounded (see SCRIPT_FALLBACK_MAX_SCAN_ROWS) instead of walking the catalog.
            emitAll(
                ftsThenBoundedNormalizedSearch(
                    source = source,
                    fallback = fallback,
                    rowId = { it.id },
                    onFtsError = { error ->
                        Log.w(TAG, "FTS movie search failed for queryLength=${rawQuery.length}; using normalized search only", error)
                    }
                )
            )
            return@flow
        }
        try {
            source.collect { ftsRows ->
                if (ftsRows.isEmpty() && rawQuery.containsCjk()) {
                    // A CJK word inside an unspaced title is not an FTS token prefix; scan in pages instead.
                    emitAll(fallback())
                } else if (ftsRows.isEmpty()) {
                    emit(emptyList())
                } else {
                    emit(ftsRows)
                }
            }
        } catch (error: SQLiteException) {
            Log.w(TAG, "FTS movie search failed for queryLength=${rawQuery.length}; using normalized search fallback", error)
            emitAll(fallback())
        }
    }

    private fun fallbackMovieSearch(
        providerId: Long,
        query: String,
        limit: Int,
        categoryId: Long? = null
    ): Flow<List<MovieBrowseEntity>> {
        if (SearchTextNormalizer.normalize(query).isBlank() || limit <= 0) return flowOf(emptyList())

        return flow {
            emit(
                keysetSearchFallback(
                    query = query,
                    limit = limit,
                    pageSize = SEARCH_FALLBACK_PAGE_SIZE,
                    candidateId = { it.id },
                    candidateName = { it.name },
                    candidateTexts = { listOf(it.name, it.genre, it.categoryName, it.year) },
                    fetchCandidates = { lastId, pageSize ->
                        if (categoryId != null) {
                            movieDao.getSearchCandidatesByCategoryAfter(providerId, categoryId, lastId, pageSize)
                        } else {
                            movieDao.getSearchCandidatesByProviderAfter(providerId, lastId, pageSize)
                        }
                    },
                    fetchRows = { ids -> movieDao.getBrowseByIds(providerId, ids) },
                    rowId = { it.id }
                )
            )
        }
    }

    private fun String.toSqlPrefixLikePattern(): String {
        val escaped = buildString(length) {
            this@toSqlPrefixLikePattern.forEach { char ->
                when (char) {
                    '%', '_', '\\' -> append('\\')
                }
                append(char)
            }
        }
        return "$escaped%"
    }

    private suspend fun ensureXtreamCategoryLoaded(
        providerId: Long,
        categoryId: Long,
        fetchIfMissing: Boolean = true,
        refreshStaleInBackground: Boolean = false,
        forceRefresh: Boolean = false,
        requiredCount: Int = SEARCH_RESULT_LIMIT,
        allowStalkerWildcard: Boolean = true,
        loadStalkerCategoryCompletely: Boolean = false
    ) {
        val key = "$providerId:$categoryId"
        val provider = loadCompatibilityProvider(providerId) ?: return
        if (provider.type != ProviderType.XTREAM_CODES && provider.type != ProviderType.STALKER_PORTAL) return
        // Movies switched off for this provider: no hydration, the stored rows are all there is.
        if (!provider.contentPolicy().moviesEnabled) return

        val localCount = movieDao.getCountByCategory(providerId, categoryId).first()
        val hydration = movieCategoryHydrationDao.get(providerId, categoryId)
        if (provider.type == ProviderType.XTREAM_CODES) {
            if (localCount > 0) {
            } else {
                syncManager.prioritizeXtreamIndexCategory(providerId, ContentType.MOVIE, categoryId)
            }
            return
        }
        if (provider.type == ProviderType.STALKER_PORTAL) {
            if (!shouldUseStalkerLazyFallback(
                    hydration = hydration,
                    localCount = localCount,
                    requiredCount = requiredCount,
                    loadCompletely = loadStalkerCategoryCompletely
                )
            ) {
                return
            }
            if (provider.catalogLayout == CatalogLayout.SPLIT && provider.catalogLayoutDetectionVersion > 0) {
                syncManager.hydrateSplitVodCategory(
                    providerId = providerId,
                    movieCategoryId = categoryId,
                    request = if (loadStalkerCategoryCompletely) {
                        VodCategoryHydrationRequest.COMPLETE
                    } else {
                        VodCategoryHydrationRequest.OPEN
                    }
                )
                return
            }
            hydrateStalkerMovieCategoryToCount(
                providerId = providerId,
                categoryId = categoryId,
                provider = provider,
                requiredCount = requiredCount,
                localCount = localCount,
                hydration = hydration,
                allowWildcard = allowStalkerWildcard,
                loadCompletely = loadStalkerCategoryCompletely
            )
            return
        }
    }

    private fun triggerXtreamCategoryHydration(
        providerId: Long,
        categoryId: Long,
        fetchIfMissing: Boolean,
        refreshStaleInBackground: Boolean,
        requiredCount: Int = SEARCH_RESULT_LIMIT,
        allowStalkerWildcard: Boolean = true
    ) {
        val key = "$providerId:$categoryId"
        repositoryScope.launch {
            if (!backgroundRefreshes.awaitAdd(key)) return@launch
            try {
                val provider = loadBackgroundCompatibilityProvider(providerId) ?: return@launch
                if (provider.type != ProviderType.XTREAM_CODES && provider.type != ProviderType.STALKER_PORTAL) {
                    return@launch
                }
                if (provider.type == ProviderType.XTREAM_CODES) {
                    return@launch
                }
                if (!provider.contentPolicy().moviesEnabled) return@launch
                val localCount = movieDao.getCountByCategory(providerId, categoryId).first()
                val hydration = movieCategoryHydrationDao.get(providerId, categoryId)
                if (provider.type == ProviderType.STALKER_PORTAL) {
                    if (!shouldUseStalkerLazyFallback(hydration, localCount, requiredCount)) {
                        return@launch
                    }
                    if (provider.catalogLayout == CatalogLayout.SPLIT && provider.catalogLayoutDetectionVersion > 0) {
                        syncManager.hydrateSplitVodCategory(
                            providerId = providerId,
                            movieCategoryId = categoryId,
                            request = VodCategoryHydrationRequest.NEXT_PAGE
                        )
                        return@launch
                    }
                    hydrateStalkerMovieCategoryToCount(
                        providerId = providerId,
                        categoryId = categoryId,
                        provider = provider,
                        requiredCount = requiredCount,
                        localCount = localCount,
                        hydration = hydration,
                        allowWildcard = allowStalkerWildcard
                    )
                    return@launch
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("MovieRepositoryImpl", "Background Movie refresh failed for provider $providerId: ${error.javaClass.simpleName}")
            } finally {
                backgroundRefreshes.remove(key)
            }
        }
    }

    private fun shouldUseStalkerLazyFallback(
        hydration: MovieCategoryHydrationEntity?,
        localCount: Int,
        requiredCount: Int,
        loadCompletely: Boolean = false
    ): Boolean {
        val now = System.currentTimeMillis()
        if (hydration?.isComplete == true &&
            ContentCachePolicy.shouldRefresh(hydration.lastHydratedAt, ContentCachePolicy.CATALOG_TTL_MILLIS, now)
        ) return true
        if (localCount > 0) return false
        val hasEmptySuccessfulCheckpoint = localCount == 0 &&
            (hydration?.lastSuccessfulPage ?: hydration?.lastLoadedPage ?: 0) > 0
        if (hasEmptySuccessfulCheckpoint) return true
        if (hydration == null) return true
        if (hydration?.isComplete == true) return false
        if (loadCompletely) return true
        if (localCount >= requiredCount) return false
        if (hydration?.lastStatus in setOf("FAILED_PERMANENT", "FAILED_BUDGET_EXHAUSTED")) return true
        if (hydration?.retryBudgetRemaining == 0 && hydration.retryAfterMs <= now) return true
        return true
    }

    private suspend fun hydrateStalkerMovieCategoryToCount(
        providerId: Long,
        categoryId: Long,
        provider: Provider,
        requiredCount: Int,
        localCount: Int? = null,
        hydration: MovieCategoryHydrationEntity? = null,
        allowWildcard: Boolean = true,
        loadCompletely: Boolean = false,
        requestedPage: Int? = null
    ) {
        if (!provider.contentPolicy().moviesEnabled) return
        val key = "$providerId:$categoryId"
        xtreamCategoryLoadLocks.withLock(key) {
            val persistedHydration = movieCategoryHydrationDao.get(providerId, categoryId)
            if (requestedPage != null && (persistedHydration?.lastSuccessfulPage ?: 0) >= requestedPage) return@withLock
            val stalkerProvider = createStalkerProvider(providerId)
            if (!allowWildcard && stalkerProvider.isWildcardCategory(ContentType.MOVIE, categoryId)) return@withLock
            var currentCount = localCount ?: movieDao.getCountByCategory(providerId, categoryId).first()
            var currentHydration = persistedHydration ?: hydration
            val refreshExpired = currentHydration == null || (currentHydration.isComplete && ContentCachePolicy.shouldRefresh(
                currentHydration.lastHydratedAt, ContentCachePolicy.CATALOG_TTL_MILLIS
            ))
            if (refreshExpired) currentHydration = null
            if (!refreshExpired && ((currentHydration?.isComplete == true && currentCount > 0) ||
                (!loadCompletely && currentCount >= requiredCount)
            )) return@withLock
            if (currentCount == 0 && currentHydration?.isEmptyRetryCoolingDown() == true) return@withLock

            val isPreviewLoad = requiredCount <= STALKER_PREVIEW_REQUIRED_COUNT_THRESHOLD
            val isInitialCategoryFill = !isPreviewLoad && currentCount < STALKER_INITIAL_CATEGORY_FILL_COUNT
            val targetCount = when {
                loadCompletely -> Int.MAX_VALUE
                isInitialCategoryFill -> minOf(requiredCount, STALKER_INITIAL_CATEGORY_FILL_COUNT)
                else -> requiredCount
            }
            val maxRemotePages = when {
                loadCompletely -> STALKER_COMPLETE_PAGE_BATCH_SIZE
                isPreviewLoad -> STALKER_PREVIEW_MAX_REMOTE_PAGES
                isInitialCategoryFill -> STALKER_INITIAL_CATEGORY_MAX_REMOTE_PAGES
                else -> 1
            }
            var nextPage = when {
                currentCount == 0 && (currentHydration?.lastSuccessfulPage ?: 0) > 0 -> 1
                currentHydration?.lastStatus in setOf("FAILED_RETRYABLE", "COOLDOWN", "ANOMALY") ->
                    currentHydration?.lastAttemptedPage?.coerceAtLeast(1) ?: 1
                else ->
                    ((currentHydration?.lastSuccessfulPage ?: currentHydration?.lastLoadedPage ?: 0) + 1)
                        .coerceAtLeast(1)
            }
            // The cached totalPages can under-report when the preview hydrate stored
            // it from a partial response. Skip the pre-fetch guard on the first
            // iteration so we always perform at least one real fetch that refreshes
            // totalPages; subsequent iterations use the in-loop updated value.
            var firstIteration = true
            var remotePagesRequested = 0
            val seenPageFingerprints = mutableSetOf<String>()
            while (currentCount < targetCount || (refreshExpired && firstIteration)) {
                val attemptStartedAt = System.currentTimeMillis()
                if (isPreviewLoad && nextPage > STALKER_PREVIEW_MAX_REMOTE_PAGES) break
                if (remotePagesRequested >= maxRemotePages) break
                val totalPages = currentHydration?.advertisedTotalPages ?: 0
                if (!firstIteration && totalPages > 0 && nextPage > totalPages) break
                firstIteration = false
                remotePagesRequested += 1
                movieCategoryHydrationDao.upsert(
                    (currentHydration ?: MovieCategoryHydrationEntity(providerId, categoryId)).copy(
                        lastAttemptedPage = nextPage,
                        lastStatus = "RUNNING",
                        lastError = null
                    )
                )
                val requestPriority = if (isPreviewLoad) {
                    StalkerRequestPriority.VISIBLE_PREVIEW
                } else {
                    StalkerRequestPriority.OPEN_CATEGORY
                }
                val coordinatedResult = stalkerRequestCoordinator.execute(
                    providerId = providerId,
                    priority = requestPriority,
                    descriptor = StalkerRequestDescriptor(
                        contentType = "MOVIE",
                        action = "CATEGORY_PAGE",
                        categoryKey = categoryId.toString(),
                        page = nextPage
                    ),
                    metricsOf = { result ->
                        val page = (result as? Success)?.data
                        StalkerResponseMetrics(
                            items = page?.items?.size,
                            pages = page?.page,
                            advertisedTotal = page?.advertisedTotalItems,
                            truncated = page?.isTruncated,
                            terminationReason = page?.terminationReason
                        )
                    }
                ) { stalkerProvider.getVodStreamsPage(categoryId, nextPage) }
                if (coordinatedResult is Result.Error) {
                    stalkerRequestCoordinator.recordFailure(providerId, coordinatedResult.exception)
                }
                when (val result = coordinatedResult) {
                    is Success -> {
                        if (
                            currentHydration?.advertisedTotalPages != null &&
                            result.data.advertisedTotalPages != null &&
                            currentHydration?.advertisedTotalPages != result.data.advertisedTotalPages
                        ) {
                            movieCategoryHydrationDao.upsert(
                                (currentHydration ?: MovieCategoryHydrationEntity(providerId, categoryId)).copy(
                                    lastAttemptedPage = result.data.page,
                                    lastStatus = "ANOMALY",
                                    lastError = "Portal changed its advertised catalog page count while loading.",
                                    retryAfterMs = 0L
                                )
                            )
                            break
                        }
                        val pageFingerprint = result.data.items.joinToString("|") { it.streamId.toString() }
                            .takeIf(String::isNotEmpty)
                        if (pageFingerprint != null && !seenPageFingerprints.add(pageFingerprint)) {
                            movieCategoryHydrationDao.upsert(
                                (currentHydration ?: MovieCategoryHydrationEntity(providerId, categoryId)).copy(
                                    lastAttemptedPage = result.data.page,
                                    lastStatus = "ANOMALY",
                                    lastError = "Portal repeated a catalog page while loading page ${result.data.page}.",
                                    retryAfterMs = 0L
                                )
                            )
                            break
                        }
                        val entities = result.data.items.map { movie -> movie.toEntity() }
                        val pageComplete = result.data.isComplete
                        val pageLimitReached = loadCompletely &&
                            remotePagesRequested >= STALKER_COMPLETE_PAGE_BATCH_SIZE &&
                            !pageComplete
                        val truncated = result.data.isTruncated || pageLimitReached
                        val terminationReason = result.data.terminationReason
                            ?: "page_limit".takeIf { pageLimitReached }
                        transactionRunner.inTransaction {
                            movieDao.upsertCategoryPage(providerId, entities)
                            val updatedCount = movieDao.getCountByCategory(providerId, categoryId).first()
                            currentCount = updatedCount
                            currentHydration = MovieCategoryHydrationEntity(
                                providerId = providerId,
                                categoryId = categoryId,
                                lastHydratedAt = attemptStartedAt,
                                itemCount = updatedCount,
                                lastStatus = if (truncated) "TRUNCATED" else "SUCCESS",
                                lastError = terminationReason,
                                lastLoadedPage = result.data.page,
                                lastAttemptedPage = result.data.page,
                                lastSuccessfulPage = result.data.page,
                                totalPages = result.data.totalPages,
                                advertisedTotalItems = result.data.advertisedTotalItems,
                                advertisedTotalPages = result.data.advertisedTotalPages,
                                isComplete = pageComplete && !truncated,
                                pageSize = result.data.pageSize,
                                retryAfterMs = 0L,
                                failureCount = 0,
                                retryBudgetRemaining = 3,
                                lastPageFingerprint = pageFingerprint
                            )
                            movieCategoryHydrationDao.upsert(currentHydration!!)
                        }
                        if (pageComplete || truncated) break
                        nextPage = result.data.page + 1
                    }
                    is Result.Error -> {
                        val priorFailureCount = currentHydration?.failureCount ?: 0
                        val remainingBudget = ((currentHydration?.retryBudgetRemaining ?: 3) - 1).coerceAtLeast(0)
                        val nextStatus = when {
                            remainingBudget <= 0 -> "FAILED_BUDGET_EXHAUSTED"
                            else -> "FAILED_RETRYABLE"
                        }
                        movieCategoryHydrationDao.upsert(
                            MovieCategoryHydrationEntity(
                                providerId = providerId,
                                categoryId = categoryId,
                                lastHydratedAt = currentHydration?.lastHydratedAt ?: 0L,
                                itemCount = currentCount,
                                lastStatus = nextStatus,
                                lastError = result.message,
                                lastLoadedPage = currentHydration?.lastLoadedPage ?: 0,
                                lastAttemptedPage = nextPage,
                                lastSuccessfulPage = currentHydration?.lastSuccessfulPage ?: currentHydration?.lastLoadedPage ?: 0,
                                totalPages = currentHydration?.totalPages ?: 0,
                                advertisedTotalItems = currentHydration?.advertisedTotalItems,
                                advertisedTotalPages = currentHydration?.advertisedTotalPages,
                                isComplete = currentHydration?.isComplete ?: false,
                                pageSize = currentHydration?.pageSize ?: 0,
                                retryAfterMs = if (nextStatus == "FAILED_RETRYABLE") {
                                    attemptStartedAt + XTREAM_EMPTY_CATEGORY_RETRY_COOLDOWN_MILLIS * (priorFailureCount + 1)
                                } else {
                                    0L
                                },
                                failureCount = priorFailureCount + 1,
                                retryBudgetRemaining = remainingBudget,
                                lastPageFingerprint = currentHydration?.lastPageFingerprint
                            )
                        )
                        break
                    }
                    is Result.Loading -> break
                }
            }
        }
    }

    private fun com.streamvault.data.local.entity.MovieEntity.hasFreshXtreamDetails(now: Long = System.currentTimeMillis()): Boolean {
        if (cacheState == CACHE_STATE_SUMMARY_ONLY) return false
        if (detailHydratedAt <= 0L) return false
        if (remoteStaleAt > 0L) return false
        if (ContentCachePolicy.shouldRefresh(detailHydratedAt, DETAIL_REFRESH_TTL_MILLIS, now)) return false
        return true
    }

    private fun MovieCategoryHydrationEntity.isFresh(now: Long = System.currentTimeMillis()): Boolean {
        if (lastStatus != "SUCCESS") return false
        return !ContentCachePolicy.shouldRefresh(lastHydratedAt, ContentCachePolicy.CATALOG_TTL_MILLIS, now)
    }

    private fun MovieCategoryHydrationEntity.isEmptyRetryCoolingDown(now: Long = System.currentTimeMillis()): Boolean {
        if (lastStatus != "EMPTY_RETRY") return false
        return !ContentCachePolicy.shouldRefresh(lastHydratedAt, XTREAM_EMPTY_CATEGORY_RETRY_COOLDOWN_MILLIS, now)
    }

    private fun movieIsInProgress(movie: Movie): Boolean {
        if (movie.watchProgress <= 0L) return false
        val totalDurationMs = movie.durationSeconds.takeIf { it > 0 }?.times(1000L) ?: 0L
        return !moviePlaybackComplete(movie.watchProgress, totalDurationMs)
    }

    private fun movieReleaseScore(movie: Movie): Long =
        movie.releaseDate?.filter { it.isDigit() }?.take(8)?.toLongOrNull()
            ?: movie.year?.toLongOrNull()
            ?: movie.addedAt.takeIf { it > 0L }
            ?: 0L

    private fun movieAddedScore(movie: Movie): Long =
        movie.addedAt.takeIf { it > 0L } ?: 0L

    private suspend fun createStalkerProvider(providerId: Long): StalkerProvider {
        val snapshot = providerCapabilityResolver.snapshot(providerId)
            ?: throw IllegalStateException("Provider $providerId has no typed configuration")
        return when (val resolution = typedProviderClientFactory.stalker(snapshot)) {
            is CapabilityResolution.Available -> resolution.capability
            is CapabilityResolution.ConfigurationError -> throw IllegalStateException(resolution.reason)
            is CapabilityResolution.Restricted -> throw IllegalStateException(resolution.reason)
            is CapabilityResolution.Unsupported -> throw IllegalStateException(resolution.reason)
        }
    }

    private fun moviePlaybackComplete(progressMs: Long, totalDurationMs: Long): Boolean {
        if (progressMs <= 0L || totalDurationMs <= 0L) return false
        return progressMs >= (totalDurationMs * 0.95f).toLong()
    }

    private suspend fun loadCompatibilityProvider(providerId: Long): Provider? =
        providerCapabilityResolver.snapshot(providerId)?.toLegacyProvider()

    private suspend fun loadBackgroundCompatibilityProvider(providerId: Long): Provider? =
        try {
            loadCompatibilityProvider(providerId)
        } catch (_: CredentialDecryptionException) {
            Log.w(TAG, "Skipping background movie work because provider credentials are unreadable (providerId=$providerId)")
            null
        }
}

