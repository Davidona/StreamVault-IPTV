@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.streamvault.feature.catalog.presentation.search

import com.streamvault.core.ui.components.dialogs.dialogPanel
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.ActiveRowTarget
import com.streamvault.core.ui.design.enterOnActiveItem
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.streamvault.core.ui.components.dialogs.rememberDialogOpenGestureBlocker
import com.streamvault.core.ui.design.focusRingButtonBorder
import com.streamvault.core.ui.design.secondaryButtonColors
import com.streamvault.core.ui.interaction.TvMaterialButton
import com.streamvault.feature.catalog.presentation.components.LocalWatchedTitles
import com.streamvault.feature.catalog.presentation.components.watchedActionIcon
import com.streamvault.feature.catalog.presentation.components.DetailCloseButton

import androidx.compose.foundation.layout.FlowRow

import com.streamvault.core.ui.layout.isPortraitLayout
import com.streamvault.core.ui.layout.currentAppLayout

import android.widget.Toast
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.design.selectableSurfaceColors
import androidx.annotation.StringRes
import com.streamvault.core.ui.interaction.TvClickableSurface

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusOverflowPadding
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.streamvault.core.ui.design.LocalAppSpacing
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.tv.material3.*
import com.streamvault.domain.util.SearchQueryRules
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.parentalPinRejectedMessage
import com.streamvault.feature.catalog.presentation.components.CategoryRow
import com.streamvault.core.ui.components.SearchInput
import com.streamvault.core.ui.components.streamcheck.StreamCheckBadge
import com.streamvault.core.ui.components.streamcheck.StreamCheckBar
import com.streamvault.core.ui.components.streamcheck.StreamCheckSession
import com.streamvault.domain.streamcheck.ChannelCheckKey
import com.streamvault.domain.streamcheck.ChannelCheckState
import com.streamvault.domain.streamcheck.ChannelStreamChecker
import com.streamvault.feature.catalog.presentation.components.ChannelCard
import com.streamvault.feature.catalog.presentation.components.CatalogChannelProgressTicker
import com.streamvault.feature.catalog.presentation.components.LiveChannelRowSurface
import com.streamvault.feature.catalog.presentation.components.MovieCard
import com.streamvault.feature.catalog.presentation.components.SearchIndexNotice
import com.streamvault.feature.catalog.presentation.components.shownWhile
import com.streamvault.feature.catalog.presentation.components.SeriesCard
import com.streamvault.core.ui.components.TvEmptyState
import com.streamvault.feature.catalog.api.CatalogNavigationChrome
import com.streamvault.feature.catalog.api.CatalogScaffoldContent
import com.streamvault.feature.catalog.api.CatalogMessage
import com.streamvault.feature.catalog.api.CatalogUiEvent
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.design.rememberBrowseFadeBackdrop
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.feature.catalog.presentation.catalogMessageText
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.design.browse.*
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.CatalogCompleteness
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.SearchHistoryScope
import com.streamvault.domain.model.Series
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.contentPolicy
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.GuideSearchRepository
import com.streamvault.domain.repository.GuideSearchResult
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.SearchIndexProgress
import com.streamvault.domain.repository.SearchIndexStatus
import com.streamvault.domain.usecase.SearchContent
import com.streamvault.domain.usecase.SearchContentResult
import com.streamvault.domain.usecase.SearchContentScope
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.trakt.TraktFavorites
import com.streamvault.domain.trakt.TraktFavoriteType
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import com.streamvault.core.navigation.AppDestination
import com.streamvault.feature.catalog.presentation.vod.pushTraktFavorite
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import com.streamvault.domain.model.isHiddenInCombined
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel @Inject constructor(
    private val providerRepository: ProviderRepository,
    private val searchContent: SearchContent,
    private val preferencesRepository: com.streamvault.data.preferences.PreferencesRepository,
    private val parentalControlManager: ParentalControlManager,
    private val favoriteRepository: FavoriteRepository,
    private val categoryRepository: CategoryRepository,
    private val recordingManager: RecordingManager,
    private val traktFavorites: TraktFavorites,
    private val epgRepository: EpgRepository,
    private val combinedM3uRepository: CombinedM3uRepository,
    private val guideSearchRepository: GuideSearchRepository,
    private val streamChecker: ChannelStreamChecker,
    searchIndexStatus: SearchIndexStatus,
) : ViewModel() {
    private companion object {
        const val MAX_RECENT_QUERIES = 6

        // Every scope a search can have been saved under. New searches save to ALL; the others hold what older
        // per-tab versions of the screen saved. EPG is the guide's own search history and stays separate.
        val RECENT_SEARCH_SCOPES = listOf(
            SearchHistoryScope.ALL,
            SearchHistoryScope.LIVE,
            SearchHistoryScope.MOVIE,
            SearchHistoryScope.SERIES
        )
    }

    // Last search parameters, to tell a new search from the same search re-run with a different result limit.
    private var lastSearchParams: SearchFilterParams? = null
    // The results of that search as listed, so that later answers to it do not move them.
    private var listedResults: MergedSearchResults? = null

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _selectedTab = MutableStateFlow(SearchTab.ALL)
    val selectedTab: StateFlow<SearchTab> = _selectedTab.asStateFlow()

    // Each scope keeps its own sort and filters. They survive new queries and tab switches, not leaving the screen.
    private val _refinementsByTab = MutableStateFlow<Map<SearchTab, SearchRefinements>>(emptyMap())
    val refinements: StateFlow<SearchRefinements> = combine(_selectedTab, _refinementsByTab) { tab, byTab ->
        byTab[tab] ?: SearchRefinements()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SearchRefinements())

    private val savedGuideOptions: Flow<SearchGuideOptions> = combine(
        preferencesRepository.searchIncludeGuide,
        preferencesRepository.searchGuideUpcoming,
        ::SearchGuideOptions
    )

    /** Whether and how the search also uses the TV guide. Remembered between visits. */
    val guideOptions: StateFlow<SearchGuideOptions> = savedGuideOptions
        .stateIn(viewModelScope, SharingStarted.Eagerly, SearchGuideOptions())

    private val _parentalControlLevel = MutableStateFlow(0)
    private val _activeProviderId = MutableStateFlow<Long?>(null)

    private val _recordingChannelIds = MutableStateFlow<Set<Long>>(emptySet())
    val recordingChannelIds: StateFlow<Set<Long>> = _recordingChannelIds.asStateFlow()

    private val _scheduledChannelIds = MutableStateFlow<Set<Long>>(emptySet())
    val scheduledChannelIds: StateFlow<Set<Long>> = _scheduledChannelIds.asStateFlow()

    private val _uiEvents = MutableSharedFlow<CatalogUiEvent>()
    val uiEvents: SharedFlow<CatalogUiEvent> = _uiEvents.asSharedFlow()

    private val activeProvider = providerRepository.getActiveProvider()
        .onEach { provider -> _activeProviderId.value = provider?.id }

    // The profile behind the active live source, or null when the source is a single provider.
    private val activeCombinedProfile: Flow<CombinedM3uProfile?> = combinedM3uRepository.getActiveLiveSource()
        .flatMapLatest { source ->
            if (source is ActiveLiveSource.CombinedM3uSource) {
                combinedM3uRepository.getProfiles()
                    .map { profiles -> profiles.firstOrNull { it.id == source.profileId } }
            } else {
                flowOf(null)
            }
        }

    // Which providers each section searches, plus each of those providers' own visibility and unlock state.
    private val searchSources: Flow<SearchSources> = combine(activeProvider, activeCombinedProfile) { provider, profile ->
        planSearchSources(provider, profile)
    }.distinctUntilChanged().flatMapLatest { plan ->
        val visibilityFlows = plan.providerIds.map(::observeVisibility)
        val providerSources = if (visibilityFlows.isEmpty()) {
            flowOf(SearchSources(plan, emptyMap()))
        } else {
            combine(visibilityFlows) { all -> SearchSources(plan, all.associateBy { it.providerId }) }
        }
        combine(
            providerSources,
            plan.movieScopeId?.let { preferencesRepository.getHiddenCategoryIds(it, ContentType.MOVIE) } ?: flowOf(emptySet()),
            plan.seriesScopeId?.let { preferencesRepository.getHiddenCategoryIds(it, ContentType.SERIES) } ?: flowOf(emptySet())
        ) { sources, hiddenMovies, hiddenSeries ->
            sources.copy(scopeHiddenMovieCategoryIds = hiddenMovies, scopeHiddenSeriesCategoryIds = hiddenSeries)
        }
    }

    private fun observeVisibility(providerId: Long): Flow<ProviderVisibility> = combine(
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.MOVIE),
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.SERIES),
        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.LIVE),
        preferencesRepository.getHiddenChannelIds(providerId),
        parentalControlManager.unlockedCategoriesForProvider(providerId)
    ) { movieIds, seriesIds, liveIds, channelIds, unlockedIds ->
        ProviderVisibility(providerId, movieIds, seriesIds, liveIds, channelIds, unlockedIds)
    }

    val channelChecks = streamChecker.states
    val channelCheckProgress = streamChecker.progress
    val channelCheckRanking = streamChecker.ranking

    fun checkChannels(channels: List<Channel>) = streamChecker.start(viewModelScope, channels)

    fun stopChannelCheck() = streamChecker.stop()

    init {
        streamChecker.dropStaleResults()
        viewModelScope.launch {
            preferencesRepository.parentalControlLevel.collect { level ->
                _parentalControlLevel.value = level
            }
        }
        viewModelScope.launch {
            recordingManager.observeRecordingItems().collect { items ->
                _recordingChannelIds.value = items
                    .filter { it.status == RecordingStatus.RECORDING }
                    .map { it.channelId }.toSet()
                _scheduledChannelIds.value = items
                    .filter { it.status == RecordingStatus.SCHEDULED }
                    .map { it.channelId }.toSet()
            }
        }
    }

    // One history for the whole screen: the tabs filter one search, so new searches are saved once, but the list
    // also shows what was saved under the per-tab scopes before.
    val recentQueries: StateFlow<List<String>> = _activeProviderId.flatMapLatest { providerId ->
        preferencesRepository.getRecentSearchQueriesInScopes(
            scopes = RECENT_SEARCH_SCOPES,
            providerId = providerId,
            limit = MAX_RECENT_QUERIES
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Sort and filters only see what the search returned, so while any is on the search looks deeper than the
    // default per-section cap; the refined lists are cut back to the cap afterwards.
    private val refinementsActive: Flow<Boolean> = _refinementsByTab
        .map { byTab -> byTab.values.any { it.sort != SearchSort.RELEVANCE || it.filters.isActive } }
        .distinctUntilChanged()

    @OptIn(FlowPreview::class)
    private val searchFilterParams = combine(
        searchSources,
        _query.debounce(300),
        _parentalControlLevel,
        refinementsActive,
        savedGuideOptions
    ) { sources, query, level, refined, guide ->
        SearchFilterParams(
            resultLimit = if (refined) REFINED_SEARCH_RESULT_LIMIT else MAX_SEARCH_RESULTS_PER_SECTION,
            sources = sources,
            query = query,
            level = level,
            guide = guide
        )
    }

    // Always searches every section: the tabs and their counts are views of one result, so switching tab neither
    // searches again nor flashes the loading state.
    private val searchResults: StateFlow<SearchUiState> = searchFilterParams
        .distinctUntilChanged().flatMapLatest { params ->
        val plan = params.sources.plan
        val level = params.level
        val unlockedIds = params.sources.unlockedCategoryIds
        val unlockedByProvider = params.sources.unlockedByProvider
        // Same search with a deeper limit or other guide options, or run again because the user came back to the
        // screen: keep showing the current results instead of a loading flash, which would also lose their place.
        val previous = lastSearchParams
        // Unlocking a category, to open a title in it, updates the results where they are.
        val sameQuery = previous != null &&
            previous.copy(resultLimit = params.resultLimit, guide = params.guide).withoutUnlocks() ==
            params.withoutUnlocks()
        // The guide's channels are on screen already: do not take them away until its new answer is complete.
        val awaitGuide = sameQuery && previous?.guide?.enabled == true && params.guide.enabled
        lastSearchParams = params
        if (!sameQuery) listedResults = null

        val trimmedQueryLength = params.query.trim().length
        val hasSearchSource = plan.providerIds.isNotEmpty()
        val hiddenTabs = plan.emptyTabs()
        if (!hasSearchSource || !SearchQueryRules.isSearchable(params.query)) {
            flowOf(
                SearchUiState(
                    parentalControlLevel = level,
                    hasActiveProvider = hasSearchSource,
                    queryLength = trimmedQueryLength,
                    unlockedCategoryIds = unlockedIds,
                    unlockedCategoryIdsByProvider = unlockedByProvider,
                    hiddenTabs = hiddenTabs
                )
            )
        } else {
            combine(plan.providerIds.map { providerId -> searchProvider(providerId, params) }) { outcomes ->
                mergeSearchOutcomes(plan, outcomes.toList(), params.resultLimit)
            }.filterNot { merged ->
                // Do not take away what a provider's server found while it is being asked again.
                (awaitGuide && merged.guidePending) || (sameQuery && merged.stillSearching)
            }.map { found ->
                val merged = found.keepingOrderOf(listedResults)
                listedResults = merged
                SearchUiState(
                    channels = merged.channels,
                    movies = merged.movies,
                    series = merged.series,
                    onNowPrograms = merged.onNowPrograms,
                    laterPrograms = merged.laterPrograms,
                    channelIdsByName = merged.channelIdsByName,
                    guideSearched = params.guide.enabled && plan.liveProviderIds.isNotEmpty(),
                    offersLaterProgrammes = params.guide.enabled && !params.guide.includeUpcoming &&
                        plan.liveProviderIds.isNotEmpty() && !merged.guidePending && merged.onNowPrograms.isEmpty(),
                    // "No matches" would be premature while the guide is still being searched.
                    isLoading = merged.isEmpty && (merged.guidePending || merged.stillSearching),
                    guidePending = merged.guidePending,
                    stillSearching = merged.stillSearching,
                    hasSearched = true,
                    hasSearchError = merged.searchFailed,
                    catalogCompleteness = merged.catalogCompleteness,
                    parentalControlLevel = level,
                    hasActiveProvider = true,
                    queryLength = trimmedQueryLength,
                    isQuerySearchable = true,
                    unlockedCategoryIds = unlockedIds,
                    unlockedCategoryIdsByProvider = unlockedByProvider,
                    hiddenTabs = hiddenTabs,
                    providerNames = plan.providerNames,
                    channelsSpanProviders = merged.channels.spansProviders { it.providerId },
                    moviesSpanProviders = merged.movies.spansProviders { it.providerId },
                    seriesSpanProviders = merged.series.spansProviders { it.providerId }
                )
            }.onStart {
                if (sameQuery) return@onStart
                emit(
                    SearchUiState(
                        isLoading = true,
                        hasSearched = true,
                        parentalControlLevel = level,
                        hasActiveProvider = true,
                        queryLength = trimmedQueryLength,
                        isQuerySearchable = true,
                        unlockedCategoryIds = unlockedIds,
                        unlockedCategoryIdsByProvider = unlockedByProvider,
                    hiddenTabs = hiddenTabs
                    )
                )
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SearchUiState())

    /**
     * One provider's share of a search: its own results, filtered by its own hidden categories and channels,
     * parental unlocks and adult setting, with its own category names and programmes on air.
     */
    private fun searchProvider(providerId: Long, params: SearchFilterParams): Flow<ProviderSearchOutcome> {
        val plan = params.sources.plan
        val visibility = params.sources.visibility[providerId] ?: ProviderVisibility(providerId)
        val contributesLive = providerId in plan.liveProviderIds
        val contributesMovies = providerId in plan.movieProviderIds
        val contributesSeries = providerId in plan.seriesProviderIds
        val filterAdult = !AdultContentVisibilityPolicy.showInAggregatedSurfaces(params.level)
        val categoryNames = if (contributesLive) liveCategoryNames(providerId) else flowOf(emptyMap())
        val guideMatches = if (contributesLive && params.guide.enabled) {
            searchGuide(providerId, params)
        } else {
            flowOf(GuideSearchResult(isComplete = true))
        }
        fun isVisible(channel: Channel): Boolean =
            // Hidden channels and channels in hidden live categories stay hidden in search,
            // as they are in Live TV browse.
            channel.id !in visibility.hiddenChannelIds &&
                channel.categoryId?.let(visibility.hiddenLiveCategoryIds::contains) != true &&
                (!filterAdult || (!channel.isAdult && !channel.isUserProtected))
        return searchContent(
            providerId = providerId,
            query = params.query,
            scope = plan.scopeFor(providerId),
            maxResultsPerSection = params.resultLimit,
            hiddenCombinedMovieCategoryIds = params.sources.scopeHiddenMovieCategoryIds,
            hiddenCombinedSeriesCategoryIds = params.sources.scopeHiddenSeriesCategoryIds
        ).combine(guideMatches) { results, guide -> results to guide }.map { (results, guide) ->
            val onNow = guide.onNow.filter { isVisible(it.channel) }
            val later = guide.later.filter { isVisible(it.channel) }
            val foundByName = if (!contributesLive) emptyList() else results.channels.filter(::isVisible)
            val visibleChannels = (onNow.map { it.channel } + later.map { it.channel } + foundByName).distinctBy { it.id }
            // Looked up here, before the category names join, which emits twice (placeholder, then names).
            ProviderSearchOutcome(
                providerId = providerId,
                channels = visibleChannels,
                movies = if (!contributesMovies) emptyList() else results.movies.filter { movie ->
                    movie.categoryId?.let(visibility.hiddenMovieCategoryIds::contains) != true &&
                        !isHiddenInCombined(providerId, movie.categoryId, params.sources.scopeHiddenMovieCategoryIds) &&
                        (!filterAdult || (!movie.isAdult && !movie.isUserProtected))
                },
                series = if (!contributesSeries) emptyList() else results.series.filter { series ->
                    series.categoryId?.let(visibility.hiddenSeriesCategoryIds::contains) != true &&
                        !isHiddenInCombined(providerId, series.categoryId, params.sources.scopeHiddenSeriesCategoryIds) &&
                        (!filterAdult || (!series.isAdult && !series.isUserProtected))
                },
                programs = currentProgramsFor(providerId, visibleChannels),
                onNowPrograms = onNow.associate { it.channel.id to it.program },
                laterPrograms = later.associate { it.channel.id to it.program },
                channelIdsByName = foundByName.mapTo(mutableSetOf()) { it.id },
                guidePending = !guide.isComplete,
                stillSearching = results.isSearching,
                searchFailed = results.searchFailed,
                catalogCompleteness = results.catalogCompleteness
            )
        }.combine(categoryNames) { outcome, names ->
            outcome.copy(
                channels = outcome.channels.map { channel ->
                    val withProgram = channel.guideKey()?.let(outcome.programs::get)
                        ?.let { channel.copy(currentProgram = it) } ?: channel
                    // Sync can store a "Category <id>" placeholder on the channel row when the provider's live
                    // stream list carries no category name; the category list holds the real one.
                    val name = channel.categoryId?.let(names::get) ?: return@map withProgram
                    withProgram.copy(categoryName = name)
                }
            )
        }
    }

    /**
     * What is on air now for [channels], by guide key, from one batched lookup. Search results come from the
     * catalog tables and carry no guide data, which the "has guide data" filter needs. A failed lookup only
     * leaves the programmes out; it never fails the search.
     */
    private suspend fun currentProgramsFor(providerId: Long, channels: List<Channel>): Map<String, Program> {
        if (channels.isEmpty()) return emptyMap()
        return try {
            val now = System.currentTimeMillis()
            epgRepository.getResolvedProgramsForChannels(
                providerId = providerId,
                channelIds = channels.map { it.id },
                startTime = now,
                endTime = now + 1L
            ).mapNotNull { (key, programs) ->
                programs.firstOrNull { it.startTime <= now && it.endTime > now }?.let { key to it }
            }.toMap()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyMap()
        }
    }

    /** Starts empty so the results found by name never wait for the guide. A failed guide search only adds nothing. */
    private fun searchGuide(providerId: Long, params: SearchFilterParams): Flow<GuideSearchResult> =
        guideSearchRepository.searchChannels(providerId, params.query, params.resultLimit, params.guide.includeUpcoming)
            .onStart { emit(GuideSearchResult()) }
            .catch { emit(GuideSearchResult(isComplete = true)) }

    private fun liveCategoryNames(providerId: Long): Flow<Map<Long, String>> =
        categoryRepository.getCategories(providerId)
            .map { categories -> categories.filter { it.type == ContentType.LIVE }.associate { it.id to it.name } }
            .distinctUntilChanged()
            .onStart { emit(emptyMap()) }

    /**
     * The selected tab's results before the user's sort and filters. Eager so it already holds the results when the
     * Filters sheet opens: with a lazy start the sheet's first frame had no options and focus fell to its footer.
     */
    val unrefinedState: StateFlow<SearchUiState> = combine(searchResults, _selectedTab) { state, tab ->
        state.scopedTo(tab)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SearchUiState())

    val uiState: StateFlow<SearchUiState> = combine(searchResults, _selectedTab, _refinementsByTab) { state, tab, byTab ->
        fun refinementsFor(forTab: SearchTab) = byTab[forTab] ?: SearchRefinements()
        // No counts before a search finishes: zeros would read as "nothing found".
        val counts = if (state.hasSearched && !state.isLoading && state.isQuerySearchable) {
            SearchResultSet(state.channels, state.movies, state.series).tabCounts(::refinementsFor)
                .filterNot { (countedTab, count) -> count == 0 && state.isPending(countedTab) }
        } else {
            emptyMap()
        }
        state.scopedTo(tab).withRefinements(refinementsFor(tab)).copy(tabCounts = counts)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SearchUiState())

    /** The search upgrade while a search is open, else Ready. Not in [uiState], so a percent does not touch the results. */
    val searchIndexProgress: StateFlow<SearchIndexProgress> = searchIndexStatus.progress
        .shownWhile(uiState.map { it.hasActiveProvider && it.isQuerySearchable })
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SearchIndexProgress.Ready)

    fun setSort(sort: SearchSort) = updateRefinements { it.copy(sort = sort) }

    fun applyFilters(filters: SearchFilters) = updateRefinements { it.copy(filters = filters) }

    private fun updateRefinements(transform: (SearchRefinements) -> SearchRefinements) {
        val tab = _selectedTab.value
        _refinementsByTab.update { byTab -> byTab + (tab to transform(byTab[tab] ?: SearchRefinements())) }
    }

    fun onQueryChange(newQuery: String) {
        // The running check is about results that are going away.
        if (newQuery.trim() != _query.value.trim()) stopChannelCheck()
        _query.value = newQuery
    }

    fun setIncludeGuide(include: Boolean) {
        // As with a new query: the running check is about another list of channels.
        if (include != guideOptions.value.enabled) stopChannelCheck()
        viewModelScope.launch { preferencesRepository.setSearchIncludeGuide(include) }
    }

    fun setGuideUpcoming(includeUpcoming: Boolean) {
        if (includeUpcoming != guideOptions.value.includeUpcoming) stopChannelCheck()
        viewModelScope.launch { preferencesRepository.setSearchGuideUpcoming(includeUpcoming) }
    }

    fun onSearchSubmitted() {
        val normalizedQuery = _query.value.trim()
        if (!SearchQueryRules.isSearchable(normalizedQuery)) return

        _query.value = normalizedQuery
        viewModelScope.launch {
            preferencesRepository.recordRecentSearchQuery(
                query = normalizedQuery,
                scope = SearchHistoryScope.ALL,
                providerId = _activeProviderId.value
            )
        }
    }

    fun onRecentQuerySelected(query: String) {
        onQueryChange(query)
        onSearchSubmitted()
    }

    fun submitExternalQuery(query: String) {
        val normalizedQuery = query.trim()
        if (!SearchQueryRules.isSearchable(normalizedQuery)) return

        _query.value = normalizedQuery
        onSearchSubmitted()
    }

    fun buildCompleteStalkerSearchIndex() {
        val providerId = _activeProviderId.value ?: return
        viewModelScope.launch {
            providerRepository.buildStalkerSearchIndexOnce(providerId)
        }
    }

    fun clearRecentQueries() {
        viewModelScope.launch {
            preferencesRepository.clearRecentSearchQueries(
                scopes = RECENT_SEARCH_SCOPES,
                providerId = _activeProviderId.value
            )
        }
    }

    fun onTabSelected(tab: SearchTab) {
        _selectedTab.value = tab
    }

    suspend fun verifyPin(pin: String): Boolean {
        return preferencesRepository.verifyParentalPin(pin)
    }

    /** Why the last PIN was rejected: no PIN set, a lockout, or a wrong PIN. */
    suspend fun explainRejectedPin(): com.streamvault.domain.usecase.ParentalPinRejection =
        com.streamvault.domain.usecase.parentalPinRejection(
            hasParentalPin = preferencesRepository.hasParentalPin.first(),
            lockoutRemainingMs = preferencesRepository.parentalPinLockoutRemainingMs()
        )

    fun unlockCategory(providerId: Long, categoryId: Long?) {
        val resolvedCategoryId = categoryId ?: return
        parentalControlManager.unlockCategory(providerId, resolvedCategoryId)
    }

    // ג”€ג”€ Search item long-press actions ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€

    fun toggleFavorite(
        providerId: Long,
        contentId: Long,
        contentType: ContentType,
        currentlyFavorite: Boolean,
        tmdbId: Long? = null,
        versionIds: Collection<Long> = emptyList(),
    ) {
        viewModelScope.launch {
            val favorited = !currentlyFavorite
            if (!favorited) {
                // The favorite may be on another version than the one shown.
                (versionIds + contentId).distinct().forEach { id ->
                    favoriteRepository.removeFavorite(providerId, id, contentType)
                }
            } else {
                val added = favoriteRepository.addFavorite(providerId, contentId, contentType)
                if (added is com.streamvault.domain.model.Result.Error) {
                    _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.FavoriteAddFailed))
                    return@launch
                }
            }
            val traktType = when (contentType) {
                ContentType.MOVIE -> TraktFavoriteType.MOVIE
                ContentType.SERIES -> TraktFavoriteType.SHOW
                else -> null
            }
            if (traktType != null && !pushTraktFavorite(traktFavorites, traktType, tmdbId, favorited)) {
                _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.TraktFavoriteSyncFailed))
            }
        }
    }

    fun hideItemCategory(providerId: Long, categoryId: Long, contentType: ContentType) {
        viewModelScope.launch {
            preferencesRepository.setCategoryHidden(
                providerId = providerId,
                type = contentType,
                categoryId = categoryId,
                hidden = true
            )
        }
    }

    fun toggleCategoryProtection(
        providerId: Long,
        categoryId: Long,
        contentType: ContentType,
        currentlyProtected: Boolean
    ) {
        viewModelScope.launch {
            categoryRepository.setCategoryProtection(
                providerId = providerId,
                categoryId = categoryId,
                type = contentType,
                isProtected = !currentlyProtected
            )
            // A new lock applies at once, so PIN unlocks given earlier are dropped.
            if (!currentlyProtected) parentalControlManager.clearUnlockedCategories(providerId)
        }
    }
}

