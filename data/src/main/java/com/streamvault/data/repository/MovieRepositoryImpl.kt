package com.streamvault.data.repository

import android.database.sqlite.SQLiteException
import android.util.Log
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.local.dao.MovieCategoryHydrationDao
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.dao.MovieLibraryQuery
import com.streamvault.data.local.dao.VodLibrarySelection
import com.streamvault.data.local.dao.PlaybackHistoryDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.XtreamContentIndexDao
import com.streamvault.data.local.dao.XtreamIndexJobDao
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.catalogSortKey
import com.streamvault.data.local.entity.MovieBrowseEntity
import com.streamvault.data.local.entity.MovieCategoryHydrationEntity
import com.streamvault.data.local.entity.PlaybackHistoryLiteEntity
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
import com.streamvault.data.util.toSqlPrefixLikePattern
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import com.streamvault.domain.model.FeaturedPoolRequest
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.isHiddenInCombined
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibraryBrowseQuery
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.MovieDetailPresentationHint
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PagedResult
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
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
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.SyncMetadataRepository
import com.streamvault.domain.util.SearchIndexText
import com.streamvault.domain.util.SearchTextNormalizer
import com.streamvault.domain.provider.CapabilityResolution
import com.streamvault.domain.provider.ProviderContentReference
import com.streamvault.domain.util.releaseOrder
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
    private val vodGroupIndex: VodGroupIndex,
    private val foldedSearch: FoldedCatalogSearch
) : MovieRepository {
    private companion object {
        const val MAX_BACKGROUND_CATEGORY_REFRESHES = 256
        const val MAX_SQL_HIDDEN_CATEGORY_IDS = 900
        const val TAG = "MovieRepository"
        const val SEARCH_RESULT_LIMIT = 200
        const val FILTERED_SEARCH_LIMIT = 5_000
        const val SEARCH_OVERSAMPLE_LIMIT = 500
        const val LITERAL_SEARCH_LIMIT = 5_000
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

    override fun getFeaturedPool(providerId: Long, request: FeaturedPoolRequest): Flow<List<Movie>> =
        // SQLite on older Android takes under 1000 variables; beyond that the ids go into the statement.
        (if (request.excludedCategoryIds.size > MAX_SQL_HIDDEN_CATEGORY_IDS) {
            movieDao.observeLibraryRows(MovieLibraryQuery.featuredPool(providerId, request))
        } else {
            movieDao.getFeaturedPool(
                providerId = providerId,
                orderBy = request.order.name,
                excludedCategoryIds = request.excludedCategoryIds.toList(),
                excludeAdult = request.excludeAdult,
                sampleMultiplier = request.sampleMultiplier,
                limit = request.limit
            )
        }).distinctUntilChanged()
            .combine(moviePresentationSettingsFlow) { entities, settings ->
                buildPresentedMovies(entities.map { it.toDomain() }, settings)
            }.flowOn(Dispatchers.Default)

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
            byParentalLevel(
                all = { movieDao.getByCategoryPage(providerId, categoryId, limit, offset) },
                unprotected = {
                    observeLibraryPage(providerId, categoryId, hideProtected = true, limit = limit, offset = offset)
                }
            ).map { list -> list.map { it.toDomain() } }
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
                byParentalLevel(
                    all = { movieDao.getByCategoryPreview(providerId, categoryId, limit) },
                    unprotected = { movieDao.getByCategoryPreviewUnprotected(providerId, categoryId, limit) }
                ).map { list -> list.map { it.toDomain() } }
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
                        stalkerProvider?.isWildcardCategory(ContentType.MOVIE, category.categoryId) == true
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
                    val preview = if (level >= 3) {
                        movieDao.getByCategoryPreviewUnprotected(providerId, cat.categoryId, limitPerCategory)
                    } else {
                        movieDao.getByCategoryPreview(providerId, cat.categoryId, limitPerCategory)
                    }
                    preview.map { entities ->
                        (cat.categoryId as Long?) to entities.map { it.toDomain() }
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
        byParentalLevel(
            all = { movieDao.getTopRatedPreview(providerId, limit) },
            unprotected = { movieDao.getTopRatedPreviewUnprotected(providerId, limit) }
        ).map { list -> list.map { it.toDomain() } }
            .combine(moviePresentationSettingsFlow) { movies, settings ->
                buildPresentedMovies(movies, settings).take(limit)
            }.flowOn(Dispatchers.Default)

    override fun getTopRatedPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: Set<Long>,
        limit: Int
    ): Flow<List<Movie>> {
        if (hiddenCategoryIds.isEmpty()) return getTopRatedPreview(providerId, limit)
        // SQLite caps bound variables (999 on older devices); beyond that the ids go into the statement.
        if (hiddenCategoryIds.size > MAX_SQL_HIDDEN_CATEGORY_IDS) {
            return byParentalLevel(
                all = {
                    observeLibraryPage(
                        providerId, null, LibraryFilterType.TOP_RATED, LibrarySortBy.LIBRARY,
                        hideProtected = false, hiddenCategoryIds = hiddenCategoryIds, limit = limit
                    )
                },
                unprotected = {
                    observeLibraryPage(
                        providerId, null, LibraryFilterType.TOP_RATED, LibrarySortBy.LIBRARY,
                        hideProtected = true, hiddenCategoryIds = hiddenCategoryIds, limit = limit
                    )
                }
            ).map { list -> list.map { it.toDomain() } }
                .combine(moviePresentationSettingsFlow) { rows, settings ->
                    buildPresentedMovies(rows, settings).take(limit)
                }.flowOn(Dispatchers.Default)
        }
        return byParentalLevel(
            all = {
                movieDao.getTopRatedPreviewExcludingHiddenCategories(
                    providerId, hiddenCategoryIds.toList(), limit
                )
            },
            unprotected = {
                movieDao.getTopRatedPreviewExcludingHiddenCategoriesUnprotected(
                    providerId, hiddenCategoryIds.toList(), limit
                )
            }
        ).map { list -> list.map { it.toDomain() } }
            .combine(moviePresentationSettingsFlow) { movies, settings ->
                buildPresentedMovies(movies, settings).take(limit)
            }.flowOn(Dispatchers.Default)
    }

    private fun hiddenMovieCategoryIds(providerId: Long): Flow<Set<Long>> =
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.MOVIE)

    override fun getFreshPreview(providerId: Long, limit: Int): Flow<List<Movie>> =
        byParentalLevel(
            all = { movieDao.getFreshPreview(providerId, limit) },
            unprotected = { movieDao.getFreshPreviewUnprotected(providerId, limit) }
        ).map { list -> list.map { it.toDomain() } }
            .combine(moviePresentationSettingsFlow) { movies, settings ->
                buildPresentedMovies(movies, settings).take(limit)
            }.flowOn(Dispatchers.Default)

    override fun getFreshPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: Set<Long>,
        limit: Int
    ): Flow<List<Movie>> {
        if (hiddenCategoryIds.isEmpty()) return getFreshPreview(providerId, limit)
        if (hiddenCategoryIds.size > MAX_SQL_HIDDEN_CATEGORY_IDS) {
            return byParentalLevel(
                all = {
                    observeLibraryPage(
                        providerId, null, LibraryFilterType.RECENTLY_UPDATED, LibrarySortBy.LIBRARY,
                        hideProtected = false, hiddenCategoryIds = hiddenCategoryIds, limit = limit
                    )
                },
                unprotected = {
                    observeLibraryPage(
                        providerId, null, LibraryFilterType.RECENTLY_UPDATED, LibrarySortBy.LIBRARY,
                        hideProtected = true, hiddenCategoryIds = hiddenCategoryIds, limit = limit
                    )
                }
            ).map { list -> list.map { it.toDomain() } }
                .combine(moviePresentationSettingsFlow) { rows, settings ->
                    buildPresentedMovies(rows, settings).take(limit)
                }.flowOn(Dispatchers.Default)
        }
        return byParentalLevel(
            all = {
                movieDao.getFreshPreviewExcludingHiddenCategories(
                    providerId, hiddenCategoryIds.toList(), limit
                )
            },
            unprotected = {
                movieDao.getFreshPreviewExcludingHiddenCategoriesUnprotected(
                    providerId, hiddenCategoryIds.toList(), limit
                )
            }
        ).map { list -> list.map { it.toDomain() } }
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
        byParentalLevel(
            all = { movieDao.getCategoryCounts(providerId) },
            unprotected = { movieDao.getCategoryCountsUnprotected(providerId) }
        ).map { counts ->
            counts.associate { it.categoryId to it.item_count }
        }

    override fun getLibraryCount(providerId: Long): Flow<Int> =
        byParentalLevel(
            all = { movieDao.getCount(providerId) },
            unprotected = { movieDao.getCountUnprotected(providerId) }
        )

    /**
     * A page in the order and with the filter of the matching static query, with the parental rule and the hidden
     * categories applied before the row limit.
     */
    private fun observeLibraryPage(
        providerId: Long,
        categoryId: Long?,
        filter: LibraryFilterType = LibraryFilterType.ALL,
        sortBy: LibrarySortBy = LibrarySortBy.LIBRARY,
        hideProtected: Boolean,
        hiddenCategoryIds: Set<Long> = emptySet(),
        limit: Int,
        offset: Int = 0
    ): Flow<List<MovieBrowseEntity>> = movieDao.observeLibraryRows(
        MovieLibraryQuery.page(
            VodLibrarySelection(providerId, categoryId, filter, sortBy, hideProtected, hiddenCategoryIds),
            limit,
            offset
        )
    )

    /** Reads [unprotected] at the hidden parental level, so that its row limit and counts leave hidden titles out. */
    private fun <T> byParentalLevel(all: () -> Flow<T>, unprotected: () -> Flow<T>): Flow<T> =
        preferencesRepository.parentalControlLevel
            .map { level -> level >= 3 }
            .distinctUntilChanged()
            .flatMapLatest { hidden -> if (hidden) unprotected() else all() }

    override fun browseMovies(query: LibraryBrowseQuery): Flow<PagedResult<Movie>> {
        // A search page is loaded again when the folded index takes over; other pages load once.
        if (query.searchQuery.isBlank()) return loadMoviesPage(query)
        return foldedSearch.whenReady(before = { loadMoviesPage(query) }, after = { loadMoviesPage(query) })
    }

    private fun loadMoviesPage(query: LibraryBrowseQuery): Flow<PagedResult<Movie>> {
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
                query.categoryId?.let { createStalkerProvider(query.providerId)?.isWildcardCategory(ContentType.MOVIE, it) } == true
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
        val provider = try {
            loadProviderForSignIn(providerId)
        } catch (error: CredentialDecryptionException) {
            return Result.error(error.message ?: CredentialDecryptionException.MESSAGE, error)
        } ?: return Result.error("Provider not found")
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
        searchMoviesExcludingCombined(providerId, query, emptySet())

    override fun searchMoviesExcludingCombined(
        providerId: Long,
        query: String,
        hiddenCombinedIds: Set<Long>
    ): Flow<List<Movie>> =
        query.trim().takeIf { it.length >= MIN_SEARCH_QUERY_LENGTH || it.containsCjk() }.let { searchable ->
            if (searchable == null) {
            flowOf(emptyList())
            } else flow {
                // Hidden and protected titles are dropped after the query, so read further when there are any.
                val hiddenCategoryIds =
                    preferencesRepository.getHiddenCategoryIds(providerId, ContentType.MOVIE).first()
                val showsProtected = AdultContentVisibilityPolicy.showInAggregatedSurfaces(
                    preferencesRepository.parentalControlLevel.first()
                )
                val limit = if (hiddenCategoryIds.isEmpty() && hiddenCombinedIds.isEmpty() && showsProtected) {
                    SEARCH_RESULT_LIMIT
                } else {
                    FILTERED_SEARCH_LIMIT
                }
                val results = combine(
                    safeMovieSearchFlow(
                        providerId = providerId,
                        categoryId = null,
                        limit = limit,
                        source = movieSearchSource(providerId, searchable, categoryId = null, limit = limit),
                        fallback = { fallbackMovieSearch(providerId, query.trim(), limit) },
                        rawQuery = query.trim(),
                        isVisible = {
                            it.categoryId !in hiddenCategoryIds &&
                                !isHiddenInCombined(providerId, it.categoryId, hiddenCombinedIds) &&
                                (showsProtected || !it.isAdult && !it.isUserProtected)
                        }
                    ),
                    preferencesRepository.parentalControlLevel
                ) { entities, level: Int ->
                    entities.filterNot {
                        it.categoryId in hiddenCategoryIds ||
                            isHiddenInCombined(providerId, it.categoryId, hiddenCombinedIds) ||
                            level >= 3 && (it.isAdult || it.isUserProtected)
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
                emitAll(results)
            }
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

        val provider = try {
            loadProviderForSignIn(providerId)
        } catch (_: CredentialDecryptionException) {
            // No detail fetch without the password; the stored movie is still worth showing.
            logUnreadableProviderCredentials(providerId)
            return Result.success(attachMoviePresentation(movieEntity.toDomain(), knownPresentation))
        } ?: return Result.error("Provider not found")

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

        // Newer releases only break ties: as points, a date would outweigh genre, cast and rating.
        return movies
            .asSequence()
            .filterNot { movie -> movie.id in excludedIds }
            .map { movie -> movie to recommendationScore(movie, seedMovies, favoriteIds) }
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

    private suspend fun movieBrowseSource(query: LibraryBrowseQuery, hiddenCategories: Set<Long>): Flow<List<Movie>> {
        val normalizedSearch = query.searchQuery.trim()
        val fetchLimit = browseFetchLimit(query)
        // Titles left out below are left out of the rows read too, or they would use up the row limit.
        val hideProtected = preferencesRepository.parentalControlLevel.first() >= 3
        val categoryLimit = if (hideProtected) FILTERED_SEARCH_LIMIT else SEARCH_OVERSAMPLE_LIMIT
        val allLimit = if (hideProtected || hiddenCategories.isNotEmpty()) FILTERED_SEARCH_LIMIT else SEARCH_RESULT_LIMIT
        val fastFlow: Flow<List<Movie>>? = when {
            (normalizedSearch.length >= MIN_SEARCH_QUERY_LENGTH || normalizedSearch.containsCjk()) -> {
                query.categoryId?.let { categoryId ->
                    combine(
                        safeMovieSearchFlow(
                            providerId = query.providerId,
                            categoryId = categoryId,
                            limit = categoryLimit,
                            source = movieSearchSource(query.providerId, normalizedSearch, categoryId, categoryLimit),
                            fallback = {
                                fallbackMovieSearch(
                                    query.providerId,
                                    normalizedSearch,
                                    categoryLimit,
                                    categoryId
                                )
                            },
                            rawQuery = normalizedSearch,
                            isVisible = { !hideProtected || !it.isAdult && !it.isUserProtected }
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
                        providerId = query.providerId,
                        categoryId = null,
                        limit = allLimit,
                        source = movieSearchSource(query.providerId, normalizedSearch, categoryId = null, limit = allLimit),
                        fallback = {
                            fallbackMovieSearch(query.providerId, normalizedSearch, allLimit)
                        },
                        rawQuery = normalizedSearch,
                        isVisible = { it.categoryId !in hiddenCategories && (!hideProtected || !it.isAdult && !it.isUserProtected) }
                    ),
                    preferencesRepository.parentalControlLevel
                ) { entities, level ->
                    if (level >= 3) entities.filter { !it.isAdult && !it.isUserProtected } else entities
                }.map { entities ->
                    entities.map { it.toDomain() }
                        .rankSearchResults(normalizedSearch) { it.name }
                }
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
            val source = if (hideProtected || (categoryId == null && hiddenCategories.isNotEmpty())) {
                observeLibraryPage(
                    query.providerId, categoryId, hideProtected = hideProtected,
                    hiddenCategoryIds = hiddenCategories, limit = fetchLimit
                )
            } else if (categoryId == null) {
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

    private fun browseFetchLimit(query: LibraryBrowseQuery): Int =
        (query.offset + query.limit + BROWSE_WINDOW_BUFFER).coerceAtMost(SEARCH_RESULT_LIMIT)

    /** What "All" leaves out: the provider's hidden categories and the query's own. A chosen category keeps its titles. */
    private suspend fun hiddenBrowseCategoryIds(query: LibraryBrowseQuery): Set<Long> =
        if (query.categoryId != null) emptySet()
        else preferencesRepository.getHiddenCategoryIds(query.providerId, ContentType.MOVIE).first() +
            query.excludedCategoryIds

    private suspend fun fetchMovieBrowseResult(query: LibraryBrowseQuery): PagedResult<Movie> {
        val normalizedSearch = query.searchQuery.trim()
        val presentationSettings = moviePresentationSettingsFlow.first()
        val hiddenCategories = hiddenBrowseCategoryIds(query)
        if ((normalizedSearch.length >= MIN_SEARCH_QUERY_LENGTH || normalizedSearch.containsCjk()) && supportsFastMovieSearchBrowse(query)) {
            return fetchFastMovieSearchBrowseResult(query, normalizedSearch, presentationSettings, hiddenCategories)
        }

        if ((normalizedSearch.length >= MIN_SEARCH_QUERY_LENGTH || normalizedSearch.containsCjk())) {
            val searchResults = movieBrowseSource(query, hiddenCategories).first().filterNot { it.categoryId in hiddenCategories }
            val favoriteIds = favoriteDao.getAllByType(query.providerId, ContentType.MOVIE.name)
                .first()
                .asSequence()
                .filter { it.groupId == null }
                .map { it.contentId }
                .toSet()
            val history = playbackHistoryDao.getByProvider(query.providerId).first()
            val watchedIds = watchedMovieIds(history)
            val inProgressIds = history
                .asSequence()
                .filter { it.contentType == ContentType.MOVIE && it.contentId !in watchedIds }
                .filter { it.resumePositionMs > 0L }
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
                watchedIds = watchedIds,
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

        val favoriteIds = favoriteDao.getAllByType(query.providerId, ContentType.MOVIE.name)
            .first()
            .asSequence()
            .filter { it.groupId == null }
            .map { it.contentId }
            .toSet()

        val cursorSort = supportsCursorBrowse(query)
        // The cursor pages and the stored counts know nothing of hidden categories; the SQL window does.
        val useCursor = cursorSort && hiddenCategories.isEmpty()
        val groupBeforePaging = presentationSettings.duplicateHandlingMode != VodDuplicateHandlingMode.SHOW_ALL &&
            (cursorSort || (query.searchQuery.isBlank() && query.filterBy.type == LibraryFilterType.ALL &&
                query.sortBy == LibrarySortBy.RELEASE))
        val window = when {
            groupBeforePaging -> fetchGroupedMovieWindow(query, favoriteIds, presentationSettings, hiddenCategories)
            useCursor -> fetchMovieCursorWindow(query, favoriteIds, presentationSettings)
            query.searchQuery.isBlank() -> fetchLibraryMovieWindow(query, favoriteIds, presentationSettings, hiddenCategories)
            // A query too short for search: it filters the newest titles, as a search does.
            else -> fetchShortQueryMovieWindow(query, favoriteIds, presentationSettings, hiddenCategories)
        }
        val items = window.items
        // Only the cursor window stops before the end; its filter is ALL, so the stored count is the total.
        val totalCount = if (window.exhausted) {
            window.totalVisibleCount
        } else {
            query.categoryId?.let { categoryId ->
                byParentalLevel(
                    all = { movieDao.getCountByCategory(query.providerId, categoryId) },
                    unprotected = {
                        movieDao.getCategoryCountsUnprotected(query.providerId)
                            .map { counts -> counts.firstOrNull { it.categoryId == categoryId }?.item_count ?: 0 }
                    }
                ).first()
            } ?: getLibraryCount(query.providerId).first()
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
        presentationSettings: VodPresentationSettings,
        hiddenCategories: Set<Long>
    ): PagedResult<Movie> {
        val ftsQuery = normalizedSearch.toFtsPrefixQuery() ?: return PagedResult(
            items = emptyList(),
            totalCount = 0,
            offset = query.offset,
            limit = query.limit
        )
        val includeProtected = if (preferencesRepository.parentalControlLevel.first() >= 3) 0 else 1
        val grouping = presentationSettings.duplicateHandlingMode != VodDuplicateHandlingMode.SHOW_ALL
        // Grouping and hidden categories are applied to the rows, so the page is cut after them.
        val windowed = grouping || hiddenCategories.isNotEmpty()
        var pageLimit = if (windowed) {
            ((query.offset.toLong() + query.limit + 1) * MAX_VOD_GROUP_MEMBERS)
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        } else query.limit + 1
        val rawOffset = if (windowed) 0 else query.offset
        val foldedIndexReady = foldedSearch.isReady()
        suspend fun readRows(limit: Int): List<MovieBrowseEntity> {
            if (foldedIndexReady) {
                val ids = foldedSearch.moviePage(
                    query.providerId, query.categoryId, normalizedSearch, limit, rawOffset, includeProtected != 0
                ) { matches ->
                    if (hiddenCategories.isEmpty()) matches.isNotEmpty()
                    else foldedSearch.hits(ContentType.MOVIE, matches).any { it.categoryId !in hiddenCategories }
                }
                return loadInOrder(ids, MovieBrowseEntity::id) { movieDao.getBrowseByIds(query.providerId, it) }
            }
            return query.categoryId?.let { categoryId ->
                movieDao.searchByCategoryPage(
                    providerId = query.providerId,
                    categoryId = categoryId,
                    query = ftsQuery,
                    rawQuery = normalizedSearch,
                    prefixLike = normalizedSearch.toSqlPrefixLikePattern(),
                    includeProtected = includeProtected,
                    limit = limit,
                    offset = rawOffset
                )
            } ?: movieDao.searchPage(
                providerId = query.providerId,
                query = ftsQuery,
                rawQuery = normalizedSearch,
                prefixLike = normalizedSearch.toSqlPrefixLikePattern(),
                includeProtected = includeProtected,
                limit = limit,
                offset = rawOffset
            )
        }
        val favoriteIds = favoriteDao.getAllByType(query.providerId, ContentType.MOVIE.name)
            .first()
            .asSequence()
            .filter { it.groupId == null }
            .map { it.contentId }
            .toSet()
        fun present(rows: List<MovieBrowseEntity>): List<Movie> {
            val candidates = rows.filterNot { it.categoryId in hiddenCategories }.map { it.toDomain() }
                .map { if (it.id in favoriteIds) it.copy(isFavorite = true) else it }
            return buildPresentedMovies(candidates, presentationSettings)
        }
        var rows = readRows(pageLimit)
        var presented = present(rows)
        // Most rows can be in hidden categories: read further before saying there is nothing more.
        if (windowed && rows.size == pageLimit && pageLimit < FILTERED_SEARCH_LIMIT &&
            presented.size <= query.offset + query.limit
        ) {
            pageLimit = FILTERED_SEARCH_LIMIT
            rows = readRows(pageLimit)
            presented = present(rows)
        }
        val items = presented.drop(if (windowed) query.offset else 0).take(query.limit)
        val hasMore = if (windowed) presented.size > query.offset + query.limit else rows.size > query.limit

        return PagedResult(
            items = items,
            totalCount = if (windowed && (rows.size < pageLimit || !hasMore)) presented.size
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

    /** Any filter and sort over the whole category or library, filtered, sorted and paged in SQL. */
    private suspend fun fetchLibraryMovieWindow(
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        settings: VodPresentationSettings,
        hiddenCategories: Set<Long>
    ): CursorWindowResult<Movie> {
        query.categoryId?.let {
            ensureXtreamCategoryLoaded(
                query.providerId,
                it,
                fetchIfMissing = true,
                refreshStaleInBackground = true,
                requiredCount = browseFetchLimit(query)
            )
        }
        val selection = VodLibrarySelection(
            providerId = query.providerId,
            categoryId = query.categoryId,
            filter = query.filterBy.type,
            sortBy = query.sortBy,
            hideProtected = preferencesRepository.parentalControlLevel.first() >= 3,
            hiddenCategoryIds = hiddenCategories
        )
        fun Movie.withFavorite() = if (id in favoriteIds) copy(isFavorite = true) else this
        if (settings.duplicateHandlingMode == VodDuplicateHandlingMode.SHOW_ALL) {
            val page = movieDao.getLibraryRows(MovieLibraryQuery.page(selection, query.limit, query.offset))
                .map { it.toDomain().withFavorite() }
            return CursorWindowResult(
                items = buildPresentedMovies(page, settings),
                totalVisibleCount = movieDao.countLibraryRows(MovieLibraryQuery.count(selection)),
                exhausted = true
            )
        }
        // Grouping needs every match, so only the few columns it reads are loaded before paging.
        val rows = movieDao.getLibraryGroupingRows(MovieLibraryQuery.groupingRows(selection))
            .map {
                Movie(
                        id = it.id, name = it.name, providerId = query.providerId,
                        tmdbId = it.tmdbId, releaseDate = it.releaseDate, year = it.year, durationSeconds = it.durationSeconds
                    )
            }
        val groups = findMovieGroups(rows, settings.duplicateHandlingMode)
        val (ids, totalCount) = pageVodGroups(rows, Movie::id, groups, query.offset, query.limit)
        val byId = getMoviesByIds(ids).first().associateBy { it.id }
        return CursorWindowResult(
            items = buildPresentedMovies(ids.mapNotNull { byId[it]?.withFavorite() }, settings),
            totalVisibleCount = totalCount,
            exhausted = true
        )
    }

    private suspend fun fetchShortQueryMovieWindow(
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        settings: VodPresentationSettings,
        hiddenCategories: Set<Long>
    ): CursorWindowResult<Movie> {
        val movies = movieBrowseSource(query, hiddenCategories).first().filterNot { it.categoryId in hiddenCategories }
        val history = playbackHistoryDao.getByProvider(query.providerId).first()
        val watchedIds = watchedMovieIds(history)
        val inProgressIds = history
            .asSequence()
            .filter { it.contentType == ContentType.MOVIE && it.contentId !in watchedIds }
            .filter { it.resumePositionMs > 0L }
            .map { it.contentId }
            .toSet()
        val lastWatchedAtById = history
            .asSequence()
            .filter { it.contentType == ContentType.MOVIE }
            .associate { it.contentId to it.lastWatchedAt }
        val presented = buildPresentedMovies(
            applyMovieBrowseQuery(
                movies = movies,
                query = query,
                favoriteIds = favoriteIds,
                inProgressIds = inProgressIds,
                watchedIds = watchedIds,
                lastWatchedAtById = lastWatchedAtById
            ),
            settings
        )
        return CursorWindowResult(presented.drop(query.offset).take(query.limit), presented.size, exhausted = true)
    }

    private suspend fun fetchGroupedMovieWindow(
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        settings: VodPresentationSettings,
        hiddenCategories: Set<Long>
    ): CursorWindowResult<Movie> {
        val hideProtected = preferencesRepository.parentalControlLevel.first() >= 3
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
        watchedIds: Set<Long>,
        lastWatchedAtById: Map<Long, Long>
    ): List<Movie> {
        val withFavoriteState = movies.map { movie ->
            movie.copy(isFavorite = movie.id in favoriteIds)
        }
        val filtered = withFavoriteState.filter { movie ->
            movieMatchesFilter(movie, query.filterBy.type, inProgressIds, watchedIds) && movieMatchesSearch(movie, query.searchQuery)
        }

        val sorted = when (query.sortBy) {
            LibrarySortBy.LIBRARY -> filtered
            LibrarySortBy.TITLE -> filtered.sortedBy { catalogSortKey(it.name) }
            LibrarySortBy.RELEASE -> filtered.sortedWith(releaseOrder(Movie::releaseDate, Movie::year, Movie::addedAt))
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

    // Until the folded index is ready the SQL page reads exact spellings only, so scripts with spelling variants
    // take the merged search.
    private suspend fun supportsFastMovieSearchBrowse(query: LibraryBrowseQuery): Boolean =
        query.searchQuery.trim().toFtsPrefixQuery() != null &&
            (!query.searchQuery.requiresNormalizedSearch() || foldedSearch.isReady()) &&
            query.filterBy.type == LibraryFilterType.ALL &&
            query.sortBy in setOf(LibrarySortBy.LIBRARY, LibrarySortBy.TITLE)

    private fun movieMatchesFilter(movie: Movie, filterType: LibraryFilterType, inProgressIds: Set<Long>, watchedIds: Set<Long>): Boolean = when (filterType) {
        LibraryFilterType.ALL -> true
        LibraryFilterType.FAVORITES -> movie.isFavorite
        LibraryFilterType.IN_PROGRESS -> movie.id !in watchedIds && (movie.id in inProgressIds || movieIsInProgress(movie))
        LibraryFilterType.UNWATCHED -> movie.id !in watchedIds && movie.id !in inProgressIds && movie.watchProgress <= 0L
        LibraryFilterType.TOP_RATED -> movie.rating > 0f
        LibraryFilterType.RECENTLY_UPDATED -> movieAddedScore(movie) > 0L
    }

    private fun movieMatchesSearch(movie: Movie, searchQuery: String): Boolean {
        val foldedQuery = SearchIndexText.fold(searchQuery)
        if (foldedQuery.isEmpty()) return true
        return sequenceOf(movie.name, movie.genre, movie.categoryName, movie.year)
            .filterNotNull()
            .any { value -> SearchIndexText.fold(value).contains(foldedQuery) } ||
            // "C+" is matched as written: its one letter would match every title with a word that starts with it.
            (searchQuery.trim().toFtsPrefixQuery() != null && SearchIndexText.matches(movie.name, searchQuery))
    }

    /** FTS rows for [query], or for names such as "C+" or "E!", which FTS cannot express, literal matches. */
    private fun movieSearchSource(
        providerId: Long,
        query: String,
        categoryId: Long?,
        limit: Int
    ): Flow<List<MovieBrowseEntity>> {
        val ftsQuery = query.toFtsPrefixQuery()
        if (ftsQuery == null) {
            val prefixLike = query.toSqlPrefixLikePattern()
            return movieDao.searchByName(
                providerId = providerId,
                categoryId = categoryId,
                rawQuery = query,
                prefixLike = prefixLike,
                containsLike = "%$prefixLike",
                // Hidden categories are dropped from the whole library afterwards, so read well past the cap.
                limit = if (categoryId == null) maxOf(limit, LITERAL_SEARCH_LIMIT) else limit
            )
        }
        return if (categoryId == null) {
            movieDao.search(providerId, ftsQuery, limit)
        } else {
            movieDao.searchByCategory(providerId, categoryId, ftsQuery, limit)
        }
    }

    private fun safeMovieSearchFlow(
        providerId: Long,
        categoryId: Long?,
        limit: Int,
        source: Flow<List<MovieBrowseEntity>>,
        fallback: () -> Flow<List<MovieBrowseEntity>>,
        rawQuery: String,
        /** What the caller does not drop afterwards: a search with only hidden title matches still falls back. */
        isVisible: (MovieBrowseEntity) -> Boolean = { true }
    ): Flow<List<MovieBrowseEntity>> {
        // Matched as written, from the titles themselves: no index can find "C+".
        if (rawQuery.toFtsPrefixQuery() == null) return exactSpellingMovieSearchFlow(source, fallback, rawQuery)
        return foldedSearch.whenReady(
            before = { exactSpellingMovieSearchFlow(source, fallback, rawQuery) },
            after = {
                suspend fun load(ids: List<Long>) =
                    loadInOrder(ids, MovieBrowseEntity::id) { movieDao.getBrowseByIds(providerId, it) }
                foldedSearch.movieIds(providerId, categoryId, rawQuery, limit).map { ids ->
                    load(ids).takeIf { it.any(isVisible) } ?: load(
                        foldedSearch.movieFallbackIds(providerId, categoryId, rawQuery, limit) { load(it).any(isVisible) }
                    )
                }
            }
        )
    }

    private fun exactSpellingMovieSearchFlow(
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
                val provider = loadCompatibilityProvider(providerId) ?: return@launch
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
            val stalkerProvider = createStalkerProvider(providerId) ?: return@withLock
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

    private fun watchedMovieIds(history: List<PlaybackHistoryLiteEntity>): Set<Long> = history
        .asSequence()
        .filter { it.contentType == ContentType.MOVIE }
        .filter {
            it.watchedStatus != PlaybackWatchedStatus.IN_PROGRESS.name ||
                moviePlaybackComplete(it.resumePositionMs, it.totalDurationMs)
        }
        .map { it.contentId }
        .toSet()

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

    /** Null while the stored password is unreadable. */
    private suspend fun createStalkerProvider(providerId: Long): StalkerProvider? {
        val snapshot = try {
            providerCapabilityResolver.snapshot(providerId)
        } catch (_: CredentialDecryptionException) {
            logUnreadableProviderCredentials(providerId)
            return null
        }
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

    private suspend fun loadProviderForSignIn(providerId: Long): Provider? =
        providerCapabilityResolver.snapshot(providerId)?.toLegacyProvider()

    /** Null while the stored password is unreadable: browsing goes on with the stored movies. */
    private suspend fun loadCompatibilityProvider(providerId: Long): Provider? = try {
        loadProviderForSignIn(providerId)
    } catch (_: CredentialDecryptionException) {
        logUnreadableProviderCredentials(providerId)
        null
    }

    private fun logUnreadableProviderCredentials(providerId: Long) {
        Log.w(TAG, "Skipping movie provider work because stored credentials are unreadable (providerId=$providerId)")
    }
}

