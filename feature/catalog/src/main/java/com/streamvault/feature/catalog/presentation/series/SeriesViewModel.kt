package com.streamvault.feature.catalog.presentation.series

import com.streamvault.core.ui.localization.AppliedAppLocale
import com.streamvault.domain.model.SeriesWatchState
import com.streamvault.domain.usecase.isPlaybackFinished
import com.streamvault.domain.util.SearchQueryRules
import com.streamvault.domain.util.releaseOrder
import com.streamvault.domain.util.runSuspendCatching
import com.streamvault.feature.catalog.presentation.vod.firstVisibleByIds
import com.streamvault.feature.catalog.presentation.vod.sortedByVodTitle
import android.content.Context
import com.streamvault.feature.catalog.presentation.vod.VodLibrarySync
import com.streamvault.feature.catalog.presentation.vod.VodLibrarySyncMonitor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.policy.applyProviderCategoryDisplayPreferences
import com.streamvault.domain.model.VodViewMode
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.feature.catalog.presentation.vod.VodParentalAccess
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LibraryFilterBy
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibraryBrowseQuery
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.VodCategoryHydrationRequest
import com.streamvault.domain.model.Series
import com.streamvault.domain.util.SearchTextNormalizer
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.SearchIndexProgress
import com.streamvault.domain.repository.SearchIndexStatus
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.repository.M3uClassificationRepository
import com.streamvault.domain.trakt.TraktFavorites
import com.streamvault.domain.trakt.TraktFavoriteType
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktCustomListItemsRefreshResult
import com.streamvault.domain.trakt.TraktCustomLists
import com.streamvault.domain.trakt.TraktCustomListsFailure
import com.streamvault.domain.trakt.TraktCustomListsState
import com.streamvault.domain.trakt.TraktWatchlist
import com.streamvault.domain.trakt.TraktWatchlistRefreshResult
import com.streamvault.domain.trakt.TraktWatchlistState
import com.streamvault.domain.trakt.TraktWatchlistType
import com.streamvault.domain.trakt.TraktDiscovery
import com.streamvault.domain.trakt.TraktDiscoveryRefreshResult
import com.streamvault.domain.trakt.TraktDiscoveryState
import com.streamvault.domain.usecase.ContinueWatchingResult
import com.streamvault.domain.usecase.ContinueWatchingScope
import com.streamvault.domain.usecase.GetContinueWatching
import com.streamvault.domain.usecase.MarkAsWatched
import com.streamvault.domain.usecase.RemoveContinueWatchingItem
import com.streamvault.domain.usecase.GetCustomCategories
import com.streamvault.feature.catalog.presentation.vod.createVodGroup
import com.streamvault.feature.catalog.presentation.vod.foreignVodGroupIds
import com.streamvault.feature.catalog.presentation.vod.incrementVodSelectedCategoryLoadLimit
import com.streamvault.feature.catalog.presentation.vod.buildVodPreviewCatalog
import com.streamvault.feature.catalog.presentation.vod.buildVodSearchCatalog
import com.streamvault.feature.catalog.presentation.vod.isInHiddenCategory
import com.streamvault.feature.catalog.presentation.vod.observeHiddenVodCategoryIds
import com.streamvault.feature.catalog.presentation.vod.loadVodReorderItems
import com.streamvault.feature.catalog.presentation.vod.markVodFavorites
import com.streamvault.feature.catalog.presentation.vod.matchesVodGroupMembership
import com.streamvault.feature.catalog.presentation.vod.keepNonProviderWideCategoriesOrAll
import com.streamvault.feature.catalog.presentation.vod.moveVodItemDown
import com.streamvault.feature.catalog.presentation.vod.moveVodItemUp
import com.streamvault.feature.catalog.presentation.vod.selectVodCategory
import com.streamvault.feature.catalog.presentation.vod.saveVodReorder
import com.streamvault.feature.catalog.presentation.vod.setVodLibraryFilterType
import com.streamvault.feature.catalog.presentation.vod.setVodLibrarySortBy
import com.streamvault.feature.catalog.presentation.vod.setVodSearchQuery
import com.streamvault.feature.catalog.presentation.vod.setVodFavorite
import com.streamvault.feature.catalog.presentation.vod.updateVodGroupMembership
import com.streamvault.feature.catalog.presentation.components.librarySearchUsesIndex
import com.streamvault.feature.catalog.presentation.components.shownWhile
import com.streamvault.feature.catalog.presentation.vod.VodBrowseDefaults
import com.streamvault.feature.catalog.presentation.vod.VodCategoryKey
import com.streamvault.feature.catalog.presentation.vod.TraktListCategory
import com.streamvault.feature.catalog.presentation.vod.TraktListMedia
import com.streamvault.feature.catalog.presentation.vod.traktCustomListsBelongToAccount
import com.streamvault.feature.catalog.presentation.vod.traktListCategories
import com.streamvault.feature.catalog.presentation.vod.traktListTmdbIds
import com.streamvault.feature.catalog.presentation.dashboard.orderedDiscoveryItems
import com.streamvault.feature.catalog.presentation.vod.vodCategoryForKey
import com.streamvault.feature.catalog.presentation.vod.vodCategoryLabel
import com.streamvault.feature.catalog.presentation.vod.orderedTraktDiscoveryItems
import com.streamvault.feature.catalog.presentation.dashboard.orderedWatchlistItems
import dagger.hilt.android.lifecycle.HiltViewModel
import com.streamvault.feature.catalog.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import com.streamvault.domain.model.VodSectionSource
import com.streamvault.domain.usecase.ObserveVodSectionSource
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import com.streamvault.feature.catalog.presentation.vod.VodCountsSnapshot
import com.streamvault.feature.catalog.presentation.vod.toVodCountsSnapshots
import com.streamvault.feature.catalog.presentation.vod.pushTraktFavorite