private data class SearchFilterParams(
    val resultLimit: Int,
    val sources: SearchSources,
    val query: String,
    val level: Int,
    val guide: SearchGuideOptions
) {
    fun withoutUnlocks(): SearchFilterParams = copy(
        sources = sources.copy(
            visibility = sources.visibility.mapValues { (_, provider) -> provider.copy(unlockedCategoryIds = emptySet()) }
        )
    )
}

/** How the search uses the TV guide: not at all, for what is on now, or for the next 24 hours as well. */
data class SearchGuideOptions(val enabled: Boolean = false, val includeUpcoming: Boolean = false)

/** Which providers feed each section, in result order, and the names to label them with. */
private data class SearchSourcePlan(
    val activeProvider: LegacyProvider? = null,
    val liveProviderIds: List<Long> = emptyList(),
    val movieProviderIds: List<Long> = emptyList(),
    val seriesProviderIds: List<Long> = emptyList(),
    val providerNames: Map<Long, String> = emptyMap(),
    /** The combined source's Movies or Series scope, whose hidden categories also apply here; null if not included. */
    val movieScopeId: Long? = null,
    val seriesScopeId: Long? = null
) {
    val providerIds: List<Long> = (liveProviderIds + movieProviderIds + seriesProviderIds).distinct()

    /** The narrowest scope that covers what [providerId] contributes; the rest of ALL is dropped afterwards. */
    fun scopeFor(providerId: Long): SearchContentScope {
        val scopes = listOfNotNull(
            SearchContentScope.LIVE.takeIf { providerId in liveProviderIds },
            SearchContentScope.MOVIES.takeIf { providerId in movieProviderIds },
            SearchContentScope.SERIES.takeIf { providerId in seriesProviderIds }
        )
        return scopes.singleOrNull() ?: SearchContentScope.ALL
    }
}

