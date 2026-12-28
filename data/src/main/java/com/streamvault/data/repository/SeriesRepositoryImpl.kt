package com.streamvault.data.repository

import android.database.sqlite.SQLiteException
import android.util.Log
import com.streamvault.data.manager.M3uEpisodeMetadataStore
import com.streamvault.data.local.dao.*
import com.streamvault.data.local.entity.*
import com.streamvault.data.mapper.*
import com.streamvault.data.remote.stalker.StalkerContentCapabilitiesCodec
import com.streamvault.data.remote.stalker.StalkerEpisodeSelectorDialect
import com.streamvault.data.remote.stalker.StalkerProvider
import com.streamvault.data.remote.stalker.StalkerRequestCoordinator
import com.streamvault.data.remote.stalker.StalkerRequestDescriptor
import com.streamvault.data.remote.stalker.StalkerResponseMetrics
import com.streamvault.data.remote.stalker.StalkerTrafficCoordinator
import com.streamvault.data.remote.stalker.StalkerSeriesDetailDialect
import com.streamvault.data.remote.stalker.StalkerUrlFactory
import com.streamvault.data.remote.stalker.StalkerVodPlaybackDialect
import com.streamvault.data.remote.xtream.XtreamStreamUrlResolver
import com.streamvault.data.security.CredentialDecryptionException
import com.streamvault.data.sync.ContentCachePolicy
import com.streamvault.data.sync.CatalogHydrationCommands
import com.streamvault.data.util.VodPresentationSettings
import com.streamvault.data.util.containsCjk
import com.streamvault.data.util.requiresNormalizedSearch
import com.streamvault.data.util.MAX_VOD_GROUP_MEMBERS
import com.streamvault.data.util.findSeriesGroups
import com.streamvault.data.util.observeVodPresentationSettings
import com.streamvault.data.util.pageVodGroups
import com.streamvault.data.util.buildPresentedSeries
import com.streamvault.data.util.presentSeriesGroup
import com.streamvault.data.util.seriesLogicalGroupId
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import com.streamvault.domain.model.*
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.Result.Success
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.SeriesDetailsUnavailableException
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.util.releaseOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.streamvault.data.util.toFtsPrefixQuery
import com.streamvault.data.util.toSqlPrefixLikePattern
import com.streamvault.data.util.rankSearchResults
import javax.inject.Inject
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.provider.ProviderCapabilityResolver
import com.streamvault.data.provider.TypedProviderClientFactory
import com.streamvault.data.provider.toLegacyProvider
import com.streamvault.data.provider.ProviderCapabilityTimeoutException
import com.streamvault.domain.provider.CapabilityResolution
import com.streamvault.domain.provider.ProviderContentReference
import com.streamvault.domain.util.KeyedMutexRegistry
import com.streamvault.domain.util.BoundedKeySet
import com.streamvault.domain.util.SearchIndexText
import com.streamvault.domain.util.SearchTextNormalizer
import javax.inject.Singleton

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesRepositoryImpl @Inject constructor(
    private val seriesDao: SeriesDao,
    private val episodeDao: EpisodeDao,
    private val categoryDao: CategoryDao,
    private val favoriteDao: FavoriteDao,
    private val playbackHistoryDao: PlaybackHistoryDao,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val providerDao: ProviderDao,
    private val preferencesRepository: PreferencesRepository,
    private val xtreamStreamUrlResolver: XtreamStreamUrlResolver,
    private val xtreamContentIndexDao: XtreamContentIndexDao,
    private val xtreamIndexJobDao: XtreamIndexJobDao,
    private val syncManager: CatalogHydrationCommands,
    private val seriesCategoryHydrationDao: SeriesCategoryHydrationDao,
    private val stalkerRequestCoordinator: StalkerRequestCoordinator,
    private val providerCapabilityResolver: ProviderCapabilityResolver,
    private val typedProviderClientFactory: TypedProviderClientFactory,
    private val vodGroupIndex: VodGroupIndex,
    private val episodeMetadata: M3uEpisodeMetadataStore,
    private val foldedSearch: FoldedCatalogSearch
) : SeriesRepository {
    private companion object {
        const val MAX_BACKGROUND_CATEGORY_REFRESHES = 256
        const val MAX_SQL_HIDDEN_CATEGORY_IDS = 900
        const val TAG = "SeriesRepository"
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
        const val XTREAM_DETAIL_REFRESH_TTL_MILLIS = 6L * 60L * 60L * 1000L
        const val STALKER_DETAIL_REFRESH_TTL_MILLIS = 24L * 60L * 60L * 1000L
        const val CACHE_STATE_SUMMARY_ONLY = "SUMMARY_ONLY"
        const val CACHE_STATE_DETAIL_HYDRATED = "DETAIL_HYDRATED"
        val DETAIL_YEAR_REGEX = Regex("""(19|20)\d{2}""")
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
        val lastModified: Long,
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
    private val seriesPresentationSettingsFlow = preferencesRepository.observeVodPresentationSettings()

    override fun getFeaturedPool(providerId: Long, request: FeaturedPoolRequest): Flow<List<Series>> =
        // SQLite on older Android takes under 1000 variables; beyond that the ids go into the statement.
        (if (request.excludedCategoryIds.size > MAX_SQL_HIDDEN_CATEGORY_IDS) {
            seriesDao.observeLibraryRows(SeriesLibraryQuery.featuredPool(providerId, request))
        } else {
            seriesDao.getFeaturedPool(
                providerId = providerId,
                orderBy = request.order.name,
                excludedCategoryIds = request.excludedCategoryIds.toList(),
                excludeAdult = request.excludeAdult,
                sampleMultiplier = request.sampleMultiplier,
                limit = request.limit
            )
        }).distinctUntilChanged()
            .combine(seriesPresentationSettingsFlow) { entities, settings ->
                buildPresentedSeries(entities.map { it.toDomain() }, settings)
            }.flowOn(Dispatchers.Default)

    override fun getSeries(providerId: Long): Flow<List<Series>> =
        combine(
            seriesDao.getByProvider(providerId),
            preferencesRepository.parentalControlLevel
        ) { entities, level: Int ->
            if (level >= 3) {
                entities.filter { !it.isAdult && !it.isUserProtected }
            } else {
                entities
            }
        }.map { list -> list.map { it.toDomain() } }
            .combine(seriesPresentationSettingsFlow) { list, settings ->
                buildPresentedSeries(list, settings)
            }.flowOn(Dispatchers.Default)

    override suspend fun getSeriesByTmdbIds(providerId: Long, tmdbIds: List<Long>): List<Series> {
        val ids = tmdbIds.asSequence().filter { it > 0L }.distinct().toList()
        if (ids.isEmpty()) return emptyList()
        val hideProtected = preferencesRepository.parentalControlLevel.first() >= 3
        val rows = ids.chunked(400).flatMap { seriesDao.getByProviderTmdbIdsSync(providerId, it) }
            .asSequence()
            .filterNot { hideProtected && (it.isAdult || it.isUserProtected) }
            .map { it.toDomain() }
            .toList()
        return buildPresentedSeries(rows, seriesPresentationSettingsFlow.first())
    }

    override fun getSeriesByCategory(providerId: Long, categoryId: Long): Flow<List<Series>> =
        flow {
            ensureXtreamCategoryLoaded(providerId, categoryId)
            emitAll(
                combine(
                    seriesDao.getByCategory(providerId, categoryId),
                    preferencesRepository.parentalControlLevel
                ) { entities, level: Int ->
                    if (level >= 3) {
                        entities.filter { !it.isAdult && !it.isUserProtected }
                    } else {
                        entities
                    }
                }.map { list -> list.map { it.toDomain() } }
                    .combine(seriesPresentationSettingsFlow) { list, settings ->
                        buildPresentedSeries(list, settings)
                    }.flowOn(Dispatchers.Default)
            )
        }

    override fun getSeriesByCategoryPage(
        providerId: Long,
        categoryId: Long,
        limit: Int,
        offset: Int
    ): Flow<List<Series>> = flow {
        ensureXtreamCategoryLoaded(providerId, categoryId, requiredCount = offset + limit)
        emitAll(
            byParentalLevel(
                all = { seriesDao.getByCategoryPage(providerId, categoryId, limit, offset) },
                unprotected = {
                    observeLibraryPage(providerId, categoryId, hideProtected = true, limit = limit, offset = offset)
                }
            ).map { list -> list.map { it.toDomain() } }
                .combine(seriesPresentationSettingsFlow) { list, settings ->
                    buildPresentedSeries(list, settings)
                }.flowOn(Dispatchers.Default)
        )
    }

    override fun getSeriesByCategoryPreview(providerId: Long, categoryId: Long, limit: Int): Flow<List<Series>> =
        flow {
            ensureXtreamCategoryLoaded(providerId, categoryId, requiredCount = limit)
            emitAll(
                byParentalLevel(
                    all = { seriesDao.getByCategoryPreview(providerId, categoryId, limit) },
                    unprotected = { seriesDao.getByCategoryPreviewUnprotected(providerId, categoryId, limit) }
                ).map { list -> list.map { it.toDomain() } }
                    .combine(seriesPresentationSettingsFlow) { list, settings ->
                        buildPresentedSeries(list, settings).take(limit)
                    }.flowOn(Dispatchers.Default)
            )
        }

    override fun getCategoryPreviewRows(providerId: Long, categoryIds: List<Long>, limitPerCategory: Int): Flow<Map<Long?, List<Series>>> =
        combine(
            categoryDao.getByProviderAndType(providerId, ContentType.SERIES.name),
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
                // Series switched off: show stored previews only. The wildcard check below can call
                // the portal, so it is skipped too.
                val hydrationAllowed = provider?.seriesAllowed() != false
                val previewCategories = if (hydrationAllowed && provider?.type == ProviderType.STALKER_PORTAL) {
                    val stalkerProvider = createStalkerProvider(providerId)
                    if (stalkerProvider == null) {
                        filteredCategories
                    } else {
                        val nonWildcard = filteredCategories.filterNot { category ->
                            stalkerProvider.isWildcardCategory(ContentType.SERIES, category.categoryId)
                        }
                        if (nonWildcard.isNotEmpty()) nonWildcard else filteredCategories
                    }
                } else {
                    filteredCategories
                }
                val allowWildcardHydration = previewCategories.size == filteredCategories.size
                if (previewCategories.isEmpty()) {
                    send(emptyMap())
                    return@channelFlow
                }
                if (provider != null && hydrationAllowed &&
                    (provider.type == ProviderType.XTREAM_CODES || provider.type == ProviderType.STALKER_PORTAL)
                ) {
                    previewCategories.forEach { category ->
                        triggerSeriesCategoryHydration(
                            providerId = providerId,
                            categoryId = category.categoryId,
                            provider = provider,
                            requiredCount = limitPerCategory,
                            allowStalkerWildcard = allowWildcardHydration
                        )
                    }
                }
                val categoryGroupFlows: List<Flow<Pair<Long?, List<Series>>>> = previewCategories.map { cat ->
                    val preview = if (level >= 3) {
                        seriesDao.getByCategoryPreviewUnprotected(providerId, cat.categoryId, limitPerCategory)
                    } else {
                        seriesDao.getByCategoryPreview(providerId, cat.categoryId, limitPerCategory)
                    }
                    preview.map { entities ->
                        (cat.categoryId as Long?) to entities.map { it.toDomain() }
                    }
                }
                combine(
                    combine(categoryGroupFlows) { pairs ->
                        pairs.associate { it.first to it.second }
                    },
                    seriesPresentationSettingsFlow
                ) { previews, settings ->
                    previews.mapValues { (_, items) -> buildPresentedSeries(items, settings).take(limitPerCategory) }
                }.flowOn(Dispatchers.Default).collect { previews ->
                    send(previews)
                }
            }
        }

    override fun getTopRatedPreview(providerId: Long, limit: Int): Flow<List<Series>> =
        byParentalLevel(
            all = { seriesDao.getTopRatedPreview(providerId, limit) },
            unprotected = { seriesDao.getTopRatedPreviewUnprotected(providerId, limit) }
        ).map { list -> list.map { it.toDomain() } }
            .combine(seriesPresentationSettingsFlow) { list, settings ->
                buildPresentedSeries(list, settings).take(limit)
            }.flowOn(Dispatchers.Default)

    override fun getTopRatedPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: Set<Long>,
        limit: Int
    ): Flow<List<Series>> {
        if (hiddenCategoryIds.isEmpty()) return getTopRatedPreview(providerId, limit)
        // SQLite caps bound variables (999 on older devices); beyond that the ids go into the statement.
        if (hiddenCategoryIds.size > MAX_SQL_HIDDEN_CATEGORY_IDS) {
            return byParentalLevel(
                all = {
                    observeLibraryPage(
                        providerId, null, LibraryFilterType.ALL, LibrarySortBy.RATING,
                        hideProtected = false, hiddenCategoryIds = hiddenCategoryIds, limit = limit
                    )
                },
                unprotected = {
                    observeLibraryPage(
                        providerId, null, LibraryFilterType.ALL, LibrarySortBy.RATING,
                        hideProtected = true, hiddenCategoryIds = hiddenCategoryIds, limit = limit
                    )
                }
            ).map { list -> list.map { it.toDomain() } }
                .combine(seriesPresentationSettingsFlow) { rows, settings ->
                    buildPresentedSeries(rows, settings).take(limit)
                }.flowOn(Dispatchers.Default)
        }
        return byParentalLevel(
            all = {
                seriesDao.getTopRatedPreviewExcludingHiddenCategories(
                    providerId, hiddenCategoryIds.toList(), limit
                )
            },
            unprotected = {
                seriesDao.getTopRatedPreviewExcludingHiddenCategoriesUnprotected(
                    providerId, hiddenCategoryIds.toList(), limit
                )
            }
        ).map { list -> list.map { it.toDomain() } }
            .combine(seriesPresentationSettingsFlow) { list, settings ->
                buildPresentedSeries(list, settings).take(limit)
            }.flowOn(Dispatchers.Default)
    }

    override fun getFreshPreview(providerId: Long, limit: Int): Flow<List<Series>> =
        byParentalLevel(
            all = { seriesDao.getFreshPreview(providerId, limit) },
            unprotected = { seriesDao.getFreshPreviewUnprotected(providerId, limit) }
        ).map { list -> list.map { it.toDomain() } }
            .combine(seriesPresentationSettingsFlow) { list, settings ->
                buildPresentedSeries(list, settings).take(limit)
            }.flowOn(Dispatchers.Default)

    override fun getFreshPreviewExcludingHiddenCategories(
        providerId: Long,
        hiddenCategoryIds: Set<Long>,
        limit: Int
    ): Flow<List<Series>> {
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
                .combine(seriesPresentationSettingsFlow) { rows, settings ->
                    buildPresentedSeries(rows, settings).take(limit)
                }.flowOn(Dispatchers.Default)
        }
        return byParentalLevel(
            all = {
                seriesDao.getFreshPreviewExcludingHiddenCategories(
                    providerId, hiddenCategoryIds.toList(), limit
                )
            },
            unprotected = {
                seriesDao.getFreshPreviewExcludingHiddenCategoriesUnprotected(
                    providerId, hiddenCategoryIds.toList(), limit
                )
            }
        ).map { list -> list.map { it.toDomain() } }
            .combine(seriesPresentationSettingsFlow) { list, settings ->
                buildPresentedSeries(list, settings).take(limit)
            }.flowOn(Dispatchers.Default)
    }

    override fun getSeriesByIds(ids: List<Long>): Flow<List<Series>> =
        combine(
            observeInChunks(ids.distinct()) { chunk -> seriesDao.getByIds(chunk) },
            preferencesRepository.parentalControlLevel
        ) { entities, level: Int ->
            entities.filter { level < 3 || (!it.isAdult && !it.isUserProtected) }.map { it.toDomain() }
        }

    override fun getCategories(providerId: Long): Flow<List<Category>> =
        combine(
            categoryDao.getByProviderAndType(providerId, ContentType.SERIES.name),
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
            all = { seriesDao.getCategoryCounts(providerId) },
            unprotected = { seriesDao.getCategoryCountsUnprotected(providerId) }
        ).map { counts ->
            counts.associate { it.categoryId to it.item_count }
        }

    override fun getLibraryCount(providerId: Long): Flow<Int> =
        byParentalLevel(
            all = { seriesDao.getCount(providerId) },
            unprotected = { seriesDao.getCountUnprotected(providerId) }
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
    ): Flow<List<SeriesBrowseEntity>> = seriesDao.observeLibraryRows(
        SeriesLibraryQuery.page(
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

    override fun browseSeries(query: LibraryBrowseQuery): Flow<PagedResult<Series>> {
        // A search page is loaded again when the folded index takes over; other pages load once.
        if (query.searchQuery.isBlank()) return loadSeriesPage(query)
        return foldedSearch.whenReady(before = { loadSeriesPage(query) }, after = { loadSeriesPage(query) })
    }

    private fun loadSeriesPage(query: LibraryBrowseQuery): Flow<PagedResult<Series>> {
        return flow {
            val normalizedSearch = query.searchQuery.trim()
            val requiresCompleteCategory = (normalizedSearch.length >= MIN_SEARCH_QUERY_LENGTH || normalizedSearch.containsCjk()) ||
                query.filterBy.type != LibraryFilterType.ALL ||
                query.sortBy != LibrarySortBy.LIBRARY ||
                preferencesRepository.vodDuplicateHandlingMode.first() != VodDuplicateHandlingMode.SHOW_ALL
            val browsingProvider = loadCompatibilityProvider(query.providerId)
            // Series switched off: browse only what is stored, without any hydration request.
            val seriesOn = browsingProvider?.seriesAllowed() != false
            if (!seriesOn) {
                // stored rows only
            } else if (browsingProvider?.type == ProviderType.STALKER_PORTAL) {
                query.categoryId?.let { syncManager.prioritizeStalkerIndexCategory(query.providerId, ContentType.SERIES, it) }
            } else if (requiresCompleteCategory) {
                query.categoryId?.let { requestCategoryHydration(query.providerId, it, VodCategoryHydrationRequest.COMPLETE) }
            }
            query.categoryId
                ?.takeIf { (normalizedSearch.length < MIN_SEARCH_QUERY_LENGTH && !normalizedSearch.containsCjk()) }
                ?.let {
                    val provider = loadCompatibilityProvider(query.providerId)
                    if (seriesOn && provider?.type == ProviderType.XTREAM_CODES) {
                        ensureXtreamCategoryLoaded(
                            providerId = query.providerId,
                            categoryId = it,
                            requiredCount = browseFetchLimit(query)
                        )
                    }
                }
            val browseQuery = if (seriesOn && browsingProvider?.type == ProviderType.STALKER_PORTAL &&
                query.categoryId?.let { createStalkerProvider(query.providerId)?.isWildcardCategory(ContentType.SERIES, it) } == true
            ) query.copy(categoryId = null) else query
            emit(fetchSeriesBrowseResult(browseQuery))
        }.flowOn(Dispatchers.IO)
    }

    override fun observeCategoryHydration(
        providerId: Long,
        categoryId: Long
    ): Flow<VodCategoryHydration?> = seriesCategoryHydrationDao.observe(providerId, categoryId).map { entity ->
        entity?.let {
            VodCategoryHydration(
                lastSuccessfulPage = it.lastSuccessfulPage,
                totalPages = it.totalPages,
                advertisedTotalItems = it.advertisedTotalItems,
                advertisedTotalPages = it.advertisedTotalPages,
                itemCount = it.itemCount,
                isComplete = it.isComplete,
                isTruncated = it.lastStatus == "TRUNCATED",
                hasSeries = it.itemCount > 0,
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
        // Series switched off: nothing to hydrate, and that is not an error.
        if (!provider.seriesAllowed()) return Result.success(Unit)
        syncManager.prioritizeStalkerIndexCategory(providerId, ContentType.SERIES, categoryId)
        val effectiveRequest = if (request == VodCategoryHydrationRequest.COMPLETE) {
            VodCategoryHydrationRequest.OPEN
        } else request
        val current = seriesCategoryHydrationDao.get(providerId, categoryId)
        val requestedPage = if (effectiveRequest == VodCategoryHydrationRequest.NEXT_PAGE) {
            ((current?.lastSuccessfulPage ?: 0) + 1).coerceAtLeast(1)
        } else null
        val hasDerived = seriesDao.countByCategoryAndOrigin(
            providerId,
            categoryId,
            SeriesCatalogOrigin.VOD_DERIVED
        ) > 0
        if (!hasDerived && !(effectiveRequest == VodCategoryHydrationRequest.OPEN && (current?.lastSuccessfulPage ?: 0) > 0)) {
            val count = seriesDao.getCountByCategory(providerId, categoryId).first()
            hydrateStalkerSeriesCategoryToCount(
                providerId = providerId,
                categoryId = categoryId,
                provider = provider,
                requiredCount = if (effectiveRequest == VodCategoryHydrationRequest.COMPLETE) Int.MAX_VALUE else count + 1,
                localCount = count,
                hydration = current,
                loadCompletely = effectiveRequest == VodCategoryHydrationRequest.COMPLETE,
                requestedPage = requestedPage
            )
        }
        val derivedResult = if (
            hasDerived && provider.catalogLayout == CatalogLayout.SPLIT && provider.catalogLayoutDetectionVersion > 0
        ) {
            syncManager.hydrateSplitVodSeriesCategory(providerId, categoryId, effectiveRequest)
        } else {
            Result.success(Unit)
        }
        return derivedResult
    }

    override fun searchSeries(providerId: Long, query: String): Flow<List<Series>> =
        searchSeriesExcludingCombined(providerId, query, emptySet())

    override fun searchSeriesExcludingCombined(
        providerId: Long,
        query: String,
        hiddenCombinedIds: Set<Long>
    ): Flow<List<Series>> =
        query.trim().takeIf { it.length >= MIN_SEARCH_QUERY_LENGTH || it.containsCjk() }.let { searchable ->
            if (searchable == null) {
            flowOf(emptyList())
            } else flow {
                // Hidden and protected titles are dropped after the query, so read further when there are any.
                val hiddenCategoryIds =
                    preferencesRepository.getHiddenCategoryIds(providerId, ContentType.SERIES).first()
                val showsProtected = AdultContentVisibilityPolicy.showInAggregatedSurfaces(
                    preferencesRepository.parentalControlLevel.first()
                )
                val limit = if (hiddenCategoryIds.isEmpty() && hiddenCombinedIds.isEmpty() && showsProtected) {
                    SEARCH_RESULT_LIMIT
                } else {
                    FILTERED_SEARCH_LIMIT
                }
                val results = combine(
                    safeSeriesSearchFlow(
                        providerId = providerId,
                        categoryId = null,
                        limit = limit,
                        source = seriesSearchSource(providerId, searchable, categoryId = null, limit = limit),
                        fallback = { fallbackSeriesSearch(providerId, query.trim(), limit) },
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
                }.combine(favoriteDao.getGlobalByType(providerId, ContentType.SERIES.name)) { series, favorites ->
                    val favoriteIds = favorites.map { it.contentId }.toSet()
                    series.map { if (it.id in favoriteIds) it.copy(isFavorite = true) else it }
                }.combine(seriesPresentationSettingsFlow) { series, settings ->
                    buildPresentedSeries(series, settings)
                }.flowOn(Dispatchers.Default)
                emitAll(results)
            }
        }

    override suspend fun getSeriesById(seriesId: Long): Series? =
        seriesDao.getById(seriesId)?.toDomain()

    override suspend fun getSeriesVariants(seriesId: Long): List<VodSeriesVariant> {
        val series = getSeriesById(seriesId) ?: return emptyList()
        if (series.providerId <= 0L) return emptyList()
        return attachSeriesPresentation(series).variants
    }

    override suspend fun hasExplicitSeriesVariantSelection(seriesId: Long): Boolean {
        val series = getSeriesById(seriesId) ?: return true
        if (series.providerId <= 0L) return true
        val settings = seriesPresentationSettingsFlow.first()
        val currentKey = "${series.providerId}|${seriesLogicalGroupId(series)}"
        if (currentKey in settings.preferredVariants) return true
        val raw = loadSeriesPresentationCandidates(series).filter { it.providerId == series.providerId }
        // Membership is derived from existing grouping even if presentation is currently Show All.
        val members = buildPresentedSeries(raw.map { it.toDomain() }, settings.copy(
            duplicateHandlingMode = VodDuplicateHandlingMode.GROUPED
        )).firstOrNull { it.id == series.id || it.variants.any { variant -> variant.rawSeriesId == series.id } }
        val ids = members?.variants?.map { it.rawSeriesId }.orEmpty().toSet() + series.id
        return settings.preferredVariants.any { (key, selectedId) ->
            key.startsWith("${series.providerId}|") && selectedId in ids
        }
    }

    override suspend fun getEpisodeById(episodeId: Long): Episode? =
        episodeDao.getById(episodeId)?.toDomain()

    override suspend fun getSeriesDetails(
        providerId: Long,
        seriesId: Long,
        knownPresentation: SeriesDetailPresentationHint?
    ): Result<Series> {
        val seriesEntity = seriesDao.getById(seriesId)
            ?: seriesDao.getBySeriesId(providerId, seriesId)
            ?: return Result.error("Series not found")

        val provider = try {
            loadProviderForSignIn(providerId)
        } catch (_: CredentialDecryptionException) {
            // No detail fetch without the password; the stored series is still worth showing.
            logUnreadableProviderCredentials(providerId)
            return Result.success(attachSeriesPresentation(buildSeriesWithPersistedEpisodes(seriesEntity), knownPresentation))
        } ?: return Result.error("Provider not found")

        // Series switched off: return the stored series without a detail fetch.
        if (!provider.seriesAllowed()) {
            return Result.success(attachSeriesPresentation(buildSeriesWithPersistedEpisodes(seriesEntity), knownPresentation))
        }

        if (seriesEntity.seriesId <= 0L) {
            return Result.success(attachSeriesPresentation(buildSeriesWithPersistedEpisodes(seriesEntity), knownPresentation))
        }

        if (provider.type == ProviderType.XTREAM_CODES && seriesEntity.hasFreshXtreamDetails()) {
            val localSeries = buildSeriesWithPersistedEpisodes(seriesEntity)
            if (localSeries.seasons.any { season -> season.episodes.isNotEmpty() }) {
                return Result.success(attachSeriesPresentation(localSeries, knownPresentation))
            }
        }
        if (provider.type == ProviderType.STALKER_PORTAL && seriesEntity.hasFreshStalkerDetails()) {
            val localSeries = buildSeriesWithPersistedEpisodes(seriesEntity)
            // Older catalog-page REPLACE writes could cascade-delete the episodes
            // while leaving the parent marked as freshly hydrated. Retry that empty
            // episode list when the series is opened again.
            if (
                localSeries.seasons.any { season -> season.episodes.isNotEmpty() }
            ) {
                return Result.success(attachSeriesPresentation(localSeries, knownPresentation))
            }
        }

        val remoteResult = try {
            val capabilitySet = when (val resolution = providerCapabilityResolver.resolve(providerId)) {
                is CapabilityResolution.Available -> resolution.capability
                is CapabilityResolution.ConfigurationError,
                is CapabilityResolution.Restricted,
                is CapabilityResolution.Unsupported -> return Result.success(
                    attachSeriesPresentation(buildSeriesWithPersistedEpisodes(seriesEntity), knownPresentation)
                )
            }
            val seriesSource = when (val resolution = capabilitySet.seriesCatalog()) {
                is CapabilityResolution.Available -> resolution.capability
                is CapabilityResolution.ConfigurationError,
                is CapabilityResolution.Restricted,
                is CapabilityResolution.Unsupported -> return Result.success(
                    attachSeriesPresentation(buildSeriesWithPersistedEpisodes(seriesEntity), knownPresentation)
                )
            }
            seriesSource.hydrateSeries(
                reference = ProviderContentReference(
                    providerId = providerId,
                    localId = seriesEntity.id,
                    streamId = seriesEntity.seriesId,
                    remoteId = seriesEntity.providerSeriesId,
                    seriesCatalogOrigin = seriesEntity.catalogOrigin,
                    episodePlaybackTemplateUrl = seriesEntity.episodePlaybackTemplateUrl
                ),
                current = buildSeriesWithPersistedEpisodes(seriesEntity)
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (provider.type == ProviderType.XTREAM_CODES) {
                xtreamContentIndexDao.markDetailHydrationError(
                    providerId = providerId,
                    contentType = ContentType.SERIES.name,
                    remoteId = seriesEntity.providerSeriesId?.takeIf { it.isNotBlank() } ?: seriesEntity.seriesId.toString(),
                    errorState = "DETAIL_FAILED_RETRYABLE"
                )
            }
            return cachedSeriesOrError(
                seriesEntity = seriesEntity,
                knownPresentation = knownPresentation,
                message = e.message ?: "Failed to load series details",
                exception = e
            )
        }

        return when (remoteResult) {
            is Result.Success -> {
                val remoteSeries = remoteResult.data
                val hasRemoteEpisodes = remoteSeries.seasons.any { season -> season.episodes.isNotEmpty() }
                val persistedEpisodesBefore = episodeDao.getBySeriesSync(seriesEntity.id)
                val hasPersistedEpisodes = persistedEpisodesBefore.isNotEmpty()

                val updatedSeries = seriesEntity.copy(
                    name = remoteSeries.name.ifBlank { seriesEntity.name },
                    sortName = catalogSortKey(remoteSeries.name.ifBlank { seriesEntity.name }),
                    posterUrl = remoteSeries.posterUrl ?: seriesEntity.posterUrl,
                    backdropUrl = remoteSeries.backdropUrl ?: seriesEntity.backdropUrl,
                    categoryId = remoteSeries.categoryId ?: seriesEntity.categoryId,
                    categoryName = remoteSeries.categoryName ?: seriesEntity.categoryName,
                    plot = remoteSeries.plot ?: seriesEntity.plot,
                    cast = remoteSeries.cast ?: seriesEntity.cast,
                    director = remoteSeries.director ?: seriesEntity.director,
                    genre = remoteSeries.genre ?: seriesEntity.genre,
                    releaseDate = remoteSeries.releaseDate ?: seriesEntity.releaseDate,
                    rating = if (remoteSeries.rating > 0f) remoteSeries.rating else seriesEntity.rating,
                    tmdbId = remoteSeries.tmdbId ?: seriesEntity.tmdbId,
                    youtubeTrailer = remoteSeries.youtubeTrailer ?: seriesEntity.youtubeTrailer,
                    episodeRunTime = remoteSeries.episodeRunTime ?: seriesEntity.episodeRunTime,
                    lastModified = if (remoteSeries.lastModified > 0) remoteSeries.lastModified else seriesEntity.lastModified,
                    providerSeriesId = remoteSeries.providerSeriesId?.takeIf { it.isNotBlank() } ?: seriesEntity.providerSeriesId,
                    catalogOrigin = if (seriesEntity.catalogOrigin == SeriesCatalogOrigin.NATIVE) {
                        SeriesCatalogOrigin.NATIVE
                    } else {
                        remoteSeries.catalogOrigin
                    },
                    episodePlaybackTemplateUrl = remoteSeries.episodePlaybackTemplateUrl
                        ?: seriesEntity.episodePlaybackTemplateUrl,
                    cacheState = if (hasRemoteEpisodes || hasPersistedEpisodes) {
                        CACHE_STATE_DETAIL_HYDRATED
                    } else {
                        "SUMMARY_ONLY"
                    },
                    detailHydratedAt = if (hasRemoteEpisodes || hasPersistedEpisodes) {
                        System.currentTimeMillis()
                    } else {
                        0L
                    }
                )
                seriesDao.update(updatedSeries)
                if (provider.type == ProviderType.XTREAM_CODES) {
                    xtreamContentIndexDao.markDetailHydrated(
                        providerId = providerId,
                        contentType = ContentType.SERIES.name,
                        remoteId = seriesEntity.providerSeriesId?.takeIf { it.isNotBlank() } ?: seriesEntity.seriesId.toString(),
                        localContentId = seriesEntity.id,
                        imageUrl = updatedSeries.posterUrl,
                        detailHydratedAt = updatedSeries.detailHydratedAt
                    )
                }

                val episodesToPersist = remoteSeries.seasons
                    .flatMap { season ->
                        season.episodes.map { episode ->
                            val remoteEpisodeId = episode.episodeId.takeIf { it > 0 } ?: episode.id
                            episode.copy(
                                id = 0,
                                episodeId = remoteEpisodeId,
                                seasonNumber = if (episode.seasonNumber > 0) episode.seasonNumber else season.seasonNumber,
                                seriesId = seriesEntity.id,
                                providerId = providerId
                            ).toEntity().copy(
                                id = 0,
                                episodeId = remoteEpisodeId,
                                seriesId = seriesEntity.id,
                                providerId = providerId
                            )
                        }
                    }

                val adoptRemoteEpisodes = shouldAdoptRemoteEpisodes(
                    remoteIds = episodesToPersist.map { it.episodeId },
                    storedIds = persistedEpisodesBefore.map { it.episodeId }
                )

                if (adoptRemoteEpisodes) {
                    episodeDao.replaceAll(seriesEntity.id, providerId, episodesToPersist)
                }

                val persistedSeries = seriesDao.getById(seriesEntity.id) ?: updatedSeries
                val persistedEpisodes = episodeDao.getBySeriesSync(seriesEntity.id).map { it.toDomain() }
                val persistedByRemoteEpisodeId = persistedEpisodes.associateBy {
                    it.episodeId.takeIf { remoteId -> remoteId > 0 } ?: it.id
                }

                val remoteSeasonMetadataByNumber = remoteSeries.seasons.associateBy { it.seasonNumber }
                val mergedSeasons = if (adoptRemoteEpisodes) {
                    remoteSeries.seasons
                        .sortedBy { it.seasonNumber }
                        .map { remoteSeason ->
                            val seenIds = mutableSetOf<String>()
                            val mergedEpisodes = remoteSeason.episodes
                                .mapNotNull { remoteEpisode ->
                                    val remoteEpisodeId = remoteEpisode.episodeId.takeIf { it > 0 } ?: remoteEpisode.id
                                    val dedupeKey = if (remoteEpisodeId > 0) remoteEpisodeId.toString()
                                        else "${remoteEpisode.seasonNumber}-${remoteEpisode.episodeNumber}"
                                    if (!seenIds.add(dedupeKey)) {
                                        Log.w(TAG, "Duplicate episode skipped: seriesId=${seriesEntity.id} key=$dedupeKey")
                                        return@mapNotNull null
                                    }
                                    persistedByRemoteEpisodeId[remoteEpisodeId] ?: remoteEpisode.copy(
                                        episodeId = remoteEpisodeId,
                                        seriesId = seriesEntity.id,
                                        providerId = providerId
                                    )
                                }
                                .sortedBy { it.episodeNumber }
                            remoteSeason.copy(
                                episodes = mergedEpisodes,
                                episodeCount = mergedEpisodes.size
                            )
                        }
                } else if (persistedEpisodes.isNotEmpty()) {
                    persistedEpisodes.groupBy { it.seasonNumber }
                        .entries
                        .sortedBy { it.key }
                        .map { (seasonNumber, episodes) ->
                            val seasonMetadata = remoteSeasonMetadataByNumber[seasonNumber]
                            Season(
                                seasonNumber = seasonNumber,
                                name = seasonMetadata?.name?.takeIf { it.isNotBlank() },
                                coverUrl = seasonMetadata?.coverUrl,
                                airDate = seasonMetadata?.airDate,
                                episodes = episodes,
                                episodeCount = seasonMetadata?.episodeCount?.takeIf { it > 0 } ?: episodes.size
                            )
                        }
                } else if (remoteSeries.seasons.isNotEmpty()) {
                    remoteSeries.seasons.sortedBy { it.seasonNumber }
                } else {
                    persistedEpisodes.groupBy { it.seasonNumber }
                        .entries
                        .sortedBy { it.key }
                        .map { (seasonNumber, episodes) ->
                            Season(
                                seasonNumber = seasonNumber,
                                episodes = episodes,
                                episodeCount = episodes.size
                            )
                        }
                }

                Result.success(
                    attachSeriesPresentation(
                        persistedSeries.toDomain().copy(seasons = mergedSeasons),
                        knownPresentation
                    )
                )
            }
            is Result.Error -> {
                if (provider.type == ProviderType.XTREAM_CODES) {
                    xtreamContentIndexDao.markDetailHydrationError(
                        providerId = providerId,
                        contentType = ContentType.SERIES.name,
                        remoteId = seriesEntity.providerSeriesId?.takeIf { it.isNotBlank() } ?: seriesEntity.seriesId.toString(),
                        errorState = if (remoteResult.exception is ProviderCapabilityTimeoutException) {
                            "DETAIL_FAILED_TIMEOUT"
                        } else {
                            "DETAIL_FAILED_RETRYABLE"
                        }
                    )
                }
                cachedSeriesOrError(
                    seriesEntity = seriesEntity,
                    knownPresentation = knownPresentation,
                    message = remoteResult.message,
                    exception = remoteResult.exception
                )
            }
            is Result.Loading -> Result.error("Unexpected loading state")
        }
    }

    override suspend fun getEpisodeStreamInfo(episode: Episode): Result<StreamInfo> = try {
        xtreamStreamUrlResolver.resolveAndCommitMetadata(
            url = episode.streamUrl,
            fallbackProviderId = episode.providerId,
            fallbackStreamId = episode.episodeId.takeIf { it > 0 } ?: episode.id,
            fallbackContentType = ContentType.SERIES_EPISODE,
            fallbackContainerExtension = episode.containerExtension
        )?.let { resolvedStream ->
            val ext = resolvedStream.containerExtension ?: episode.containerExtension
            Result.success(
                StreamInfo(
                    url = resolvedStream.url,
                    title = episode.titleOrCode(),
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
                ).withM3uPlaybackMetadata(episodeMetadata.get(episode.providerId, episode.episodeId))
            )
        } ?: Result.error("No stream URL available for episode: ${episode.titleOrCode()}")
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Result.error(e.message ?: "Failed to resolve stream URL for episode: ${episode.titleOrCode()}", e)
    }

    override suspend fun refreshSeries(providerId: Long): Result<Unit> =
        Result.success(Unit) // Handled by ProviderRepository

    private suspend fun cachedSeriesOrError(
        seriesEntity: SeriesEntity,
        knownPresentation: SeriesDetailPresentationHint?,
        message: String,
        exception: Throwable?
    ): Result<Series> {
        val localSeries = attachSeriesPresentation(buildSeriesWithPersistedEpisodes(seriesEntity), knownPresentation)
        val hasEpisodes = localSeries.seasons.any { season -> season.episodes.isNotEmpty() }
        return if (hasEpisodes) {
            Result.success(localSeries)
        } else {
            Result.error(message, SeriesDetailsUnavailableException(message, exception))
        }
    }

    private suspend fun buildSeriesWithPersistedEpisodes(seriesEntity: SeriesEntity): Series {
        val episodes = episodeDao.getBySeriesSync(seriesEntity.id).map { it.toDomain() }
        val seasons = episodes.groupBy { it.seasonNumber }
            .entries
            .sortedBy { it.key }
            .map { (seasonNumber, seasonEpisodes) ->
                Season(
                    seasonNumber = seasonNumber,
                    episodes = seasonEpisodes,
                    episodeCount = seasonEpisodes.size
                )
            }
        return seriesEntity.toDomain().copy(seasons = seasons)
    }

    private suspend fun attachSeriesPresentation(
        series: Series,
        knownPresentation: SeriesDetailPresentationHint? = null
    ): Series {
        val settings = seriesPresentationSettingsFlow.first()
        if (settings.duplicateHandlingMode == VodDuplicateHandlingMode.SHOW_ALL) {
            return series
        }
        knownPresentation
            ?.takeIf { hint ->
                hint.providerId == series.providerId && hint.variants.any { variant -> variant.rawSeriesId == series.id }
            }
            ?.let { hint ->
                return attachPresentedSeries(
                    series = series,
                    logicalGroupId = hint.logicalGroupId,
                    variants = hint.variants,
                    duplicateConfidence = hint.duplicateConfidence
                )
            }
        val groupedSeries = buildPresentedSeries(
            series = loadSeriesPresentationCandidates(series).map { it.toDomain() },
            settings = settings
        ).firstOrNull { presented ->
            presented.id == series.id || presented.variants.any { variant -> variant.rawSeriesId == series.id }
        } ?: return series
        return attachPresentedSeries(
            series = series,
            logicalGroupId = groupedSeries.logicalGroupId,
            variants = groupedSeries.variants,
            duplicateConfidence = groupedSeries.duplicateConfidence,
            fallbackVariantLabel = groupedSeries.variantLabel
        )
    }

    private suspend fun loadSeriesPresentationCandidates(series: Series): List<SeriesEntity> {
        series.tmdbId?.takeIf { it > 0L }?.let { tmdbId ->
            val tmdbMatches = seriesDao.getByProviderAndTmdbIdSync(series.providerId, tmdbId)
            if (tmdbMatches.isNotEmpty()) {
                return tmdbMatches
            }
        }

        val displayYear = seriesDisplayYearForDetail(series)
        if (displayYear != null) {
            val narrowed = (
                seriesDao.getByProviderAndReleaseYearPrefixSync(series.providerId, "$displayYear%") +
                    listOfNotNull(seriesDao.getById(series.id))
                ).distinctBy { it.id }
            if (narrowed.isNotEmpty()) {
                return narrowed
            }
        }

        return listOfNotNull(seriesDao.getById(series.id))
    }

    private fun attachPresentedSeries(
        series: Series,
        logicalGroupId: String?,
        variants: List<VodSeriesVariant>,
        duplicateConfidence: VodDuplicateConfidence,
        fallbackVariantLabel: String? = null
    ): Series {
        val selectedVariant = variants.firstOrNull { it.rawSeriesId == series.id }
        return series.copy(
            logicalGroupId = logicalGroupId ?: "",
            selectedVariantId = series.id,
            variants = variants,
            duplicateConfidence = duplicateConfidence,
            variantLabel = selectedVariant?.label ?: fallbackVariantLabel
        )
    }

    private fun seriesDisplayYearForDetail(series: Series): Int? =
        series.releaseDate?.filter(Char::isDigit)?.take(4)?.toIntOrNull()
            ?: DETAIL_YEAR_REGEX.find(series.name)?.value?.toIntOrNull()

    private suspend fun seriesBrowseSource(query: LibraryBrowseQuery, hiddenCategories: Set<Long>): Flow<List<Series>> {
        val normalizedSearch = query.searchQuery.trim()
        val fetchLimit = browseFetchLimit(query)
        // Titles left out below are left out of the rows read too, or they would use up the row limit.
        val hideProtected = preferencesRepository.parentalControlLevel.first() >= 3
        val categoryLimit = if (hideProtected) FILTERED_SEARCH_LIMIT else SEARCH_OVERSAMPLE_LIMIT
        val fastFlow = when {
            (normalizedSearch.length >= MIN_SEARCH_QUERY_LENGTH || normalizedSearch.containsCjk()) -> {
                query.categoryId?.let { categoryId ->
                    combine(
                        safeSeriesSearchFlow(
                            providerId = query.providerId,
                            categoryId = categoryId,
                            limit = categoryLimit,
                            source = seriesSearchSource(query.providerId, normalizedSearch, categoryId, categoryLimit),
                            fallback = {
                                fallbackSeriesSearch(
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
                } ?: searchSeries(query.providerId, normalizedSearch)
            }
            else -> null
        }

        val categoryId = query.categoryId
        return fastFlow ?: flow {
            categoryId?.let { ensureXtreamCategoryLoaded(query.providerId, it, fetchLimit) }
            val source = if (hideProtected || (categoryId == null && hiddenCategories.isNotEmpty())) {
                observeLibraryPage(
                    query.providerId, categoryId, hideProtected = hideProtected,
                    hiddenCategoryIds = hiddenCategories, limit = fetchLimit
                )
            } else if (categoryId == null) {
                seriesDao.getByProviderPage(query.providerId, fetchLimit, 0)
            } else {
                seriesDao.getByCategoryPage(query.providerId, categoryId, fetchLimit, 0)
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
        else preferencesRepository.getHiddenCategoryIds(query.providerId, ContentType.SERIES).first() +
            query.excludedCategoryIds

    private suspend fun fetchSeriesBrowseResult(query: LibraryBrowseQuery): PagedResult<Series> {
        val normalizedSearch = query.searchQuery.trim()
        val presentationSettings = seriesPresentationSettingsFlow.first()
        val hiddenCategories = hiddenBrowseCategoryIds(query)
        if ((normalizedSearch.length >= MIN_SEARCH_QUERY_LENGTH || normalizedSearch.containsCjk()) && supportsFastSeriesSearchBrowse(query)) {
            return fetchFastSeriesSearchBrowseResult(query, normalizedSearch, presentationSettings, hiddenCategories)
        }

        if ((normalizedSearch.length >= MIN_SEARCH_QUERY_LENGTH || normalizedSearch.containsCjk())) {
            val searchResults = seriesBrowseSource(query, hiddenCategories).first().filterNot { it.categoryId in hiddenCategories }
            val favoriteIds = favoriteDao.getAllByType(query.providerId, ContentType.SERIES.name)
                .first()
                .asSequence()
                .filter { it.groupId == null }
                .map { it.contentId }
                .toSet()
            val history = playbackHistoryDao.getByProvider(query.providerId).first()
            val inProgressIds = history
                .asSequence()
                .filter { it.contentType == ContentType.SERIES || it.contentType == ContentType.SERIES_EPISODE }
                .filter { it.watchedStatus == PlaybackWatchedStatus.IN_PROGRESS.name }
                .filter {
                    it.resumePositionMs > 0L && (
                        it.totalDurationMs <= 0L ||
                            it.resumePositionMs < (it.totalDurationMs * 0.95f).toLong()
                        )
                }
                .mapNotNull { it.seriesId ?: it.contentId }
                .toSet()
            val fullyWatchedIds = fullyWatchedSeriesIds(searchResults, query.filterBy.type)
            val lastWatchedAtById = history
                .asSequence()
                .filter { it.contentType == ContentType.SERIES || it.contentType == ContentType.SERIES_EPISODE }
                .groupBy { it.seriesId ?: it.contentId }
                .mapValues { (_, entries) -> entries.maxOf { it.lastWatchedAt } }
            val filteredResults = applySeriesBrowseQuery(
                series = searchResults,
                query = query,
                favoriteIds = favoriteIds,
                inProgressIds = inProgressIds,
                fullyWatchedIds = fullyWatchedIds,
                lastWatchedAtById = lastWatchedAtById
            ).let { results -> buildPresentedSeries(results, presentationSettings) }
            val items = filteredResults.drop(query.offset).take(query.limit)

            return PagedResult(
                items = items,
                totalCount = filteredResults.size,
                offset = query.offset,
                limit = query.limit,
                hasMoreRemote = false
            )
        }

        val favoriteIds = favoriteDao.getAllByType(query.providerId, ContentType.SERIES.name)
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
            groupBeforePaging -> fetchGroupedSeriesWindow(query, favoriteIds, presentationSettings, hiddenCategories)
            useCursor -> fetchSeriesCursorWindow(query, favoriteIds, presentationSettings)
            query.searchQuery.isBlank() -> fetchLibrarySeriesWindow(query, favoriteIds, presentationSettings, hiddenCategories)
            // A query too short for search: it filters the newest titles, as a search does.
            else -> fetchShortQuerySeriesWindow(query, favoriteIds, presentationSettings, hiddenCategories)
        }
        val items = window.items
        // Only the cursor window stops before the end; its filter is ALL, so the stored count is the total.
        val totalCount = if (window.exhausted) {
            window.totalVisibleCount
        } else {
            query.categoryId?.let { categoryId ->
                byParentalLevel(
                    all = { seriesDao.getCountByCategory(query.providerId, categoryId) },
                    unprotected = {
                        seriesDao.getCategoryCountsUnprotected(query.providerId)
                            .map { counts -> counts.firstOrNull { it.categoryId == categoryId }?.item_count ?: 0 }
                    }
                ).first()
            } ?: getLibraryCount(query.providerId).first()
        }

        val hasMoreRemote = query.categoryId?.let { categoryId ->
            val provider = loadCompatibilityProvider(query.providerId)
            if (provider?.type == ProviderType.STALKER_PORTAL) {
                seriesCategoryHydrationDao.get(query.providerId, categoryId)?.let { !it.isComplete } ?: false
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

    private suspend fun fetchFastSeriesSearchBrowseResult(
        query: LibraryBrowseQuery,
        normalizedSearch: String,
        presentationSettings: VodPresentationSettings,
        hiddenCategories: Set<Long>
    ): PagedResult<Series> {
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
        suspend fun readRows(limit: Int): List<SeriesBrowseEntity> {
            if (foldedIndexReady) {
                val ids = foldedSearch.seriesPage(
                    query.providerId, query.categoryId, normalizedSearch, limit, rawOffset, includeProtected != 0
                ) { matches ->
                    if (hiddenCategories.isEmpty()) matches.isNotEmpty()
                    else foldedSearch.hits(ContentType.SERIES, matches).any { it.categoryId !in hiddenCategories }
                }
                return loadInOrder(ids, SeriesBrowseEntity::id) { seriesDao.getBrowseByIds(query.providerId, it) }
            }
            return query.categoryId?.let { categoryId ->
                seriesDao.searchByCategoryPage(
                    providerId = query.providerId,
                    categoryId = categoryId,
                    query = ftsQuery,
                    rawQuery = normalizedSearch,
                    prefixLike = normalizedSearch.toSqlPrefixLikePattern(),
                    includeProtected = includeProtected,
                    limit = limit,
                    offset = rawOffset
                )
            } ?: seriesDao.searchPage(
                providerId = query.providerId,
                query = ftsQuery,
                rawQuery = normalizedSearch,
                prefixLike = normalizedSearch.toSqlPrefixLikePattern(),
                includeProtected = includeProtected,
                limit = limit,
                offset = rawOffset
            )
        }
        val favoriteIds = favoriteDao.getAllByType(query.providerId, ContentType.SERIES.name)
            .first()
            .asSequence()
            .filter { it.groupId == null }
            .map { it.contentId }
            .toSet()
        fun present(rows: List<SeriesBrowseEntity>): List<Series> {
            val candidates = rows.filterNot { it.categoryId in hiddenCategories }.map { it.toDomain() }
                .map { if (it.id in favoriteIds) it.copy(isFavorite = true) else it }
            return buildPresentedSeries(candidates, presentationSettings)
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
    private suspend fun indexedSeriesWindow(
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        settings: VodPresentationSettings,
        hideProtected: Boolean,
        hiddenCategories: Set<Long>
    ): CursorWindowResult<Series>? {
        val page = vodGroupIndex.page(
            ContentType.SERIES,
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
        val byId = getSeriesByIds(page.slots.flatMap { it.memberIds }).first().associateBy { it.id }
        val items = page.slots.mapNotNull { slot ->
            val members = slot.memberIds.mapNotNull(byId::get)
                .map { if (it.id in favoriteIds) it.copy(isFavorite = true) else it }
            val confidence = slot.confidence
            when {
                members.isEmpty() -> null
                members.size == 1 || confidence == null -> members.first()
                else -> presentSeriesGroup(members, confidence, settings)
            }
        }
        return CursorWindowResult(items = items, totalVisibleCount = page.totalCount, exhausted = true)
    }

    /** Any filter and sort over the whole category or library, filtered, sorted and paged in SQL. */
    private suspend fun fetchLibrarySeriesWindow(
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        settings: VodPresentationSettings,
        hiddenCategories: Set<Long>
    ): CursorWindowResult<Series> {
        query.categoryId?.let {
            ensureXtreamCategoryLoaded(
                providerId = query.providerId,
                categoryId = it,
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
        fun Series.withFavorite() = if (id in favoriteIds) copy(isFavorite = true) else this
        if (settings.duplicateHandlingMode == VodDuplicateHandlingMode.SHOW_ALL) {
            val page = seriesDao.getLibraryRows(SeriesLibraryQuery.page(selection, query.limit, query.offset))
                .map { it.toDomain().withFavorite() }
            return CursorWindowResult(
                items = buildPresentedSeries(page, settings),
                totalVisibleCount = seriesDao.countLibraryRows(SeriesLibraryQuery.count(selection)),
                exhausted = true
            )
        }
        // Grouping needs every match, so only the few columns it reads are loaded before paging.
        val rows = seriesDao.getLibraryGroupingRows(SeriesLibraryQuery.groupingRows(selection))
            .map {
                Series(
                        id = it.id, name = it.name, providerId = query.providerId,
                        tmdbId = it.tmdbId, releaseDate = it.releaseDate, episodeRunTime = it.episodeRunTime
                    )
            }
        val groups = findSeriesGroups(rows, settings.duplicateHandlingMode)
        val (ids, totalCount) = pageVodGroups(rows, Series::id, groups, query.offset, query.limit)
        val byId = getSeriesByIds(ids).first().associateBy { it.id }
        return CursorWindowResult(
            items = buildPresentedSeries(ids.mapNotNull { byId[it]?.withFavorite() }, settings),
            totalVisibleCount = totalCount,
            exhausted = true
        )
    }

    private suspend fun fetchShortQuerySeriesWindow(
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        settings: VodPresentationSettings,
        hiddenCategories: Set<Long>
    ): CursorWindowResult<Series> {
        val series = seriesBrowseSource(query, hiddenCategories).first().filterNot { it.categoryId in hiddenCategories }
        val history = playbackHistoryDao.getByProvider(query.providerId).first()
        val inProgressIds = history
            .asSequence()
            .filter { it.contentType == ContentType.SERIES || it.contentType == ContentType.SERIES_EPISODE }
            .filter { it.watchedStatus == PlaybackWatchedStatus.IN_PROGRESS.name }
            .filter {
                it.resumePositionMs > 0L && (
                    it.totalDurationMs <= 0L ||
                        it.resumePositionMs < (it.totalDurationMs * 0.95f).toLong()
                    )
            }
            .mapNotNull { it.seriesId ?: it.contentId }
            .toSet()
        val fullyWatchedIds = fullyWatchedSeriesIds(series, query.filterBy.type)
        val lastWatchedAtById = history
            .asSequence()
            .filter { it.contentType == ContentType.SERIES || it.contentType == ContentType.SERIES_EPISODE }
            .groupBy { it.seriesId ?: it.contentId }
            .mapValues { (_, entries) -> entries.maxOf { it.lastWatchedAt } }
        val presented = buildPresentedSeries(
            applySeriesBrowseQuery(
                series = series,
                query = query,
                favoriteIds = favoriteIds,
                inProgressIds = inProgressIds,
                fullyWatchedIds = fullyWatchedIds,
                lastWatchedAtById = lastWatchedAtById
            ),
            settings
        )
        return CursorWindowResult(presented.drop(query.offset).take(query.limit), presented.size, exhausted = true)
    }

    private suspend fun fetchGroupedSeriesWindow(
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        settings: VodPresentationSettings,
        hiddenCategories: Set<Long>
    ): CursorWindowResult<Series> {
        val hideProtected = preferencesRepository.parentalControlLevel.first() >= 3
        indexedSeriesWindow(query, favoriteIds, settings, hideProtected, hiddenCategories)?.let { return it }
        val orderedRows = seriesDao.getGroupingRows(query.providerId, query.categoryId, hideProtected, query.sortBy.name)
            .asSequence()
            .filterNot { it.categoryId in hiddenCategories }
            .map {
                Series(
                    id = it.id, name = it.name, providerId = query.providerId,
                    tmdbId = it.tmdbId, releaseDate = it.releaseDate, episodeRunTime = it.episodeRunTime
                )
            }.toList()
        val groups = findSeriesGroups(orderedRows, settings.duplicateHandlingMode)
        val (ids, totalCount) = pageVodGroups(orderedRows, Series::id, groups, query.offset, query.limit)
        val byId = getSeriesByIds(ids).first().associateBy { it.id }
        val ordered = ids.mapNotNull { id ->
            byId[id]?.takeIf {
                (!hideProtected || !it.isAdult && !it.isUserProtected) && it.categoryId !in hiddenCategories &&
                    (query.categoryId == null || it.categoryId == query.categoryId)
            }?.let { if (id in favoriteIds) it.copy(isFavorite = true) else it }
        }
        return CursorWindowResult(
            items = buildPresentedSeries(ordered, settings),
            totalVisibleCount = totalCount,
            exhausted = true
        )
    }

    private suspend fun fetchSeriesCursorWindow(
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        presentationSettings: VodPresentationSettings
    ): CursorWindowResult<Series> {
        val parentalLevel = preferencesRepository.parentalControlLevel.first()
        val targetVisibleCount = (query.offset + query.limit).coerceAtLeast(query.limit)
        val collected = ArrayList<Series>(targetVisibleCount)

        val exhausted = when {
            query.filterBy.type == LibraryFilterType.ALL &&
                query.sortBy == LibrarySortBy.LIBRARY -> {
                collectSeriesPages<FreshCursor>(query, parentalLevel, collected, favoriteIds,
                    presentationSettings,
                    extractCursor = { FreshCursor(it.lastModified, it.name, it.id) }
                ) { limit, cursor ->
                    loadSeriesFreshPage(query, limit, cursor)
                }
            }
            query.filterBy.type == LibraryFilterType.ALL &&
                query.sortBy == LibrarySortBy.TITLE -> {
                collectSeriesPages<NameCursor>(query, parentalLevel, collected, favoriteIds,
                    presentationSettings,
                    extractCursor = { NameCursor(it.name, it.id) }
                ) { limit, cursor ->
                    loadSeriesNamePage(query, limit, cursor)
                }
            }
            (query.sortBy == LibrarySortBy.RATING || query.filterBy.type == LibraryFilterType.TOP_RATED) -> {
                collectSeriesPages<RatingCursor>(query, parentalLevel, collected, favoriteIds,
                    presentationSettings,
                    extractCursor = { RatingCursor(it.rating, it.name, it.id) }
                ) { limit, cursor ->
                    loadSeriesRatingPage(query, limit, cursor)
                }
            }
            query.sortBy == LibrarySortBy.UPDATED ||
                query.filterBy.type == LibraryFilterType.RECENTLY_UPDATED -> {
                collectSeriesPages<FreshCursor>(query, parentalLevel, collected, favoriteIds,
                    presentationSettings,
                    extractCursor = { FreshCursor(it.lastModified, it.name, it.id) }
                ) { limit, cursor ->
                    loadSeriesFreshPage(query, limit, cursor)
                }
            }
            else -> true
        }

        val presented = buildPresentedSeries(collected, presentationSettings)
        return CursorWindowResult(
            items = presented.drop(query.offset).take(query.limit),
            totalVisibleCount = presented.size,
            exhausted = exhausted
        )
    }

    private suspend fun <C> collectSeriesPages(
        query: LibraryBrowseQuery,
        parentalLevel: Int,
        collected: MutableList<Series>,
        favoriteIds: Set<Long>,
        presentationSettings: VodPresentationSettings,
        extractCursor: (SeriesBrowseEntity) -> C,
        loadPage: suspend (limit: Int, cursor: C?) -> List<SeriesBrowseEntity>
    ): Boolean {
        var cursor: C? = null
        val targetVisibleCount = (query.offset + query.limit).coerceAtLeast(query.limit)
        while (presentedSeriesCount(collected, presentationSettings) < targetVisibleCount) {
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
                val item = entity.toDomain()
                if (item.id in favoriteIds) item.copy(isFavorite = true) else item
            }
            if (batch.size < CURSOR_BATCH_SIZE) {
                return true
            }
            cursor = extractCursor(batch.last())
        }
        return false
    }

    private fun presentedSeriesCount(
        series: List<Series>,
        presentationSettings: VodPresentationSettings
    ): Int = if (presentationSettings.duplicateHandlingMode == VodDuplicateHandlingMode.SHOW_ALL) {
        series.size
    } else {
        buildPresentedSeries(series, presentationSettings).size
    }

    private suspend fun loadSeriesNamePage(query: LibraryBrowseQuery, limit: Int, cursor: NameCursor?): List<SeriesBrowseEntity> {
        val categoryId = query.categoryId
        return if (categoryId == null) {
            if (cursor == null) seriesDao.getByProviderCursorPage(query.providerId, limit)
            else seriesDao.getByProviderCursorPageAfter(query.providerId, catalogSortKey(cursor.name), cursor.id, limit)
        } else {
            if (cursor == null) seriesDao.getByCategoryCursorPage(query.providerId, categoryId, limit)
            else seriesDao.getByCategoryCursorPageAfter(query.providerId, categoryId, catalogSortKey(cursor.name), cursor.id, limit)
        }
    }

    private suspend fun loadSeriesRatingPage(query: LibraryBrowseQuery, limit: Int, cursor: RatingCursor?): List<SeriesBrowseEntity> {
        val categoryId = query.categoryId
        return if (categoryId == null) {
            if (cursor == null) seriesDao.getTopRatedCursorPage(query.providerId, limit)
            else seriesDao.getTopRatedCursorPageAfter(query.providerId, cursor.rating, cursor.name, cursor.id, limit)
        } else {
            if (cursor == null) seriesDao.getTopRatedByCategoryCursorPage(query.providerId, categoryId, limit)
            else seriesDao.getTopRatedByCategoryCursorPageAfter(query.providerId, categoryId, cursor.rating, cursor.name, cursor.id, limit)
        }
    }

    private suspend fun loadSeriesFreshPage(query: LibraryBrowseQuery, limit: Int, cursor: FreshCursor?): List<SeriesBrowseEntity> {
        val categoryId = query.categoryId
        return if (categoryId == null) {
            if (cursor == null) seriesDao.getFreshCursorPage(query.providerId, limit)
            else seriesDao.getFreshCursorPageAfter(query.providerId, cursor.lastModified, cursor.name, cursor.id, limit)
        } else {
            if (cursor == null) seriesDao.getFreshByCategoryCursorPage(query.providerId, categoryId, limit)
            else seriesDao.getFreshByCategoryCursorPageAfter(query.providerId, categoryId, cursor.lastModified, cursor.name, cursor.id, limit)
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

    private fun applySeriesBrowseQuery(
        series: List<Series>,
        query: LibraryBrowseQuery,
        favoriteIds: Set<Long>,
        inProgressIds: Set<Long>,
        fullyWatchedIds: Set<Long> = emptySet(),
        lastWatchedAtById: Map<Long, Long>
    ): List<Series> {
        val withFavoriteState = series.map { item -> item.copy(isFavorite = item.id in favoriteIds) }
        val filtered = withFavoriteState.filter { item ->
            seriesMatchesFilter(item, query.filterBy.type, inProgressIds, fullyWatchedIds) && seriesMatchesSearch(item, query.searchQuery)
        }

        val sorted = when (query.sortBy) {
            LibrarySortBy.LIBRARY -> filtered
            LibrarySortBy.TITLE -> filtered.sortedBy { catalogSortKey(it.name) }
            LibrarySortBy.RELEASE -> filtered.sortedWith(releaseOrder(Series::releaseDate, { null }, Series::lastModified))
            LibrarySortBy.UPDATED -> filtered.sortedByDescending(::seriesUpdatedScore)
            LibrarySortBy.RATING -> filtered.sortedByDescending { it.rating }
            LibrarySortBy.WATCH_COUNT -> filtered.sortedWith(
                compareByDescending<Series> { lastWatchedAtById[it.id] ?: 0L }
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
    private suspend fun supportsFastSeriesSearchBrowse(query: LibraryBrowseQuery): Boolean =
        query.searchQuery.trim().toFtsPrefixQuery() != null &&
            (!query.searchQuery.requiresNormalizedSearch() || foldedSearch.isReady()) &&
            query.filterBy.type == LibraryFilterType.ALL &&
            query.sortBy in setOf(LibrarySortBy.LIBRARY, LibrarySortBy.TITLE)

    /** For "Unwatched", as in the database filter: a series stays while a known episode is unfinished. */
    private suspend fun fullyWatchedSeriesIds(series: List<Series>, filterType: LibraryFilterType): Set<Long> {
        if (filterType != LibraryFilterType.UNWATCHED) return emptySet()
        // Old SQLite allows only 999 bound values.
        return series.map { it.id }.chunked(900)
            .flatMapTo(mutableSetOf()) { playbackHistoryDao.getFullyWatchedSeriesIds(it) }
    }

    private fun seriesMatchesFilter(
        series: Series,
        filterType: LibraryFilterType,
        inProgressIds: Set<Long>,
        fullyWatchedIds: Set<Long> = emptySet()
    ): Boolean = when (filterType) {
        LibraryFilterType.ALL -> true
        LibraryFilterType.FAVORITES -> series.isFavorite
        LibraryFilterType.IN_PROGRESS -> series.id in inProgressIds
        LibraryFilterType.UNWATCHED -> series.id !in fullyWatchedIds
        LibraryFilterType.TOP_RATED -> series.rating > 0f
        LibraryFilterType.RECENTLY_UPDATED -> seriesUpdatedScore(series) > 0L
    }

    private fun seriesMatchesSearch(series: Series, searchQuery: String): Boolean {
        val foldedQuery = SearchIndexText.fold(searchQuery)
        if (foldedQuery.isEmpty()) return true
        return sequenceOf(series.name, series.genre, series.categoryName)
            .filterNotNull()
            .any { value -> SearchIndexText.fold(value).contains(foldedQuery) } ||
            // "C+" is matched as written: its one letter would match every title with a word that starts with it.
            (searchQuery.trim().toFtsPrefixQuery() != null && SearchIndexText.matches(series.name, searchQuery))
    }

    /** FTS rows for [query], or for names such as "C+" or "E!", which FTS cannot express, literal matches. */
    private fun seriesSearchSource(
        providerId: Long,
        query: String,
        categoryId: Long?,
        limit: Int
    ): Flow<List<SeriesBrowseEntity>> {
        val ftsQuery = query.toFtsPrefixQuery()
        if (ftsQuery == null) {
            val prefixLike = query.toSqlPrefixLikePattern()
            return seriesDao.searchByName(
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
            seriesDao.search(providerId, ftsQuery, limit)
        } else {
            seriesDao.searchByCategory(providerId, categoryId, ftsQuery, limit)
        }
    }

    private fun safeSeriesSearchFlow(
        providerId: Long,
        categoryId: Long?,
        limit: Int,
        source: Flow<List<SeriesBrowseEntity>>,
        fallback: () -> Flow<List<SeriesBrowseEntity>>,
        rawQuery: String,
        /** What the caller does not drop afterwards: a search with only hidden title matches still falls back. */
        isVisible: (SeriesBrowseEntity) -> Boolean = { true }
    ): Flow<List<SeriesBrowseEntity>> {
        // Matched as written, from the titles themselves: no index can find "C+".
        if (rawQuery.toFtsPrefixQuery() == null) return exactSpellingSeriesSearchFlow(source, fallback, rawQuery)
        return foldedSearch.whenReady(
            before = { exactSpellingSeriesSearchFlow(source, fallback, rawQuery) },
            after = {
                suspend fun load(ids: List<Long>) =
                    loadInOrder(ids, SeriesBrowseEntity::id) { seriesDao.getBrowseByIds(providerId, it) }
                foldedSearch.seriesIds(providerId, categoryId, rawQuery, limit).map { ids ->
                    load(ids).takeIf { it.any(isVisible) } ?: load(
                        foldedSearch.seriesFallbackIds(providerId, categoryId, rawQuery, limit) { load(it).any(isVisible) }
                    )
                }
            }
        )
    }

    private fun exactSpellingSeriesSearchFlow(
        source: Flow<List<SeriesBrowseEntity>>,
        fallback: () -> Flow<List<SeriesBrowseEntity>>,
        rawQuery: String
    ): Flow<List<SeriesBrowseEntity>> = flow {
        if (rawQuery.requiresNormalizedSearch()) {
            // FTS cannot unify Arabic/Greek/Cyrillic spelling variants: FTS is the first pass and the
            // normalized scan is bounded (see SCRIPT_FALLBACK_MAX_SCAN_ROWS) instead of walking the catalog.
            emitAll(
                ftsThenBoundedNormalizedSearch(
                    source = source,
                    fallback = fallback,
                    rowId = { it.id },
                    onFtsError = { error ->
                        Log.w(TAG, "FTS series search failed for queryLength=${rawQuery.length}; using normalized search only", error)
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
            Log.w(TAG, "FTS series search failed for queryLength=${rawQuery.length}; using normalized search fallback", error)
            emitAll(fallback())
        }
    }

    private fun fallbackSeriesSearch(
        providerId: Long,
        query: String,
        limit: Int,
        categoryId: Long? = null
    ): Flow<List<SeriesBrowseEntity>> {
        if (SearchTextNormalizer.normalize(query).isBlank() || limit <= 0) return flowOf(emptyList())

        return flow {
            emit(
                keysetSearchFallback(
                    query = query,
                    limit = limit,
                    pageSize = SEARCH_FALLBACK_PAGE_SIZE,
                    candidateId = { it.id },
                    candidateName = { it.name },
                    candidateTexts = { listOf(it.name, it.genre, it.categoryName) },
                    fetchCandidates = { lastId, pageSize ->
                        if (categoryId != null) {
                            seriesDao.getSearchCandidatesByCategoryAfter(providerId, categoryId, lastId, pageSize)
                        } else {
                            seriesDao.getSearchCandidatesByProviderAfter(providerId, lastId, pageSize)
                        }
                    },
                    fetchRows = { ids -> seriesDao.getBrowseByIds(providerId, ids) },
                    rowId = { it.id }
                )
            )
        }
    }

    private suspend fun ensureXtreamCategoryLoaded(
        providerId: Long,
        categoryId: Long,
        requiredCount: Int = SEARCH_RESULT_LIMIT,
        refreshStaleInBackground: Boolean = true,
        allowStalkerWildcard: Boolean = true,
        loadStalkerCategoryCompletely: Boolean = false
    ) {
        val key = "$providerId:$categoryId"
        val provider = loadCompatibilityProvider(providerId) ?: return
        if (provider.type != ProviderType.XTREAM_CODES && provider.type != ProviderType.STALKER_PORTAL) return
        // Series switched off for this provider: no hydration, the stored rows are all there is.
        if (!provider.seriesAllowed()) return

        val localCount = seriesDao.getCountByCategory(providerId, categoryId).first()
        val hydration = seriesCategoryHydrationDao.get(providerId, categoryId)
        if (provider.type == ProviderType.XTREAM_CODES) {
            if (localCount > 0) {
            } else {
                syncManager.prioritizeXtreamIndexCategory(providerId, ContentType.SERIES, categoryId)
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
            hydrateStalkerSeriesCategoryToCount(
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

    private fun triggerSeriesCategoryHydration(
        providerId: Long,
        categoryId: Long,
        provider: Provider,
        requiredCount: Int = SEARCH_RESULT_LIMIT,
        allowStalkerWildcard: Boolean = true
    ) {
        val key = "$providerId:$categoryId"
        repositoryScope.launch {
            if (!backgroundRefreshes.awaitAdd(key)) return@launch
            try {
                if (provider.type == ProviderType.XTREAM_CODES) {
                    return@launch
                }
                if (!provider.seriesAllowed()) return@launch
                val localCount = seriesDao.getCountByCategory(providerId, categoryId).first()
                val hydration = seriesCategoryHydrationDao.get(providerId, categoryId)
                if (localCount == 0 && hydration?.isEmptyRetryCoolingDown() == true) return@launch
                if (provider.type == ProviderType.STALKER_PORTAL) {
                    if (!shouldUseStalkerLazyFallback(hydration, localCount, requiredCount)) {
                        return@launch
                    }
                    hydrateStalkerSeriesCategoryToCount(
                        providerId = providerId,
                        categoryId = categoryId,
                        provider = provider,
                        requiredCount = requiredCount,
                        localCount = localCount,
                        hydration = hydration,
                        allowWildcard = allowStalkerWildcard
                    )
                }
            } catch (_: CredentialDecryptionException) {
                logUnreadableProviderCredentials(providerId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("SeriesRepositoryImpl", "Background Series refresh failed for provider $providerId: ${error.javaClass.simpleName}")
            } finally {
                backgroundRefreshes.remove(key)
            }
        }
    }

    private fun shouldUseStalkerLazyFallback(
        hydration: SeriesCategoryHydrationEntity?,
        localCount: Int,
        requiredCount: Int,
        loadCompletely: Boolean = false
    ): Boolean {
        if (localCount > 0) return false
        val now = System.currentTimeMillis()
        val hasEmptySuccessfulCheckpoint = localCount == 0 &&
            (hydration?.lastSuccessfulPage ?: hydration?.lastLoadedPage ?: 0) > 0
        if (hasEmptySuccessfulCheckpoint) return true
        if (hydration == null || (hydration.isComplete && ContentCachePolicy.shouldRefresh(hydration.lastHydratedAt, ContentCachePolicy.CATALOG_TTL_MILLIS, now))) return true
        if (hydration?.isComplete == true) return false
        if (loadCompletely) return true
        if (localCount >= requiredCount) return false
        if (hydration?.lastStatus in setOf("FAILED_PERMANENT", "FAILED_BUDGET_EXHAUSTED")) return true
        if (hydration?.retryBudgetRemaining == 0 && hydration.retryAfterMs <= now) return true
        return true
    }

    private suspend fun hydrateStalkerSeriesCategoryToCount(
        providerId: Long,
        categoryId: Long,
        provider: Provider,
        requiredCount: Int,
        localCount: Int? = null,
        hydration: SeriesCategoryHydrationEntity? = null,
        allowWildcard: Boolean = true,
        loadCompletely: Boolean = false,
        requestedPage: Int? = null
    ) {
        if (!provider.seriesAllowed()) return
        val key = "$providerId:$categoryId"
        xtreamCategoryLoadLocks.withLock(key) {
            val persistedHydration = seriesCategoryHydrationDao.get(providerId, categoryId)
            if (requestedPage != null && (persistedHydration?.lastSuccessfulPage ?: 0) >= requestedPage) return@withLock
            val stalkerProvider = createStalkerProvider(providerId) ?: return@withLock
            if (!allowWildcard && stalkerProvider.isWildcardCategory(ContentType.SERIES, categoryId)) return@withLock
            var currentCount = localCount ?: seriesDao.getCountByCategory(providerId, categoryId).first()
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
                seriesCategoryHydrationDao.upsert(
                    (currentHydration ?: SeriesCategoryHydrationEntity(providerId, categoryId)).copy(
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
                        contentType = "SERIES",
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
                ) {
                    if (provider.catalogLayout == CatalogLayout.SPLIT && provider.catalogLayoutDetectionVersion > 0) {
                        stalkerProvider.getNativeSeriesListPage(categoryId, nextPage)
                    } else {
                        stalkerProvider.getSeriesListPage(categoryId, nextPage)
                    }
                }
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
                            seriesCategoryHydrationDao.upsert(
                                (currentHydration ?: SeriesCategoryHydrationEntity(providerId, categoryId)).copy(
                                    lastAttemptedPage = result.data.page,
                                    lastStatus = "ANOMALY",
                                    lastError = "Portal changed its advertised catalog page count while loading.",
                                    retryAfterMs = 0L
                                )
                            )
                            break
                        }
                        val pageFingerprint = result.data.items.joinToString("|") {
                            (it.providerSeriesId ?: it.seriesId).toString()
                        }.takeIf(String::isNotEmpty)
                        if (pageFingerprint != null && !seenPageFingerprints.add(pageFingerprint)) {
                            seriesCategoryHydrationDao.upsert(
                                (currentHydration ?: SeriesCategoryHydrationEntity(providerId, categoryId)).copy(
                                    lastAttemptedPage = result.data.page,
                                    lastStatus = "ANOMALY",
                                    lastError = "Portal repeated a catalog page while loading page ${result.data.page}.",
                                    retryAfterMs = 0L
                                )
                            )
                            break
                        }
                        val entities = result.data.items.map { series -> series.toEntity() }
                        val pageComplete = result.data.isComplete
                        val pageLimitReached = loadCompletely &&
                            remotePagesRequested >= STALKER_COMPLETE_PAGE_BATCH_SIZE &&
                            !pageComplete
                        val truncated = result.data.isTruncated || pageLimitReached
                        val terminationReason = result.data.terminationReason
                            ?: "page_limit".takeIf { pageLimitReached }
                        seriesDao.upsertCategoryPage(providerId, entities)
                        currentCount = seriesDao.getCountByCategory(providerId, categoryId).first()
                        currentHydration = SeriesCategoryHydrationEntity(
                            providerId = providerId,
                            categoryId = categoryId,
                            lastHydratedAt = attemptStartedAt,
                            itemCount = currentCount,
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
                        seriesCategoryHydrationDao.upsert(currentHydration!!)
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
                        seriesCategoryHydrationDao.upsert(
                            SeriesCategoryHydrationEntity(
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

    private fun SeriesCategoryHydrationEntity.isFresh(now: Long = System.currentTimeMillis()): Boolean {
        if (lastStatus != "SUCCESS") return false
        return !ContentCachePolicy.shouldRefresh(lastHydratedAt, ContentCachePolicy.SERIES_CATEGORY_TTL_MILLIS, now)
    }

    private fun SeriesCategoryHydrationEntity.isEmptyRetryCoolingDown(now: Long = System.currentTimeMillis()): Boolean {
        if (lastStatus != "EMPTY_RETRY") return false
        return !ContentCachePolicy.shouldRefresh(lastHydratedAt, XTREAM_EMPTY_CATEGORY_RETRY_COOLDOWN_MILLIS, now)
    }

    private fun SeriesEntity.hasFreshXtreamDetails(now: Long = System.currentTimeMillis()): Boolean {
        if (cacheState == CACHE_STATE_SUMMARY_ONLY) return false
        if (detailHydratedAt <= 0L) return false
        if (remoteStaleAt > 0L) return false
        if (ContentCachePolicy.shouldRefresh(detailHydratedAt, XTREAM_DETAIL_REFRESH_TTL_MILLIS, now)) return false
        return true
    }

    private fun seriesUpdatedScore(series: Series): Long =
        series.lastModified.takeIf { it > 0L } ?: 0L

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

    private fun SeriesEntity.hasFreshStalkerDetails(now: Long = System.currentTimeMillis()): Boolean {
        if (cacheState != CACHE_STATE_DETAIL_HYDRATED) return false
        if (detailHydratedAt <= 0L) return false
        if (remoteStaleAt > 0L) return false
        return !ContentCachePolicy.shouldRefresh(detailHydratedAt, STALKER_DETAIL_REFRESH_TTL_MILLIS, now)
    }

    private fun Provider.contentCapabilityGeneration(): Int = listOf(
        serverUrl,
        stalkerMacAddress,
        stalkerAuthMode.name,
        stalkerRequestedProfileId,
        stalkerLearnedProfileId,
        stalkerAdvancedOptionsJson,
        catalogLayout.name,
        catalogLayoutDetectionVersion.toString()
    ).joinToString("\u0000").hashCode()

    /** Unified VOD catalogues carry their series too, so the policy decides (see [ProviderContentPolicy.allows]). */
    private fun Provider.seriesAllowed(): Boolean =
        contentPolicy().let { !it.sectionsSwitchable || it.allows(ContentType.SERIES) }

    private suspend fun loadProviderForSignIn(providerId: Long): Provider? =
        providerCapabilityResolver.snapshot(providerId)?.toLegacyProvider()

    private suspend fun loadCompatibilityProvider(providerId: Long): Provider? = try {
        loadProviderForSignIn(providerId)
    } catch (_: CredentialDecryptionException) {
        logUnreadableProviderCredentials(providerId)
        null
    }

    private fun logUnreadableProviderCredentials(providerId: Long) {
        Log.w(TAG, "Skipping series provider work because stored credentials are unreadable (providerId=$providerId)")
    }
}

/**
 * Whether a fetched episode list replaces the stored one. A shorter list made of stored ids looks
 * like a partial answer and is ignored; one made mostly of unknown ids means the provider uploaded
 * the series again, and the stored ids no longer play.
 */
internal fun shouldAdoptRemoteEpisodes(remoteIds: List<Long>, storedIds: List<Long>): Boolean {
    if (remoteIds.isEmpty()) return false
    if (remoteIds.size >= storedIds.size) return true
    val stored = storedIds.toHashSet()
    return remoteIds.count { it in stored } * 2 < remoteIds.size
}