enum class SeriesLibraryLens {
    FAVORITES,
    CONTINUE,
    TOP_RATED,
    FRESH
}

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class SeriesViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val providerRepository: ProviderRepository,
    private val seriesRepository: SeriesRepository,
    private val preferencesRepository: PreferencesRepository,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val favoriteRepository: FavoriteRepository,
    private val getContinueWatching: GetContinueWatching,
    private val removeContinueWatchingItem: RemoveContinueWatchingItem,
    private val markAsWatched: MarkAsWatched,
    private val getCustomCategories: GetCustomCategories,
    private val observeVodSectionSource: ObserveVodSectionSource,
    private val parentalControlManager: ParentalControlManager,
    private val vodParentalAccess: VodParentalAccess,
    private val m3uClassificationRepository: M3uClassificationRepository,
    private val traktFavorites: TraktFavorites,
    private val traktAccount: TraktAccount,
    private val traktWatchlist: TraktWatchlist,
    private val traktCustomLists: TraktCustomLists,
    searchIndexStatus: SearchIndexStatus,
    private val traktDiscovery: TraktDiscovery,
    private val librarySyncMonitor: VodLibrarySyncMonitor,
) : ViewModel() {
    private companion object {
        const val MIN_SEARCH_QUERY_LENGTH = 2
        const val FAVORITE_ID_FETCH_BUFFER = 80
        const val INITIAL_PREVIEW_BATCH_SIZE = 6
    }

    private val _uiState = MutableStateFlow(SeriesUiState())
    val uiState: StateFlow<SeriesUiState> = _uiState.asStateFlow()

    /** Incognito skips writing watch history, so "Mark watched" would do nothing; the menu hides it. */
    val isIncognito: StateFlow<Boolean> = preferencesRepository.isIncognitoMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _searchQuery = MutableStateFlow("")
    private val searchIndexReady = searchIndexStatus.progress.map { it is SearchIndexProgress.Ready }.distinctUntilChanged()

    /** The search upgrade while the open search depends on it, else Ready. Not in [uiState], so a percent does not touch the grid. */
    val searchIndexProgress: StateFlow<SearchIndexProgress> = searchIndexStatus.progress
        .shownWhile(_uiState.map { librarySearchUsesIndex(it.searchQuery, MIN_SEARCH_QUERY_LENGTH, it.selectedCategory) })
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SearchIndexProgress.Ready)
    private val searchQueryForBrowse = _searchQuery
        .map { it.trim() }
        .distinctUntilChanged()
        .debounce { query ->
            if (!SearchQueryRules.isSearchable(query, MIN_SEARCH_QUERY_LENGTH)) 0L else 300L
        }
    // One shared subscription per provider for categories + counts + library size. The browse, count and
    // selection pipelines all derive from it so a running sync re-runs the GROUP BY once, not three times.
    // What this screen browses: the active provider, or the scope of a combined source that includes this section
    // (Phase 5 of the combined-sources plan). Repositories and category preferences take the scope id; favorites,
    // groups and history belong to real providers and take membersOf(scope).
    @Volatile private var currentSection: VodSectionSource? = null
    private val sectionSource = observeVodSectionSource(ContentType.SERIES)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)
    // Category names are resolved strings, so the language counts as a change too.
    private val sectionProvider = combine(
        sectionSource.onEach { section -> currentSection = section },
        AppliedAppLocale.languageTag
    ) { section, language ->
        // A combined source keeps its scope when a member is added or removed, so compare the members too.
        Triple(section?.scopeProvider(), section?.memberProviderIds, language)
    }
        .distinctUntilChanged()
        .map { (provider, _, _) -> provider }

    /** Provider names for tiles, only when this section spans more than one provider. */
    val providerLabels: StateFlow<Map<Long, String>> = sectionSource
        .map { section ->
            section?.members?.takeIf { it.size > 1 }?.associate { it.providerId to it.providerName }.orEmpty()
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private fun membersOf(scopeId: Long): List<Long> =
        currentSection?.takeIf { it.scopeId == scopeId }?.memberProviderIds ?: listOf(scopeId)

    // One provider: the single-provider calls, exactly as before combined sources covered Movies and Series.
    private fun favoritesOf(scopeId: Long) = membersOf(scopeId).let { ids ->
        if (ids.size == 1) favoriteRepository.getAllFavorites(ids.first(), ContentType.SERIES)
        else favoriteRepository.getAllFavorites(ids, ContentType.SERIES)
    }

    private fun customCategoriesOf(scopeId: Long) = membersOf(scopeId).let { ids ->
        if (ids.size == 1) getCustomCategories(ids.first(), ContentType.SERIES) else getCustomCategories(ids, ContentType.SERIES)
    }

    private fun recentlyWatchedOf(scopeId: Long, limit: Int) = membersOf(scopeId).let { ids ->
        if (ids.size == 1) playbackHistoryRepository.getRecentlyWatchedByProvider(ids.first(), limit = limit)
        else playbackHistoryRepository.getRecentlyWatchedByProviders(ids.toSet(), limit = limit)
    }

    private fun continueWatchingOf(providerId: Long, limit: Int, scope: ContinueWatchingScope) =
        membersOf(providerId).let { ids ->
            if (ids.size == 1) getContinueWatching(providerId = ids.first(), limit = limit, scope = scope)
            else getContinueWatching(providerIds = ids.toSet(), limit = limit, scope = scope)
        }

    private val catalogSnapshots = sectionProvider
        .filterNotNull()
        .map { it.id to membersOf(it.id) }
        .distinctUntilChanged()
        .map { (id, _) -> id }
        .toVodCountsSnapshots(
            categories = { id -> seriesRepository.getCategories(id) },
            categoryCounts = { id -> seriesRepository.getCategoryItemCounts(id) },
            libraryCount = { id -> seriesRepository.getLibraryCount(id) },
            hiddenCategoryIds = { id ->
                preferencesRepository.observeHiddenVodCategoryIds(id, membersOf(id), ContentType.SERIES)
            }
        )
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    private val _selectedCategoryLoadLimit = MutableStateFlow(VodBrowseDefaults.SELECTED_CATEGORY_PAGE_SIZE)
    private val _selectedLibraryFilterType = MutableStateFlow(LibraryFilterType.ALL)
    private val _selectedLibrarySortBy = MutableStateFlow(LibrarySortBy.LIBRARY)
    private val _previewBatchSize = MutableStateFlow(INITIAL_PREVIEW_BATCH_SIZE)
    /** The category grid is read once per request; a new number makes it read again. */
    private val gridRevision = MutableStateFlow(0)
    private val retryRequest = MutableStateFlow(0)
    private val latestCatalogCounts = MutableStateFlow(SeriesCatalogCounts())
    private var activeProviderId: Long? = null
    private var remotePageRequestInFlight = false
    private var initialRemoteRequestInFlight = false
    // Bumped on every category switch; a request's `finally` only clears the loading flags
    // when it still belongs to the current selection.
    private var categoryRequestGeneration = 0
    private var hydrationObserverJob: Job? = null

    private data class PreviewLoadResult(
        val snapshot: SeriesCatalogSnapshot,
        val isLoadingPreviewRows: Boolean,
        val hasMorePreviewRows: Boolean
    )

    private var featuredObserver: kotlinx.coroutines.Job? = null

    private fun observeFeaturedCard() {
        featuredObserver?.cancel()
        featuredObserver = viewModelScope.launch {
            com.streamvault.feature.catalog.presentation.vod.observeVodFeatured(
                series = true, preferences = preferencesRepository, sources = sectionSource,
                movies = null, shows = seriesRepository, playback = playbackHistoryRepository, watchlist = traktWatchlist, account = traktAccount,
            ).collectLatest { featured -> _uiState.update { it.copy(featured = featured) } }
        }
    }

    init {
        observeFeaturedCard()

        viewModelScope.launch {
            sectionProvider
                .filterNotNull()
                .flatMapLatest { provider -> librarySyncMonitor.observe(membersOf(provider.id)) }
                .collect { sync -> _uiState.update { it.copy(librarySync = sync) } }
        }

        viewModelScope.launch {
            providerRepository.getProviders().collectLatest { providers ->
                _uiState.update {
                    it.copy(
                        hasProviders = providers.isNotEmpty(),
                        isLoading = if (providers.isEmpty()) false else it.isLoading
                    )
                }
            }
        }

        viewModelScope.launch {
            sectionProvider.collectLatest { provider ->
                activeProviderId = provider?.id
                _uiState.update {
                    it.copy(
                        hasActiveProvider = provider != null,
                        isM3uProvider = provider?.type == ProviderType.M3U,
                        isLoading = if (provider == null) false else it.isLoading,
                        isLoadingSelectedCategory = if (provider == null) false else it.isLoadingSelectedCategory,
                        isLoadingPreviewRows = if (provider == null) false else it.isLoadingPreviewRows
                    )
                }
            }
        }

        viewModelScope.launch {
            runSuspendCatching { traktAccount.load() }
            traktAccount.state
                .map { state -> state.username.takeIf { state.connected } }
                .distinctUntilChanged()
                .collectLatest { username ->
                    _uiState.update { it.copy(traktWatchlistConnected = username != null) }
                    if (username != null) traktWatchlist.refresh()
                }
        }

        viewModelScope.launch {
            traktAccount.state
                .map { state -> state.username.takeIf { state.connected } }
                .distinctUntilChanged()
                .collectLatest { username ->
                    if (username != null) traktCustomLists.refreshLists()
                }
        }

        viewModelScope.launch {
            combine(traktAccount.state, traktCustomLists.state) { account, lists ->
                traktListCategories(account, lists, TraktListMedia.SERIES) to
                    (!account.connected || lists.listsLoaded)
            }.distinctUntilChanged().collect { (categories, authoritative) ->
                _uiState.update { state ->
                    val selectedListId = VodBrowseDefaults.traktListId(state.selectedCategory)
                    // A selected list that disappeared (deleted, account disconnected or switched) falls back to the shelves.
                    val dropSelected = authoritative && selectedListId != null &&
                        categories.none { it.id == selectedListId }
                    state.copy(
                        traktListCategories = categories,
                        selectedCategory = if (dropSelected) null else state.selectedCategory,
                        selectedCategoryItems = if (dropSelected) emptyList() else state.selectedCategoryItems,
                        selectedCategoryLoadedCount = if (dropSelected) 0 else state.selectedCategoryLoadedCount,
                        selectedCategoryTotalCount = if (dropSelected) 0 else state.selectedCategoryTotalCount,
                        canLoadMoreSelectedCategory = if (dropSelected) false else state.canLoadMoreSelectedCategory,
                        isLoadingSelectedCategory = if (dropSelected) false else state.isLoadingSelectedCategory,
                        isLoadingMoreSelectedCategory = if (dropSelected) false else state.isLoadingMoreSelectedCategory
                    )
                }
            }
        }

        viewModelScope.launch {
            combine(traktAccount.state, traktWatchlist.state) { account, watchlist ->
                val watchlistBelongsToAccount = account.connected &&
                    account.username != null &&
                    account.username == watchlist.accountUsername
                account.connected to if (watchlistBelongsToAccount) {
                    watchlist.items.count { it.type == TraktWatchlistType.SHOW }
                } else {
                    0
                }
            }.collect { (connected, count) ->
                _uiState.update {
                    it.copy(traktWatchlistConnected = connected, traktWatchlistCount = count)
                }
            }
        }

        viewModelScope.launch {
            traktDiscovery.state.collect { discovery ->
                _uiState.update {
                    it.copy(
                        traktTrendingFailed = VodBrowseDefaults.TRAKT_TRENDING_SERIES in discovery.failed,
                        traktPopularFailed = VodBrowseDefaults.TRAKT_POPULAR_SERIES in discovery.failed,
                    )
                }
            }
        }

        viewModelScope.launch {
            combine(
                traktAccount.state,
                preferencesRepository.showTraktTrendingMovies,
                preferencesRepository.showTraktPopularMovies,
                preferencesRepository.showTraktTrendingSeries,
                preferencesRepository.showTraktPopularSeries
            ) { account, trendingMovies, popularMovies, trendingSeries, popularSeries ->
                listOf(
                    account.connected && trendingMovies,
                    account.connected && popularMovies,
                    account.connected && trendingSeries,
                    account.connected && popularSeries
                )
            }.distinctUntilChanged().collect { visibility ->
                val showTrending = visibility[2]
                val showPopular = visibility[3]
                _uiState.update { state ->
                    val hideSelectedCategory = when (state.selectedCategory) {
                        VodBrowseDefaults.TRAKT_TRENDING_SERIES_CATEGORY -> !showTrending
                        VodBrowseDefaults.TRAKT_POPULAR_SERIES_CATEGORY -> !showPopular
                        else -> false
                    }
                    state.copy(
                        showTraktTrendingMovies = visibility[0],
                        showTraktPopularMovies = visibility[1],
                        showTraktTrendingSeries = showTrending,
                        showTraktPopularSeries = showPopular,
                        selectedCategory = if (hideSelectedCategory) null else state.selectedCategory,
                        selectedCategoryItems = if (hideSelectedCategory) emptyList() else state.selectedCategoryItems,
                        selectedCategoryLoadedCount = if (hideSelectedCategory) 0 else state.selectedCategoryLoadedCount,
                        selectedCategoryTotalCount = if (hideSelectedCategory) 0 else state.selectedCategoryTotalCount,
                        canLoadMoreSelectedCategory = if (hideSelectedCategory) false else state.canLoadMoreSelectedCategory,
                        isLoadingSelectedCategory = if (hideSelectedCategory) false else state.isLoadingSelectedCategory,
                        isLoadingMoreSelectedCategory = if (hideSelectedCategory) false else state.isLoadingMoreSelectedCategory
                    )
                }
            }
        }

        viewModelScope.launch {
            // A failed load ends the collection; Retry starts it again.
            while (true) {
            try {
            sectionProvider
                .filterNotNull()
                .flatMapLatest { provider ->
                    activeProviderId = provider.id
                    combine(
                        favoritesOf(provider.id),
                        customCategoriesOf(provider.id),
                        catalogSnapshots.filter { it.providerId == provider.id },
                        preferencesRepository.observeHiddenVodCategoryIds(provider.id, membersOf(provider.id), ContentType.SERIES),
                        preferencesRepository.getCategorySortMode(provider.id, ContentType.SERIES),
                        preferencesRepository.getPinnedCategoryIds(provider.id, ContentType.SERIES)
                    ) { values ->
                        val allFavorites = values[0] as List<com.streamvault.domain.model.Favorite>
                        val customCategories = values[1] as List<Category>
                        val catalogSnapshot = values[2] as VodCountsSnapshot
                        val providerCategories = catalogSnapshot.categories
                        val providerCategoryCounts = catalogSnapshot.categoryCounts
                        val libraryCount = catalogSnapshot.libraryCount
                        val hiddenCategoryIds = values[3] as Set<Long>
                        val sortMode = values[4] as CategorySortMode
                        val pinnedCategoryIds = values[5] as Set<Long>
                        val visibleProviderCategories = applyProviderCategoryDisplayPreferences(
                            categories = providerCategories,
                            hiddenCategoryIds = hiddenCategoryIds,
                            sortMode = sortMode
                        ).let { categories ->
                            if (provider.type == ProviderType.STALKER_PORTAL) {
                                keepNonProviderWideCategoriesOrAll(
                                    categories,
                                    ::isLikelyProviderWideStalkerCategory
                                )
                            } else {
                                categories
                            }
                        }
                        SeriesCatalogDependencies(
                            allFavorites = allFavorites,
                            customCategories = customCategories,
                            providerCategories = visibleProviderCategories,
                            providerCategoryCounts = providerCategoryCounts,
                            libraryCount = libraryCount,
                            hiddenCategoryIds = hiddenCategoryIds,
                            pinnedCategoryIds = pinnedCategoryIds,
                            categorySortMode = sortMode
                        )
                    }.combine(searchQueryForBrowse) { dependencies, query ->
                        SeriesCatalogParams(
                            providerId = provider.id,
                            allFavorites = dependencies.allFavorites,
                            customCategories = dependencies.customCategories,
                            providerCategories = dependencies.providerCategories,
                            providerCategoryCounts = dependencies.providerCategoryCounts,
                            libraryCount = dependencies.libraryCount,
                            hiddenCategoryIds = dependencies.hiddenCategoryIds,
                            pinnedCategoryIds = dependencies.pinnedCategoryIds,
                            categorySortMode = dependencies.categorySortMode,
                            query = query
                        )
                    }.combine(searchIndexReady) { params, ready ->
                        params.copy(searchIndexReady = params.query.isBlank() || ready)
                    }
                    // Counts change on every sync batch; publish them separately so the expensive preview
                    // pipeline can stay deduped while the UI still receives the latest counts.
                    .onEach { params ->
                        latestCatalogCounts.value = SeriesCatalogCounts(
                            providerCategoryCounts = params.providerCategoryCounts,
                            libraryCount = params.libraryCount
                        )
                    }
                    .distinctUntilChangedBy { params ->
                        params.copy(
                            providerCategoryCounts = emptyMap(),
                            libraryCount = 0
                        )
                    }
                }
                .flatMapLatest { params ->
                    _previewBatchSize.flatMapLatest { batchSize ->
                        if (params.query.isBlank()) {
                            val categoryIds = params.providerCategories.take(batchSize).map { it.id }
                            if (categoryIds.isEmpty()) {
                                latestCatalogCounts.map { counts ->
                                    PreviewLoadResult(
                                        buildPreviewCatalog(params.withCounts(counts), emptyMap()),
                                        false,
                                        false
                                    )
                                }
                            } else {
                                seriesRepository.getCategoryPreviewRows(
                                    providerId = params.providerId,
                                    categoryIds = categoryIds,
                                    limitPerCategory = VodBrowseDefaults.PREVIEW_ROW_LIMIT
                                ).combine(latestCatalogCounts) { providerPreviews, counts ->
                                    val isLoading = categoryIds.all { id -> providerPreviews[id].isNullOrEmpty() }
                                    val hasMore = params.providerCategories.size > batchSize
                                    PreviewLoadResult(
                                        buildPreviewCatalog(params.withCounts(counts), providerPreviews),
                                        isLoading,
                                        hasMore
                                    )
                                }
                            }
                        } else if (!SearchQueryRules.isSearchable(params.query, MIN_SEARCH_QUERY_LENGTH)) {
                            flow {
                                emit(PreviewLoadResult(
                                    buildSearchCatalog(
                                        series = emptyList(),
                                        allFavorites = params.allFavorites,
                                        customCategories = params.customCategories,
                                        providerCategories = params.providerCategories,
                                        hiddenCategoryIds = params.hiddenCategoryIds,
                                        pinnedCategoryIds = params.pinnedCategoryIds
                                    ).copy(libraryCount = 0),
                                    false, false
                                ))
                            }
                        } else {
                            flow {
                                val searchResults = seriesRepository.searchSeries(params.providerId, params.query).first()
                                emit(PreviewLoadResult(
                                    buildSearchCatalog(
                                        series = searchResults,
                                        allFavorites = params.allFavorites,
                                        customCategories = params.customCategories,
                                        providerCategories = params.providerCategories,
                                        hiddenCategoryIds = params.hiddenCategoryIds,
                                        pinnedCategoryIds = params.pinnedCategoryIds
                                    ).copy(libraryCount = searchResults.size),
                                    false, false
                                ))
                            }
                        }
                    }
                }
                .collect { result ->
                    val snapshot = result.snapshot
                    val isReordering = _uiState.value.isReorderMode
                    val currentSelected = _uiState.value.selectedCategory
                    val preserveSelectedCategory = currentSelected != null && _searchQuery.value.isNotBlank()
                    val resolvedSelected = currentSelected?.takeIf { selected ->
                        val customCategoryKeys = _uiState.value.categories.mapTo(linkedSetOf(), VodCategoryKey::custom)
                        val providerCategoryKeys = snapshot.providerCategories.mapTo(linkedSetOf()) {
                            VodCategoryKey.provider(it.id)
                        }
                        preserveSelectedCategory ||
                            selected == _uiState.value.fullLibraryCategoryKey ||
                            VodBrowseDefaults.traktListId(selected) != null ||
                            selected in snapshot.categoryKeys ||
                            selected in providerCategoryKeys ||
                            selected in customCategoryKeys
                    }
                    _uiState.update {
                        it.copy(
                            seriesByCategory = snapshot.grouped,
                            categoryKeys = snapshot.categoryKeys,
                            categoryCounts = snapshot.categoryCounts,
                            categoryLabels = snapshot.categoryLabels,
                            libraryCount = snapshot.libraryCount,
                            providerCategories = snapshot.providerCategories,
                            pinnedCategoryIds = snapshot.pinnedCategoryIds,
                            selectedCategory = resolvedSelected,
                            selectedCategoryItems = if (resolvedSelected == null) emptyList() else it.selectedCategoryItems,
                            selectedCategoryLoadedCount = if (resolvedSelected == null) 0 else it.selectedCategoryLoadedCount,
                            selectedCategoryTotalCount = if (resolvedSelected == null) 0 else it.selectedCategoryTotalCount,
                            canLoadMoreSelectedCategory = if (resolvedSelected == null) false else it.canLoadMoreSelectedCategory,
                            filteredSeries = if (isReordering) it.filteredSeries else emptyList(),
                            isLoading = false,
                            isLoadingPreviewRows = result.isLoadingPreviewRows,
                            hasMorePreviewRows = result.hasMorePreviewRows,
                            errorMessage = null
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failedRequest = retryRequest.value
                _uiState.update { it.copy(isLoading = false, errorMessage = appContext.getString(R.string.vod_error_load_series)) }
                retryRequest.first { it != failedRequest }
                _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            }
            }
        }

        viewModelScope.launch {
            preferencesRepository.vodViewMode.collectLatest { mode ->
                _uiState.update { it.copy(vodViewMode = VodViewMode.fromStorage(mode)) }
            }
        }

        viewModelScope.launch {
            preferencesRepository.vodInfiniteScroll.collectLatest { enabled ->
                _uiState.update { it.copy(vodInfiniteScroll = enabled) }
            }
        }

        viewModelScope.launch {
            sectionProvider
                .filterNotNull()
                .flatMapLatest { provider ->
                    catalogSnapshots.filter { it.providerId == provider.id }
                }
                .collectLatest { snapshot ->
                    val counts = snapshot.categoryCounts
                    val libraryCount = snapshot.libraryCount
                    val categories = snapshot.categories
                    val countsByKey = categories.associate { category ->
                        VodCategoryKey.provider(category.id) to (counts[category.id] ?: 0)
                    }
                    _uiState.update { state ->
                        state.copy(
                            categoryCounts = state.categoryCounts + countsByKey,
                            libraryCount = libraryCount
                        )
                    }
                }
        }

        viewModelScope.launch {
            sectionProvider
                .filterNotNull()
                .flatMapLatest { provider ->
                    combine(
                        favoritesOf(provider.id),
                        customCategoriesOf(provider.id),
                        catalogSnapshots.filter { it.providerId == provider.id },
                        recentlyWatchedOf(provider.id, limit = 100),
                        preferencesRepository.observeHiddenVodCategoryIds(provider.id, membersOf(provider.id), ContentType.SERIES),
                        preferencesRepository.getCategorySortMode(provider.id, ContentType.SERIES)
                    ) { values ->
                        val allFavorites = values[0] as List<com.streamvault.domain.model.Favorite>
                        val customCategories = values[1] as List<Category>
                        val catalogSnapshot = values[2] as VodCountsSnapshot
                        val providerCategories = catalogSnapshot.categories
                        val history = values[3] as List<PlaybackHistory>
                        val hiddenCategoryIds = values[4] as Set<Long>
                        val sortMode = values[5] as CategorySortMode
                        SeriesCategorySelectionDependencies(
                            providerCategoryCounts = catalogSnapshot.categoryCounts,
                            allFavorites = allFavorites,
                            customCategories = customCategories,
                            providerCategories = applyProviderCategoryDisplayPreferences(
                                categories = providerCategories,
                                hiddenCategoryIds = hiddenCategoryIds,
                                sortMode = sortMode
                            ),
                            history = history,
                            hiddenCategoryIds = hiddenCategoryIds
                        )
                    }.combine(
                        combine(traktAccount.state, traktWatchlist.state) { account, watchlist -> account to watchlist }
                    ) { dependencies, traktState ->
                        dependencies.copy(
                            traktAccountState = traktState.first,
                            traktWatchlistState = traktState.second
                        )
                    }.combine(traktDiscovery.state) { dependencies, discoveryState ->
                        dependencies.copy(traktDiscoveryState = discoveryState)
                    }.combine(traktCustomLists.state) { dependencies, listsState ->
                        dependencies.copy(traktListsState = listsState)
                    }.combine(gridRevision) { dependencies, revision ->
                        dependencies.copy(gridRevision = revision)
                    }.combine(searchIndexReady) { dependencies, ready ->
                        dependencies.copy(searchIndexReady = ready)
                    }.combine(
                        combine(
                            _uiState.map { it.selectedCategory }.distinctUntilChanged(),
                            _selectedCategoryLoadLimit,
                            searchQueryForBrowse,
                            _selectedLibraryFilterType,
                            _selectedLibrarySortBy
                        ) { selectedCategory, loadLimit, query, filterType, sortBy ->
                            SelectedSeriesBrowseSelection(
                                selectedCategory = selectedCategory,
                                loadLimit = loadLimit,
                                query = query,
                                filterType = filterType,
                                sortBy = sortBy
                            )
                        }
                    ) { dependencies, selection ->
                        SelectedSeriesCategoryRequest(
                            providerId = provider.id,
                            gridRevision = dependencies.gridRevision,
                            selectedCategory = selection.selectedCategory,
                            // Reload when titles arrive or leave: fetched pages, a sync, "Move back to Live".
                            selectedProviderCategoryItemCount =
                                dependencies.providerCategories.firstOrNull { it.id == selection.selectedCategory?.providerCategoryId }?.id
                                    ?.let { dependencies.providerCategoryCounts[it] ?: dependencies.providerCategoryCounts.values.sum() }
                                    ?: dependencies.providerCategoryCounts.values.sum(),
                            loadLimit = selection.loadLimit,
                            query = selection.query,
                            searchIndexReady = selection.query.isBlank() || dependencies.searchIndexReady,
                            filterType = selection.filterType,
                            sortBy = selection.sortBy,
                            allFavorites = dependencies.allFavorites,
                            history = dependencies.history,
                            customCategories = dependencies.customCategories,
                            providerCategories = dependencies.providerCategories,
                            hiddenCategoryIds = dependencies.hiddenCategoryIds,
                            traktAccountState = dependencies.traktAccountState,
                            traktWatchlistState = dependencies.traktWatchlistState,
                            traktListsState = if (VodBrowseDefaults.traktListId(selection.selectedCategory) != null) {
                                dependencies.traktListsState
                            } else {
                                TraktCustomListsState()
                            },
                            traktDiscoveryState = dependencies.traktDiscoveryState
                        )
                    }
                }
                // Count-only snapshot changes (every sync batch) must not cancel and restart the grid query.
                .distinctUntilChanged()
                .flatMapLatest { request ->
                    flow {
                        emit(loadSelectedCategoryItems(request))
                    }
                }
                .collect { snapshot ->
                    _uiState.update {
                        it.copy(
                            selectedCategoryItems = snapshot.items,
                            selectedCategoryLoadedCount = snapshot.loadedCount,
                            selectedCategoryTotalCount = snapshot.totalCount,
                            traktTrendingCount = if (it.selectedCategory == VodBrowseDefaults.TRAKT_TRENDING_SERIES_CATEGORY) {
                                snapshot.totalCount
                            } else it.traktTrendingCount,
                            traktPopularCount = if (it.selectedCategory == VodBrowseDefaults.TRAKT_POPULAR_SERIES_CATEGORY) {
                                snapshot.totalCount
                            } else it.traktPopularCount,
                            canLoadMoreSelectedCategory = snapshot.canLoadMore,
                            isLoadingSelectedCategory = snapshot.isLoading ||
                                (initialRemoteRequestInFlight && snapshot.items.isEmpty())
                        )
                    }
                }
        }

        viewModelScope.launch {
            sectionProvider
                .filterNotNull()
                .collectLatest { provider ->
                    launch {
                        vodParentalAccess.filterContinueWatching(
                            continueWatchingOf(
                                providerId = provider.id,
                                limit = 20,
                                scope = ContinueWatchingScope.SERIES
                            ),
                            scopeId = provider.id
                        )
                            .collect { result ->
                                _uiState.update {
                                    it.copy(
                                        continueWatching = when (result) {
                                            is ContinueWatchingResult.Items -> result.items
                                            ContinueWatchingResult.Degraded -> emptyList()
                                        }
                                    )
                                }
                            }
                    }
                }
        }

        viewModelScope.launch {
            sectionProvider
                .filterNotNull()
                .flatMapLatest { provider ->
                    preferencesRepository.observeHiddenVodCategoryIds(provider.id, membersOf(provider.id), ContentType.SERIES)
                        .flatMapLatest { hiddenCategoryIds ->
                            combine(
                                favoritesOf(provider.id),
                                recentlyWatchedOf(provider.id, limit = 24),
                                seriesRepository.getTopRatedPreviewExcludingHiddenCategories(
                                    provider.id,
                                    hiddenCategoryIds,
                                    VodBrowseDefaults.PREVIEW_ROW_LIMIT
                                ),
                                seriesRepository.getFreshPreviewExcludingHiddenCategories(
                                    provider.id,
                                    hiddenCategoryIds,
                                    VodBrowseDefaults.PREVIEW_ROW_LIMIT
                                )
                            ) { allFavorites, history, topRated, fresh ->
                                SeriesLibraryLensDependencies(
                                    providerId = provider.id,
                                    allFavorites = allFavorites,
                                    history = history,
                                    topRated = topRated,
                                    fresh = fresh,
                                    hiddenCategoryIds = hiddenCategoryIds
                                )
                            }
                        }
                }
                .collectLatest { dependencies ->
                    val globalFavoriteIds = dependencies.allFavorites
                        .asSequence()
                        .filter { it.groupId == null }
                        .map { it.contentId }
                        .toSet()
                    val favoriteIds = dependencies.allFavorites
                        .asSequence()
                        .filter { it.groupId == null }
                        .sortedBy { it.position }
                        .map { it.contentId }
                        .toList()
                    val continueIds = dependencies.history
                        .asSequence()
                        .filter {
                            it.contentType == ContentType.SERIES || it.contentType == ContentType.SERIES_EPISODE
                        }
                        .sortedByDescending { it.lastWatchedAt }
                        .distinctBy { it.seriesId ?: it.contentId }
                        .map { it.seriesId ?: it.contentId }
                        .toList()

                    val favoritePreview = firstVisibleByIds(
                        ids = favoriteIds,
                        limit = VodBrowseDefaults.PREVIEW_ROW_LIMIT,
                        idOf = Series::id,
                        visible = { !isInHiddenCategory(it.providerId, it.categoryId, dependencies.hiddenCategoryIds) }
                    ) { seriesRepository.getSeriesByIds(it).first() }.markSeriesFavorites(globalFavoriteIds)
                    val continuePreview = firstVisibleByIds(
                        ids = continueIds,
                        limit = VodBrowseDefaults.PREVIEW_ROW_LIMIT,
                        idOf = Series::id,
                        visible = { !isInHiddenCategory(it.providerId, it.categoryId, dependencies.hiddenCategoryIds) }
                    ) { seriesRepository.getSeriesByIds(it).first() }.markSeriesFavorites(globalFavoriteIds)

                    _uiState.update {
                        it.copy(
                            libraryLensRows = mapOf(
                                SeriesLibraryLens.FAVORITES to favoritePreview,
                                SeriesLibraryLens.CONTINUE to continuePreview,
                                SeriesLibraryLens.TOP_RATED to dependencies.topRated.markSeriesFavorites(globalFavoriteIds),
                                SeriesLibraryLens.FRESH to dependencies.fresh.markSeriesFavorites(globalFavoriteIds)
                            ).filterValues { rows -> rows.isNotEmpty() }
                        )
                    }
                }
        }

        viewModelScope.launch {
            preferencesRepository.parentalControlLevel.collect { level ->
                _uiState.update { it.copy(parentalControlLevel = level) }
            }
        }

        viewModelScope.launch {
            sectionProvider
                .filterNotNull()
                .flatMapLatest { provider ->
                    parentalControlManager.unlockedCategoriesForProvider(provider.id)
                }
                .collectLatest { unlockedIds ->
                    _uiState.update { it.copy(unlockedCategoryIds = unlockedIds) }
                }
        }

        viewModelScope.launch {
            sectionProvider
                .filterNotNull()
                .flatMapLatest { provider -> customCategoriesOf(provider.id) }
                .collect { categories ->
                    _uiState.update { it.copy(categories = categories) }
                }
        }

        viewModelScope.launch {
            sectionProvider
                .filterNotNull()
                .flatMapLatest { provider ->
                    preferencesRepository.getPinnedCategoryIds(provider.id, ContentType.SERIES)
                }
                .collect { pinnedIds ->
                    _uiState.update { it.copy(pinnedCategoryIds = pinnedIds) }
                }
        }
    }

    fun selectCategory(categoryKey: VodCategoryKey?) {
        _previewBatchSize.value = INITIAL_PREVIEW_BATCH_SIZE
        val generation = ++categoryRequestGeneration
        initialRemoteRequestInFlight = false
        remotePageRequestInFlight = false
        activeProviderId?.let { providerId ->
            parentalControlManager.retainUnlockedCategory(
                providerId = providerId,
                // Unlocks are stored as absolute ids; Stalker and combined ids are negative.
                categoryId = resolveProviderCategoryId(categoryKey)?.let { kotlin.math.abs(it) }
            )
        }
        selectVodCategory(
            categoryKey = categoryKey,
            selectedCategoryLoadLimit = _selectedCategoryLoadLimit,
            selectedLibraryFilterType = _selectedLibraryFilterType,
            selectedLibrarySortBy = _selectedLibrarySortBy,
            uiState = _uiState
        ) { selectedCategory, filterType, sortBy, isLoadingSelectedCategory ->
            copy(
                selectedCategory = selectedCategory,
                selectedLibraryFilterType = filterType,
                selectedLibrarySortBy = sortBy,
                selectedCategoryItems = emptyList(),
                selectedCategoryLoadedCount = 0,
                selectedCategoryTotalCount = 0,
                canLoadMoreSelectedCategory = false,
                isLoadingSelectedCategory = isLoadingSelectedCategory
            )
        }
        if (categoryKey == VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY) {
            viewModelScope.launch {
                when (val result = traktWatchlist.refresh()) {
                    is TraktWatchlistRefreshResult.Success -> Unit
                    is TraktWatchlistRefreshResult.Failure -> {
                        _uiState.update {
                            it.copy(
                                userMessage = if (result.reason == com.streamvault.domain.trakt.TraktWatchlistFailure.DISCONNECTED) {
                                    appContext.getString(R.string.trakt_watchlist_connect)
                                } else {
                                    appContext.getString(R.string.trakt_watchlist_failed)
                                }
                            )
                        }
                    }
                }
            }
            return
        }
        val traktListId = VodBrowseDefaults.traktListId(categoryKey)
        if (traktListId != null) {
            viewModelScope.launch {
                val result = traktCustomLists.refreshItems(traktListId)
                if (result is TraktCustomListItemsRefreshResult.Failure) {
                    _uiState.update {
                        it.copy(
                            userMessage = appContext.getString(
                                if (result.reason == TraktCustomListsFailure.DISCONNECTED) {
                                    R.string.trakt_watchlist_connect
                                } else {
                                    R.string.trakt_custom_lists_failed
                                }
                            )
                        )
                    }
                }
            }
            return
        }
        val discoveryCategory = VodBrowseDefaults.traktDiscoveryCategory(categoryKey)
        if (discoveryCategory != null) {
            viewModelScope.launch {
                if (traktDiscovery.refresh(discoveryCategory) is TraktDiscoveryRefreshResult.Failure) {
                    _uiState.update { it.copy(userMessage = appContext.getString(R.string.trakt_discovery_load_failed)) }
                }
            }
            return
        }
        val providerId = activeProviderId ?: return
        val categoryId = resolveProviderCategoryId(categoryKey) ?: return
        initialRemoteRequestInFlight = true
        _uiState.update { it.copy(isLoadingSelectedCategory = true) }
        viewModelScope.launch {
            try {
                seriesRepository.requestCategoryHydration(
                    providerId,
                    categoryId,
                    VodCategoryHydrationRequest.OPEN
                )
            } finally {
                if (generation == categoryRequestGeneration) {
                    initialRemoteRequestInFlight = false
                    _uiState.update { it.copy(isLoadingSelectedCategory = false) }
                }
            }
        }

        // One observer for the whole ViewModel: it already follows state.selectedCategory,
        // so starting another one per selection only stacked duplicate collectors.
        if (hydrationObserverJob?.isActive == true) return
        hydrationObserverJob = viewModelScope.launch {
            combine(
                sectionProvider,
                _uiState.map { state ->
                    state.selectedCategory?.providerCategoryId
                        ?.takeIf { id -> state.providerCategories.any { it.id == id } }
                }.distinctUntilChanged()
            ) { provider, categoryId -> provider?.id to categoryId }
                .flatMapLatest { (providerId, categoryId) ->
                    if (providerId == null || categoryId == null) flowOf(null)
                    else seriesRepository.observeCategoryHydration(providerId, categoryId)
                }
                .collectLatest { hydration ->
                    hydration ?: return@collectLatest
                    _uiState.update {
                        it.copy(
                            isLoadingSelectedCategory = hydration.isInitialLoading || initialRemoteRequestInFlight,
                            isLoadingMoreSelectedCategory = hydration.isAppending || remotePageRequestInFlight,
                            selectedCategoryRawPageSize = hydration.pageSize
                        )
                    }
                }
        }
    }

    fun selectFullLibraryBrowse() {
        selectCategory(VodBrowseDefaults.FULL_LIBRARY_CATEGORY)
    }

    private var libraryRefreshJob: Job? = null

    fun refreshLibrary() {
        val members = activeProviderId?.let(::membersOf) ?: return
        if (libraryRefreshJob?.isActive == true) return
        libraryRefreshJob = viewModelScope.launch { librarySyncMonitor.refresh(members) }
    }

    fun retry() {
        retryRequest.update { it + 1 }
    }

    fun loadMoreSelectedCategory() {
        val needsRemotePage = _uiState.value.selectedCategoryLoadedCount >=
            _uiState.value.selectedCategoryTotalCount
        incrementVodSelectedCategoryLoadLimit(
            canLoadMore = _uiState.value.canLoadMoreSelectedCategory,
            selectedCategoryLoadLimit = _selectedCategoryLoadLimit
        )
        if (!needsRemotePage) return
        val providerId = activeProviderId ?: return
        val categoryId = resolveProviderCategoryId(_uiState.value.selectedCategory) ?: return
        if (remotePageRequestInFlight) return
        remotePageRequestInFlight = true
        val generation = categoryRequestGeneration
        _uiState.update { it.copy(isLoadingMoreSelectedCategory = true) }
        viewModelScope.launch {
            try {
                seriesRepository.requestCategoryHydration(
                    providerId,
                    categoryId,
                    VodCategoryHydrationRequest.NEXT_PAGE
                )
            } finally {
                if (generation == categoryRequestGeneration) {
                    remotePageRequestInFlight = false
                    _uiState.update { it.copy(isLoadingMoreSelectedCategory = false) }
                }
            }
        }
    }

    private val heroSeriesResolver = HeroSeriesResolver(seriesRepository)

    suspend fun resolveHeroSeries(series: Series): Series = heroSeriesResolver.resolve(series)

    fun loadMorePreviewRows() {
        if (_uiState.value.hasMorePreviewRows && !_uiState.value.isLoadingPreviewRows) {
            _previewBatchSize.update { it + INITIAL_PREVIEW_BATCH_SIZE }
        }
    }

    fun setSearchQuery(query: String) {
        _previewBatchSize.value = INITIAL_PREVIEW_BATCH_SIZE
        setVodSearchQuery(query, _searchQuery, _uiState) { updatedQuery ->
            copy(searchQuery = updatedQuery)
        }
    }

    private var openedTitle = false

    /** The screen is left for a title's page or the player, and Back returns to the same place. */
    fun onTitleOpened() {
        openedTitle = true
    }

    fun resetPreviewRowsForScreenEntry() {
        if (_uiState.value.featured?.mode == com.streamvault.domain.model.VodFeaturedMode.RANDOM) observeFeaturedCard()
        // What was watched or changed while away must show in the open category.
        gridRevision.update { it + 1 }
        // Coming back keeps the shelves as far as they were scrolled.
        if (openedTitle) {
            openedTitle = false
            return
        }
        _previewBatchSize.value = INITIAL_PREVIEW_BATCH_SIZE
        _uiState.update { state ->
            if (state.selectedCategory != null || state.searchQuery.isNotBlank()) {
                state
            } else {
                val providerKeys = state.providerCategories.mapTo(linkedSetOf()) { VodCategoryKey.provider(it.id) }
                val initialProviderKeys = state.providerCategories
                    .take(INITIAL_PREVIEW_BATCH_SIZE)
                    .mapTo(linkedSetOf()) { VodCategoryKey.provider(it.id) }
                fun keepRow(key: VodCategoryKey): Boolean = key !in providerKeys || key in initialProviderKeys
                state.copy(
                    seriesByCategory = state.seriesByCategory.filterKeys(::keepRow),
                    categoryKeys = state.categoryKeys.filter(::keepRow),
                    categoryCounts = state.categoryCounts.filterKeys(::keepRow),
                    hasMorePreviewRows = state.providerCategories.size > INITIAL_PREVIEW_BATCH_SIZE
                )
            }
        }
    }

    fun setSelectedLibraryFilterType(filterType: LibraryFilterType) {
        setVodLibraryFilterType(
            filterType = filterType,
            selectedLibraryFilterType = _selectedLibraryFilterType,
            selectedCategoryLoadLimit = _selectedCategoryLoadLimit,
            uiState = _uiState,
            hasSelectedCategory = { it.selectedCategory != null }
        ) { updatedFilterType, isLoadingSelectedCategory ->
            copy(
                selectedLibraryFilterType = updatedFilterType,
                selectedCategoryItems = emptyList(),
                selectedCategoryLoadedCount = 0,
                selectedCategoryTotalCount = 0,
                canLoadMoreSelectedCategory = false,
                isLoadingSelectedCategory = isLoadingSelectedCategory
            )
        }
    }

    fun setSelectedLibrarySortBy(sortBy: LibrarySortBy) {
        setVodLibrarySortBy(
            sortBy = sortBy,
            selectedLibrarySortBy = _selectedLibrarySortBy,
            selectedCategoryLoadLimit = _selectedCategoryLoadLimit,
            uiState = _uiState,
            hasSelectedCategory = { it.selectedCategory != null }
        ) { updatedSortBy, _ ->
            // The current items stay on screen until the re-sorted snapshot replaces them: the full-library release
            // sort takes a few hundred ms, and a blank grid for that long reads as a hang. Load-more is off meanwhile
            // so the old list cannot trigger a page request against the new order.
            copy(
                selectedLibrarySortBy = updatedSortBy,
                canLoadMoreSelectedCategory = false
            )
        }
    }

    fun playFeaturedHistory(
        history: PlaybackHistory,
        onPlay: (PlaybackHistory) -> Unit,
        onOpenDetails: (Long) -> Unit,
    ) {
        if (history.streamUrl.isNotBlank()) {
            onPlay(history)
            return
        }
        viewModelScope.launch {
            val episode = _uiState.value.featured?.episode?.takeIf { it.id == history.contentId }
                ?: seriesRepository.getEpisodeById(history.contentId)
            val stream = episode?.let { seriesRepository.getEpisodeStreamInfo(it).getOrNull() }
            if (stream != null) onPlay(history.copy(streamUrl = stream.url))
            else onOpenDetails(history.seriesId ?: history.contentId)
        }
    }

    suspend fun requiresPin(history: PlaybackHistory): Boolean = vodParentalAccess.requiresPin(history)

    suspend fun verifyPin(pin: String): Boolean {
        return preferencesRepository.verifyParentalPin(pin)
    }

    /** Why the last PIN was rejected: no PIN set, a lockout, or a wrong PIN. */
    suspend fun explainRejectedPin(): com.streamvault.domain.usecase.ParentalPinRejection =
        com.streamvault.domain.usecase.parentalPinRejection(
            hasParentalPin = preferencesRepository.hasParentalPin.first(),
            lockoutRemainingMs = preferencesRepository.parentalPinLockoutRemainingMs()
        )

    fun unlockCategory(category: Category) {
        viewModelScope.launch {
            val activeProviderId = sectionProvider.first()?.id ?: return@launch
            parentalControlManager.unlockCategory(activeProviderId, kotlin.math.abs(category.id))
            val categoryKey = VodCategoryKey.of(category)
            if (_uiState.value.selectedCategory != categoryKey) {
                selectCategory(categoryKey)
            }
        }
    }

    fun onShowDialog(series: Series) {
        viewModelScope.launch {
            val rawSeriesIds = series.rawSeriesIdsForActions()
            val memberships = rawSeriesIds
                .flatMap { rawSeriesId -> favoriteRepository.getGroupMemberships(series.providerId, rawSeriesId, ContentType.SERIES) }
                .map { groupId -> -kotlin.math.abs(groupId) }
                .distinct()
            val isFavorite = rawSeriesIds.any { rawSeriesId ->
                favoriteRepository.isFavorite(series.providerId, rawSeriesId, ContentType.SERIES)
            }
            val foreignGroupIds = foreignVodGroupIds(
                memberIds = activeProviderId?.let(::membersOf).orEmpty(),
                titleProviderId = series.providerId,
                contentType = ContentType.SERIES,
                favoriteRepository = favoriteRepository
            )
            _uiState.update {
                it.copy(
                    showDialog = true,
                    selectedSeriesForDialog = series.copy(isFavorite = isFavorite),
                    dialogGroupMemberships = memberships,
                    dialogForeignGroupIds = foreignGroupIds
                )
            }
        }
    }

    fun onDismissDialog() {
        _uiState.update { it.copy(showDialog = false, selectedSeriesForDialog = null) }
    }

    fun moveM3uSeriesBackToLive(series: Series) {
        viewModelScope.launch {
            val provider = sectionProvider.first() ?: return@launch
            if (provider.type != ProviderType.M3U) return@launch
            when (val result = m3uClassificationRepository.moveSeriesBackToLive(provider.id, series.id)) {
                is Result.Success -> {
                    onDismissDialog()
                    _uiState.update { it.copy(userMessage = appContext.getString(R.string.vod_msg_moved_back_to_live, series.name)) }
                }
                is Result.Error -> _uiState.update { it.copy(userMessage = result.message) }
                Result.Loading -> Unit
            }
        }
    }

    fun addFavorite(series: Series) {
        viewModelScope.launch {
            val added = setVodFavorite(series.providerId, series.selectedRawSeriesId(), ContentType.SERIES, true, favoriteRepository)
            if (added is Result.Error) {
                _uiState.update { it.copy(userMessage = appContext.getString(R.string.favorite_add_failed)) }
                return@launch
            }
            _uiState.update { it.copy(selectedSeriesForDialog = series.copy(isFavorite = true)) }
            syncTraktFavorite(series.tmdbId, true)
        }
    }

    fun removeFavorite(series: Series) {
        viewModelScope.launch {
            series.rawSeriesIdsForActions().forEach { rawSeriesId ->
                setVodFavorite(series.providerId, rawSeriesId, ContentType.SERIES, false, favoriteRepository)
            }
            _uiState.update { it.copy(selectedSeriesForDialog = series.copy(isFavorite = false)) }
            syncTraktFavorite(series.tmdbId, false)
        }
    }

    private suspend fun syncTraktFavorite(tmdbId: Long?, favorited: Boolean) {
        if (!pushTraktFavorite(traktFavorites, TraktFavoriteType.SHOW, tmdbId, favorited)) {
            _uiState.update {
                it.copy(userMessage = appContext.getString(R.string.trakt_favorite_sync_failed))
            }
        }
    }

    fun addToGroup(series: Series, group: Category) {
        viewModelScope.launch {
            val result = updateVodGroupMembership(
                providerId = series.providerId,
                itemId = series.selectedRawSeriesId(),
                groupId = group.id,
                contentType = ContentType.SERIES,
                shouldBeMember = true,
                favoriteRepository = favoriteRepository
            )
            _uiState.update {
                if (result is Result.Success) {
                    it.copy(dialogGroupMemberships = result.data)
                } else {
                    it.copy(userMessage = appContext.getString(R.string.vod_msg_group_add_failed, series.name, group.name))
                }
            }
        }
    }

    fun removeFromGroup(series: Series, group: Category) {
        viewModelScope.launch {
            series.rawSeriesIdsForActions().forEach { rawSeriesId ->
                updateVodGroupMembership(
                    providerId = series.providerId,
                    itemId = rawSeriesId,
                    groupId = group.id,
                    contentType = ContentType.SERIES,
                    shouldBeMember = false,
                    favoriteRepository = favoriteRepository
                )
            }
            val memberships = series.rawSeriesIdsForActions()
                .flatMap { rawSeriesId -> favoriteRepository.getGroupMemberships(series.providerId, rawSeriesId, ContentType.SERIES) }
                .map { groupId -> -kotlin.math.abs(groupId) }
                .distinct()
            _uiState.update { it.copy(dialogGroupMemberships = memberships) }
        }
    }

    fun createCustomGroup(name: String) {
        val normalizedName = name.trim()
        val validationError = validateGroupName(normalizedName)
        if (validationError != null) {
            _uiState.update { it.copy(userMessage = validationError) }
            return
        }

        viewModelScope.launch {
            val providerId = activeProviderId ?: return@launch
            val selectedSeries = _uiState.value.selectedSeriesForDialog
            // A group only takes titles of its own provider.
            val groupProviderId = selectedSeries?.providerId ?: membersOf(providerId).first()
            when (val result = createVodGroup(groupProviderId, normalizedName, ContentType.SERIES, favoriteRepository)) {
                is Result.Success -> {
                    val added = selectedSeries?.let {
                        updateVodGroupMembership(
                            providerId = it.providerId,
                            itemId = it.selectedRawSeriesId(),
                            groupId = result.data.id,
                            contentType = ContentType.SERIES,
                            shouldBeMember = true,
                            favoriteRepository = favoriteRepository
                        )
                    }
                    _uiState.update {
                        it.copy(
                            dialogGroupMemberships = (added as? Result.Success)?.data ?: it.dialogGroupMemberships,
                            userMessage = when {
                                selectedSeries == null ->
                                    appContext.getString(R.string.vod_msg_group_created, normalizedName)
                                added is Result.Error ->
                                    appContext.getString(R.string.vod_msg_group_add_failed, selectedSeries.name, normalizedName)
                                else -> appContext.getString(
                                    R.string.vod_msg_group_created_added, normalizedName, selectedSeries.name
                                )
                            }
                        )
                    }
                }
                is Result.Error -> {
                    _uiState.update {
                        it.copy(userMessage = appContext.getString(R.string.vod_msg_group_create_failed, normalizedName))
                    }
                }
                Result.Loading -> Unit
            }
        }
    }

    fun showCategoryOptions(categoryKey: VodCategoryKey) {
        val matchedCategory = vodCategoryForKey(categoryKey, _uiState.value.providerCategories, _uiState.value.categories)
            ?: if (categoryKey == VodBrowseDefaults.FAVORITES_CATEGORY) {
                Category(
                    id = VodBrowseDefaults.FAVORITES_SENTINEL_ID,
                    name = "★ " +appContext.getString(R.string.library_filter_option_favorites),
                    type = ContentType.SERIES,
                    isVirtual = true
                )
            } else {
                null
            }

        if (matchedCategory != null) {
            _uiState.update { it.copy(selectedCategoryForOptions = matchedCategory) }
        }
    }

    fun dismissCategoryOptions() {
        _uiState.update { it.copy(selectedCategoryForOptions = null) }
    }

    private fun resolveProviderCategoryId(categoryKey: VodCategoryKey?): Long? {
        val categoryId = categoryKey?.providerCategoryId ?: return null
        return _uiState.value.providerCategories
            .firstOrNull { it.id == categoryId && !it.isVirtual }
            ?.id
    }

    fun hideCategory(category: Category) {
        if (category.isVirtual) return
        viewModelScope.launch {
            val providerId = sectionProvider.first()?.id ?: return@launch
            preferencesRepository.setCategoryHidden(
                providerId = providerId,
                type = ContentType.SERIES,
                categoryId = category.id,
                hidden = true
            )
            if (_uiState.value.selectedCategory == VodCategoryKey.provider(category.id)) {
                selectCategory(null)
            } else {
                dismissCategoryOptions()
            }
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.vod_msg_category_hidden, category.oneLineLabel)) }
        }
    }

    fun toggleCategoryPinned(category: Category) {
        if (category.isVirtual) return
        val providerId = activeProviderId ?: return
        val shouldPin = category.id !in _uiState.value.pinnedCategoryIds
        viewModelScope.launch {
            preferencesRepository.setCategoryPinned(
                providerId = providerId,
                type = ContentType.SERIES,
                categoryId = category.id,
                pinned = shouldPin
            )
            dismissCategoryOptions()
            _uiState.update {
                it.copy(
                    userMessage = appContext.getString(
                        if (shouldPin) R.string.vod_msg_category_pinned else R.string.vod_msg_category_unpinned,
                        category.oneLineLabel
                    )
                )
            }
        }
    }

    fun requestRenameGroup(category: Category) {
        if (!category.isVirtual || category.id == VodBrowseDefaults.FAVORITES_SENTINEL_ID) return
        _uiState.update {
            it.copy(
                selectedCategoryForOptions = null,
                showRenameGroupDialog = true,
                groupToRename = category,
                renameGroupError = null
            )
        }
    }

    fun cancelRenameGroup() {
        _uiState.update {
            it.copy(
                showRenameGroupDialog = false,
                groupToRename = null,
                renameGroupError = null
            )
        }
    }

    fun confirmRenameGroup(name: String) {
        val category = _uiState.value.groupToRename ?: return
        val normalizedName = name.trim()
        val validationError = validateGroupName(normalizedName, currentGroupId = category.id)
        if (validationError != null) {
            _uiState.update { it.copy(renameGroupError = validationError) }
            return
        }

        viewModelScope.launch {
            if (favoriteRepository.renameGroup(-category.id, normalizedName) is Result.Error) {
                // The dialog stays open with the name, ready to try again.
                _uiState.update {
                    it.copy(renameGroupError = appContext.getString(R.string.vod_msg_group_rename_failed, category.name))
                }
                return@launch
            }
            _uiState.update {
                it.copy(
                    showRenameGroupDialog = false,
                    groupToRename = null,
                    renameGroupError = null,
                    userMessage = appContext.getString(R.string.vod_msg_group_renamed, normalizedName)
                )
            }
        }
    }

    fun requestDeleteGroup(category: Category) {
        if (!category.isVirtual || category.id == VodBrowseDefaults.FAVORITES_SENTINEL_ID) return
        _uiState.update {
            it.copy(
                selectedCategoryForOptions = null,
                showDeleteGroupDialog = true,
                groupToDelete = category
            )
        }
    }

    fun cancelDeleteGroup() {
        _uiState.update { it.copy(showDeleteGroupDialog = false, groupToDelete = null) }
    }

    fun confirmDeleteGroup() {
        val category = _uiState.value.groupToDelete ?: return
        viewModelScope.launch {
            val result = favoriteRepository.deleteGroup(-category.id)
            val message = if (result is Result.Error) {
                R.string.favorites_msg_group_delete_failed
            } else {
                R.string.vod_msg_group_deleted
            }
            _uiState.update {
                it.copy(
                    showDeleteGroupDialog = false,
                    groupToDelete = null,
                    userMessage = appContext.getString(message, category.name)
                )
            }
        }
    }

    fun onRemoveContinueWatching(history: PlaybackHistory) {
        viewModelScope.launch {
            val message = if (removeContinueWatchingItem(history) is Result.Error) {
                appContext.getString(R.string.continue_watching_remove_failed)
            } else {
                appContext.getString(R.string.continue_watching_removed, history.title)
            }
            _uiState.update { it.copy(userMessage = message) }
        }
    }

    fun onMarkContinueWatchingWatched(history: PlaybackHistory) {
        viewModelScope.launch {
            if (markAsWatched(history) is Result.Error) {
                _uiState.update {
                    it.copy(userMessage = appContext.getString(R.string.continue_watching_mark_watched_failed))
                }
            }
        }
    }

    fun userMessageShown() {
        _uiState.update { it.copy(userMessage = null) }
    }

    fun enterCategoryReorderMode(category: Category) {
        dismissCategoryOptions()
        viewModelScope.launch {
            if (_uiState.value.providerCategories.any { it.id == category.id }) {
                activeProviderId?.let { providerId ->
                    seriesRepository.requestCategoryHydration(
                        providerId,
                        category.id,
                        VodCategoryHydrationRequest.COMPLETE
                    )
                }
            }
            val seriesInView = loadReorderSeries(category)
            _uiState.update {
                it.copy(
                    isReorderMode = true,
                    reorderCategory = category,
                    filteredSeries = seriesInView
                )
            }
        }
    }

    fun exitCategoryReorderMode() {
        _uiState.update {
            it.copy(
                isReorderMode = false,
                reorderCategory = null,
                filteredSeries = emptyList()
            )
        }
    }

    fun moveItemUp(series: Series) {
        val reordered = moveVodItemUp(_uiState.value.filteredSeries, series)
        if (reordered !== _uiState.value.filteredSeries) {
            _uiState.update { it.copy(filteredSeries = reordered) }
        }
    }

    fun moveItemDown(series: Series) {
        val reordered = moveVodItemDown(_uiState.value.filteredSeries, series)
        if (reordered !== _uiState.value.filteredSeries) {
            _uiState.update { it.copy(filteredSeries = reordered) }
        }
    }

    fun saveReorder() {
        val state = _uiState.value
        val category = state.reorderCategory ?: return
        val currentList = state.filteredSeries

        exitCategoryReorderMode()

        viewModelScope.launch {
            try {
                saveVodReorder(
                    providerIds = activeProviderId?.let(::membersOf) ?: return@launch,
                    category = category,
                    currentItems = currentList,
                    contentType = ContentType.SERIES,
                    favoriteRepository = favoriteRepository,
                    itemId = Series::id
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun loadReorderSeries(category: Category): List<Series> {
        return loadVodReorderItems(
            providerIds = activeProviderId?.let(::membersOf) ?: return emptyList(),
            category = category,
            contentType = ContentType.SERIES,
            favoriteRepository = favoriteRepository,
            loadByIds = { ids ->
                // As in the Favorites row, titles of hidden categories stay out.
                val scopeId = activeProviderId ?: return@loadVodReorderItems emptyList()
                val hidden = preferencesRepository
                    .observeHiddenVodCategoryIds(scopeId, membersOf(scopeId), ContentType.SERIES).first()
                seriesRepository.getSeriesByIds(ids).first()
                    .filterNot { isInHiddenCategory(it.providerId, it.categoryId, hidden) }
            },
            itemId = Series::id
        )
    }

    private suspend fun buildPreviewCatalog(
        params: SeriesCatalogParams,
        providerPreviews: Map<Long?, List<Series>>
    ): SeriesCatalogSnapshot {
        val snapshot = buildVodPreviewCatalog(
            allFavorites = params.allFavorites,
            customCategories = params.customCategories,
            providerCategories = params.providerCategories,
            providerCategoryCounts = params.providerCategoryCounts,
            libraryCount = params.libraryCount,
            hiddenProviderCategoryIds = params.hiddenCategoryIds,
            loadItemsByIds = { ids -> seriesRepository.getSeriesByIds(ids).first() },
            providerPreviews = providerPreviews,
            itemIds = { series -> series.rawSeriesIdsForActions() },
            itemCategoryId = Series::categoryId,
            itemProviderId = Series::providerId,
            copyWithFavorite = { series, isFavorite -> series.copy(isFavorite = isFavorite) }
        )
        return SeriesCatalogSnapshot(
            grouped = snapshot.grouped,
            categoryKeys = snapshot.categoryKeys,
            categoryCounts = snapshot.categoryCounts,
            categoryLabels = snapshot.categoryLabels,
            libraryCount = snapshot.libraryCount,
            providerCategories = params.providerCategories,
            pinnedCategoryIds = params.pinnedCategoryIds
        )
    }

    private fun buildSearchCatalog(
        series: List<Series>,
        allFavorites: List<com.streamvault.domain.model.Favorite>,
        customCategories: List<Category>,
        providerCategories: List<Category>,
        hiddenCategoryIds: Set<Long>,
        pinnedCategoryIds: Set<Long>
    ): SeriesCatalogSnapshot {
        val snapshot = buildVodSearchCatalog(
            items = series,
            allFavorites = allFavorites,
            customCategories = customCategories,
            providerCategories = providerCategories,
            hiddenProviderCategoryIds = hiddenCategoryIds,
            itemIds = { series -> series.rawSeriesIdsForActions() },
            itemCategoryId = Series::categoryId,
            itemProviderId = Series::providerId,
            itemCategoryName = Series::categoryName,
            copyWithFavorite = { series, isFavorite -> series.copy(isFavorite = isFavorite) }
        )
        return SeriesCatalogSnapshot(
            grouped = snapshot.grouped,
            categoryKeys = snapshot.categoryKeys,
            categoryCounts = snapshot.categoryCounts,
            categoryLabels = snapshot.categoryLabels,
            libraryCount = snapshot.libraryCount,
            providerCategories = providerCategories,
            pinnedCategoryIds = pinnedCategoryIds
        )
    }

    private fun isLikelyProviderWideStalkerCategory(category: Category): Boolean {
        val name = category.name.trim().lowercase()
        return name == "*" ||
            name == "all" ||
            name == "all series" ||
            name == "all tv series" ||
            name == "all shows" ||
            name == "all categories"
    }

    private suspend fun loadSelectedCategoryItems(
        request: SelectedSeriesCategoryRequest
    ): SelectedSeriesCategorySnapshot {
        if (request.selectedCategory == null) {
            return SelectedSeriesCategorySnapshot()
        }
        val effectiveQuery = request.query.takeIf { SearchQueryRules.isSearchable(it, MIN_SEARCH_QUERY_LENGTH) }.orEmpty()

        val globalFavoriteIds = request.allFavorites
            .asSequence()
            .filter { it.groupId == null }
            .map { it.contentId }
            .toSet()

        val traktListId = VodBrowseDefaults.traktListId(request.selectedCategory)
        val (selectedItems, totalCount, hasMoreRemote) = if (traktListId != null) {
            loadTraktListSeries(request, traktListId, effectiveQuery)
        } else when (request.selectedCategory) {
            VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY -> {
                val account = request.traktAccountState
                val watchlist = request.traktWatchlistState
                if (!account.connected || account.username == null ||
                    account.username != watchlist.accountUsername || !watchlist.loaded
                ) {
                    Triple(emptyList<Series>(), 0, false)
                } else {
                    val watchlistTmdbIds = watchlist.items.asSequence()
                        .filter { it.type == TraktWatchlistType.SHOW }
                        .map { it.tmdbId }
                        .toList()
                    val catalogItems = seriesRepository.getSeriesByTmdbIds(request.providerId, watchlistTmdbIds)
                        .filterNot { series -> isInHiddenCategory(series.providerId, series.categoryId, request.hiddenCategoryIds) }
                    val watchlistSeries = orderedWatchlistItems(
                        watchlistItems = watchlist.items,
                        type = TraktWatchlistType.SHOW,
                        catalogItems = catalogItems,
                        tmdbIdOf = Series::tmdbId,
                        idOf = Series::id,
                        limit = Int.MAX_VALUE
                    )
                    val filteredItems = applyLocalBrowseToSeries(
                        watchlistSeries,
                        request.history,
                        request.filterType,
                        request.sortBy,
                        effectiveQuery
                    )
                    Triple(filteredItems.take(request.loadLimit), filteredItems.size, false)
                }
            }
            VodBrowseDefaults.TRAKT_TRENDING_SERIES_CATEGORY,
            VodBrowseDefaults.TRAKT_POPULAR_SERIES_CATEGORY -> {
                val discoveryCategory = requireNotNull(VodBrowseDefaults.traktDiscoveryCategory(request.selectedCategory))
                val discoveryItems = orderedTraktDiscoveryItems(
                    tmdbIds = request.traktDiscoveryState.items(discoveryCategory),
                    loadByTmdbIds = { ids -> seriesRepository.getSeriesByTmdbIds(request.providerId, ids) },
                    tmdbIdOf = Series::tmdbId,
                    idOf = Series::id,
                )
                val filteredCatalogItems = discoveryItems
                    .filterNot { series -> isInHiddenCategory(series.providerId, series.categoryId, request.hiddenCategoryIds) }
                val filteredItems = applyLocalBrowseToSeries(
                    filteredCatalogItems,
                    request.history,
                    request.filterType,
                    request.sortBy,
                    effectiveQuery
                )
                Triple(filteredItems.take(request.loadLimit), filteredItems.size, false)
            }
            VodBrowseDefaults.FULL_LIBRARY_CATEGORY -> {
                val result = seriesRepository
                    .browseSeries(
                        LibraryBrowseQuery(
                            providerId = request.providerId,
                            sortBy = request.sortBy,
                            filterBy = LibraryFilterBy(type = request.filterType),
                            searchQuery = effectiveQuery,
                            limit = request.loadLimit,
                            offset = 0
                        )
                    )
                    .first()
                Triple(
                    result.items.filterNot { item -> isInHiddenCategory(item.providerId, item.categoryId, request.hiddenCategoryIds) },
                    result.totalCount,
                    result.hasMoreRemote
                )
            }
            VodBrowseDefaults.FAVORITES_CATEGORY -> {
                val ids = request.allFavorites
                    .asSequence()
                    .filter { it.groupId == null }
                    .sortedBy { it.position }
                    .map { it.contentId }
                    .toList()
                val fetchIds = if (effectiveQuery.isBlank() && request.filterType == LibraryFilterType.ALL && request.sortBy == LibrarySortBy.LIBRARY) {
                    ids.take(request.loadLimit + FAVORITE_ID_FETCH_BUFFER)
                } else {
                    ids
                }
                val items = if (ids.isEmpty()) {
                    emptyList()
                } else {
                    seriesRepository.getSeriesByIds(fetchIds).first()
                        .filterNot { item -> isInHiddenCategory(item.providerId, item.categoryId, request.hiddenCategoryIds) }
                        .orderByIds(fetchIds)
                }
                val filteredItems = applyLocalBrowseToSeries(
                    items,
                    request.history,
                    request.filterType,
                    request.sortBy,
                    effectiveQuery
                )
                Triple(
                    filteredItems.take(request.loadLimit),
                    if (fetchIds.size == ids.size) filteredItems.size else ids.size,
                    false
                )
            }
            else -> {
                val customCategory = request.customCategories.firstOrNull { category ->
                    category.id != VodBrowseDefaults.FAVORITES_SENTINEL_ID &&
                        VodCategoryKey.custom(category) == request.selectedCategory
                }
                if (customCategory != null) {
                    val ids = request.allFavorites
                        .asSequence()
                        .filter { matchesVodGroupMembership(it.groupId, customCategory.id) }
                        .sortedBy { it.position }
                        .map { it.contentId }
                        .toList()
                    val fetchIds = if (effectiveQuery.isBlank() && request.filterType == LibraryFilterType.ALL && request.sortBy == LibrarySortBy.LIBRARY) {
                        ids.take(request.loadLimit + FAVORITE_ID_FETCH_BUFFER)
                    } else {
                        ids
                    }
                    val items = if (ids.isEmpty()) {
                        emptyList()
                    } else {
                        seriesRepository.getSeriesByIds(fetchIds).first()
                            .filterNot { item -> isInHiddenCategory(item.providerId, item.categoryId, request.hiddenCategoryIds) }
                            .orderByIds(fetchIds)
                    }
                    val filteredItems = applyLocalBrowseToSeries(
                        items,
                        request.history,
                        request.filterType,
                        request.sortBy,
                        effectiveQuery
                    )
                    Triple(
                        filteredItems.take(request.loadLimit),
                        if (fetchIds.size == ids.size) filteredItems.size else ids.size,
                        false
                    )
                } else {
                    val providerCategory = request.selectedCategory.providerCategoryId?.let { categoryId ->
                        request.providerCategories.firstOrNull { it.id == categoryId }
                    }
                    if (providerCategory != null) {
                        val result = seriesRepository
                            .browseSeries(
                                LibraryBrowseQuery(
                                    providerId = request.providerId,
                                    categoryId = providerCategory.id,
                                    sortBy = request.sortBy,
                                    filterBy = LibraryFilterBy(type = request.filterType),
                                    searchQuery = effectiveQuery,
                                    limit = request.loadLimit,
                                    offset = 0
                                )
                            )
                            .first()
                        Triple(result.items, result.totalCount, result.hasMoreRemote)
                    } else {
                        Triple(emptyList<Series>(), 0, false)
                    }
                }
            }
        }

        val enrichedItems = selectedItems.markSeriesFavorites(globalFavoriteIds)
        return SelectedSeriesCategorySnapshot(
            items = enrichedItems,
            loadedCount = enrichedItems.size,
            totalCount = totalCount,
            canLoadMore = totalCount > enrichedItems.size || hasMoreRemote,
            isLoading = request.selectedCategory == VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY &&
                request.traktWatchlistState.isRefreshing ||
                (traktListId != null && traktListId in request.traktListsState.loadingItems) ||
                VodBrowseDefaults.traktDiscoveryCategory(request.selectedCategory)?.let {
                    it in request.traktDiscoveryState.refreshing
                } == true
        )
    }

    private suspend fun loadTraktListSeries(
        request: SelectedSeriesCategoryRequest,
        listId: Long,
        effectiveQuery: String
    ): Triple<List<Series>, Int, Boolean> {
        val lists = request.traktListsState
        if (!traktCustomListsBelongToAccount(request.traktAccountState, lists) ||
            lists.list(listId) == null || !lists.itemsLoaded(listId)
        ) {
            return Triple(emptyList(), 0, false)
        }
        val tmdbIds = traktListTmdbIds(lists.itemsByList[listId].orEmpty(), TraktListMedia.SERIES)
        if (tmdbIds.isEmpty()) return Triple(emptyList(), 0, false)
        val catalogItems = seriesRepository.getSeriesByTmdbIds(request.providerId, tmdbIds)
            .filterNot { series -> isInHiddenCategory(series.providerId, series.categoryId, request.hiddenCategoryIds) }
        val listSeries = orderedDiscoveryItems(
            tmdbIds = tmdbIds,
            catalogItems = catalogItems,
            tmdbIdOf = Series::tmdbId,
            idOf = Series::id,
            limit = Int.MAX_VALUE
        )
        val filteredItems = applyLocalBrowseToSeries(
            listSeries,
            request.history,
            request.filterType,
            request.sortBy,
            effectiveQuery
        )
        return Triple(filteredItems.take(request.loadLimit), filteredItems.size, false)
    }

    private fun validateGroupName(name: String, currentGroupId: Long? = null): String? {
        if (name.isBlank()) return appContext.getString(R.string.vod_group_name_required)
        if (name.equals("favorites", ignoreCase = true) ||
            name.equals(appContext.getString(R.string.library_filter_option_favorites), ignoreCase = true)
        ) {
            return appContext.getString(R.string.vod_group_name_reserved)
        }

        val state = _uiState.value
        // Another provider's group of the same name cannot take the title in the dialog, so it does not block one.
        val foreignGroupIds = state.dialogForeignGroupIds.takeIf { state.selectedSeriesForDialog != null }.orEmpty()
        val duplicate = state.categories.any { category ->
            category.id != currentGroupId && category.id !in foreignGroupIds &&
                category.name.equals(name, ignoreCase = true)
        }
        return if (duplicate) appContext.getString(R.string.vod_group_series_exists) else null
    }

    private fun List<Series>.orderByIds(ids: List<Long>): List<Series> {
        val seriesMap = associateBy { it.id }
        return ids.mapNotNull { seriesMap[it] }
    }

    private fun List<Series>.markSeriesFavorites(globalFavoriteIds: Set<Long>): List<Series> = map { series ->
        series.copy(isFavorite = series.rawSeriesIdsForActions().any { rawSeriesId -> rawSeriesId in globalFavoriteIds })
    }

    private fun Series.selectedRawSeriesId(): Long = selectedVariantId ?: id

    private fun Series.rawSeriesIdsForActions(): List<Long> =
        variants.map { it.rawSeriesId }.ifEmpty { listOf(selectedRawSeriesId()) }

    private suspend fun applyLocalBrowseToSeries(
        items: List<Series>,
        history: List<PlaybackHistory>,
        filterType: LibraryFilterType,
        sortBy: LibrarySortBy,
        query: String
    ): List<Series> {
        // The same rules as the database filters. Asked only when needed, in grouped queries.
        val watchState = if (filterType == LibraryFilterType.IN_PROGRESS || filterType == LibraryFilterType.UNWATCHED) {
            playbackHistoryRepository.getSeriesWatchState(items.flatMap { it.rawSeriesIdsForActions() })
        } else {
            SeriesWatchState()
        }
        // Movie ids are a separate set of numbers and must not count here.
        val lastWatchedAtById = history
            .filter { it.contentType == ContentType.SERIES || it.contentType == ContentType.SERIES_EPISODE }
            .groupBy { it.seriesId ?: it.contentId }
            .mapValues { (_, entries) -> entries.maxOf { it.lastWatchedAt } }
        val normalizedQuery = SearchTextNormalizer.normalize(query.trim())
        val searched = if (normalizedQuery.isBlank()) {
            items
        } else {
            items.filter { series ->
                SearchTextNormalizer.normalize(series.name).contains(normalizedQuery) ||
                    (series.plot?.let { SearchTextNormalizer.normalize(it).contains(normalizedQuery) } == true) ||
                    (series.genre?.let { SearchTextNormalizer.normalize(it).contains(normalizedQuery) } == true)
            }
        }
        val filtered = when (filterType) {
            LibraryFilterType.ALL -> searched
            LibraryFilterType.FAVORITES -> searched.filter { it.isFavorite }
            LibraryFilterType.IN_PROGRESS -> searched.filter { series ->
                series.rawSeriesIdsForActions().any { it in watchState.inProgressIds }
            }
            LibraryFilterType.UNWATCHED -> searched.filter { series ->
                series.rawSeriesIdsForActions().any { it !in watchState.fullyWatchedIds }
            }
            LibraryFilterType.RECENTLY_UPDATED -> searched.filter { seriesUpdatedScore(it) > 0L }
            LibraryFilterType.TOP_RATED -> searched.filter { it.rating > 0f }
        }
        return when (sortBy) {
            LibrarySortBy.LIBRARY -> filtered
            LibrarySortBy.TITLE -> filtered.sortedByVodTitle { it.name }
            LibrarySortBy.RELEASE -> filtered.sortedWith(releaseOrder(Series::releaseDate, { null }, Series::lastModified))
            LibrarySortBy.UPDATED -> filtered.sortedByDescending(::seriesUpdatedScore)
            LibrarySortBy.RATING -> filtered.sortedByDescending { it.rating }
            LibrarySortBy.WATCH_COUNT -> filtered.sortedWith(
                compareByDescending<Series> { series -> lastWatchedAtById[series.id] ?: 0L }
                    .thenBy { it.name }
                    .thenBy { it.id }
            )
        }
    }

    private fun seriesUpdatedScore(series: Series): Long =
        series.lastModified.takeIf { it > 0L } ?: 0L
}

private data class SeriesCatalogParams(
    val providerId: Long,
    val allFavorites: List<com.streamvault.domain.model.Favorite>,
    val customCategories: List<Category>,
    val providerCategories: List<Category>,
    val providerCategoryCounts: Map<Long, Int>,
    val libraryCount: Int,
    val hiddenCategoryIds: Set<Long>,
    val pinnedCategoryIds: Set<Long> = emptySet(),
    val categorySortMode: CategorySortMode,
    val query: String,
    /** Not read: a change makes the params differ, so the counts of an open search load again from the finished index. */
    val searchIndexReady: Boolean = false
) {
    fun withCounts(counts: SeriesCatalogCounts): SeriesCatalogParams = copy(
        providerCategoryCounts = counts.providerCategoryCounts,
        libraryCount = counts.libraryCount
    )
}

private data class SeriesCatalogCounts(
    val providerCategoryCounts: Map<Long, Int> = emptyMap(),
    val libraryCount: Int = 0
)

private data class SeriesCatalogDependencies(
    val allFavorites: List<com.streamvault.domain.model.Favorite>,
    val customCategories: List<Category>,
    val providerCategories: List<Category>,
    val providerCategoryCounts: Map<Long, Int>,
    val libraryCount: Int,
    val hiddenCategoryIds: Set<Long>,
    val pinnedCategoryIds: Set<Long> = emptySet(),
    val categorySortMode: CategorySortMode
)

private data class SeriesCatalogSnapshot(
    val grouped: Map<VodCategoryKey, List<Series>>,
    val categoryKeys: List<VodCategoryKey>,
    val categoryCounts: Map<VodCategoryKey, Int>,
    val categoryLabels: Map<VodCategoryKey, String>,
    val libraryCount: Int,
    val providerCategories: List<Category>,
    val pinnedCategoryIds: Set<Long> = emptySet()
)

private data class SeriesLibraryLensDependencies(
    val providerId: Long,
    val allFavorites: List<com.streamvault.domain.model.Favorite>,
    val history: List<PlaybackHistory>,
    val topRated: List<Series>,
    val fresh: List<Series>,
    val hiddenCategoryIds: Set<Long>
)

private data class SeriesCategorySelectionDependencies(
    val gridRevision: Int = 0,
    val allFavorites: List<com.streamvault.domain.model.Favorite>,
    val history: List<PlaybackHistory>,
    val customCategories: List<Category>,
    val providerCategories: List<Category>,
    val providerCategoryCounts: Map<Long, Int>,
    val hiddenCategoryIds: Set<Long>,
    val traktAccountState: TraktAccountState = TraktAccountState(),
    val traktWatchlistState: TraktWatchlistState = TraktWatchlistState(),
    val traktListsState: TraktCustomListsState = TraktCustomListsState(),
    val searchIndexReady: Boolean = false,
    val traktDiscoveryState: TraktDiscoveryState = TraktDiscoveryState()
)

private data class SelectedSeriesCategoryRequest(
    val providerId: Long,
    val gridRevision: Int,
    val selectedCategory: VodCategoryKey?,
    val selectedProviderCategoryItemCount: Int,
    val loadLimit: Int,
    val query: String,
    /** Not read: a change makes the request differ, so an open search loads again from the finished index. */
    val searchIndexReady: Boolean,
    val filterType: LibraryFilterType,
    val sortBy: LibrarySortBy,
    val allFavorites: List<com.streamvault.domain.model.Favorite>,
    val history: List<PlaybackHistory>,
    val customCategories: List<Category>,
    val providerCategories: List<Category>,
    val hiddenCategoryIds: Set<Long>,
    val traktAccountState: TraktAccountState,
    val traktWatchlistState: TraktWatchlistState,
    val traktListsState: TraktCustomListsState,
    val traktDiscoveryState: TraktDiscoveryState
)

private data class SelectedSeriesBrowseSelection(
    val selectedCategory: VodCategoryKey?,
    val loadLimit: Int,
    val query: String,
    val filterType: LibraryFilterType,
    val sortBy: LibrarySortBy
)

private data class SelectedSeriesCategorySnapshot(
    val items: List<Series> = emptyList(),
    val loadedCount: Int = 0,
    val totalCount: Int = 0,
    val canLoadMore: Boolean = false,
    val isLoading: Boolean = false
)

data class SeriesUiState(
    /** Preview shelves keyed by category identity, never by display name. */
    val seriesByCategory: Map<VodCategoryKey, List<Series>> = emptyMap(),
    val categoryKeys: List<VodCategoryKey> = emptyList(),
    val categoryCounts: Map<VodCategoryKey, Int> = emptyMap(),
    /** Display names for the keys in the current snapshot (provider/group names). */
    val categoryLabels: Map<VodCategoryKey, String> = emptyMap(),
    val libraryCount: Int = 0,
    val traktWatchlistConnected: Boolean = false,
    val traktWatchlistCount: Int = 0,
    /** The connected account's custom lists, offered next to the watchlist; empty when disconnected. */
    val traktListCategories: List<TraktListCategory> = emptyList(),
    val traktTrendingCount: Int = 0,
    val traktPopularCount: Int = 0,
    val traktTrendingFailed: Boolean = false,
    val traktPopularFailed: Boolean = false,
    val showTraktTrendingMovies: Boolean = false,
    val showTraktPopularMovies: Boolean = false,
    val showTraktTrendingSeries: Boolean = false,
    val showTraktPopularSeries: Boolean = false,
    val favoriteCategoryKey: VodCategoryKey = VodBrowseDefaults.FAVORITES_CATEGORY,
    val fullLibraryCategoryKey: VodCategoryKey = VodBrowseDefaults.FULL_LIBRARY_CATEGORY,
    val libraryLensRows: Map<SeriesLibraryLens, List<Series>> = emptyMap(),
    val selectedCategory: VodCategoryKey? = null,
    val selectedCategoryItems: List<Series> = emptyList(),
    val selectedCategoryLoadedCount: Int = 0,
    val selectedCategoryTotalCount: Int = 0,
    val canLoadMoreSelectedCategory: Boolean = false,
    val isLoadingSelectedCategory: Boolean = false,
    val isLoadingMoreSelectedCategory: Boolean = false,
    val selectedCategoryRawPageSize: Int = 0,
    val searchQuery: String = "",
    val selectedLibraryFilterType: LibraryFilterType = LibraryFilterType.ALL,
    val selectedLibrarySortBy: LibrarySortBy = LibrarySortBy.LIBRARY,
    val featured: com.streamvault.feature.catalog.presentation.vod.VodFeaturedSelection? = null,
    val vodViewMode: VodViewMode = VodViewMode.MODERN,
    val vodInfiniteScroll: Boolean = true,
    val continueWatching: List<PlaybackHistory> = emptyList(),
    val hasProviders: Boolean = false,
    val hasActiveProvider: Boolean = false,
    val isM3uProvider: Boolean = false,
    val isLoading: Boolean = true,
    val isLoadingPreviewRows: Boolean = false,
    val hasMorePreviewRows: Boolean = false,
    val parentalControlLevel: Int = 0,
    val unlockedCategoryIds: Set<Long> = emptySet(),
    val showDialog: Boolean = false,
    val selectedSeriesForDialog: Series? = null,
    val categories: List<Category> = emptyList(),
    val providerCategories: List<Category> = emptyList(),
    val pinnedCategoryIds: Set<Long> = emptySet(),
    val dialogGroupMemberships: List<Long> = emptyList(),
    /** Groups of other providers than the dialog title's; they are not offered. */
    val dialogForeignGroupIds: Set<Long> = emptySet(),
    val userMessage: String? = null,
    val selectedCategoryForOptions: Category? = null,
    val showRenameGroupDialog: Boolean = false,
    val groupToRename: Category? = null,
    val renameGroupError: String? = null,
    val showDeleteGroupDialog: Boolean = false,
    val groupToDelete: Category? = null,
    val isReorderMode: Boolean = false,
    val reorderCategory: Category? = null,
    val filteredSeries: List<Series> = emptyList(),
    val errorMessage: String? = null,
    val librarySync: VodLibrarySync = VodLibrarySync.NEEDS_REFRESH
) {
    /** Name shown for [key]; null for reserved keys, which the UI localizes. */
    fun categoryLabel(key: VodCategoryKey): String? =
        VodBrowseDefaults.traktListId(key)?.let { id -> traktListCategories.firstOrNull { it.id == id }?.name }
            ?: vodCategoryLabel(key, categoryLabels, providerCategories, categories)
}