private data class ProviderVisibility(
    val providerId: Long,
    val hiddenMovieCategoryIds: Set<Long> = emptySet(),
    val hiddenSeriesCategoryIds: Set<Long> = emptySet(),
    val hiddenLiveCategoryIds: Set<Long> = emptySet(),
    val hiddenChannelIds: Set<Long> = emptySet(),
    val unlockedCategoryIds: Set<Long> = emptySet()
)

private data class SearchSources(
    val plan: SearchSourcePlan,
    val visibility: Map<Long, ProviderVisibility>,
    /** Combined category ids hidden in the combined source's Movies and Series (see CombinedVodScope.categoryId). */
    val scopeHiddenMovieCategoryIds: Set<Long> = emptySet(),
    val scopeHiddenSeriesCategoryIds: Set<Long> = emptySet()
) {
    val unlockedByProvider: Map<Long, Set<Long>> =
        visibility.mapValues { (_, provider) -> provider.unlockedCategoryIds }
    val unlockedCategoryIds: Set<Long> = unlockedByProvider.values.flatten().toSet()
}

/** One provider's filtered results; every item already belongs to [providerId]. */
private data class ProviderSearchOutcome(
    val providerId: Long,
    val channels: List<Channel>,
    val movies: List<Movie>,
    val series: List<Series>,
    val programs: Map<String, Program>,
    /** The programme that matched, by the id of each channel the guide search found. */
    val onNowPrograms: Map<Long, Program>,
    val laterPrograms: Map<Long, Program>,
    val channelIdsByName: Set<Long>,
    val guidePending: Boolean,
    val stillSearching: Boolean,
    val searchFailed: Boolean,
    val catalogCompleteness: CatalogCompleteness
)

private data class MergedSearchResults(
    val channels: List<Channel>,
    val movies: List<Movie>,
    val series: List<Series>,
    val onNowPrograms: Map<Long, Program>,
    val laterPrograms: Map<Long, Program>,
    val channelIdsByName: Set<Long>,
    val guidePending: Boolean,
    val stillSearching: Boolean,
    val searchFailed: Boolean,
    val catalogCompleteness: CatalogCompleteness
) {
    val isEmpty: Boolean get() = channels.isEmpty() && movies.isEmpty() && series.isEmpty()
}

/**
 * Live comes from every enabled member of the active combined source; Movies and Series only when the profile
 * includes them, otherwise from the active provider alone. Without a combined source this is the active provider.
 */
private fun planSearchSources(provider: LegacyProvider?, profile: CombinedM3uProfile?): SearchSourcePlan =
    planAllSearchSources(provider, profile).withoutTurnedOffSections(provider)

/** Leaves an Xtream or Stalker provider out of the sections its content switches turn off. */
private fun SearchSourcePlan.withoutTurnedOffSections(provider: LegacyProvider?): SearchSourcePlan {
    val policy = provider?.contentPolicy()?.takeIf { it.sectionsSwitchable } ?: return this
    fun List<Long>.keepIf(type: ContentType) = if (policy.allows(type)) this else this - provider.id
    return copy(
        liveProviderIds = liveProviderIds.keepIf(ContentType.LIVE),
        movieProviderIds = movieProviderIds.keepIf(ContentType.MOVIE),
        seriesProviderIds = seriesProviderIds.keepIf(ContentType.SERIES),
    )
}

/** Tabs with no provider left to search; empty when there is no provider at all (the screen says so instead). */
private fun SearchSourcePlan.emptyTabs(): Set<SearchTab> = if (providerIds.isEmpty()) emptySet() else buildSet {
    if (liveProviderIds.isEmpty()) add(SearchTab.LIVE)
    if (movieProviderIds.isEmpty()) add(SearchTab.MOVIES)
    if (seriesProviderIds.isEmpty()) add(SearchTab.SERIES)
}

private fun planAllSearchSources(provider: LegacyProvider?, profile: CombinedM3uProfile?): SearchSourcePlan {
    val members = profile?.members.orEmpty().filter { it.enabled }.sortedBy { it.priority }
    val activeIds = listOfNotNull(provider?.id)
    val names = buildMap<Long, String> {
        members.forEach { member -> if (member.providerName.isNotBlank()) put(member.providerId, member.providerName) }
        provider?.takeIf { it.id !in this && it.name.isNotBlank() }?.let { put(it.id, it.name) }
    }
    if (profile == null || members.isEmpty()) {
        return SearchSourcePlan(provider, activeIds, activeIds, activeIds, names)
    }
    val memberIds = members.map { it.providerId }
    // A section the combined source leaves out comes from its first provider, as in the Movies and Series tabs.
    val firstMember = listOf(memberIds.first())
    return SearchSourcePlan(
        activeProvider = provider,
        liveProviderIds = memberIds,
        movieProviderIds = if (profile.options.includeMovies) memberIds else firstMember,
        seriesProviderIds = if (profile.options.includeSeries) memberIds else firstMember,
        providerNames = names,
        movieScopeId = CombinedVodScope.scopeId(profile.id).takeIf { profile.options.includeMovies },
        seriesScopeId = CombinedVodScope.scopeId(profile.id).takeIf { profile.options.includeSeries }
    )
}

/**
 * Concatenates each section in the plan's provider order, then caps it. The channels showing a match now, those showing
 * one later and those found by name are capped apart. Failed only if every provider failed.
 */
private fun mergeSearchOutcomes(
    plan: SearchSourcePlan,
    outcomes: List<ProviderSearchOutcome>,
    limit: Int
): MergedSearchResults {
    val byProvider = outcomes.associateBy { it.providerId }
    fun channelsIn(ids: (ProviderSearchOutcome) -> Set<Long>): List<Channel> = interleaveByRank(
        plan.liveProviderIds.map { id ->
            val outcome = byProvider[id] ?: return@map emptyList()
            val wanted = ids(outcome)
            outcome.channels.filter { it.id in wanted }
        },
        limit
    )
    // Channel ids are unique across providers.
    fun programsOf(channels: List<Channel>, programs: (ProviderSearchOutcome) -> Map<Long, Program>): Map<Long, Program> {
        val all = outcomes.fold(emptyMap<Long, Program>()) { merged, outcome -> merged + programs(outcome) }
        return channels.associate { it.id to all.getValue(it.id) }
    }
    val onNow = channelsIn { it.onNowPrograms.keys }
    val later = channelsIn { it.laterPrograms.keys }
    val byName = channelsIn { it.channelIdsByName }
    return MergedSearchResults(
        channels = (onNow + later + byName).distinctBy { it.id },
        movies = interleaveByRank(plan.movieProviderIds.map { byProvider[it]?.movies.orEmpty() }, limit),
        series = interleaveByRank(plan.seriesProviderIds.map { byProvider[it]?.series.orEmpty() }, limit),
        onNowPrograms = programsOf(onNow) { it.onNowPrograms },
        laterPrograms = programsOf(later) { it.laterPrograms },
        channelIdsByName = byName.mapTo(mutableSetOf()) { it.id },
        guidePending = outcomes.any { it.guidePending },
        stillSearching = outcomes.any { it.stillSearching },
        searchFailed = outcomes.isNotEmpty() && outcomes.all { it.searchFailed },
        // The least complete catalog decides what the notice says.
        catalogCompleteness = outcomes.maxOfOrNull { it.catalogCompleteness } ?: CatalogCompleteness.COMPLETE
    )
}

/**
 * Puts results that were already listed back in their order; new ones follow. A guide that was still answering had
 * not ordered the channels yet, so those are then taken as they come.
 */
private fun MergedSearchResults.keepingOrderOf(listed: MergedSearchResults?): MergedSearchResults {
    if (listed == null) return this
    return copy(
        channels = if (listed.guidePending) channels else {
            keepListedOrder(listed.channels, channels) { it.allVariantRawIds() }
        },
        movies = keepListedOrder(listed.movies, movies) { movie ->
            listOf(movie.id) + movie.variants.map { it.rawMovieId }
        },
        series = keepListedOrder(listed.series, series) { series ->
            listOf(series.id) + series.variants.map { it.rawSeriesId }
        }
    )
}

/** An item is the same as a listed one when they share an id: grouped items can change which id stands for them. */
private fun <T> keepListedOrder(listed: List<T>, items: List<T>, ids: (T) -> Iterable<Long>): List<T> {
    if (listed.isEmpty()) return items
    val positions = HashMap<Long, Int>()
    listed.forEachIndexed { index, item -> ids(item).forEach { positions.getOrPut(it) { index } } }
    return items.sortedBy { item -> ids(item).firstNotNullOfOrNull(positions::get) ?: Int.MAX_VALUE }
}

/**
 * Takes each provider's best remaining result in turn (lists in provider priority order, each already ranked),
 * so one large provider cannot fill the whole capped section and hide the others.
 */
internal fun <T> interleaveByRank(rankedLists: List<List<T>>, limit: Int): List<T> {
    if (rankedLists.size <= 1) return rankedLists.firstOrNull().orEmpty().take(limit)
    val result = ArrayList<T>(minOf(limit, rankedLists.sumOf { it.size }))
    var rank = 0
    while (result.size < limit) {
        var added = false
        for (list in rankedLists) {
            if (rank < list.size) {
                result += list[rank]
                added = true
                if (result.size == limit) break
            }
        }
        if (!added) break
        rank++
    }
    return result
}

private fun <T> List<T>.spansProviders(providerId: (T) -> Long): Boolean =
    asSequence().map(providerId).distinct().take(2).count() > 1

private fun SearchUiState.scopedTo(tab: SearchTab): SearchUiState {
    val scoped = SearchResultSet(channels, movies, series).scopedTo(tab)
    return copy(
        channels = scoped.channels,
        movies = scoped.movies,
        series = scoped.series,
        // Other tabs may have results already while this one is still being searched.
        isLoading = isLoading || (scoped.total == 0 && isPending(tab))
    )
}

private fun SearchUiState.withRefinements(refinements: SearchRefinements): SearchUiState {
    val refined = SearchResultSet(movies = movies, series = series).refined(refinements, MAX_SEARCH_RESULTS_PER_SECTION)
    return copy(
        channels = SearchResultSet(channels = channels).refined(refinements).channels,
        channelsSortedByName = refinements.sort == SearchSort.NAME_ASC,
        movies = refined.movies,
        series = refined.series,
        unfilteredTotal = totalResults
    ).withGroupsCappedAt(MAX_SEARCH_RESULTS_PER_SECTION)
}

enum class SearchTab(@get:StringRes val titleRes: Int) {
    ALL(R.string.search_all),
    LIVE(R.string.search_live_tv),
    MOVIES(R.string.search_movies),
    SERIES(R.string.search_series)
}

data class SearchUiState(
    /** Tabs the active provider's content switches leave without a source; the tab row skips them. */
    val hiddenTabs: Set<SearchTab> = emptySet(),
    val channels: List<Channel> = emptyList(),
    val movies: List<Movie> = emptyList(),
    val series: List<Series> = emptyList(),
    /** The programme that matched, by channel id, for channels that show one now. */
    val onNowPrograms: Map<Long, Program> = emptyMap(),
    /** The next programme that matches, by channel id, for channels that show one later. */
    val laterPrograms: Map<Long, Program> = emptyMap(),
    val channelIdsByName: Set<Long> = emptySet(),
    val channelsSortedByName: Boolean = false,
    /** Channels a finished check found broken; they end their group. */
    val problemChannelIds: Set<Long> = emptySet(),
    /** Whether the search included the TV guide, so the channels are listed in groups. */
    val guideSearched: Boolean = false,
    /** Nothing that matches is on now and only that was searched: offer to look at the next 24 hours. */
    val offersLaterProgrammes: Boolean = false,
    val isLoading: Boolean = false,
    /** The guide has not answered yet; it can only add channels. */
    val guidePending: Boolean = false,
    /** More results of any kind may still arrive for this search. */
    val stillSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val hasSearchError: Boolean = false,
    val parentalControlLevel: Int = 0,
    val hasActiveProvider: Boolean = false,
    val queryLength: Int = 0,
    val isQuerySearchable: Boolean = false,
    val unlockedCategoryIds: Set<Long> = emptySet(),
    // Unlocked categories by provider; a combined source holds one slot per member.
    val unlockedCategoryIdsByProvider: Map<Long, Set<Long>> = emptyMap(),
    // Provider names by id, and whether a section's results come from more than one provider (then each shows its).
    val providerNames: Map<Long, String> = emptyMap(),
    val channelsSpanProviders: Boolean = false,
    val moviesSpanProviders: Boolean = false,
    val seriesSpanProviders: Boolean = false,
    val catalogCompleteness: CatalogCompleteness = CatalogCompleteness.COMPLETE,
    // Result count before the user's filters. Above zero while isEmpty means the filters hid everything.
    val unfilteredTotal: Int = 0,
    // Results each tab would list, by tab. Empty while nothing is found yet; a tab still being searched has no zero.
    val tabCounts: Map<SearchTab, Int> = emptyMap()
) {
    val channelGroups: List<SearchChannelGroup> by lazy(LazyThreadSafetyMode.NONE) { groupChannels() }
    val isEmpty: Boolean get() = hasSearched && channels.isEmpty() && movies.isEmpty() && series.isEmpty()
    val totalResults: Int get() = channels.size + movies.size + series.size
    val canSearchGuide: Boolean get() = hasActiveProvider && SearchTab.LIVE !in hiddenTabs
    // True even when the search also failed: partial results the filters hide still need an undo path.
    val filteredEmpty: Boolean get() = isEmpty && unfilteredTotal > 0

    /** Whether [tab] may still get results, so that finding none in it so far means nothing. */
    fun isPending(tab: SearchTab): Boolean =
        stillSearching || (guidePending && (tab == SearchTab.ALL || tab == SearchTab.LIVE))

    /** The provider name to show on a result, or null when its section has one provider or the name is unknown. */
    fun providerLabel(providerId: Long, sectionSpansProviders: Boolean): String? =
        if (sectionSpansProviders) providerNames[providerId]?.takeIf { it.isNotBlank() } else null
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun SearchScreen(
    initialQuery: String = "",
    onChannelClick: (Channel) -> Unit,
    /** Opens the TV guide on a channel, at one of its later programmes. */
    onOpenGuide: (Channel, Program) -> Unit,
    onMovieClick: (Movie) -> Unit,
    onSeriesClick: (Series) -> Unit,
    scaffold: CatalogScaffoldContent,
    viewModel: SearchViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val query by viewModel.query.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val recentQueries by viewModel.recentQueries.collectAsStateWithLifecycle()
    val guideOptions by viewModel.guideOptions.collectAsStateWithLifecycle()
    val searchState by viewModel.uiState.collectAsStateWithLifecycle()
    val refinements by viewModel.refinements.collectAsStateWithLifecycle()
    val lastCheckRanking by viewModel.channelCheckRanking.collectAsStateWithLifecycle()
    val channelRanking = if (refinements.sort == SearchSort.NAME_ASC) emptyMap() else lastCheckRanking
    val uiState = remember(searchState, channelRanking) { searchState.withChannelsRanked(channelRanking) }
    // A tab the active provider no longer has content for falls back to All.
    LaunchedEffect(selectedTab, uiState.hiddenTabs) {
        if (selectedTab in uiState.hiddenTabs) viewModel.onTabSelected(SearchTab.ALL)
    }
    val recordingChannelIds by viewModel.recordingChannelIds.collectAsStateWithLifecycle()
    val scheduledChannelIds by viewModel.scheduledChannelIds.collectAsStateWithLifecycle()
    val channelCheckStates by viewModel.channelChecks.collectAsStateWithLifecycle()
    val channelCheckProgress by viewModel.channelCheckProgress.collectAsStateWithLifecycle()
    val channelChecks = ChannelChecksUi(
        states = channelCheckStates,
        progress = channelCheckProgress,
        ranking = channelRanking,
        onStart = viewModel::checkChannels,
        onStop = viewModel::stopChannelCheck
    )
    StreamCheckSession(running = channelCheckProgress != null, onStop = viewModel::stopChannelCheck)
    val nowMs by CatalogChannelProgressTicker.nowMs.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val searchFocusRequester = remember { FocusRequester() }
    var showPinDialog by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf<String?>(null) }
    var pendingChannel by remember { mutableStateOf<Channel?>(null) }
    var pendingGuideProgram by remember { mutableStateOf<Program?>(null) }
    // The result the user opened, to put them back on it when they return.
    var openedResult by rememberSaveable { mutableStateOf<String?>(null) }
    val openedResultFocus = remember { FocusRequester() }
    fun Modifier.returnTarget(key: String): Modifier =
        if (key == openedResult) focusRequester(openedResultFocus) else this
    var pendingMovie by remember { mutableStateOf<Movie?>(null) }
    var pendingSeries by remember { mutableStateOf<Series?>(null) }
    val scope = rememberCoroutineScope()
    val selectedStateLabel = stringResource(R.string.a11y_selected)
    val incorrectPinMessage = stringResource(R.string.search_incorrect_pin)

    LaunchedEffect(viewModel, context) {
        viewModel.uiEvents.collect { event ->
            if (event is CatalogUiEvent.ShowMessage) {
                Toast.makeText(context, context.catalogMessageText(event.message), Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ג”€ג”€ Long-press actions dialog state ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€
    var showActionsDialog by remember { mutableStateOf(false) }
    var actionsChannel by remember { mutableStateOf<Channel?>(null) }
    var actionsMovie by remember { mutableStateOf<Movie?>(null) }
    var actionsSeries by remember { mutableStateOf<Series?>(null) }
    var actionsIsFavorite by remember { mutableStateOf(false) }
    // Separate PIN purpose: unlock-to-play vs toggle-parental-protection
    var pinIsForProtectionToggle by remember { mutableStateOf(false) }
    var pendingProtectionProviderId by remember { mutableLongStateOf(0L) }
    var pendingProtectionCategoryId by remember { mutableStateOf<Long?>(null) }
    var pendingProtectionContentType by remember { mutableStateOf<ContentType?>(null) }
    var pendingProtectionCurrentlyProtected by remember { mutableStateOf(false) }

    fun openChannel(channel: Channel) {
        // The player needs the provider connection the check may be using.
        viewModel.stopChannelCheck()
        onChannelClick(channel)
    }
    fun openChannelAt(channel: Channel, program: Program?) {
        if (program == null) {
            openChannel(channel)
        } else {
            viewModel.stopChannelCheck()
            onOpenGuide(channel, program)
        }
    }
    /** [program] opens the guide at it; without one the channel plays. */
    fun activateChannel(channel: Channel, program: Program?, locked: Boolean) {
        if (locked) {
            pendingChannel = channel
            pendingGuideProgram = program
            showPinDialog = true
        } else {
            openChannelAt(channel, program)
        }
    }
    fun showChannelActions(channel: Channel) {
        actionsChannel = channel; actionsMovie = null; actionsSeries = null
        actionsIsFavorite = channel.isFavorite
        showActionsDialog = true
    }
    fun showMovieActions(movie: Movie) {
        actionsChannel = null; actionsMovie = movie; actionsSeries = null
        actionsIsFavorite = movie.isFavorite
        showActionsDialog = true
    }
    fun showSeriesActions(series: Series) {
        actionsChannel = null; actionsMovie = null; actionsSeries = series
        actionsIsFavorite = series.isFavorite
        showActionsDialog = true
    }
    val portrait = isPortraitLayout()
    val inputPaneWidth = if (portrait) 0 else (SearchInputPaneWidth + SearchPaneGap).value.toInt()
    val availableWidth = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 64 - inputPaneWidth
    val channelColumns = if (availableWidth >= SearchTwoColumnMinWidthDp) 2 else 1
    val posterColumns = (availableWidth / SearchPosterMinWidthDp).coerceIn(1, 5)
    val channelGroups = uiState.channelGroups
    val movieRows = remember(uiState.movies, posterColumns) { uiState.movies.chunked(posterColumns) }
    val seriesRows = remember(uiState.series, posterColumns) { uiState.series.chunked(posterColumns) }

    fun isLocked(providerId: Long, categoryId: Long?, isAdult: Boolean, isUserProtected: Boolean): Boolean {
        if (uiState.parentalControlLevel != 1) {
            return false
        }
        if (!isAdult && !isUserProtected) {
            return false
        }
        // Unlocks are kept per provider: a combined source can hold results from several.
        return categoryId == null || categoryId !in (uiState.unlockedCategoryIdsByProvider[providerId] ?: emptySet())
    }

    // The caller passes the query once per navigation, so coming back from a result keeps what was typed since.
    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank()) {
            viewModel.submitExternalQuery(initialQuery)
            focusManager.clearFocus()
        }
    }

    var pinDialogShown by remember { mutableStateOf(false) }
    LaunchedEffect(showPinDialog) {
        if (showPinDialog) {
            pinDialogShown = true
        } else if (pinDialogShown) {
            searchFocusRequester.requestFocusSafely(tag = "SearchScreen", target = "Search field")
        }
    }

    if (showPinDialog) {
        com.streamvault.core.ui.components.dialogs.PinDialog(
            title = stringResource(R.string.pin_dialog_title),
            cancelLabel = stringResource(R.string.pin_dialog_cancel),
            onDismissRequest = {
                showPinDialog = false
                pinError = null
                pendingChannel = null
                pendingGuideProgram = null
                pendingMovie = null
                pendingSeries = null
                pinIsForProtectionToggle = false
                pendingProtectionCategoryId = null
                pendingProtectionContentType = null
            },
            onPinEntered = { pin ->
                scope.launch {
                    if (viewModel.verifyPin(pin)) {
                        if (pinIsForProtectionToggle) {
                            val catId = pendingProtectionCategoryId
                            val ct = pendingProtectionContentType
                            if (catId != null && ct != null) {
                                viewModel.toggleCategoryProtection(
                                    pendingProtectionProviderId,
                                    catId,
                                    ct,
                                    pendingProtectionCurrentlyProtected
                                )
                            }
                            showPinDialog = false
                            pinError = null
                            pinIsForProtectionToggle = false
                            pendingProtectionCategoryId = null
                            pendingProtectionContentType = null
                        } else {
                            pendingChannel?.let { viewModel.unlockCategory(it.providerId, it.categoryId) }
                            pendingMovie?.let { viewModel.unlockCategory(it.providerId, it.categoryId) }
                            pendingSeries?.let { viewModel.unlockCategory(it.providerId, it.categoryId) }
                            showPinDialog = false
                            pinError = null
                            pendingChannel?.let { openChannelAt(it, pendingGuideProgram) }
                            pendingMovie?.let { onMovieClick(it) }
                            pendingSeries?.let { onSeriesClick(it) }
                            pendingChannel = null
                            pendingGuideProgram = null
                            pendingMovie = null
                            pendingSeries = null
                        }
                    } else {
                        pinError = parentalPinRejectedMessage(
                            context,
                            viewModel.explainRejectedPin(),
                            incorrectPinMessage
                        )
                    }
                }
            },
            error = pinError
        )
    }

    val resultsFocusRequester = remember { FocusRequester() }
    val resultsListState = rememberLazyListState()
    val tabsListState = rememberLazyListState()
    val selectedTabFocus = remember { FocusRequester() }
    val selectedTabTarget = ActiveRowTarget(selectedTabFocus, selectedTab.ordinal, tabsListState)
    val resultsEndDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) FocusDirection.Left else FocusDirection.Right
    // A tab is a different page of the same search, so it opens at its top, title included, whatever the last tab was scrolled to.
    // Not when the screen comes back from a result: the tab did not change then.
    var placedTab by rememberSaveable { mutableStateOf(selectedTab) }
    LaunchedEffect(selectedTab) {
        if (placedTab == selectedTab) return@LaunchedEffect
        placedTab = selectedTab
        resultsListState.scrollToItem(0)
    }
    val hasResults = uiState.hasActiveProvider && uiState.isQuerySearchable && !uiState.isLoading && !uiState.isEmpty
    LaunchedEffect(Unit) {
        val returned = openedResult != null && hasResults && run {
            withFrameNanos { }
            openedResultFocus.requestFocusSafely(tag = "SearchScreen", target = "Opened result")
        }
        openedResult = null
        if (!returned) searchFocusRequester.requestFocusSafely(tag = "SearchScreen", target = "Search field")
    }
    var searchFieldFocused by remember { mutableStateOf(true) }
    var resultsFocused by remember { mutableStateOf(false) }
    var focusedResultRow by remember { mutableIntStateOf(0) }
    fun onResultRowFocused(row: Int) { focusedResultRow = row }
    val firstChannelFocusRequester = remember { FocusRequester() }
    val showsChannelGrid = selectedTab == SearchTab.LIVE
    ShowBestChannelAfterCheck(
        ranking = channelRanking,
        channelFocused = { showsChannelGrid && resultsFocused },
        scrollToStart = { if (showsChannelGrid) resultsListState.requestScrollToItem(0) },
        firstChannel = firstChannelFocusRequester
    )
    // Left leaves for the input pane only from the first card of a row; the legend says so.
    var resultAtRowStart by remember { mutableStateOf(true) }
    fun onResultColumnFocused(atStart: Boolean) { resultAtRowStart = atStart }
    // See all behaves as pressing that section's tab, then focus follows into its first result.
    var pendingResultsFocusTab by remember { mutableStateOf<SearchTab?>(null) }
    fun seeAllFor(count: Int, tab: SearchTab): (() -> Unit)? =
        if (count <= SearchRailLimit) null else {
            {
                pendingResultsFocusTab = tab
                viewModel.onTabSelected(tab)
            }
        }
    LaunchedEffect(pendingResultsFocusTab, selectedTab) {
        val target = pendingResultsFocusTab ?: return@LaunchedEffect
        if (target != selectedTab) return@LaunchedEffect
        // The new tab's rows compose a frame after the tab changes; the card that held focus is gone by then.
        withFrameNanos { }
        resultsFocusRequester.requestFocusSafely(tag = "SearchScreen", target = "First result")
        pendingResultsFocusTab = null
    }
    var leftPaneFocused by remember { mutableStateOf(true) }
    var tabsFocused by remember { mutableStateOf(false) }
    var refineFocused by remember { mutableStateOf(false) }
    var checkFocused by remember { mutableStateOf(false) }
    val checkFocusRequester = remember { FocusRequester() }
    // A locked channel is not opened behind the user's back, not even to test it.
    val checkableChannels = uiState.channels.filterNot { channel ->
        isLocked(channel.providerId, channel.categoryId, channel.isAdult, channel.isUserProtected)
    }
    val showCheckBar = hasResults && checkableChannels.isNotEmpty() &&
        (selectedTab == SearchTab.ALL || selectedTab == SearchTab.LIVE)
    val showsLaterOffer = uiState.offersLaterProgrammes && (selectedTab == SearchTab.ALL || selectedTab == SearchTab.LIVE)
    fun lookLater() {
        // The button goes away with the offer, so hand focus to the tab, which stays.
        if (selectedTabTarget.isComposed()) selectedTabFocus.requestFocusSafely(tag = "SearchScreen", target = "Selected tab")
        viewModel.setGuideUpcoming(true)
    }
    val hintContext = when {
        searchFieldFocused -> SearchHintContext.FIELD
        leftPaneFocused -> SearchHintContext.LEFT_PANE
        resultsFocused -> if (focusedResultRow <= 0) SearchHintContext.TOP_RESULT else SearchHintContext.RESULTS
        refineFocused -> SearchHintContext.REFINE
        // Same keys as on the tabs: OK selects, Down leads to the results.
        tabsFocused || checkFocused -> SearchHintContext.TABS
        else -> null
    }
    val filteredEmpty = uiState.filteredEmpty
    // Filters stay reachable while they hide everything, otherwise the user could not undo them.
    val showRefinementBar = uiState.hasActiveProvider && uiState.isQuerySearchable && !uiState.isLoading &&
        (hasResults || filteredEmpty)

    var refinementSheet by remember { mutableStateOf<SearchRefinementSheet?>(null) }
    var lastRefinementSheet by remember { mutableStateOf<SearchRefinementSheet?>(null) }
    var focusRemoveFiltersOnClose by remember { mutableStateOf(false) }
    val filteredEmptyNow by rememberUpdatedState(filteredEmpty)
    val sortFocusRequester = remember { FocusRequester() }
    val filtersFocusRequester = remember { FocusRequester() }
    val removeFiltersFocusRequester = remember { FocusRequester() }

    // Back out of a sheet lands on the button that opened it. If the applied filters hid every result, the
    // "Remove filters" action is the way forward, so focus goes there once it is composed.
    LaunchedEffect(refinementSheet) {
        val sheet = refinementSheet
        if (sheet != null) {
            lastRefinementSheet = sheet
            return@LaunchedEffect
        }
        val closed = lastRefinementSheet ?: return@LaunchedEffect
        lastRefinementSheet = null
        if (focusRemoveFiltersOnClose) {
            focusRemoveFiltersOnClose = false
            withTimeoutOrNull(REMOVE_FILTERS_FOCUS_TIMEOUT_MS) { snapshotFlow { filteredEmptyNow }.first { it } }
            withFrameNanos { }
            removeFiltersFocusRequester.requestFocusSafely(tag = "SearchScreen", target = "Remove filters")
        } else {
            val target = if (closed == SearchRefinementSheet.SORT) sortFocusRequester else filtersFocusRequester
            target.requestFocusSafely(tag = "SearchScreen", target = "Refinement button")
        }
    }

    when (refinementSheet) {
        SearchRefinementSheet.SORT -> SearchSortSheet(
            tab = selectedTab,
            current = refinements.sort,
            onSelect = { sort ->
                viewModel.setSort(sort)
                refinementSheet = null
            },
            onDismiss = { refinementSheet = null }
        )

        SearchRefinementSheet.FILTERS -> {
            val unrefined by viewModel.unrefinedState.collectAsStateWithLifecycle()
            val unrefinedResults = remember(unrefined.channels, unrefined.movies, unrefined.series) {
                SearchResultSet(unrefined.channels, unrefined.movies, unrefined.series)
            }
            val options = remember(unrefinedResults, refinements.filters) {
                unrefinedResults.filterOptions(refinements.filters)
            }
            SearchFiltersSheet(
                initial = refinements.filters,
                options = options,
                unrefined = unrefinedResults,
                    onApply = { filters, matchCount ->
                    if (filters != refinements.filters) viewModel.applyFilters(filters)
                    focusRemoveFiltersOnClose = matchCount == 0 && filters.isActive
                    refinementSheet = null
                },
                onDismiss = { refinementSheet = null }
            )
        }

        null -> Unit
    }

    // ג”€ג”€ Long-press actions dialog ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€
    if (showActionsDialog) {
        val actionsTitle = actionsChannel?.name ?: actionsMovie?.name ?: actionsSeries?.name ?: ""
        val actionsCategoryId = actionsChannel?.categoryId ?: actionsMovie?.categoryId ?: actionsSeries?.categoryId
        val actionsIsProtected = actionsChannel?.isUserProtected ?: actionsMovie?.isUserProtected ?: actionsSeries?.isUserProtected ?: false
        val actionsContentType = when {
            actionsChannel != null -> ContentType.LIVE
            actionsMovie != null -> ContentType.MOVIE
            else -> ContentType.SERIES
        }
        // The item's own provider: in a combined source the result can belong to any member.
        val actionsProviderId = actionsChannel?.providerId ?: actionsMovie?.providerId ?: actionsSeries?.providerId ?: 0L
        val actionsItemId = actionsChannel?.id ?: actionsMovie?.id ?: actionsSeries?.id ?: 0L
        val watchedTitles = LocalWatchedTitles.current
        SearchItemActionsDialog(
            title = actionsTitle,
            isWatched = actionsMovie?.let { it in watchedTitles.titles } == true,
            onToggleWatched = actionsMovie?.let { movie -> watchedTitles.onToggleMovie?.let { toggle -> { toggle(movie) } } },
            isFavorite = actionsIsFavorite,
            isProtected = actionsIsProtected,
            hasCategoryId = actionsCategoryId != null,
            onDismiss = { showActionsDialog = false },
            onToggleFavorite = {
                viewModel.toggleFavorite(
                    actionsProviderId,
                    actionsItemId,
                    actionsContentType,
                    actionsIsFavorite,
                    actionsMovie?.tmdbId ?: actionsSeries?.tmdbId,
                    versionIds = actionsChannel?.allVariantRawIds()
                        ?: actionsMovie?.variants?.map { it.rawMovieId }
                        ?: actionsSeries?.variants?.map { it.rawSeriesId }
                        ?: emptyList(),
                )
                actionsIsFavorite = !actionsIsFavorite
            },
            onHide = if (actionsCategoryId != null) {
                {
                    viewModel.hideItemCategory(actionsProviderId, actionsCategoryId, actionsContentType)
                    showActionsDialog = false
                }
            } else null,
            onToggleLock = if (actionsCategoryId != null) {
                {
                    showActionsDialog = false
                    pendingProtectionProviderId = actionsProviderId
                    pendingProtectionCategoryId = actionsCategoryId
                    pendingProtectionContentType = actionsContentType
                    pendingProtectionCurrentlyProtected = actionsIsProtected
                    pinIsForProtectionToggle = true
                    showPinDialog = true
                }
            } else null
        )
    }

    scaffold(
        AppDestination.Search(),
        stringResource(R.string.search_title),
        stringResource(R.string.search_screen_subtitle),
        CatalogNavigationChrome.TopBar,
        true,
        true,
        false
    ) {
        if (currentAppLayout().isPhone) {
            SearchScreenPhone(
                viewModel = viewModel,
                initialQuery = initialQuery,
                query = query,
                selectedTab = selectedTab,
                recentQueries = recentQueries,
                uiState = uiState,
                channelChecks = channelChecks,
                nowMs = nowMs,
                isLocked = { providerId, categoryId, isAdult, isUserProtected -> isLocked(providerId, categoryId, isAdult, isUserProtected) },
                onChannelActivate = ::activateChannel,
                onMovieActivate = { movie, locked ->
                    if (locked) {
                        pendingMovie = movie
                        showPinDialog = true
                    } else {
                        onMovieClick(movie)
                    }
                },
                onSeriesActivate = { seriesItem, locked ->
                    if (locked) {
                        pendingSeries = seriesItem
                        showPinDialog = true
                    } else {
                        onSeriesClick(seriesItem)
                    }
                },
                onChannelActions = { channel -> showChannelActions(channel) },
                onMovieActions = { movie -> showMovieActions(movie) },
                onSeriesActions = { seriesItem -> showSeriesActions(seriesItem) },
                modifier = Modifier.weight(1f)
            )
        } else
        Column(modifier = Modifier.fillMaxSize()) {
            SearchPanes(
                modifier = Modifier.weight(1f),
                inputPane = {
                    Box(modifier = Modifier.onFocusChanged { leftPaneFocused = it.hasFocus }) {
                        SearchInputPane(
                            query = query,
                            hasResults = hasResults,
                            recentQueries = recentQueries,
                            onQueryChange = viewModel::onQueryChange,
                            onSearch = viewModel::onSearchSubmitted,
                            onRecentQuerySelected = viewModel::onRecentQuerySelected,
                            onClearRecentQueries = viewModel::clearRecentQueries,
                            guideOptions = guideOptions.takeIf { uiState.canSearchGuide },
                            onIncludeGuideChange = viewModel::setIncludeGuide,
                            onGuideUpcomingChange = viewModel::setGuideUpcoming,
                            focusRequester = searchFocusRequester,
                            resultsFocusRequester = resultsFocusRequester,
                            selectedStateLabel = selectedStateLabel,
                            onFieldFocusChanged = { searchFieldFocused = it }
                        )
                    }
                },
                resultsPane = {
                    // Sort and Filters sit at the end of the tab row as one group; the weighted tabs keep them apart.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.lg),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SearchScopeTabs(
                            listState = tabsListState,
                            selectedTabFocus = selectedTabFocus,
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { tabsFocused = it.hasFocus },
                            selectedTab = selectedTab,
                            hiddenTabs = uiState.hiddenTabs,
                            tabCounts = uiState.tabCounts.takeIf { it.isNotEmpty() },
                            onTabSelected = viewModel::onTabSelected,
                            selectedStateLabel = selectedStateLabel
                        )
                        if (showRefinementBar) {
                            SearchRefinementBar(
                                modifier = Modifier.onFocusChanged { refineFocused = it.hasFocus },
                                refinements = refinements,
                                onSortClick = { refinementSheet = SearchRefinementSheet.SORT },
                                onFiltersClick = { refinementSheet = SearchRefinementSheet.FILTERS },
                                sortFocusRequester = sortFocusRequester,
                                filtersFocusRequester = filtersFocusRequester
                            )
                        }
                    }
                    if (showCheckBar) {
                        StreamCheckBar(
                            state = channelChecks.barStateFor(checkableChannels),
                            onStart = { channelChecks.onStart(checkableChannels) },
                            onStop = channelChecks.onStop,
                            // Room for the focus ring under the tab pills.
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = LocalAppSpacing.current.xs)
                                .onFocusChanged { checkFocused = it.hasFocus },
                            buttonModifier = Modifier
                                .focusRequester(checkFocusRequester)
                                .focusProperties {
                                    up = if (selectedTabTarget.isComposed()) selectedTabFocus else FocusRequester.Default
                                }
                        )
                    }
                    SearchStatusNotice(
                        indexProgress = viewModel.searchIndexProgress,
                        catalogIndexing = hasResults && uiState.catalogCompleteness == CatalogCompleteness.INDEXING
                    )
                    // Fades the rows at the edges they scroll under with backdrop-coloured strips, not an offscreen mask
                    // over the whole results pane (about 7 ms of TV GPU time on the Movies list in PR 5).
                    val fadeBackdropAt = rememberBrowseFadeBackdrop()
                    FocusSafeLazyColumn(
                        state = resultsListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .bleedHorizontally(FocusOverflowPadding)
                            .focusRequester(resultsFocusRequester)
                            .onFocusChanged { resultsFocused = it.hasFocus }
                            .focusProperties {
                                exit = { direction ->
                                    when (direction) {
                                        // Up from the top row goes to the channel check, or without one to the
                                        // selected tab, not to whatever is nearest.
                                        FocusDirection.Up -> when {
                                            showCheckBar -> checkFocusRequester
                                            selectedTabTarget.isComposed() -> selectedTabFocus
                                            else -> FocusRequester.Default
                                        }
                                        // The results are the last row and the last column of the page: Down and the
                                        // end side stay put instead of jumping to the recents or to Sort.
                                        FocusDirection.Down -> FocusRequester.Cancel
                                        resultsEndDirection -> FocusRequester.Cancel
                                        else -> FocusRequester.Default
                                    }
                                }
                            }
                            .focusGroup(),
                        verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs),
                        contentPadding = PaddingValues(
                            start = FocusOverflowPadding,
                            end = FocusOverflowPadding,
                            bottom = LocalAppSpacing.current.xs
                        ),
                        fadeHeight = LocalAppSpacing.current.md,
                        fadeBackdropAt = fadeBackdropAt
                    ) {
                        when {
                            !uiState.hasActiveProvider -> {
                                item {
                                    SearchMessageState(
                                        title = stringResource(R.string.search_no_provider_title),
                                        subtitle = stringResource(R.string.search_no_provider_subtitle)
                                    )
                                }
                            }

                            !uiState.isQuerySearchable -> {
                                item {
                                    SearchMessageState(
                                        title = stringResource(R.string.search_type_to_search),
                                        subtitle = stringResource(R.string.search_command_subtitle)
                                    )
                                }
                            }

                            uiState.isLoading -> {
                                item {
                                    SearchMessageState(
                                        title = stringResource(R.string.search_loading_title),
                                        subtitle = stringResource(R.string.search_loading_subtitle)
                                    )
                                }
                            }

                            filteredEmpty -> {
                                item {
                                    Column {
                                        SearchMessageState(
                                            title = stringResource(R.string.search_no_results_title),
                                            subtitle = stringResource(R.string.search_no_results_filtered)
                                        )
                                        SearchFilteredEmptyAction(
                                            activeFilters = refinements.filters.activeCount,
                                            focusRequester = removeFiltersFocusRequester,
                                            onRemoveFilters = {
                                                // The button disappears with the empty state, so hand focus to a button that stays.
                                                filtersFocusRequester.requestFocusSafely(tag = "SearchScreen", target = "Filters button")
                                                viewModel.applyFilters(SearchFilters())
                                            }
                                        )
                                    }
                                }
                            }

                            uiState.isEmpty && uiState.hasSearchError -> {
                                item {
                                    SearchMessageState(
                                        title = stringResource(R.string.search_error_title),
                                        subtitle = stringResource(R.string.search_error_subtitle)
                                    )
                                }
                            }

                            uiState.isEmpty -> {
                                item {
                                    Column {
                                        SearchMessageState(
                                            title = stringResource(R.string.search_no_results_title),
                                            subtitle = stringResource(R.string.search_no_results, query)
                                        )
                                        if (uiState.offersLaterProgrammes) {
                                            Box(
                                                modifier = Modifier.fillMaxWidth().padding(top = LocalAppSpacing.current.md),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                SearchLookLaterButton(onClick = ::lookLater)
                                            }
                                        }
                                    }
                                }
                            }

                            else -> {
                                if (uiState.catalogCompleteness.canBuildCompleteIndex) {
                                    item {
                                        SearchCatalogNotice(
                                            completeness = uiState.catalogCompleteness,
                                            onBuildCompleteIndex = viewModel::buildCompleteStalkerSearchIndex,
                                            modifier = Modifier.trackResultRow(0, ::onResultRowFocused)
                                        )
                                    }
                                }

                                val offerRows = if (showsLaterOffer) 1 else 0
                                if (showsLaterOffer) {
                                    item {
                                        SearchNothingOnNow(
                                            onLookLater = ::lookLater,
                                            modifier = Modifier.trackResultRow(0, ::onResultRowFocused)
                                        )
                                    }
                                }

                                if (selectedTab == SearchTab.ALL) {
                                    channelGroups.forEachIndexed { groupIndex, group ->
                                        item {
                                            SearchResultRail(
                                                title = stringResource(uiState.titleOf(group)),
                                                items = group.channels.take(SearchRailLimit),
                                                keySelector = { it.id },
                                                onColumnFocused = ::onResultColumnFocused,
                                                onSeeAll = seeAllFor(group.channels.size, SearchTab.LIVE),
                                                ranking = channelRanking,
                                                modifier = Modifier.trackResultRow(offerRows + groupIndex, ::onResultRowFocused)
                                            ) { channel ->
                                                val channelLocked = isLocked(
                                                    providerId = channel.providerId,
                                                    categoryId = channel.categoryId,
                                                    isAdult = channel.isAdult,
                                                    isUserProtected = channel.isUserProtected
                                                )
                                                ProviderLabeled(
                                                    label = uiState.providerLabel(channel.providerId, uiState.channelsSpanProviders),
                                                    modifier = Modifier.returnTarget(group.keyOf(channel))
                                                ) {
                                                    ChannelCard(
                                                        channel = channel,
                                                        nowMs = nowMs,
                                                        isLocked = channelLocked,
                                                        isRecording = channel.id in recordingChannelIds,
                                                        isScheduledRecording = channel.id in scheduledChannelIds,
                                                        guideMatch = group.programs[channel.id],
                                                        checkBadge = channelChecks.badgeFor(channel),
                                                        onClick = {
                                                            openedResult = group.keyOf(channel)
                                                            activateChannel(channel, group.guideTarget(channel), channelLocked)
                                                        },
                                                        onLongClick = { showChannelActions(channel) }
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (uiState.movies.isNotEmpty()) {
                                        item {
                                            SearchResultRail(
                                                title = stringResource(R.string.search_movies),
                                                items = uiState.movies.subList(0, minOf(uiState.movies.size, SearchRailLimit)),
                                                keySelector = { it.id },
                                                onColumnFocused = ::onResultColumnFocused,
                                                onSeeAll = seeAllFor(uiState.movies.size, SearchTab.MOVIES),
                                                modifier = Modifier.trackResultRow(
                                                    offerRows + channelGroups.size,
                                                    ::onResultRowFocused
                                                )
                                            ) { movie ->
                                                val movieLocked = isLocked(
                                                    providerId = movie.providerId,
                                                    categoryId = movie.categoryId,
                                                    isAdult = movie.isAdult,
                                                    isUserProtected = movie.isUserProtected
                                                )
                                                ProviderLabeled(
                                                    label = uiState.providerLabel(movie.providerId, uiState.moviesSpanProviders),
                                                    modifier = Modifier.returnTarget(movieResultKey(movie.id))
                                                ) {
                                                    MovieCard(
                                                        movie = movie,
                                                        isLocked = movieLocked,
                                                        onClick = {
                                                            openedResult = movieResultKey(movie.id)
                                                            if (movieLocked) {
                                                                pendingMovie = movie
                                                                showPinDialog = true
                                                            } else {
                                                                onMovieClick(movie)
                                                            }
                                                        },
                                                        onLongClick = { showMovieActions(movie) }
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (uiState.series.isNotEmpty()) {
                                        item {
                                            SearchResultRail(
                                                title = stringResource(R.string.search_series),
                                                items = uiState.series.subList(0, minOf(uiState.series.size, SearchRailLimit)),
                                                keySelector = { it.id },
                                                onColumnFocused = ::onResultColumnFocused,
                                                onSeeAll = seeAllFor(uiState.series.size, SearchTab.SERIES),
                                                modifier = Modifier.trackResultRow(
                                                    offerRows + channelGroups.size +
                                                        (if (uiState.movies.isNotEmpty()) 1 else 0),
                                                    ::onResultRowFocused
                                                )
                                            ) { seriesItem ->
                                                val seriesLocked = isLocked(
                                                    providerId = seriesItem.providerId,
                                                    categoryId = seriesItem.categoryId,
                                                    isAdult = seriesItem.isAdult,
                                                    isUserProtected = seriesItem.isUserProtected
                                                )
                                                ProviderLabeled(
                                                    label = uiState.providerLabel(seriesItem.providerId, uiState.seriesSpanProviders),
                                                    modifier = Modifier.returnTarget(seriesResultKey(seriesItem.id))
                                                ) {
                                                    SeriesCard(
                                                        series = seriesItem,
                                                        isLocked = seriesLocked,
                                                        onClick = {
                                                            openedResult = seriesResultKey(seriesItem.id)
                                                            if (seriesLocked) {
                                                                pendingSeries = seriesItem
                                                                showPinDialog = true
                                                            } else {
                                                                onSeriesClick(seriesItem)
                                                            }
                                                        },
                                                        onLongClick = { showSeriesActions(seriesItem) }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    // The groups of the Live TV tab have headings of their own.
                                    if (selectedTab != SearchTab.LIVE) item {
                                        SectionHeader(
                                            title = when (selectedTab) {
                                                SearchTab.ALL -> stringResource(R.string.search_all)
                                                SearchTab.LIVE -> stringResource(R.string.search_live_tv)
                                                SearchTab.MOVIES -> stringResource(R.string.search_movies)
                                                SearchTab.SERIES -> stringResource(R.string.search_series)
                                            }
                                        )
                                    }

                                    when (selectedTab) {
                                        SearchTab.ALL -> Unit
                                        SearchTab.LIVE -> channelGroups.forEachIndexed { groupIndex, group ->
                                            item(contentType = "search_live_header") {
                                                SectionHeader(title = stringResource(uiState.titleOf(group)))
                                            }
                                            itemsIndexed(
                                                items = group.channels.chunked(channelColumns),
                                                key = { _, row -> group.kind.name + row.joinToString("-") { it.id.toString() } },
                                                contentType = { _, _ -> "search_live_row" }
                                            ) { rowIndex, row ->
                                                SearchChannelGridRow(
                                                    modifier = Modifier.trackResultRow(offerRows + groupIndex + rowIndex, ::onResultRowFocused),
                                                    onColumnFocused = ::onResultColumnFocused,
                                                    channels = row,
                                                    columns = channelColumns,
                                                    firstFocusRequester = firstChannelFocusRequester.takeIf { groupIndex == 0 && rowIndex == 0 },
                                                    itemModifier = { channel -> Modifier.returnTarget(group.keyOf(channel)) },
                                                    nowMs = nowMs,
                                                    guidePrograms = group.programs,
                                                    checkBadge = channelChecks::badgeFor,
                                                    providerLabel = { channel ->
                                                        uiState.providerLabel(channel.providerId, uiState.channelsSpanProviders)
                                                    },
                                                    isLocked = { channel ->
                                                        isLocked(
                                                            providerId = channel.providerId,
                                                            categoryId = channel.categoryId,
                                                            isAdult = channel.isAdult,
                                                            isUserProtected = channel.isUserProtected
                                                        )
                                                    },
                                                    onChannelClick = { channel, locked ->
                                                        openedResult = group.keyOf(channel)
                                                        activateChannel(channel, group.guideTarget(channel), locked)
                                                    },
                                                    onChannelLongClick = { channel -> showChannelActions(channel) }
                                                )
                                            }
                                        }

                                        SearchTab.MOVIES -> itemsIndexed(
                                            items = movieRows,
                                            key = { _, row -> row.joinToString("-") { it.id.toString() } },
                                            contentType = { _, _ -> "search_movie_row" }
                                        ) { rowIndex, row ->
                                            SearchMovieGridRow(
                                                modifier = Modifier.trackResultRow(rowIndex, ::onResultRowFocused),
                                                onColumnFocused = ::onResultColumnFocused,
                                                movies = row,
                                                columns = posterColumns,
                                                providerLabel = { movie ->
                                                    uiState.providerLabel(movie.providerId, uiState.moviesSpanProviders)
                                                },
                                                isLocked = { movie ->
                                                    isLocked(
                                                        providerId = movie.providerId,
                                                        categoryId = movie.categoryId,
                                                        isAdult = movie.isAdult,
                                                        isUserProtected = movie.isUserProtected
                                                    )
                                                },
                                                itemModifier = { movie -> Modifier.returnTarget(movieResultKey(movie.id)) },
                                                onMovieClick = { movie, locked ->
                                                    openedResult = movieResultKey(movie.id)
                                                    if (locked) {
                                                        pendingMovie = movie
                                                        showPinDialog = true
                                                    } else {
                                                        onMovieClick(movie)
                                                    }
                                                },
                                                onMovieLongClick = { movie -> showMovieActions(movie) }
                                            )
                                        }

                                        SearchTab.SERIES -> itemsIndexed(
                                            items = seriesRows,
                                            key = { _, row -> row.joinToString("-") { it.id.toString() } },
                                            contentType = { _, _ -> "search_series_row" }
                                        ) { rowIndex, row ->
                                            SearchSeriesGridRow(
                                                modifier = Modifier.trackResultRow(rowIndex, ::onResultRowFocused),
                                                onColumnFocused = ::onResultColumnFocused,
                                                seriesItems = row,
                                                columns = posterColumns,
                                                providerLabel = { seriesItem ->
                                                    uiState.providerLabel(seriesItem.providerId, uiState.seriesSpanProviders)
                                                },
                                                isLocked = { seriesItem ->
                                                    isLocked(
                                                        providerId = seriesItem.providerId,
                                                        categoryId = seriesItem.categoryId,
                                                        isAdult = seriesItem.isAdult,
                                                        isUserProtected = seriesItem.isUserProtected
                                                    )
                                                },
                                                itemModifier = { seriesItem -> Modifier.returnTarget(seriesResultKey(seriesItem.id)) },
                                                onSeriesClick = { seriesItem, locked ->
                                                    openedResult = seriesResultKey(seriesItem.id)
                                                    if (locked) {
                                                        pendingSeries = seriesItem
                                                        showPinDialog = true
                                                    } else {
                                                        onSeriesClick(seriesItem)
                                                    }
                                                },
                                                onSeriesLongClick = { seriesItem -> showSeriesActions(seriesItem) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            )
            // A band of its own under the panes: the legend never covers the rows being moved through, and the band
            // is always reserved so the panes do not jump when results appear or clear.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(LocalAppSpacing.current.let { it.lg + it.xxs }),
                contentAlignment = Alignment.CenterStart
            ) {
                // The result-side hints need results; the field and input-pane hints are useful before the first search too.
                val relevant = hintContext != null &&
                    (hasResults || hintContext == SearchHintContext.FIELD || hintContext == SearchHintContext.LEFT_PANE)
                if (relevant && hintContext != null) {
                    SearchRemoteHints(
                        context = hintContext,
                        upLeadsToCheck = showCheckBar,
                        atRowStart = resultAtRowStart,
                        hasResults = hasResults,
                        keyboardVisible = WindowInsets.isImeVisible
                    )
                }
            }
        }
    }
}

private fun movieResultKey(id: Long) = "MOVIE-$id"
private fun seriesResultKey(id: Long) = "SERIES-$id"

/** Without the guide there is one group, which is simply the Live TV results. */
@StringRes
internal fun SearchUiState.titleOf(group: SearchChannelGroup): Int =
    if (guideSearched) group.kind.titleRes else R.string.search_live_tv

private enum class SearchHintContext { FIELD, LEFT_PANE, TABS, REFINE, TOP_RESULT, RESULTS }

// A key is its label, or an icon when the remote prints a symbol (Back); the label then doubles as the content description.
private class SearchHintKey(
    @StringRes val labelRes: Int,
    val icon: ImageVector? = null,
    val onClick: (() -> Unit)? = null
)

/** Widens the node by [extra] on both sides while keeping its place; pair it with equal horizontal content padding. */
private fun Modifier.bleedHorizontally(extra: Dp): Modifier = layout { measurable, constraints ->
    val extraPx = extra.roundToPx()
    val placeable = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth + extraPx * 2))
    layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(-extraPx, 0) }
}

private fun Modifier.trackResultColumn(column: Int, onFocused: (atStart: Boolean) -> Unit): Modifier =
    onFocusChanged { if (it.hasFocus) onFocused(column == 0) }

private fun Modifier.trackResultRow(row: Int, onFocused: (Int) -> Unit): Modifier =
    onFocusChanged { if (it.hasFocus) onFocused(row) }

/**
 * Remote key legend in the band under the panes. What it lists follows the focus: on the top result row Up leads to
 * Sort and filters and Down moves on, lower down Up and Down just browse. Each key is clickable with a pointer and does
 * what the D-pad key does. It is not a focus stop, so D-pad order and Back are untouched. Left becomes Right in RTL
 * because the input pane sits at the start edge.
 */
@Composable
private fun SearchRemoteHints(
    context: SearchHintContext,
    upLeadsToCheck: Boolean,
    hasResults: Boolean,
    keyboardVisible: Boolean,
    atRowStart: Boolean,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    val focusManager = LocalFocusManager.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val ok = SearchHintKey(R.string.search_hint_key_ok)
    val back = SearchHintKey(R.string.search_hint_key_back, icon = Icons.AutoMirrored.Filled.ArrowBack)
    val up = SearchHintKey(R.string.search_hint_key_up) { focusManager.moveFocus(FocusDirection.Up) }
    val down = SearchHintKey(R.string.search_hint_key_down) { focusManager.moveFocus(FocusDirection.Down) }
    val side = SearchHintKey(if (rtl) R.string.search_hint_key_right else R.string.search_hint_key_left) {
        focusManager.moveFocus(if (rtl) FocusDirection.Right else FocusDirection.Left)
    }
    // From the input pane the results are the other way round: Right in LTR, Left in RTL.
    val toResults = SearchHintKey(if (rtl) R.string.search_hint_key_left else R.string.search_hint_key_right) {
        focusManager.moveFocus(if (rtl) FocusDirection.Left else FocusDirection.Right)
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing.lg),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (context) {
            SearchHintContext.TOP_RESULT -> {
                SearchRemoteHint(listOf(ok), R.string.search_hint_action_open)
                SearchRemoteHint(
                    listOf(up),
                    if (upLeadsToCheck) com.streamvault.core.ui.R.string.stream_check_start else R.string.search_hint_action_up
                )
                SearchRemoteHint(listOf(down), R.string.search_hint_action_more)
                SearchRowHints(side, toResults, atRowStart)
            }
            SearchHintContext.RESULTS -> {
                SearchRemoteHint(listOf(ok), R.string.search_hint_action_open)
                SearchRemoteHint(listOf(up, down), R.string.search_hint_action_browse)
                SearchRowHints(side, toResults, atRowStart)
            }
            SearchHintContext.FIELD -> if (keyboardVisible) {
                SearchRemoteHint(listOf(back), R.string.search_hint_action_keyboard_close)
            } else {
                SearchRemoteHint(listOf(ok), R.string.search_hint_action_type)
                // Without results Down leads to the recents, not to a result.
                if (hasResults) SearchRemoteHint(listOf(down), R.string.search_hint_action_first)
            }
            SearchHintContext.LEFT_PANE -> {
                SearchRemoteHint(listOf(ok), R.string.search_hint_action_select)
                if (hasResults) SearchRemoteHint(listOf(toResults), R.string.search_hint_action_results)
            }
            SearchHintContext.TABS -> {
                SearchRemoteHint(listOf(ok), R.string.search_hint_action_select)
                SearchRemoteHint(listOf(down), R.string.search_hint_action_results)
            }
            SearchHintContext.REFINE -> {
                SearchRemoteHint(listOf(ok), R.string.search_hint_action_open)
                SearchRemoteHint(listOf(down), R.string.search_hint_action_results)
            }
        }
    }
}

/** First card: Left leaves for the input pane and Right moves on. Further along both keys just browse the row. */
@Composable
private fun SearchRowHints(side: SearchHintKey, toResults: SearchHintKey, atRowStart: Boolean) {
    if (atRowStart) {
        SearchRemoteHint(listOf(side), R.string.search_hint_action_side)
        SearchRemoteHint(listOf(toResults), R.string.search_hint_action_row)
    } else {
        SearchRemoteHint(listOf(side, toResults), R.string.search_hint_action_row)
    }
}

@Composable
private fun SearchRemoteHint(keys: List<SearchHintKey>, @StringRes actionRes: Int, labelMaxLines: Int = 1) {
    val spacing = LocalAppSpacing.current
    val labelClick = keys.singleOrNull()?.onClick
    Row(verticalAlignment = Alignment.CenterVertically) {
        keys.forEach { key -> SearchHintKeyCap(key) }
        Text(
            text = stringResource(actionRes),
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            maxLines = labelMaxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(start = spacing.xs)
                .then(if (labelClick != null) Modifier.mouseClickable(onClick = labelClick) else Modifier)
        )
    }
}

@Composable
private fun SearchHintKeyCap(key: SearchHintKey) {
    val spacing = LocalAppSpacing.current
    val capModifier = Modifier
        .padding(end = spacing.xxs)
        .background(AppColors.ControlContainer, BrowseShapes.Control)
        .then(
            if (key.onClick != null) {
                Modifier
                    .semantics { role = Role.Button }
                    .mouseClickable(onClick = key.onClick)
            } else {
                Modifier
            }
        )
        .padding(horizontal = spacing.xs, vertical = spacing.xxs)
    if (key.icon != null) {
        Icon(
            imageVector = key.icon,
            contentDescription = stringResource(key.labelRes),
            tint = AppColors.TextPrimary,
            modifier = capModifier.size(18.dp)
        )
    } else {
        Text(
            text = stringResource(key.labelRes),
            style = MaterialTheme.typography.bodyMedium,
            color = AppColors.TextPrimary,
            maxLines = 1,
            modifier = capModifier
        )
    }
}

// Width of the input and recents column. Results get the rest of the row, so the grids size from it.
private val SearchInputPaneWidth = 240.dp
private val SearchPaneGap = 24.dp
private const val REMOVE_FILTERS_FOCUS_TIMEOUT_MS = 1_000L

// Most items an All-tab rail shows; a section with more ends its rail with a See all card.
private const val SearchRailLimit = 18

// Poster pages fit as many columns as keep a poster at least this wide, up to five. The poster fills its column.
private const val SearchPosterMinWidthDp = 118

// Channel pages use two columns of rows once the pane is wide enough for two readable rows.
private const val SearchTwoColumnMinWidthDp = 560

// The cards' own shape; a column's height follows its width.
private const val PosterAspectRatio = 2f / 3f

private enum class SearchRefinementSheet { SORT, FILTERS }

@Composable
private fun SearchPanes(
    inputPane: @Composable () -> Unit,
    resultsPane: @Composable () -> Unit,
    modifier: Modifier = Modifier.fillMaxSize()
) {
    if (isPortraitLayout()) {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            inputPane()
            Column(modifier = Modifier.weight(1f)) { resultsPane() }
        }
    } else {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(SearchPaneGap)
        ) {
            Box(modifier = Modifier.width(SearchInputPaneWidth)) { inputPane() }
            Column(modifier = Modifier.weight(1f)) { resultsPane() }
        }
    }
}

@Composable
private fun SearchInputPane(
    query: String,
    hasResults: Boolean,
    recentQueries: List<String>,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onRecentQuerySelected: (String) -> Unit,
    onClearRecentQueries: () -> Unit,
    /** Null when there is no live source, and so no guide to search. */
    guideOptions: SearchGuideOptions?,
    onIncludeGuideChange: (Boolean) -> Unit,
    onGuideUpcomingChange: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    resultsFocusRequester: FocusRequester,
    selectedStateLabel: String,
    onFieldFocusChanged: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SearchInput(
            value = query,
            onValueChange = onQueryChange,
            placeholder = stringResource(R.string.search_field_hint),
            focusRequester = focusRequester,
            onSearch = onSearch,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .onFocusChanged { onFieldFocusChanged(it.hasFocus) }
                // With results on screen, Down skips the recents and lands on the first result. A focusProperties
                // redirect does not reach the field's innermost focus target, so the key is handled here.
                .onPreviewKeyEvent { event ->
                    val jumpToResults = hasResults && event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown
                    if (jumpToResults) resultsFocusRequester.requestFocus()
                    jumpToResults
                }
        )
        if (guideOptions != null) {
            SearchGuideControls(
                options = guideOptions,
                onEnabledChange = onIncludeGuideChange,
                onUpcomingChange = onGuideUpcomingChange
            )
        }
        if (recentQueries.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.search_recent_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary
                )
                SearchPill(
                    text = stringResource(R.string.search_clear_history),
                    selected = false,
                    compact = true,
                    onClick = onClearRecentQueries
                )
            }
            recentQueries.forEach { recentQuery ->
                key(recentQuery) {
                    val recentQueryDescription = stringResource(R.string.a11y_recent_search, recentQuery)
                    val isCurrent = recentQuery.equals(query, ignoreCase = true)
                    SearchRecentRow(
                        text = recentQuery,
                        onClick = { onRecentQuerySelected(recentQuery) },
                        modifier = Modifier.semantics {
                            contentDescription = recentQueryDescription
                            if (isCurrent) {
                                selected = true
                                stateDescription = selectedStateLabel
                            }
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SearchRecentRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    TvClickableSurface(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = selectableSurfaceColors(selected = false),
        border = selectableFocusBorder(shape)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SearchScopeTabs(
    listState: LazyListState,
    selectedTabFocus: FocusRequester,
    selectedTab: SearchTab,
    hiddenTabs: Set<SearchTab>,
    tabCounts: Map<SearchTab, Int>?,
    onTabSelected: (SearchTab) -> Unit,
    selectedStateLabel: String,
    modifier: Modifier = Modifier
) {
    val visibleTabs = remember(hiddenTabs) { SearchTab.entries.filterNot { it in hiddenTabs } }
    FocusSafeLazyRow(
        state = listState,
        // Entering the tabs lands on the selected scope (focus landing rule).
        modifier = modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .enterOnActiveItem(
                ActiveRowTarget(selectedTabFocus, visibleTabs.indexOf(selectedTab).coerceAtLeast(0), listState)
            ),
        horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xxs)
    ) {
        items(visibleTabs, key = { it.name }) { tab ->
            val name = stringResource(tab.titleRes)
            val count = tabCounts?.get(tab)
            val label = when {
                count == null -> name
                count >= MAX_SEARCH_RESULTS_PER_SECTION ->
                    stringResource(R.string.search_results_count_capped, name, MAX_SEARCH_RESULTS_PER_SECTION)
                else -> stringResource(R.string.search_results_count, name, count)
            }
            SearchPill(
                text = label,
                selected = tab == selectedTab,
                onClick = { onTabSelected(tab) },
                // Four chips with counts must fit beside Sort and Filters.
                horizontalPadding = LocalAppSpacing.current.sm,
                modifier = Modifier
                    .then(if (tab == selectedTab) Modifier.focusRequester(selectedTabFocus) else Modifier)
                    .semantics {
                        selected = tab == selectedTab
                        if (tab == selectedTab) {
                            stateDescription = selectedStateLabel
                        }
                    }
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SearchPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    horizontalPadding: Dp = 16.dp
) {
    TvClickableSurface(
        modifier = modifier,
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = selectableSurfaceColors(selected),
        border = selectableFocusBorder(CircleShape)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(
                horizontal = if (compact) 12.dp else horizontalPadding,
                vertical = if (compact) 8.dp else 10.dp
            ),
            style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun <T : Any> SearchResultRail(
    title: String,
    items: List<T>,
    keySelector: (T) -> Any,
    onColumnFocused: (atStart: Boolean) -> Unit,
    onSeeAll: (() -> Unit)?,
    modifier: Modifier = Modifier,
    ranking: Map<ChannelCheckKey, ChannelCheckState.Verdict> = emptyMap(),
    itemContent: @Composable (T) -> Unit
) {
    val rowState = rememberLazyListState()
    val firstItemFocusRequester = remember { FocusRequester() }
    var railFocused by remember { mutableStateOf(false) }
    ShowBestChannelAfterCheck(
        ranking = ranking,
        channelFocused = { railFocused },
        scrollToStart = { rowState.requestScrollToItem(0) },
        firstChannel = firstItemFocusRequester
    )
    Box(modifier = modifier.onFocusChanged { railFocused = it.hasFocus }) {
        // No inset, so the rail starts under the scope pills; the pane gap above is kept small for the same reason.
        CategoryRow(
            title = title,
            items = items,
            keySelector = keySelector,
            onSeeAll = onSeeAll,
            contentInset = 0.dp,
            headerTopPadding = LocalAppSpacing.current.xs,
            rowState = rowState,
            firstItemFocusRequester = firstItemFocusRequester,
            onItemFocused = { item -> onColumnFocused(item == items.firstOrNull()) }
        ) { item ->
            itemContent(item)
        }
    }
}

/**
 * A finished check sorts the channels by quality ([ranking] changes): the list then shows its start, where the best
 * ones are. If focus was on a channel it moves to the best one, because its own card may be gone from view.
 */
@Composable
private fun ShowBestChannelAfterCheck(
    ranking: Map<ChannelCheckKey, ChannelCheckState.Verdict>,
    channelFocused: () -> Boolean,
    scrollToStart: () -> Unit,
    firstChannel: FocusRequester
) {
    var shownRanking by remember { mutableStateOf(ranking) }
    // Read before the new order is laid out: a card that leaves the list takes the focus with it.
    val hadFocus = remember(ranking) { channelFocused() }
    LaunchedEffect(ranking) {
        if (ranking == shownRanking) return@LaunchedEffect
        shownRanking = ranking
        scrollToStart()
        if (!hadFocus) return@LaunchedEffect
        withFrameNanos { }
        firstChannel.requestFocusSafely(tag = "SearchScreen", target = "Best channel")
    }
}

/**
 * A result card with its provider's name under it (text, not colour, tells the sources apart). The column is as
 * wide as the card, and the name is cut with an ellipsis rather than widening it.
 */
@Composable
private fun ProviderLabeled(label: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (label == null) {
        Box(modifier = modifier) { content() }
        return
    }
    Column(modifier = modifier.width(IntrinsicSize.Min)) {
        content()
        ProviderLabelText(label, Modifier.fillMaxWidth())
    }
}

@Composable
private fun ProviderLabelText(label: String?, modifier: Modifier = Modifier) {
    if (label == null) return
    Text(
        text = label,
        style = MaterialTheme.typography.bodySmall,
        color = AppColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(top = LocalAppSpacing.current.xxs)
    )
}

@Composable
private fun SearchChannelGridRow(
    channels: List<Channel>,
    columns: Int,
    nowMs: Long,
    guidePrograms: Map<Long, Program>,
    checkBadge: (Channel) -> StreamCheckBadge?,
    providerLabel: (Channel) -> String?,
    isLocked: (Channel) -> Boolean,
    onChannelClick: (Channel, Boolean) -> Unit,
    onChannelLongClick: (Channel) -> Unit,
    onColumnFocused: (atStart: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    itemModifier: (Channel) -> Modifier = { Modifier },
    firstFocusRequester: FocusRequester? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)
    ) {
        channels.forEachIndexed { column, channel ->
            val locked = isLocked(channel)
            val focusTarget = if (column == 0 && firstFocusRequester != null) Modifier.focusRequester(firstFocusRequester) else Modifier
            Box(modifier = Modifier.weight(1f).then(focusTarget).then(itemModifier(channel)).trackResultColumn(column, onColumnFocused)) {
                LiveChannelRowSurface(
                    channel = channel,
                    nowMs = nowMs,
                    sourceBadgeLabel = providerLabel(channel),
                    isLocked = locked,
                    checkBadge = checkBadge(channel).takeUnless { locked },
                    onClick = { onChannelClick(channel, locked) },
                    onLongClick = { onChannelLongClick(channel) },
                    guideMatch = guidePrograms[channel.id]
                )
            }
        }
        // A short last row keeps its rows the width of the others.
        repeat(columns - channels.size) { Spacer(modifier = Modifier.weight(1f)) }
    }
}

@Composable
private fun SearchMovieGridRow(
    movies: List<Movie>,
    columns: Int,
    providerLabel: (Movie) -> String?,
    isLocked: (Movie) -> Boolean,
    onMovieClick: (Movie, Boolean) -> Unit,
    onMovieLongClick: (Movie) -> Unit,
    onColumnFocused: (atStart: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    itemModifier: (Movie) -> Modifier = { Modifier }
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.sm)
    ) {
        movies.forEachIndexed { column, movie ->
            val locked = isLocked(movie)
            Column(modifier = Modifier.weight(1f).then(itemModifier(movie)).trackResultColumn(column, onColumnFocused)) {
                Box(modifier = Modifier.fillMaxWidth().aspectRatio(PosterAspectRatio)) {
                    MovieCard(
                        movie = movie,
                        isLocked = locked,
                        onClick = { onMovieClick(movie, locked) },
                        onLongClick = { onMovieLongClick(movie) }
                    )
                }
                ProviderLabelText(providerLabel(movie), Modifier.fillMaxWidth())
            }
        }
        repeat(columns - movies.size) { Spacer(modifier = Modifier.weight(1f)) }
    }
}

@Composable
private fun SearchSeriesGridRow(
    seriesItems: List<Series>,
    columns: Int,
    providerLabel: (Series) -> String?,
    isLocked: (Series) -> Boolean,
    onSeriesClick: (Series, Boolean) -> Unit,
    onSeriesLongClick: (Series) -> Unit,
    onColumnFocused: (atStart: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    itemModifier: (Series) -> Modifier = { Modifier }
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.sm)
    ) {
        seriesItems.forEachIndexed { column, seriesItem ->
            val locked = isLocked(seriesItem)
            Column(modifier = Modifier.weight(1f).then(itemModifier(seriesItem)).trackResultColumn(column, onColumnFocused)) {
                Box(modifier = Modifier.fillMaxWidth().aspectRatio(PosterAspectRatio)) {
                    SeriesCard(
                        series = seriesItem,
                        isLocked = locked,
                        onClick = { onSeriesClick(seriesItem, locked) },
                        onLongClick = { onSeriesLongClick(seriesItem) }
                    )
                }
                ProviderLabelText(providerLabel(seriesItem), Modifier.fillMaxWidth())
            }
        }
        repeat(columns - seriesItems.size) { Spacer(modifier = Modifier.weight(1f)) }
    }
}


@Composable
fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = Primary,
        modifier = Modifier
            .padding(vertical = 8.dp)
            .semantics { heading() }
    )
}

/** The catalog itself is incomplete and the user can do something about it. */
private val CatalogCompleteness.canBuildCompleteIndex: Boolean
    get() = this == CatalogCompleteness.PARTIAL || this == CatalogCompleteness.TRUNCATED

/**
 * The one line of background work shown above the results. The search upgrade comes first: "catalog is being
 * indexed" says nearly the same, and a sync shows up as the reason the upgrade is paused.
 *
 * It sits outside the results list, so it stays through loading, results and "no matches", and coming or going
 * neither re-creates a row nor moves focus.
 */
@Composable
private fun SearchStatusNotice(indexProgress: StateFlow<SearchIndexProgress>, catalogIndexing: Boolean) {
    val progress = indexProgress.collectAsStateWithLifecycle()
    // Derived, so this recomposes only when the upgrade starts or ends and not on every progress step.
    val upgrading by remember(progress) { derivedStateOf { progress.value !is SearchIndexProgress.Ready } }
    val modifier = LocalAppSpacing.current.let { Modifier.padding(top = it.sm, bottom = it.xs) }
    when {
        upgrading -> SearchIndexNotice(indexProgress, modifier)
        catalogIndexing -> SearchCatalogNoticeText(CatalogCompleteness.INDEXING, modifier)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SearchCatalogNotice(
    completeness: CatalogCompleteness,
    onBuildCompleteIndex: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)
    ) {
        SearchCatalogNoticeText(completeness)
        // Secondary (rule 13): the results below are the screen's focus, so this stays below them in weight.
        TvMaterialButton(
            onClick = onBuildCompleteIndex,
            colors = secondaryButtonColors(),
            shape = ButtonDefaults.shape(shape = BrowseShapes.Control),
            border = focusRingButtonBorder(BrowseShapes.Control),
            scale = ButtonDefaults.scale(focusedScale = 1.03f)
        ) {
            Text(
                text = stringResource(R.string.search_build_complete_index),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SearchCatalogNoticeText(completeness: CatalogCompleteness, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(
            when (completeness) {
                CatalogCompleteness.INDEXING -> R.string.search_catalog_indexing
                CatalogCompleteness.TRUNCATED -> R.string.search_catalog_truncated
                CatalogCompleteness.PARTIAL -> R.string.search_catalog_downloaded_only
                CatalogCompleteness.COMPLETE -> R.string.search_catalog_complete
            }
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = AppColors.Warning,
        modifier = modifier
    )
}

@Composable
private fun SearchMessageState(
    title: String,
    subtitle: String
) {
    TvEmptyState(
        title = title,
        subtitle = subtitle,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    )
}

// ג”€ג”€ Long-press actions dialog ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SearchItemActionsDialog(
    title: String,
    isFavorite: Boolean,
    isProtected: Boolean,
    hasCategoryId: Boolean,
    isWatched: Boolean,
    onToggleWatched: (() -> Unit)?,
    onDismiss: () -> Unit,
    onToggleFavorite: () -> Unit,
    onHide: (() -> Unit)?,
    onToggleLock: (() -> Unit)?
) {
    if (currentAppLayout().isPhone) {
        SearchItemActionsSheetPhone(
            title = title,
            isFavorite = isFavorite,
            isProtected = isProtected,
            isWatched = isWatched,
            onToggleWatched = onToggleWatched,
            onDismiss = onDismiss,
            onToggleFavorite = onToggleFavorite,
            onHide = onHide,
            onToggleLock = onToggleLock
        )
        return
    }
    // Ghost-click debounce: ignore select key-up inherited from the long-press gesture
    var canInteract by remember { mutableStateOf(false) }
    val firstFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { firstFocusRequester.requestFocus() }
        delay(500)
        canInteract = true
    }

    val safeDismiss = { if (canInteract) onDismiss() }
    val blockOpenGesture = rememberDialogOpenGestureBlocker()

    Dialog(
        onDismissRequest = safeDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = BrowseShapes.Panel,
            colors = SurfaceDefaults.colors(containerColor = AppColors.SurfaceElevated),
            modifier = Modifier
                .width(360.dp)
                .padding(16.dp)
                .onPreviewKeyEvent(blockOpenGesture)
                .dialogPanel()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = AppColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    DetailCloseButton(
                        contentDescription = stringResource(R.string.search_actions_dismiss),
                        onClick = safeDismiss,
                        modifier = Modifier.mouseClickable(onClick = safeDismiss)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // ג”€ג”€ Favorite toggle ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€
                    SearchActionButton(
                        icon = Icons.Default.Star,
                        label = if (isFavorite) stringResource(R.string.search_actions_remove_favorite)
                                else stringResource(R.string.search_actions_add_favorite),
                        focusRequester = firstFocusRequester,
                        onClick = { if (canInteract) onToggleFavorite() }
                    )

                    if (onToggleWatched != null) {
                        SearchActionButton(
                            icon = watchedActionIcon(isWatched),
                            label = stringResource(if (isWatched) R.string.watched_unmark else R.string.watched_mark),
                            onClick = { if (canInteract) onToggleWatched() }
                        )
                    }

                    // ג”€ג”€ Hide category ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€
                    if (onHide != null) {
                        SearchActionButton(
                            icon = Icons.Default.Close,
                            label = stringResource(R.string.search_actions_hide_category),
                            onClick = { if (canInteract) onHide() }
                        )
                    } else {
                        SearchActionButton(
                            icon = Icons.Default.Close,
                            label = stringResource(R.string.search_actions_hide_no_category),
                            enabled = false,
                            onClick = {}
                        )
                    }

                    // ג”€ג”€ Parental lock toggle ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€ג”€
                    if (onToggleLock != null) {
                        SearchActionButton(
                            icon = Icons.Default.Lock,
                            label = if (isProtected) stringResource(R.string.search_actions_unlock)
                                    else stringResource(R.string.search_actions_lock),
                            onClick = { if (canInteract) onToggleLock() }
                        )
                    } else {
                        SearchActionButton(
                            icon = Icons.Default.Lock,
                            label = stringResource(R.string.search_actions_lock_no_category),
                            enabled = false,
                            onClick = {}
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SearchActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    enabled: Boolean = true
) {
    val baseModifier = modifier
        .fillMaxWidth()
        .then(
            if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier
        )
        .mouseClickable(onClick = onClick)

    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = baseModifier,
        colors = secondaryButtonColors(),
        shape = ButtonDefaults.shape(shape = BrowseShapes.Control),
        border = focusRingButtonBorder(BrowseShapes.Control),
        scale = ButtonDefaults.scale(focusedScale = 1f)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
