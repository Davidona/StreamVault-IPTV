package com.streamvault.feature.live.home

import kotlinx.coroutines.flow.drop
import com.streamvault.core.ui.localization.AppliedAppLocale
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.util.SearchableList
import com.streamvault.player.applyLivePlaybackQualityLimits
import com.streamvault.player.di.PreviewPlayerEngine
import com.streamvault.feature.live.api.LiveMultiViewStatusPort
import com.streamvault.feature.live.api.LivePreviewHandoffPort
import com.streamvault.feature.live.api.LivePreviewOrigin
import com.streamvault.feature.live.api.LivePreviewStreamPreparer
import com.streamvault.feature.live.preview.PreviewStreamHolder
import com.streamvault.feature.live.api.LiveSurfaceRefreshPort
import com.streamvault.domain.model.LiveCategoryOrder
import com.streamvault.domain.model.SaveLiveCategoryOrderResult
import com.streamvault.domain.policy.applyLiveCategorySections
import com.streamvault.domain.policy.LiveOrderDraft
import com.streamvault.domain.policy.mergeLiveOrderVisibleKeys
import com.streamvault.domain.policy.reconcileVisibleMembership
import com.streamvault.domain.policy.mergeLiveCategoryPositions
import com.streamvault.domain.policy.applyLiveChannelOrder
import com.streamvault.domain.policy.orderLiveChannels
import com.streamvault.domain.policy.effectiveMode
import com.streamvault.domain.policy.liveChannelOrderScope
import com.streamvault.domain.policy.combinedLiveChannelOrderScope
import com.streamvault.domain.policy.liveFavoritesOrderScope
import com.streamvault.domain.policy.liveCustomGroupOrderScope
import com.streamvault.domain.policy.liveOrderKeys
import com.streamvault.domain.policy.LiveChannelOrderSnapshot
import com.streamvault.domain.model.LiveChannelOrder
import com.streamvault.domain.model.LiveChannelOrderMode
import com.streamvault.domain.model.LiveChannelOrderScope
import com.streamvault.domain.repository.LiveChannelOrderRepository
import com.streamvault.domain.repository.LiveChannelOrderSaveResult
import com.streamvault.domain.policy.applyProviderCategoryDisplayPreferences
import com.streamvault.domain.playback.hasAnyRawId
import com.streamvault.domain.playback.orderedByRequestedRawIds
import com.streamvault.feature.live.presentation.model.guideLookupKey
import com.streamvault.feature.live.presentation.model.guideRowKey
import com.streamvault.feature.live.presentation.model.GuideCacheKey
import com.streamvault.feature.live.presentation.model.GuideCachePolicy
import com.streamvault.domain.model.LiveTvChannelMode
import com.streamvault.domain.model.LiveTvQuickFilterVisibilityMode
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.sync.ProviderSyncStateSource
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.ActiveLiveSourceOption
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CategorySortMode
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.searchNames
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.CombinedCategory
import com.streamvault.domain.model.CombinedM3uProfileMember
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Favorite
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.repository.CategoryRepository
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.FavoriteOrderSaveResult
import com.streamvault.domain.repository.LiveStreamProgramRequest
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.M3uClassificationRepository
import com.streamvault.domain.repository.M3uCategoryItem
import com.streamvault.domain.repository.M3uClassificationTarget
import com.streamvault.domain.repository.M3uSeriesAssignment
import com.streamvault.domain.util.SearchQueryRules
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import com.streamvault.domain.usecase.GetCustomCategories
import com.streamvault.domain.usecase.UnlockParentalCategory
import com.streamvault.domain.usecase.UnlockParentalCategoryCommand
import com.streamvault.player.PlaybackState
import com.streamvault.player.PlayerEngine
import com.streamvault.feature.live.presentation.home.HomePreviewUiState
import com.streamvault.feature.live.presentation.home.HomeUiState
import com.streamvault.feature.live.presentation.home.isLiveHomeChannelLocked
import dagger.hilt.android.lifecycle.HiltViewModel
import com.streamvault.feature.live.R
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import android.app.Application
import javax.inject.Provider as InjectProvider

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class HomeViewModel @Inject constructor(
    application: Application,
    private val providerRepository: ProviderRepository,
    private val combinedM3uRepository: CombinedM3uRepository,
    private val channelRepository: ChannelRepository,
    private val categoryRepository: CategoryRepository,
    private val liveChannelOrderRepository: LiveChannelOrderRepository,
    private val favoriteRepository: FavoriteRepository,
    private val preferencesRepository: PreferencesRepository,
    private val epgRepository: EpgRepository,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val m3uClassificationRepository: M3uClassificationRepository,
    private val getCustomCategories: GetCustomCategories,
    private val unlockParentalCategory: UnlockParentalCategory,
    private val parentalControlManager: ParentalControlManager,
    private val syncManager: ProviderSyncStateSource,
    private val tvInputChannelSyncManager: LiveSurfaceRefreshPort,
    private val multiViewStatusPort: LiveMultiViewStatusPort,
    private val livePreviewHandoffManager: LivePreviewHandoffPort,
    private val pluginManager: LivePreviewStreamPreparer,
    @param:PreviewPlayerEngine
    private val playerEngineProvider: InjectProvider<PlayerEngine>,
    private val liveWatchUsageRepository: com.streamvault.domain.repository.LiveWatchUsageRepository? = null,
    private val previewGate: com.streamvault.domain.manager.LivePreviewConnectionGate? = null
) : ViewModel() {
    private companion object {
        const val MIN_CHANNEL_SEARCH_QUERY_LENGTH = 2
        const val CHANNEL_PAGE_SIZE = 200
        const val CHANNEL_SEARCH_PAGE_SIZE = 300
        const val LOAD_MORE_THRESHOLD = 5
        const val ADAPTIVE_PREVIEW_REPRIME_DELAY_MS = 2_500L
        // One limit for both the Recent list and its sidebar count.
        const val RECENT_CHANNEL_LIMIT = 24
        const val EPG_WINDOW_BEHIND_MS = 60L * 60L * 1000L
        const val EPG_WINDOW_AHEAD_MS = 2L * 60L * 60L * 1000L
        // Refetch once the window has aged this much, so it always still covers now + 1h.
        const val EPG_WINDOW_REFETCH_MS = 60L * 60L * 1000L
        const val EPG_MIN_ROLLOVER_DELAY_MS = 15_000L
        // An empty window may only mean the guide is still downloading: ask again soon, less often each time.
        const val EPG_EMPTY_RETRY_MS = 60_000L
        const val EPG_EMPTY_RETRY_MAX_MS = 5L * 60L * 1000L
        // A channel whose provider request keeps failing is asked less and less often, down to this.
        const val EPG_FAILED_PAUSE_MAX_MS = 60L * 60L * 1000L
    }

    /** Test seam for the wall clock used by the now-playing selection. */
    internal var clock: () -> Long = System::currentTimeMillis
    /**
     * Test seam: off, the now-playing job selects once and stops instead of waiting for the next
     * programme boundary (tests on a real clock would otherwise never go idle).
     */
    internal var epgRolloverEnabled: Boolean = true
    /** Dispatcher for sorting and searching large channel lists off the main thread. */
    internal var computeDispatcher: CoroutineDispatcher = Dispatchers.Default
    /** Test seam: custom-order sort, run once per (channels, snapshot). */
    internal var channelSorter: (LiveChannelOrderSnapshot, List<Channel>) -> List<Channel> =
        { snapshot, channels -> snapshot.apply(channels) }

    private val channelOrdering = com.streamvault.domain.usecase.ObserveLiveChannelOrdering(
        providerRepository, liveChannelOrderRepository, preferencesRepository, liveWatchUsageRepository)
    private val appContext = application

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()
    private val _previewUiState = MutableStateFlow(HomePreviewUiState())
    val previewUiState: StateFlow<HomePreviewUiState> = _previewUiState.asStateFlow()
    val remoteShortcutPreferences = preferencesRepository.remoteShortcutPreferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), com.streamvault.domain.model.RemoteShortcutPreferences())

    private val _localChannels = MutableStateFlow<List<Channel>>(emptyList())
    // Asks for the stars and programmes to be applied again when the channel rows themselves did not change.
    private val _decorationRequests = MutableStateFlow(0)
    private val _channelBrowseLimit = MutableStateFlow(CHANNEL_PAGE_SIZE)
    private val _channelSearchLimit = MutableStateFlow(CHANNEL_SEARCH_PAGE_SIZE)
    private val _preferredInitialCategoryId = MutableStateFlow<Long?>(null)
    private val _visibleChannelWindow = MutableStateFlow<Set<Long>>(emptySet())
    private val _epgProgramMap = MutableStateFlow<Map<String, Program>>(emptyMap())
    private var epgJob: Job? = null
    private var epgChannels: List<Channel> = emptyList()
    private var epgScreenActive = true
    private data class EpgChannelKey(
        val id: Long, val providerId: Long, val streamId: Long, val epgChannelId: String?
    )
    private var loadChannelsJob: Job? = null
    // True from the request for a category's channels until its first list (or an error) arrives. Only that
    // result may end the loading state: before it, "not syncing" does not mean the category is empty.
    private var channelLoadPending = false
    // True while the category search or a quick filter hides the selected category and its
    // channel list was cleared. Showing the category again reloads its channels.
    private var selectedCategoryHiddenByFilter = false
    private var reorderLoadJob: Job? = null
    private var reorderSession: ChannelReorderSession? = null
    private data class ChannelReorderSession(
        val source: ActiveLiveSource?, val category: Category,
        val scope: LiveChannelOrderScope?, val saved: LiveChannelOrder,
        val original: List<Channel>,
        val baseKeys: List<String>,
        val orderKeySelector: (Channel) -> List<String> = { it.liveOrderKeys() },
        val favoriteSnapshot: List<Favorite>? = null,
        val favoriteProviderId: Long? = null,
        var draft: LiveOrderDraft = LiveOrderDraft.start(original.map { "${it.providerId}:${it.id}" }),
        var pickupDraft: LiveOrderDraft? = null
    )
    private var categoriesJob: Job? = null
    private var recentChannelsJob: Job? = null
    private var previewPlaybackJob: Job? = null
    private var previewErrorJob: Job? = null
    private var previewPlayerEngine: PlayerEngine? = null
    private val previewStreams = PreviewStreamHolder(pluginManager::stop)
    private var previewSessionVersion: Long = 0L
    // A preview handed back from the player for a channel the list does not hold (yet).
    private var offListPreviewChannelId: Long? = null
    private var combinedCategoriesById: Map<Long, CombinedCategory> = emptyMap()
    // The combined category unlocked with the PIN; its members are locked again when another one is picked.
    private var unlockedCombinedCategoryId: Long? = null
    // The member categories the shown combined category was loaded with.
    private var loadedCombinedMembers: Set<Pair<Long, Long>> = emptySet()
    private val sessionEmptyGuideKeys = mutableSetOf<GuideCacheKey>()
    private val persistedEmptyGuideKeys = mutableMapOf<Long, Map<String, Long>>()
    // Channels whose last now-playing request to the provider failed.
    private val failedGuideRequests = mutableMapOf<GuideCacheKey, FailedGuideRequest>()
    private data class FailedGuideRequest(val askAgainAt: Long, val pauseMs: Long)

    init {
        loadAllProviders()
        viewModelScope.launch {
            // Category names are resolved strings, so build them again in the new language.
            AppliedAppLocale.languageTag.drop(1).collect { reloadCategories() }
        }
        viewModelScope.launch {
            livePreviewHandoffManager.reverseHandoffOrigin.collect { origin ->
                if (origin == LivePreviewOrigin.HOME) {
                    resumePreviewFromHandoff()
                }
            }
        }
        viewModelScope.launch {
            multiViewStatusPort.status.collect { status ->
                _uiState.update {
                    it.copy(
                        multiviewChannelCount = status.channelCount,
                        multiviewSlotCapacity = status.slotCapacity
                    )
                }
            }
        }
        viewModelScope.launch {
            combine(
                combinedM3uRepository.getActiveLiveSource(),
                providerRepository.getActiveProvider()
            ) { activeSource, activeProvider ->
                Pair(
                    activeSource ?: activeProvider?.id?.let { ActiveLiveSource.ProviderSource(it) },
                    activeProvider
                )
            }.distinctUntilChanged { old, new ->
                old.first == new.first && old.second?.id == new.second?.id
            }.collectLatest { (activeSource, activeProvider) ->
                reorderLoadJob?.cancel()
                reorderSession = null
                _uiState.update { it.copy(isChannelReorderMode = false, reorderCategory = null, isSavingChannelOrder = false) }
                when (activeSource) {
                    is ActiveLiveSource.CombinedM3uSource -> {
                        val profile = combinedM3uRepository.getProfile(activeSource.profileId)
                        combinedCategoriesById = emptyMap()
                        _uiState.update {
                            it.copy(
                                provider = null,
                                activeLiveSource = activeSource,
                                activeLiveSourceTitle = profile?.name ?: appContext.getString(R.string.epg_source_combined_m3u),
                                isCombinedLiveSource = true,
                                categories = emptyList(),
                                recentChannels = emptyList(),
                                lastVisitedCategory = null,
                                selectedCategory = null,
                                filteredChannels = emptyList(),
                                hasChannels = false,
                                isLoading = false,
                                isCategoriesLoading = true,
                                errorMessage = null,
                                currentCombinedProfileMembers = profile?.members.orEmpty(),
                                selectedCombinedSourceProviderId = null
                            )
                        }
                        recentChannelsJob?.cancel()
                        recentChannelsJob = null
                        _localChannels.value = emptyList()
                        observeCombinedRecentChannels(currentCombinedProviderIds())
                        loadCombinedCategoriesAndChannels(activeSource.profileId)
                    }
                    is ActiveLiveSource.ProviderSource -> {
                        val provider = activeProvider?.takeIf { it.id == activeSource.providerId }
                            ?: providerRepository.getProvider(activeSource.providerId)
                            ?: return@collectLatest
                        parentalControlManager.clearUnlockedCategories(provider.id)
                        combinedCategoriesById = emptyMap()
                        _uiState.update {
                            it.copy(
                                provider = provider,
                                activeLiveSource = activeSource,
                                activeLiveSourceTitle = provider.name,
                                isCombinedLiveSource = false,
                                categories = emptyList(),
                                recentChannels = emptyList(),
                                lastVisitedCategory = null,
                                selectedCategory = null,
                                filteredChannels = emptyList(),
                                hasChannels = false,
                                isLoading = false,
                                isCategoriesLoading = true,
                                errorMessage = null,
                                currentCombinedProfileMembers = emptyList(),
                                selectedCombinedSourceProviderId = null
                            )
                        }
                        _localChannels.value = emptyList()
                        loadCategoriesAndChannels(provider.id)
                        observeRecentChannels(provider.id)
                        preferencesRepository.setLastActiveProviderId(provider.id)
                    }
                    null -> {
                        recentChannelsJob?.cancel()
                        recentChannelsJob = null
                        combinedCategoriesById = emptyMap()
                        _localChannels.value = emptyList()
                        _uiState.update {
                            it.copy(
                                provider = null,
                                activeLiveSource = null,
                                activeLiveSourceTitle = "",
                                isCombinedLiveSource = false,
                                categories = emptyList(),
                                recentChannels = emptyList(),
                                lastVisitedCategory = null,
                                selectedCategory = null,
                                filteredChannels = emptyList(),
                                hasChannels = false,
                                isLoading = false,
                                isCategoriesLoading = false,
                                errorMessage = null,
                                currentCombinedProfileMembers = emptyList(),
                                selectedCombinedSourceProviderId = null
                            )
                        }
                    }
                }
            }
        }

        // The collector above reads the combined profile once, on activation. Follow later renames and member changes.
        viewModelScope.launch {
            combine(combinedM3uRepository.getActiveLiveSource(), combinedM3uRepository.getProfiles()) { source, profiles ->
                (source as? ActiveLiveSource.CombinedM3uSource)
                    ?.let { active -> profiles.firstOrNull { it.id == active.profileId } }
            }.distinctUntilChanged().collect { profile -> profile?.let(::onActiveCombinedProfileChanged) }
        }

        viewModelScope.launch {
            combinedM3uRepository.getActiveLiveSourceOptions().collectLatest { options ->
                _uiState.update { state ->
                    // The repository already limits provider options to combinable provider types
                    // (M3U, Xtream, Stalker) and tags each with its providerType; filtering by
                    // state.allProviders here dropped every option when it emitted before providers loaded.
                    state.copy(liveSourceOptions = options)
                }
            }
        }

        // Observe channels, search query, and favorites to update UI
        viewModelScope.launch {
            combine(
                _localChannels,
                observeCurrentLiveFavorites(),
                _epgProgramMap,
                _decorationRequests
            ) { channels: List<Channel>, favorites: List<Favorite>, epgProgramMap: Map<String, Program>, _ ->
                Triple(channels, favorites, epgProgramMap)
            }.collectLatest { (channels, favorites, epgProgramMap) ->
                val favoriteIds = favorites.map { it.contentId }.toSet()
                val markedChannels = channels.map { channel ->
                    val program = channel.guideRowKey()?.let { lookupKey -> epgProgramMap[lookupKey] }
                    if (channel.hasAnyRawId(favoriteIds)) {
                        channel.copy(isFavorite = true, currentProgram = program)
                    } else {
                        channel.copy(isFavorite = false, currentProgram = program)
                    }
                }

                _uiState.update { state ->
                    if (state.isChannelReorderMode) {
                        state
                    } else {
                        state.copy(filteredChannels = markedChannels)
                    }
                }
                val previewChannelId = _previewUiState.value.previewChannelId
                if (previewChannelId != null) {
                    if (markedChannels.any { it.id == previewChannelId }) {
                        offListPreviewChannelId = null
                    } else if (previewChannelId != offListPreviewChannelId) {
                        clearPreview()
                    }
                }
            }
        }

        viewModelScope.launch {
            // Keyed on channel identity (what the EPG lookup uses), not on the decorated channel
            // objects: an EPG result or a favourite toggle must not trigger another fetch.
            combine(
                _uiState.map { state ->
                    state.filteredChannels.map { EpgChannelKey(it.id, it.providerId, it.streamId, it.epgChannelId) }
                }.distinctUntilChanged(),
                _visibleChannelWindow.debounce(120)
            ) { _, visibleIds -> visibleIds }.collectLatest { visibleIds ->
                val channels = _uiState.value.filteredChannels
                if (channels.isEmpty()) {
                    epgJob?.cancel()
                    epgChannels = emptyList()
                    _epgProgramMap.value = emptyMap()
                    return@collectLatest
                }

                val candidateIds = if (visibleIds.isEmpty()) {
                    channels.take(12).map { it.id }.toSet()
                } else {
                    visibleIds
                }

                fetchEpgForChannels(channels.filter { it.id in candidateIds })
            }
        }

        viewModelScope.launch {
            preferencesRepository.parentalControlLevel.collectLatest { level ->
                _uiState.update { it.copy(parentalControlLevel = level) }
            }
        }

        viewModelScope.launch {
            _uiState
                .map { state ->
                    if (state.isCombinedLiveSource)
                        state.currentCombinedProfileMembers.filter { it.enabled }.map { it.providerId }
                    else
                        state.provider?.id?.let(::listOf).orEmpty()
                }
                .distinctUntilChanged()
                .flatMapLatest { providerIds ->
                    when (providerIds.size) {
                        0 -> flowOf(emptySet())
                        1 -> parentalControlManager.unlockedCategoriesForProvider(providerIds.first())
                        else -> combine(
                            providerIds.map { id -> parentalControlManager.unlockedCategoriesForProvider(id) }
                        ) { arrays -> arrays.toList().flatten().toSet() }
                    }
                }
                .collectLatest { unlockedIds ->
                    _uiState.update { it.copy(unlockedCategoryIds = unlockedIds) }
                }
        }

        viewModelScope.launch {
            preferencesRepository.liveTvChannelMode
                .map(LiveTvChannelMode::fromStorage)
                .distinctUntilChanged()
                .collectLatest { mode ->
                    _uiState.update { it.copy(liveTvChannelMode = mode) }
                    if (mode != LiveTvChannelMode.PRO) {
                        clearPreview()
                    }
                }
        }

        viewModelScope.launch {
            preferencesRepository.liveTvAutoHideCategories
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    _uiState.update { it.copy(liveTvAutoHideCategories = enabled) }
                }
        }

        viewModelScope.launch {
            preferencesRepository.liveTvCategoryFilters.collectLatest { filters ->
                _uiState.update { state ->
                    val activeFilter = state.activeCategoryFilter
                        ?.takeIf { selected -> filters.any { it.equals(selected, ignoreCase = true) } }
                        ?: filters.firstOrNull { it == state.categorySearchQuery }
                    state.copy(
                        savedCategoryFilters = filters,
                        activeCategoryFilter = activeFilter
                    )
                }
            }
        }

        viewModelScope.launch {
            preferencesRepository.liveTvQuickFilterVisibility
                .map(LiveTvQuickFilterVisibilityMode::fromStorage)
                .distinctUntilChanged()
                .collectLatest { mode ->
                    _uiState.update { it.copy(liveTvQuickFilterVisibilityMode = mode) }
                }
        }

        viewModelScope.launch {
            preferencesRepository.showLiveSourceSwitcher
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    _uiState.update { it.copy(showLiveSourceSwitcher = enabled) }
                }
        }

        viewModelScope.launch {
            var wasSyncing = false
            _uiState.map { it.provider?.id }
                .distinctUntilChanged()
                .flatMapLatest { providerId ->
                    providerId?.let { syncManager.syncStateForProvider(it) } ?: flowOf(SyncState.Idle)
                }
                .collectLatest { syncState ->
                    val isSyncing = syncState is SyncState.Syncing
                    // After a refresh, a provider that failed before is asked at the quick pace again.
                    if (wasSyncing && !isSyncing && failedGuideRequests.isNotEmpty()) {
                        failedGuideRequests.clear()
                        if (epgChannels.isNotEmpty()) fetchEpgForChannels(epgChannels)
                    }
                    wasSyncing = isSyncing
                    _uiState.update { state ->
                        state.copy(
                            isSyncing = isSyncing,
                            isLoading = resolveLoadingForSyncState(
                                isLoading = state.isLoading,
                                hasChannels = state.hasChannels,
                                hasSelectedCategory = state.selectedCategory != null,
                                isSyncing = isSyncing,
                                channelLoadPending = channelLoadPending
                            )
                        )
                    }
                }
        }
    }

    private fun loadAllProviders() {
        viewModelScope.launch {
            providerRepository.getProviders().collect { providers ->
                _uiState.update { state ->
                    state.copy(
                        allProviders = providers
                    )
                }
            }
        }
    }

    fun switchProvider(providerId: Long) {
        switchLiveSource(ActiveLiveSource.ProviderSource(providerId))
    }

    private fun onActiveCombinedProfileChanged(profile: CombinedM3uProfile) {
        val state = _uiState.value
        if ((state.activeLiveSource as? ActiveLiveSource.CombinedM3uSource)?.profileId != profile.id) return
        val providersBefore = currentCombinedProviderIds()
        _uiState.update {
            it.copy(activeLiveSourceTitle = profile.name, currentCombinedProfileMembers = profile.members)
        }
        if (currentCombinedProviderIds() != providersBefore && !state.isChannelReorderMode) {
            observeCombinedRecentChannels(currentCombinedProviderIds())
            loadCombinedCategoriesAndChannels(profile.id)
        }
    }

    fun switchLiveSource(source: ActiveLiveSource) {
        viewModelScope.launch {
            when (source) {
                // Moves the active provider and the Live TV source together, or neither when it has no content yet.
                is ActiveLiveSource.ProviderSource -> {
                    val result = providerRepository.setActiveProvider(source.providerId)
                    if (result is Result.Error) {
                        _uiState.update { it.copy(userMessage = appContext.getString(R.string.live_source_no_content_yet)) }
                    }
                }
                is ActiveLiveSource.CombinedM3uSource -> combinedM3uRepository.setActiveLiveSource(source)
            }
        }
    }

    private fun loadCategoriesAndChannels(providerId: Long) {
        categoriesJob?.cancel()
        categoriesJob = viewModelScope.launch {
            try {
                _uiState.update { it.copy(isCategoriesLoading = true, errorMessage = null) }
                combine(
                    channelRepository.getCategories(providerId),
                    getCustomCategories(providerId, ContentType.LIVE),
                    preferencesRepository.defaultCategoryId,
                    preferencesRepository.getLastLiveCategoryId(providerId),
                    preferencesRepository.getHiddenCategoryIds(providerId, ContentType.LIVE),
                    preferencesRepository.getLiveCategoryOrder(providerId)
                ) { values ->
                    val providerCats = values[0] as List<Category>
                    val customCats = values[1] as List<Category>
                    val defaultId = values[2] as Long?
                    val lastVisitedCategoryId = values[3] as Long?
                    val hiddenCategoryIds = values[4] as Set<Long>
                    val categoryOrder = values[5] as LiveCategoryOrder
                    val sortMode = categoryOrder.sortMode
                    val pinnedCategoryIds = categoryOrder.pinnedCategoryIds
                    val recentCategory = Category(
                        id = VirtualCategoryIds.RECENT,
                        name = appContext.getString(R.string.live_category_order_recent),
                        type = ContentType.LIVE,
                        isVirtual = true,
                        count = _uiState.value.recentChannels.size
                    )
                    val allChannelsCategory = providerCats.firstOrNull { it.id == ChannelRepository.ALL_CHANNELS_ID }
                        ?.copy(count = providerCats.filter { it.id != ChannelRepository.ALL_CHANNELS_ID && it.id !in hiddenCategoryIds }.sumOf(Category::countForTotals))
                        ?: Category(
                            id = ChannelRepository.ALL_CHANNELS_ID,
                            name = appContext.getString(R.string.home_all_channels),
                            type = ContentType.LIVE,
                            count = providerCats.filter { it.id != ChannelRepository.ALL_CHANNELS_ID && it.id !in hiddenCategoryIds }.sumOf(Category::countForTotals)
                        )
                    val visibleProviderCategories = applyProviderCategoryDisplayPreferences(
                        categories = providerCats.filter { it.id != ChannelRepository.ALL_CHANNELS_ID },
                        hiddenCategoryIds = hiddenCategoryIds,
                        sortMode = sortMode,
                        manualCategoryIds = categoryOrder.normalIds
                    )
                    val pinnedProviderCategories = visibleProviderCategories.filter { it.id in pinnedCategoryIds }
                    val unpinnedProviderCategories = visibleProviderCategories.filterNot { it.id in pinnedCategoryIds }

                    val orderedCategories = buildList {
                        val favoritesCategory = customCats.find { it.id == VirtualCategoryIds.FAVORITES }
                        if (favoritesCategory != null) {
                            add(favoritesCategory)
                        }
                        add(recentCategory)
                        addAll(customCats.filter { it.id != VirtualCategoryIds.FAVORITES })
                        add(allChannelsCategory)
                        addAll(pinnedProviderCategories)
                        addAll(unpinnedProviderCategories)
                    }

                    val hiddenLiveCategoriesList = providerCats
                        .filter { it.id != ChannelRepository.ALL_CHANNELS_ID && it.id in hiddenCategoryIds }
                        .sortedBy { it.name }
                    CategorySelectionContext(
                        categories = applyLiveCategorySections(orderedCategories, pinnedCategoryIds, categoryOrder),
                        defaultCategoryId = defaultId,
                        lastVisitedCategoryId = lastVisitedCategoryId,
                        pinnedCategoryIds = pinnedCategoryIds,
                        hiddenLiveCategories = hiddenLiveCategoriesList
                    )
                }.combine(preferencesRepository.showFavoritesCategory) { ctx, showFavorites ->
                    if (!showFavorites) ctx.copy(categories = ctx.categories.filter { it.id != VirtualCategoryIds.FAVORITES }) else ctx
                }.combine(preferencesRepository.showRecentChannelsCategory) { ctx, showRecent ->
                    if (!showRecent) ctx.copy(categories = ctx.categories.filter { it.id != VirtualCategoryIds.RECENT }) else ctx
                }.combine(preferencesRepository.showAllChannelsCategory) { ctx, showAll ->
                    if (!showAll) ctx.copy(categories = ctx.categories.filter { it.id != ChannelRepository.ALL_CHANNELS_ID }) else ctx
                }.collect { selectionContext ->
                    val categories = selectionContext.categories
                    val defaultId = selectionContext.defaultCategoryId
                    val preferredCategoryId = _preferredInitialCategoryId.value
                    val lastVisitedCategory = selectionContext.lastVisitedCategoryId?.let { lastVisitedId ->
                        categories.find { it.id == lastVisitedId && it.id != VirtualCategoryIds.RECENT }
                    }
                    _uiState.update {
                        it.copy(
                            categories = categories,
                            lastVisitedCategory = lastVisitedCategory,
                            isCategoriesLoading = false,
                            pinnedCategoryIds = selectionContext.pinnedCategoryIds,
                            hiddenLiveCategories = selectionContext.hiddenLiveCategories
                        )
                    }

                    val currentSelected = _uiState.value.selectedCategory
                    val preferredCategory = preferredCategoryId?.let { categoryId ->
                        categories.find { it.id == categoryId }
                    }

                    if (preferredCategory != null && currentSelected?.id != preferredCategory.id) {
                        _preferredInitialCategoryId.value = null
                        selectCategory(preferredCategory)
                        return@collect
                    }

                    if (currentSelected == null && categories.isNotEmpty()) {
                        val defaultCat = defaultId?.let { id -> categories.find { it.id == id } }
                        if (defaultCat != null) {
                            _uiState.update { it.copy(shouldAutoFocusFirstChannelOnEntry = true) }
                            selectCategory(defaultCat)
                        }
                        else fallbackLiveCategory(categories)?.let(::selectCategory)
                    } else if (currentSelected != null) {
                        val reselectedCat = categories.find { it.id == currentSelected.id }

                        if (reselectedCat != null) {
                            if (reselectedCat != currentSelected) {
                                _uiState.update { it.copy(selectedCategory = reselectedCat) }
                            }
                        } else {
                            val defaultCat = defaultId?.let { id -> categories.find { it.id == id } }
                            if (defaultCat != null) {
                                _uiState.update { it.copy(shouldAutoFocusFirstChannelOnEntry = true) }
                                selectCategory(defaultCat)
                            }
                            else fallbackLiveCategory(categories)?.let(::selectCategory)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isCategoriesLoading = false,
                        errorMessage = appContext.getString(R.string.home_error_load_failed)
                    )
                }
            }
        }
    }

    private fun loadCombinedCategoriesAndChannels(profileId: Long) {
        categoriesJob?.cancel()
        categoriesJob = viewModelScope.launch {
            try {
                _uiState.update { it.copy(isCategoriesLoading = true, errorMessage = null, pinnedCategoryIds = emptySet()) }
                val providerIds = currentCombinedProviderIds()
                val profileIdentity = combinedM3uRepository.getProfile(profileId)?.identityKey
                    ?: throw IllegalStateException("Combined profile is unavailable")
                combine(
                    combinedM3uRepository.getCombinedCategories(profileId),
                    getCustomCategories(providerIds, ContentType.LIVE),
                    preferencesRepository.getCombinedLiveCategoryOrder(profileIdentity),
                    preferencesRepository.defaultCategoryId
                ) { combinedCategories, customCats, categoryOrder, defaultId ->
                    combinedCategoriesById = combinedCategories.associateBy { it.category.id }
                    val recentCategory = Category(
                        id = VirtualCategoryIds.RECENT,
                        name = appContext.getString(R.string.live_category_order_recent),
                        type = ContentType.LIVE,
                        isVirtual = true,
                        count = _uiState.value.recentChannels.size
                    )
                    val allChannelsCategory = Category(
                        id = ChannelRepository.ALL_CHANNELS_ID,
                        name = appContext.getString(R.string.home_all_channels),
                        type = ContentType.LIVE,
                        count = combinedCategories.sumOf { it.category.countForTotals }
                    )
                    val orderedCategories = buildList {
                            val favoritesCategory = customCats.find { it.id == VirtualCategoryIds.FAVORITES }
                            if (favoritesCategory != null) add(favoritesCategory)
                            add(recentCategory)
                            addAll(customCats.filter { it.id != VirtualCategoryIds.FAVORITES })
                            add(allChannelsCategory)
                            addAll(combinedCategories.map { it.category })
                        }
                    CategorySelectionContext(
                        categories = applyLiveCategorySections(
                            orderedCategories,
                            categoryOrder.pinnedCategoryIds,
                            categoryOrder
                        ),
                        defaultCategoryId = defaultId,
                        lastVisitedCategoryId = null,
                        pinnedCategoryIds = categoryOrder.pinnedCategoryIds,
                        hiddenLiveCategories = emptyList()
                    )
                }.combine(preferencesRepository.showFavoritesCategory) { ctx, showFavorites ->
                    if (!showFavorites) ctx.copy(categories = ctx.categories.filter { it.id != VirtualCategoryIds.FAVORITES }) else ctx
                }.combine(preferencesRepository.showRecentChannelsCategory) { ctx, showRecent ->
                    if (!showRecent) ctx.copy(categories = ctx.categories.filter { it.id != VirtualCategoryIds.RECENT }) else ctx
                }.combine(preferencesRepository.showAllChannelsCategory) { ctx, showAll ->
                    if (!showAll) ctx.copy(categories = ctx.categories.filter { it.id != ChannelRepository.ALL_CHANNELS_ID }) else ctx
                }.collect { selectionContext ->
                    val categories = selectionContext.categories
                    _uiState.update {
                        it.copy(
                            categories = categories,
                            lastVisitedCategory = null,
                            isCategoriesLoading = false,
                            pinnedCategoryIds = selectionContext.pinnedCategoryIds
                        )
                    }

                    val currentSelected = _uiState.value.selectedCategory
                    // Asked for by another screen before the categories were here.
                    val preferred = _preferredInitialCategoryId.value?.let { id -> categories.find { it.id == id } }
                    if (preferred != null && currentSelected?.id != preferred.id) {
                        _preferredInitialCategoryId.value = null
                        selectCategory(preferred)
                        return@collect
                    }
                    val reselected = categories.find { it.id == currentSelected?.id }
                    if (reselected != null) {
                        if (reselected != currentSelected) {
                            _uiState.update { it.copy(selectedCategory = reselected) }
                        }
                        // A member added or removed: the running channel query still asks for the old ones.
                        if (combinedMembersOf(reselected.id) != loadedCombinedMembers &&
                            !selectedCategoryHiddenByFilter && !_uiState.value.isChannelReorderMode
                        ) {
                            loadChannelsForCategory(reselected)
                        }
                    } else if (categories.isNotEmpty()) {
                        val defaultCat = categories.find { it.id == selectionContext.defaultCategoryId }
                        if (defaultCat != null) {
                            _uiState.update { it.copy(shouldAutoFocusFirstChannelOnEntry = true) }
                            selectCategory(defaultCat)
                        } else {
                            fallbackLiveCategory(categories)?.let(::selectCategory)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isCategoriesLoading = false,
                        errorMessage = appContext.getString(R.string.home_error_load_failed)
                    )
                }
            }
        }
    }

    fun selectCategory(category: Category) {
        if (_uiState.value.isChannelReorderMode || _uiState.value.isSavingChannelOrder) return
        if (_uiState.value.selectedCategory?.id == category.id) {
            // Re-selecting the current category retries a failed load instead of doing nothing.
            if (_uiState.value.errorMessage != null) {
                retryChannels()
            }
            return
        }
        if (!_uiState.value.isCombinedLiveSource) {
            _uiState.value.provider?.id?.let { providerId ->
                parentalControlManager.retainUnlockedCategory(
                    providerId = providerId,
                    categoryId = category.id.takeIf { !category.isVirtual && it > 0L }
                )
            }
        } else if (unlockedCombinedCategoryId != null && unlockedCombinedCategoryId != category.id) {
            currentCombinedProviderIds().forEach { parentalControlManager.retainUnlockedCategory(it, null) }
            unlockedCombinedCategoryId = null
        }
        clearPreview()
        _localChannels.value = emptyList()
        _uiState.update {
            it.copy(
                selectedCategory = category,
                filteredChannels = emptyList(),
                hasChannels = false,
                isLoading = true,
                errorMessage = null
            )
        }
        _preferredInitialCategoryId.value = null
        if (!_uiState.value.isCombinedLiveSource && category.id != VirtualCategoryIds.RECENT) {
            val providerId = _uiState.value.provider?.id
            if (providerId != null) {
                viewModelScope.launch {
                    if (!preferencesRepository.isIncognitoMode.first()) {
                        preferencesRepository.setLastLiveCategoryId(providerId, category.id)
                    }
                }
            }
        }
        loadChannelsForCategory(category)
    }

    fun setPreferredInitialCategory(categoryId: Long?) {
        if (categoryId == null) return

        val matchingCategory = _uiState.value.categories.firstOrNull { it.id == categoryId }
        if (matchingCategory != null) {
            // A category from navigation opens on its row. When the categories loaded first, the default category
            // has already asked for the first channel; that request must not carry over to this category.
            consumeInitialChannelFocusRequest()
            if (_uiState.value.selectedCategory?.id != matchingCategory.id) {
                selectCategory(matchingCategory)
            }
            return
        }

        _preferredInitialCategoryId.value = categoryId
    }

    /**
     * Reloads the selected category's channels, for example after a load error. With no category selected it was
     * the category load that failed, so that is run again.
     */
    fun retryChannels() {
        if (_uiState.value.isChannelReorderMode || _uiState.value.isSavingChannelOrder) return
        val category = _uiState.value.selectedCategory
        if (category != null) {
            loadChannelsForCategory(category)
            return
        }
        reloadCategories()
    }

    private fun reloadCategories() {
        when (val source = _uiState.value.activeLiveSource) {
            is ActiveLiveSource.ProviderSource -> loadCategoriesAndChannels(source.providerId)
            is ActiveLiveSource.CombinedM3uSource -> loadCombinedCategoriesAndChannels(source.profileId)
            null -> Unit
        }
    }

    private fun combinedMembersOf(categoryId: Long): Set<Pair<Long, Long>> =
        combinedCategoriesById[categoryId]?.bindings.orEmpty().map { it.providerId to it.categoryId }.toSet()

    private fun loadChannelsForCategory(category: Category) {
        loadChannelsJob?.cancel()
        loadedCombinedMembers = combinedMembersOf(category.id)
        channelLoadPending = true
        selectedCategoryHiddenByFilter = false
        _channelBrowseLimit.value = CHANNEL_PAGE_SIZE
        _channelSearchLimit.value = CHANNEL_SEARCH_PAGE_SIZE
        loadChannelsJob = viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(
                        isLoading = true,
                        errorMessage = null
                    )
                }

                val queryFlow = _uiState.map { it.channelSearchQuery }
                    .debounce(150)
                    .distinctUntilChanged()

                val channelsFlow: Flow<LoadedChannelList> = if (_uiState.value.isCombinedLiveSource) {
                    val profileId = (_uiState.value.activeLiveSource as? ActiveLiveSource.CombinedM3uSource)?.profileId
                    val combinedChannels: Flow<List<Channel>> = if (profileId == null) {
                        flowOf(emptyList())
                    } else if (category.id == ChannelRepository.ALL_CHANNELS_ID) {
                        combinedM3uRepository.getCombinedAllChannels(profileId)
                    } else if (category.isVirtual) {
                        val providerIds = currentLiveProviderIds()
                        when (category.id) {
                            VirtualCategoryIds.RECENT -> {
                                observeRecentLiveIds(providerIds, limit = RECENT_CHANNEL_LIMIT)
                                    .flatMapLatest(::loadChannelsByOrderedIds)
                            }
                            else -> observeOrderedVirtualLiveChannels(category, _uiState.value)
                        }
                    } else {
                        flowOf(emptyList())
                    }
                    // A normal combined category searches in the database.
                    val searchedCategory = profileId?.let { combinedCategoriesById[category.id] }
                        ?.takeIf { category.id != ChannelRepository.ALL_CHANNELS_ID && !category.isVirtual }
                    if (profileId != null && searchedCategory != null) {
                        val wholeList = keptWhileOpen(this) {
                            combinedM3uRepository.getCombinedChannels(profileId, searchedCategory)
                        }
                        queryFlow.flatMapLatest { query ->
                            val trimmedQuery = query.trim()
                            if (trimmedQuery.isBlank()) {
                                combinedM3uRepository.getCombinedChannels(profileId, searchedCategory)
                                    .map { LoadedChannelList(it) }
                            } else if (!SearchQueryRules.isSearchable(trimmedQuery, MIN_CHANNEL_SEARCH_QUERY_LENGTH)) {
                                flowOf(LoadedChannelList(emptyList()))
                            } else {
                                combinedM3uRepository.searchCombinedChannels(profileId, searchedCategory, trimmedQuery)
                                    .map { LoadedChannelList(it) }
                                    .numberedWithin(wholeList)
                            }
                        }
                    } else {
                        combinedChannels.searchedByName(queryFlow)
                    }
                } else if (category.isVirtual) {
                    val providerId = _uiState.value.provider?.id ?: run {
                        channelLoadPending = false
                        return@launch
                    }
                    val orderedFlow = if (category.id == VirtualCategoryIds.RECENT) {
                        playbackHistoryRepository.getRecentlyWatchedLiveByProvider(providerId, limit = RECENT_CHANNEL_LIMIT)
                            .map { it.toRecentLiveContentIds() }
                            .flatMapLatest { ids -> loadChannelsByOrderedIds(ids) }
                    } else {
                        observeOrderedVirtualLiveChannels(category, _uiState.value)
                    }

                    orderedFlow.searchedByName(queryFlow)
                } else {
                    val provider = _uiState.value.provider ?: run {
                        channelLoadPending = false
                        return@launch
                    }
                    val providerId = provider.id
                    val wholeList = keptWhileOpen(this) { channelRepository.getChannelsByCategory(providerId, category.id) }
                    channelOrdering.observeSettings(liveChannelOrderScope(provider, category), providerId)
                        .flatMapLatest { snapshot ->
                        if (snapshot.effectiveMode != LiveChannelOrderMode.PROVIDER) {
                            // Sort and fold names once per (channels, snapshot); paging and typing reuse the result.
                            val sortedFlow = channelRepository.getChannelsByCategory(providerId, category.id)
                                .map { channels -> SearchableList.ofNames(channelSorter(snapshot, channels), Channel::searchNames) }
                                .flowOn(computeDispatcher)
                            combine(sortedFlow, queryFlow, _channelBrowseLimit, _channelSearchLimit) { sorted, query, browseLimit, searchLimit ->
                                val trimmed = query.trim()
                                when {
                                    trimmed.isBlank() -> LoadedChannelList(
                                        channels = sorted.items.take(browseLimit),
                                        hasMore = sorted.items.size > browseLimit,
                                        pageQuery = "",
                                        pageLimit = browseLimit
                                    )
                                    !SearchQueryRules.isSearchable(trimmed, MIN_CHANNEL_SEARCH_QUERY_LENGTH) -> LoadedChannelList(emptyList())
                                    else -> {
                                        val matches = sorted.filter(trimmed)
                                        LoadedChannelList(
                                            channels = matches.take(searchLimit),
                                            numberingList = sorted.items,
                                            hasMore = matches.size > searchLimit,
                                            pageQuery = trimmed,
                                            pageLimit = searchLimit
                                        )
                                    }
                                }
                            }.flowOn(computeDispatcher)
                        } else {
                            // "Has more" comes from the raw SQL row count, not from the rows left
                            // after the repository hid decorative, hidden, or locked channels.
                            queryFlow.flatMapLatest { query ->
                                val trimmedQuery = query.trim()
                                if (trimmedQuery.isBlank()) {
                                    _channelBrowseLimit.flatMapLatest { limit ->
                                        channelRepository.getChannelsByCategoryPage(providerId, category.id, limit)
                                            .map { page ->
                                                LoadedChannelList(
                                                    channels = page.channels,
                                                    hasMore = page.hasMoreAfter(limit),
                                                    pageQuery = "",
                                                    pageLimit = limit
                                                )
                                            }
                                    }
                                } else if (!SearchQueryRules.isSearchable(trimmedQuery, MIN_CHANNEL_SEARCH_QUERY_LENGTH)) {
                                    flowOf(LoadedChannelList(emptyList()))
                                } else {
                                    _channelSearchLimit.flatMapLatest { limit ->
                                        channelRepository.searchChannelsByCategoryPaged(providerId, category.id, trimmedQuery, limit)
                                            .map { page ->
                                                LoadedChannelList(
                                                    channels = page.channels,
                                                    hasMore = page.hasMoreAfter(limit),
                                                    pageQuery = trimmedQuery,
                                                    pageLimit = limit
                                                )
                                            }
                                            .numberedWithin(wholeList)
                                    }
                                }
                            }
                        }
                    }
                }

                var lastPagedList: LoadedChannelList? = null
                combine(
                    channelsFlow,
                    preferencesRepository.liveChannelNumberingMode,
                    _uiState.map { it.selectedCombinedSourceProviderId }.distinctUntilChanged(),
                    _uiState.map { it.parentalControlLevel }.distinctUntilChanged()
                ) { loaded, numberingMode, selectedCombinedSourceProviderId, level ->
                    val channels = loaded.channels
                    val byProvider = selectedCombinedSourceProviderId?.let { selectedProviderId ->
                        channels.filter { it.providerId == selectedProviderId }
                    } ?: channels
                    // Numbering a very large category is too much work for the main thread.
                    val numbered = withContext(computeDispatcher) {
                        when (numberingMode) {
                            ChannelNumberingMode.GROUP -> loaded.numberingList?.let { wholeList ->
                                byProvider.numberedAsIn(
                                    selectedCombinedSourceProviderId?.let { selectedProviderId ->
                                        wholeList.filter { it.providerId == selectedProviderId }
                                    } ?: wholeList
                                )
                            } ?: byProvider.mapIndexed { index, channel ->
                                channel.copy(number = index + 1)
                            }
                            ChannelNumberingMode.PROVIDER -> byProvider
                            ChannelNumberingMode.HIDDEN -> byProvider.map { it.copy(numberVisible = false) }
                        }
                    }
                    val isAggregatedSurface = category.id == ChannelRepository.ALL_CHANNELS_ID ||
                        category.id == VirtualCategoryIds.RECENT
                    val displayed = if (isAggregatedSurface) {
                        AdultContentVisibilityPolicy.filterForAggregatedSurface(
                            numbered, level
                        ) { isAdult || isUserProtected }
                    } else numbered
                    loaded.copy(channels = displayed)
                }.collect { loaded ->
                    val displayedChannels = loaded.channels
                    val currentQuery = _uiState.value.channelSearchQuery.trim()
                    val isSearch = SearchQueryRules.isSearchable(currentQuery, MIN_CHANNEL_SEARCH_QUERY_LENGTH)
                    val currentLimit = if (isSearch) _channelSearchLimit.value else _channelBrowseLimit.value
                    // Paged sources report "has more" from the unfiltered row count. Non-paged
                    // sources (combined, virtual) return every row and never have a next page.
                    val hasMore = resolveHasMoreChannels(loaded.hasMore)
                    channelLoadPending = false
                    // A StateFlow drops an equal list, but the shown rows may have lost their decoration.
                    if (_localChannels.value == displayedChannels) {
                        _decorationRequests.update { it + 1 }
                    } else {
                        _localChannels.value = displayedChannels
                    }
                    _uiState.update {
                        if (it.isChannelReorderMode) it else it.copy(
                            hasChannels = displayedChannels.isNotEmpty(),
                            isLoading = displayedChannels.isEmpty() && it.isSyncing,
                            errorMessage = null,
                            hasMoreChannels = hasMore
                        )
                    }
                    val previousPage = lastPagedList
                    lastPagedList = loaded.takeIf { it.hasMore != null }
                    // The list's scroll trigger fires only when the item count changes. If a
                    // larger page added no visible rows (all filtered out), or nothing is
                    // visible yet, request the next page here so the user is never stuck.
                    val addedNoVisibleRows = displayedChannels.isEmpty() || (
                        previousPage != null &&
                            previousPage.pageQuery == loaded.pageQuery &&
                            loaded.pageLimit > previousPage.pageLimit &&
                            displayedChannels.size <= previousPage.channels.size
                        )
                    val isLatestPage = loaded.pageLimit == currentLimit &&
                        loaded.pageQuery == (if (isSearch) currentQuery else "")
                    if (loaded.hasMore == true && addedNoVisibleRows && isLatestPage) {
                        loadMoreChannels()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                channelLoadPending = false
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = appContext.getString(R.string.home_error_load_failed)
                    )
                }
            }
        }
    }

    private fun Flow<List<Channel>>.searchedByName(queryFlow: Flow<String>): Flow<LoadedChannelList> =
        combine(map { SearchableList.ofNames(it, Channel::searchNames) }, queryFlow) { channels, query ->
            val trimmedQuery = query.trim()
            if (trimmedQuery.isBlank()) {
                LoadedChannelList(channels.items)
            } else if (!SearchQueryRules.isSearchable(trimmedQuery, MIN_CHANNEL_SEARCH_QUERY_LENGTH)) {
                LoadedChannelList(emptyList())
            } else {
                LoadedChannelList(
                    channels = channels.filter(trimmedQuery),
                    numberingList = channels.items
                )
            }
        }.flowOn(computeDispatcher)

    /** The whole category, loaded by the first search that needs it and then kept until [scope] ends. */
    private fun keptWhileOpen(scope: CoroutineScope, load: () -> Flow<List<Channel>>): Flow<List<Channel>> =
        flow { emitAll(load()) }
            .onStart { emit(emptyList()) }
            .catch { emit(emptyList()) }
            .flowOn(computeDispatcher)
            .shareIn(scope, SharingStarted.Lazily, replay = 1)

    /**
     * For a database search in Group numbering: the player counts through the whole category, so the results need
     * it to get their numbers. They are shown at once, without numbers until [wholeList] has loaded.
     */
    private fun Flow<LoadedChannelList>.numberedWithin(wholeList: Flow<List<Channel>>): Flow<LoadedChannelList> {
        val results = this
        return preferencesRepository.liveChannelNumberingMode.distinctUntilChanged().flatMapLatest { mode ->
            if (mode != ChannelNumberingMode.GROUP) {
                results
            } else {
                combine(results, wholeList) { loaded, whole ->
                    loaded.copy(numberingList = whole)
                }
            }
        }
    }

    fun updateCategorySearchQuery(query: String) {
        if (_uiState.value.isChannelReorderMode) return
        _uiState.update { state ->
            state.copy(
                categorySearchQuery = query,
                activeCategoryFilter = state.savedCategoryFilters.firstOrNull {
                    it.equals(query, ignoreCase = true)
                }
            )
        }
        syncChannelsWithCategoryFilter()
    }

    fun applySavedCategoryFilter(filter: String) {
        if (_uiState.value.isChannelReorderMode) return
        _uiState.update { state ->
            val shouldClear = state.activeCategoryFilter == filter && state.categorySearchQuery == filter
            state.copy(
                categorySearchQuery = if (shouldClear) "" else filter,
                activeCategoryFilter = if (shouldClear) null else filter
            )
        }
        syncChannelsWithCategoryFilter()
    }

    fun clearCategorySearchQuery() {
        if (_uiState.value.isChannelReorderMode) return
        _uiState.update {
            it.copy(
                categorySearchQuery = "",
                activeCategoryFilter = null
            )
        }
        syncChannelsWithCategoryFilter()
    }

    /**
     * Clears the channel list while the category filter hides the selected category, and
     * reloads it once the selected category is visible again.
     */
    private fun syncChannelsWithCategoryFilter() {
        val state = _uiState.value
        val selected = state.selectedCategory
        if (selected == null) {
            selectedCategoryHiddenByFilter = false
            return
        }
        val query = state.categorySearchQuery
        val isHidden = query.isNotBlank() && state.categories.none { category ->
            category.id == selected.id && category.matchesSearch(query, appContext.resources)
        }
        if (isHidden) {
            if (!selectedCategoryHiddenByFilter) {
                loadChannelsJob?.cancel()
                channelLoadPending = false
                clearVisibleChannelsForFilteredCategories()
                selectedCategoryHiddenByFilter = true
            }
        } else if (selectedCategoryHiddenByFilter) {
            loadChannelsForCategory(selected)
        }
    }

    fun setCombinedSourceFilter(providerId: Long?) {
        _uiState.update { it.copy(selectedCombinedSourceProviderId = providerId) }
    }

    fun addLiveTvCategoryFilter(filter: String) {
        viewModelScope.launch {
            val normalized = filter.trim()
            when {
                normalized.isBlank() -> {
                    _uiState.update {
                        it.copy(userMessage = appContext.getString(R.string.settings_live_tv_quick_filter_blank))
                    }
                }
                _uiState.value.savedCategoryFilters.any { existing ->
                    existing.equals(normalized, ignoreCase = true)
                } -> {
                    _uiState.update {
                        it.copy(
                            userMessage = appContext.getString(
                                R.string.settings_live_tv_quick_filter_duplicate,
                                normalized
                            )
                        )
                    }
                }
                preferencesRepository.addLiveTvCategoryFilter(normalized) -> {
                    _uiState.update {
                        it.copy(
                            userMessage = appContext.getString(
                                R.string.settings_live_tv_quick_filter_added,
                                normalized
                            )
                        )
                    }
                }
            }
        }
    }

    fun clearVisibleChannelsForFilteredCategories() {
        clearPreview()
        _localChannels.value = emptyList()
        _uiState.update {
            it.copy(
                filteredChannels = emptyList(),
                hasChannels = false,
                isLoading = false,
                errorMessage = null
            )
        }
    }

    fun updateChannelSearchQuery(query: String) {
        if (_uiState.value.isChannelReorderMode) return
        _channelSearchLimit.value = CHANNEL_SEARCH_PAGE_SIZE
        _uiState.update { it.copy(channelSearchQuery = query) }
    }

    fun loadMoreChannels() {
        if (_uiState.value.isChannelReorderMode) return
        val currentQuery = _uiState.value.channelSearchQuery.trim()
        if (!SearchQueryRules.isSearchable(currentQuery, MIN_CHANNEL_SEARCH_QUERY_LENGTH)) {
            _channelBrowseLimit.update { it + CHANNEL_PAGE_SIZE }
        } else {
            _channelSearchLimit.update { it + CHANNEL_SEARCH_PAGE_SIZE }
        }
    }

    /** Also true for a preview held back by the connection limit: the next press plays the channel. */
    fun isPreviewing(channelId: Long): Boolean =
        _previewUiState.value.previewChannelId == channelId

    fun previewChannel(channel: Channel) {
        if (_uiState.value.liveTvChannelMode != LiveTvChannelMode.PRO) return
        if (_previewUiState.value.previewChannelId == channel.id && _previewUiState.value.previewPlayerEngine != null) return

        offListPreviewChannelId = null
        val previewVersion = ++previewSessionVersion
        val engine = previewPlayerEngine ?: playerEngineProvider.get().also { previewPlayerEngine = it }
        previewPlaybackJob?.cancel()
        previewErrorJob?.cancel()
        yieldToRecordings(engine)
        // The previous channel stops now: if this one cannot be resolved, it must not keep playing under its name.
        livePreviewHandoffManager.clear(engine)
        engine.stop()

        _previewUiState.update {
            it.copy(
                previewChannelId = channel.id,
                previewPlayerEngine = engine,
                isPreviewLoading = true,
                previewErrorMessage = null
            )
        }

        // The engine replays its last error to a new listener; until this channel is prepared, that
        // error belongs to the previous one.
        var engineErrorsAreOwn = false
        observePreviewEngine(engine, previewVersion, channel.id) { engineErrorsAreOwn }

        viewModelScope.launch {
            if (!mayPreview(channel.providerId, engine, previewVersion, channel.id)) return@launch
            when (val result = channelRepository.getStreamInfo(channel)) {
                is Result.Success -> {
                    if (!isActivePreviewSession(previewVersion, channel.id)) return@launch
                    val preparedStreamInfo = when (val pluginResult = pluginManager.prepare(result.data)) {
                        is Result.Success -> pluginResult.data
                        is Result.Error -> {
                            if (!isActivePreviewSession(previewVersion, channel.id)) return@launch
                            _previewUiState.update {
                                it.copy(
                                    isPreviewLoading = false,
                                    previewErrorMessage = pluginResult.message.ifBlank { appContext.getString(R.string.live_preview_failed) }
                                )
                            }
                            return@launch
                        }
                        Result.Loading -> result.data
                    }
                    if (!isActivePreviewSession(previewVersion, channel.id)) {
                        previewStreams.discard(preparedStreamInfo)
                        return@launch
                    }
                    previewStreams.accept(preparedStreamInfo)
                    engine.setDecoderModes(
                        audioMode = preferencesRepository.playerAudioDecoderMode.first(),
                        videoMode = preferencesRepository.playerVideoDecoderMode.first()
                    )
                    engine.setSurfaceMode(preferencesRepository.playerSurfaceMode.first())
                    engine.setForceStereoAudio(preferencesRepository.playerForceStereoAudio.first())
                    engine.applyLivePlaybackQualityLimits(preferencesRepository, channel)
                    engine.setPlaybackBufferMode(preferencesRepository.playerPlaybackBufferMode.first())
                    engine.setFastRetryOnTransientFailures(
                        preferencesRepository.playerFastRetryOnTransientFailures.first()
                    )
                    // Another channel may have been picked while the settings were read.
                    if (!isActivePreviewSession(previewVersion, channel.id)) return@launch
                    // A recording may have started meanwhile.
                    if (!mayPreview(channel.providerId, engine, previewVersion, channel.id)) return@launch
                    engineErrorsAreOwn = true
                    engine.prepare(preparedStreamInfo)
                    engine.setVolume(1f)
                    engine.play()
                    livePreviewHandoffManager.registerPreviewSession(
                        channel = channel,
                        streamInfo = preparedStreamInfo,
                        engine = engine,
                        origin = LivePreviewOrigin.HOME
                    )
                    previewGate?.opened(this@HomeViewModel, channel.providerId) {
                        isActivePreviewSession(previewVersion, channel.id)
                    }
                    scheduleAdaptivePreviewReprime(
                        previewVersion = previewVersion,
                        channel = channel,
                        streamInfo = preparedStreamInfo,
                        engine = engine
                    )
                }
                is Result.Error -> {
                    if (!isActivePreviewSession(previewVersion, channel.id)) return@launch
                    _previewUiState.update {
                        it.copy(
                            isPreviewLoading = false,
                            previewErrorMessage = result.message
                        )
                    }
                }
                Result.Loading -> Unit
            }
        }
    }

    /** Keeps the preview's buffering and error state in step with [engine]. */
    private fun observePreviewEngine(
        engine: PlayerEngine,
        version: Long,
        channelId: Long,
        errorsAreOwn: () -> Boolean
    ) {
        previewPlaybackJob = viewModelScope.launch {
            var hasEnginePlaybackError = false
            engine.playbackState.collectLatest { playbackState ->
                if (!isActivePreviewSession(version, channelId)) return@collectLatest
                _previewUiState.update { state ->
                    state.copy(
                        isPreviewLoading = playbackState == PlaybackState.IDLE || playbackState == PlaybackState.BUFFERING,
                        previewErrorMessage = when {
                            playbackState == PlaybackState.ERROR -> {
                                hasEnginePlaybackError = true
                                state.previewErrorMessage
                                    ?.takeIf(String::isNotBlank)
                                    ?: appContext.getString(R.string.live_preview_failed)
                            }
                            hasEnginePlaybackError -> {
                                hasEnginePlaybackError = false
                                null
                            }
                            else -> state.previewErrorMessage
                        }
                    )
                }
            }
        }

        previewErrorJob = viewModelScope.launch {
            engine.error.collect { error ->
                if (!errorsAreOwn() || !isActivePreviewSession(version, channelId)) return@collect
                if (error != null) {
                    _previewUiState.update {
                        it.copy(
                            isPreviewLoading = false,
                            previewErrorMessage = error.message.ifBlank { appContext.getString(R.string.live_preview_failed) }
                        )
                    }
                }
            }
        }
    }

    private fun scheduleAdaptivePreviewReprime(
        previewVersion: Long,
        channel: Channel,
        streamInfo: StreamInfo,
        engine: PlayerEngine
    ) {
        if (!streamInfo.needsAdaptivePreviewReprime()) return

        viewModelScope.launch {
            delay(ADAPTIVE_PREVIEW_REPRIME_DELAY_MS)
            if (!isActivePreviewSession(previewVersion, channel.id)) return@launch
            if (_previewUiState.value.previewErrorMessage != null) return@launch
            if (engine.playbackState.value != PlaybackState.READY) return@launch
            if (!engine.isPlaying.value) return@launch
            if (engine.playerStats.value.ttffMs > 0L) return@launch

            engine.renewStreamUrl(streamInfo)
            engine.play()
        }
    }

    private fun StreamInfo.needsAdaptivePreviewReprime(): Boolean {
        if (drmInfo == null) return false
        return streamType == StreamType.DASH || streamType == StreamType.SMOOTH_STREAMING
    }

    fun beginPreviewHandoff(channel: Channel): Boolean {
        val engine = previewPlayerEngine ?: return false
        if (_previewUiState.value.previewChannelId != channel.id) return false
        if (!livePreviewHandoffManager.beginFullscreenHandoff(channel.id, engine)) return false
        previewStreams.handOff()
        // Opening full screen: a recording must not stop this player any more.
        engine.setConnectionYield(null)
        previewGate?.closed(this)

        previewSessionVersion++
        previewPlaybackJob?.cancel()
        previewErrorJob?.cancel()
        previewPlaybackJob = null
        previewErrorJob = null
        previewPlayerEngine = null
        _previewUiState.update {
            it.copy(
                previewChannelId = null,
                previewPlayerEngine = null,
                isPreviewLoading = false,
                previewErrorMessage = null
            )
        }
        return true
    }

    fun resumePreviewFromHandoff() {
        val session = livePreviewHandoffManager.consumeReverseHandoff(LivePreviewOrigin.HOME) ?: return
        val engine = session.engine
        previewSessionVersion++
        val version = previewSessionVersion
        previewPlaybackJob?.cancel()
        previewErrorJob?.cancel()
        previewPlaybackJob = null
        previewErrorJob = null
        previewPlayerEngine?.stop()
        previewPlayerEngine?.release()
        previewStreams.accept(session.streamInfo)
        previewPlayerEngine = engine
        // Restore auxiliary-engine defaults that the fullscreen handoff flipped.
        engine.setMediaSessionEnabled(false)
        engine.setAudioFocusBypassed(true)
        yieldToRecordings(engine)
        engine.setForegroundPlayback(false)
        engine.play()
        // Re-register the forward-handoff slot so a subsequent click can open fullscreen again.
        livePreviewHandoffManager.registerPreviewSession(
            channelId = session.channelId,
            providerId = session.providerId,
            streamInfo = session.streamInfo,
            engine = engine,
            origin = LivePreviewOrigin.HOME
        )
        _previewUiState.update {
            it.copy(
                previewChannelId = session.channelId,
                previewPlayerEngine = engine,
                isPreviewLoading = false,
                previewErrorMessage = null
            )
        }
        // The player may have zapped past the loaded list; that alone must not stop the preview.
        offListPreviewChannelId = session.channelId
            .takeIf { id -> _uiState.value.filteredChannels.none { it.id == id } }
        observePreviewEngine(engine, version, session.channelId) { true }
        viewModelScope.launch {
            if (!mayPreview(session.providerId, engine, version, session.channelId, session.channelId)) return@launch
            previewGate?.opened(this@HomeViewModel, session.providerId) {
                isActivePreviewSession(version, session.channelId)
            }
        }
    }

    /** A recording that needs the connection stops the preview; the channel stays selected. */
    private fun yieldToRecordings(engine: PlayerEngine) {
        engine.setConnectionYield {
            viewModelScope.launch {
                if (previewPlayerEngine === engine) blockPreview(byRecording = true)
            }
        }
    }

    /** False, with the preview showing no video, when the account has no connection left for it. */
    private suspend fun mayPreview(
        providerId: Long,
        engine: PlayerEngine,
        version: Long,
        channelId: Long,
        sharedChannelId: Long? = null
    ): Boolean {
        val allowed = previewGate?.mayOpen(providerId, engine, sharedChannelId) != false
        if (!isActivePreviewSession(version, channelId)) return false
        if (!allowed) blockPreview(byRecording = previewGate?.isRecording(providerId) == true)
        return allowed
    }

    /**
     * Stops the preview's stream and leaves its channel selected without video, so that opening it
     * full screen still takes one more press. The preview says so when a recording is the reason.
     */
    private fun blockPreview(byRecording: Boolean) {
        val engine = previewPlayerEngine ?: return
        previewSessionVersion++
        previewPlaybackJob?.cancel()
        previewErrorJob?.cancel()
        livePreviewHandoffManager.clear(engine)
        previewStreams.release()
        engine.stop()
        previewGate?.closed(this)
        _previewUiState.update {
            it.copy(
                previewPlayerEngine = null,
                isPreviewLoading = false,
                previewErrorMessage = if (byRecording) {
                    appContext.getString(R.string.live_preview_recording_uses_connection)
                } else {
                    null
                }
            )
        }
    }

    fun clearPreview() {
        if (previewPlayerEngine == null) return
        previewSessionVersion++
        previewPlaybackJob?.cancel()
        previewErrorJob?.cancel()
        previewPlaybackJob = null
        previewErrorJob = null
        livePreviewHandoffManager.clear(previewPlayerEngine)
        previewStreams.release()
        previewGate?.closed(this)
        previewPlayerEngine?.stop()
        previewPlayerEngine?.release()
        previewPlayerEngine = null
        _previewUiState.update {
            it.copy(
                previewChannelId = null,
                previewPlayerEngine = null,
                isPreviewLoading = false,
                previewErrorMessage = null
            )
        }
    }

    private fun isActivePreviewSession(version: Long, channelId: Long): Boolean =
        version == previewSessionVersion && _previewUiState.value.previewChannelId == channelId

    private fun currentProgramAt(programs: List<Program>, now: Long): Program? =
        programs.firstOrNull { it.startTime <= now && it.endTime > now }

    /**
     * Pauses or resumes the now-playing rollover loop with the screen's lifecycle, so a hidden Live TV
     * screen neither wakes at programme boundaries nor refetches the EPG window hourly.
     */
    fun setEpgScreenActive(active: Boolean) {
        if (epgScreenActive == active) return
        epgScreenActive = active
        if (!active) {
            epgJob?.cancel()
            epgJob = null
        } else if (epgChannels.isNotEmpty() && epgJob?.isActive != true) {
            fetchEpgForChannels(epgChannels)
        }
    }

    private fun fetchEpgForChannels(channels: List<Channel>) {
        epgJob?.cancel()
        epgJob = null
        epgChannels = channels
        if (!epgScreenActive) return
        val lookupKeys = channels.mapNotNull(Channel::guideRowKey).distinct().toSet()

        epgJob = viewModelScope.launch {
            var emptyRetryMs = EPG_EMPTY_RETRY_MS
            while (true) {
                val fetchedAt = clock()
                val window = loadEpgWindow(channels, fetchedAt)
                val emptyRows = lookupKeys.count { window[it].isNullOrEmpty() }
                val refetchAt = fetchedAt + when (emptyRows) {
                    0 -> {
                        emptyRetryMs = EPG_EMPTY_RETRY_MS
                        EPG_WINDOW_REFETCH_MS
                    }
                    lookupKeys.size -> emptyRetryMs.also { emptyRetryMs = minOf(it * 2, EPG_EMPTY_RETRY_MAX_MS) }
                    // Part of the guide is here: the rest may still be on its way, or these channels have none.
                    else -> maxOf(emptyRetryMs, EPG_EMPTY_RETRY_MAX_MS)
                        .also { emptyRetryMs = minOf(it * 2, EPG_WINDOW_REFETCH_MS) }
                }
                // Re-select "now" from the fetched window as programmes end, without a new fetch.
                while (true) {
                    val now = clock()
                    val current = window.mapValues { (_, programs) -> currentProgramAt(programs, now) }
                        .mapNotNull { (key, program) -> program?.let { key to it } }.toMap()
                    _epgProgramMap.update { existing ->
                        buildMap {
                            putAll(existing)
                            lookupKeys.forEach { key ->
                                val program = current[key]
                                if (program != null) put(key, program) else remove(key)
                            }
                        }
                    }
                    if (!epgRolloverEnabled) return@launch
                    if (now >= refetchAt) break
                    // Next programme boundary (a current one ending or a later one starting).
                    val nextBoundary = window.values.asSequence().flatten()
                        .flatMap { sequenceOf(it.startTime, it.endTime) }
                        .filter { it > now }.minOrNull() ?: refetchAt
                    val wait = (minOf(nextBoundary, refetchAt) - now).coerceAtLeast(EPG_MIN_ROLLOVER_DELAY_MS)
                    delay(wait)
                }
            }
        }
    }

    private suspend fun loadEpgWindow(channels: List<Channel>, now: Long): Map<String, List<Program>> =
        buildMap {
            channels.groupBy { it.providerId }.forEach { (providerId, providerChannels) ->
                val fresh = epgRepository.getResolvedProgramsForChannels(
                    providerId = providerId,
                    channelIds = providerChannels.map { it.id },
                    startTime = now - EPG_WINDOW_BEHIND_MS,
                    endTime = now + EPG_WINDOW_AHEAD_MS
                )
                // Stream ids repeat between providers, so the merged window is keyed per provider.
                val freshByRow = providerChannels.mapNotNull { channel ->
                    val rowKey = channel.guideRowKey() ?: return@mapNotNull null
                    channel.guideLookupKey()?.let(fresh::get)?.let { rowKey to it }
                }.toMap()
                putAll(freshByRow)
                val freshCurrent = freshByRow.mapNotNull { (key, programs) ->
                    currentProgramAt(programs, now)?.let { key to it }
                }.toMap()
                putAll(
                    fetchXtreamNowPlayingFallback(
                        providerId = providerId,
                        channels = providerChannels,
                        existingPrograms = freshCurrent,
                        now = now
                    )
                )
            }
        }

    private suspend fun fetchXtreamNowPlayingFallback(
        providerId: Long,
        channels: List<Channel>,
        existingPrograms: Map<String, Program>,
        now: Long
    ): Map<String, List<Program>> {
        val providerType = providerRepository.getProvider(providerId)?.type
        if (
            providerType != com.streamvault.domain.model.ProviderType.XTREAM_CODES &&
            providerType != com.streamvault.domain.model.ProviderType.STALKER_PORTAL
        ) {
            return emptyMap()
        }

        ensurePersistedEmptyGuideKeys(providerId)
        val sentinelKeys = channels
            .filter(GuideCachePolicy::isSentinelChannel)
            .mapNotNull { channel -> GuideCachePolicy.cacheKey(providerId, channel)?.lookupKey }
            .toSet()
        markEmptyGuideKeys(providerId, sentinelKeys)

        val fallbackChannels = GuideCachePolicy.requestableChannels(
            providerId = providerId,
            channels = channels,
            sessionEmptyKeys = sessionEmptyGuideKeys,
            persistedEmptyAt = persistedEmptyGuideKeys[providerId].orEmpty(),
            existingProgramsByChannel = existingPrograms.mapValues { (_, program) -> listOf(program) },
            now = now
        ).filterNot { channel ->
            val failed = GuideCachePolicy.cacheKey(providerId, channel)?.let(failedGuideRequests::get)
            failed != null && now < failed.askAgainAt
        }.take(10)
        if (fallbackChannels.isEmpty()) {
            return emptyMap()
        }

        val programsByRequest = providerRepository.getProgramsForLiveStreams(
            providerId = providerId,
            requests = fallbackChannels.map { channel ->
                LiveStreamProgramRequest(
                    streamId = channel.streamId,
                    epgChannelId = channel.epgChannelId
                )
            },
            limit = 6
        )

        // The provider answers again, so no channel of it has to wait any longer.
        if (programsByRequest.values.any { it is Result.Success }) {
            failedGuideRequests.keys.removeAll { it.providerId == providerId }
        }

        return fallbackChannels.mapNotNull { channel ->
            val result = programsByRequest[
                LiveStreamProgramRequest(
                    streamId = channel.streamId,
                    epgChannelId = channel.epgChannelId
                )
            ]
            val programs = (result as? Result.Success)?.data.orEmpty()
            val cacheKey = GuideCachePolicy.cacheKey(providerId, channel) ?: return@mapNotNull null
            if (result is Result.Success) {
                if (programs.isEmpty()) {
                    markEmptyGuideKeys(providerId, setOf(cacheKey.lookupKey))
                } else {
                    clearEmptyGuideKeys(providerId, setOf(cacheKey.lookupKey))
                }
            } else if (result is Result.Error) {
                val pauseMs = failedGuideRequests[cacheKey]
                    ?.let { minOf(it.pauseMs * 2, EPG_FAILED_PAUSE_MAX_MS) }
                    ?: EPG_EMPTY_RETRY_MS
                failedGuideRequests[cacheKey] = FailedGuideRequest(now + pauseMs, pauseMs)
            }
            programs.takeIf { it.isNotEmpty() }?.let { found -> channel.guideRowKey()?.let { it to found } }
        }.toMap()
    }

    private suspend fun ensurePersistedEmptyGuideKeys(providerId: Long) {
        if (providerId !in persistedEmptyGuideKeys) {
            persistedEmptyGuideKeys[providerId] = preferencesRepository.getEmptyGuideKeys(providerId)
        }
    }

    private suspend fun markEmptyGuideKeys(providerId: Long, lookupKeys: Set<String>) {
        if (lookupKeys.isEmpty()) return
        val now = System.currentTimeMillis()
        lookupKeys.forEach { lookupKey ->
            sessionEmptyGuideKeys += GuideCacheKey(providerId, lookupKey)
        }
        persistedEmptyGuideKeys[providerId] = persistedEmptyGuideKeys[providerId].orEmpty() +
            lookupKeys.associateWith { now }
        preferencesRepository.addEmptyGuideKeys(providerId, lookupKeys)
    }

    private suspend fun clearEmptyGuideKeys(providerId: Long, lookupKeys: Set<String>) {
        if (lookupKeys.isEmpty()) return
        lookupKeys.forEach { lookupKey ->
            sessionEmptyGuideKeys.remove(GuideCacheKey(providerId, lookupKey))
        }
        persistedEmptyGuideKeys[providerId] = persistedEmptyGuideKeys[providerId].orEmpty()
            .filterKeys { it !in lookupKeys }
        preferencesRepository.removeEmptyGuideKeys(providerId, lookupKeys)
    }

    fun updateVisibleChannelWindow(channelIds: List<Long>, focusedChannelId: Long? = null) {
        val combinedIds = buildSet {
            addAll(channelIds)
            focusedChannelId?.let(::add)
        }
        if (_visibleChannelWindow.value != combinedIds) {
            _visibleChannelWindow.value = combinedIds
        }
    }

    fun addFavorite(channel: Channel) {
        viewModelScope.launch {
            val result = favoriteRepository.addFavorite(
                providerId = channel.providerId,
                contentId = channel.id,
                contentType = ContentType.LIVE,
                groupId = null
            )
            onDismissDialog()
            val message = if (result is Result.Error) {
                appContext.getString(R.string.favorite_add_failed)
            } else {
                appContext.getString(R.string.home_added_to_favorites, channel.name)
            }
            _uiState.update { it.copy(userMessage = message) }
        }
    }

    fun removeFavorite(channel: Channel) {
        viewModelScope.launch {
            // The favourite may have been saved on another quality variant than the one shown.
            channel.allVariantRawIds().forEach { id ->
                favoriteRepository.removeFavorite(
                    providerId = channel.providerId,
                    contentId = id,
                    contentType = ContentType.LIVE,
                    groupId = null
                )
            }
            onDismissDialog()
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.home_removed_from_favorites, channel.name)) }
        }
    }

    private fun isReservedGroupName(name: String): Boolean =
        name.equals("Favorites", ignoreCase = true) ||
            name.equals(appContext.getString(R.string.live_category_order_favorites), ignoreCase = true)

    fun createCustomGroup(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.home_group_name_invalid)) }
            return
        }
        if (isReservedGroupName(trimmed)) {
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.home_group_name_reserved)) }
            return
        }
        val state = _uiState.value
        val dialogChannel = state.selectedChannelForDialog
        // Another provider's group of the same name cannot take the channel in the dialog, so it does not block one.
        val foreignGroupIds = state.dialogForeignGroupIds.takeIf { dialogChannel != null }.orEmpty()
        if (state.categories.any { it.id !in foreignGroupIds && it.name.equals(trimmed, ignoreCase = true) }) {
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.home_group_name_duplicate, trimmed)) }
            return
        }

        viewModelScope.launch {
            // A group only takes channels of its own provider.
            val providerId = dialogChannel?.providerId ?: resolveLiveWriteProviderId()
            if (providerId == null) {
                _uiState.update { it.copy(userMessage = appContext.getString(R.string.home_group_requires_provider_scope)) }
                return@launch
            }
            val result = favoriteRepository.createGroup(providerId, trimmed, contentType = ContentType.LIVE)
            val message = if (result is Result.Error) R.string.home_group_create_failed else R.string.home_group_created
            _uiState.update { it.copy(userMessage = appContext.getString(message, trimmed)) }
        }
    }

    private fun observeCombinedRecentChannels(providerIds: List<Long>) {
        recentChannelsJob?.cancel()
        recentChannelsJob = viewModelScope.launch {
            combine(
                observeRecentLiveIds(providerIds, limit = RECENT_CHANNEL_LIMIT)
                    .flatMapLatest(::loadChannelsByOrderedIds),
                preferencesRepository.parentalControlLevel
            ) { channels, level ->
                AdultContentVisibilityPolicy.filterForAggregatedSurface(
                    channels, level
                ) { isAdult || isUserProtected }
            }.collect { visible ->
                _uiState.update { it.copy(recentChannels = visible) }
                updateRecentCategoryCount(visible.size)
            }
        }
    }

    private fun observeRecentChannels(providerId: Long) {
        recentChannelsJob?.cancel()
        recentChannelsJob = viewModelScope.launch {
            combine(
                playbackHistoryRepository.getRecentlyWatchedLiveByProvider(providerId, limit = RECENT_CHANNEL_LIMIT)
                    .map { it.toRecentLiveContentIds() }
                    .flatMapLatest { ids -> loadChannelsByOrderedIds(ids) },
                preferencesRepository.parentalControlLevel
            ) { channels, level ->
                AdultContentVisibilityPolicy.filterForAggregatedSurface(
                    channels, level
                ) { isAdult || isUserProtected }
            }.collect { visible ->
                _uiState.update { it.copy(recentChannels = visible) }
                updateRecentCategoryCount(visible.size)
            }
        }
    }

    private fun updateRecentCategoryCount(count: Int) {
        _uiState.update { state ->
            state.copy(
                categories = state.categories.map { category ->
                    if (category.id == VirtualCategoryIds.RECENT) category.copy(count = count) else category
                }
            )
        }
    }

    fun requestRenameGroup(category: Category) {
        if (!category.isVirtual || category.id in setOf(VirtualCategoryIds.FAVORITES, VirtualCategoryIds.RECENT)) return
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
        val trimmed = name.trim()
        when {
            trimmed.isBlank() -> {
                _uiState.update { it.copy(renameGroupError = appContext.getString(R.string.home_group_name_invalid)) }
                return
            }
            isReservedGroupName(trimmed) -> {
                _uiState.update { it.copy(renameGroupError = appContext.getString(R.string.home_group_name_reserved)) }
                return
            }
            _uiState.value.categories.any { existing ->
                existing.id != category.id && existing.name.equals(trimmed, ignoreCase = true)
            } -> {
                _uiState.update { it.copy(renameGroupError = appContext.getString(R.string.home_group_name_duplicate, trimmed)) }
                return
            }
        }

        viewModelScope.launch {
            if (favoriteRepository.renameGroup(-category.id, trimmed) is Result.Error) {
                // The dialog stays open with the name, ready to try again.
                _uiState.update {
                    it.copy(renameGroupError = appContext.getString(R.string.home_group_rename_failed, category.name))
                }
                return@launch
            }
            _uiState.update {
                it.copy(
                    showRenameGroupDialog = false,
                    groupToRename = null,
                    renameGroupError = null,
                    userMessage = appContext.getString(R.string.home_group_renamed, trimmed)
                )
            }
        }
    }

    fun requestDeleteGroup(category: Category) {
        if (!category.isVirtual || category.id in setOf(VirtualCategoryIds.FAVORITES, VirtualCategoryIds.RECENT)) return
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
            val message = if (result is Result.Error) R.string.home_group_delete_failed else R.string.home_group_deleted
            _uiState.update {
                it.copy(
                    showDeleteGroupDialog = false,
                    groupToDelete = null,
                    userMessage = appContext.getString(message, category.name)
                )
            }
        }
    }

    fun addToGroup(channel: Channel, category: Category) {
        if (!category.isVirtual || category.id in setOf(VirtualCategoryIds.FAVORITES, VirtualCategoryIds.RECENT)) return
        viewModelScope.launch {
            val groupId = -category.id
            val result = favoriteRepository.addFavorite(
                providerId = channel.providerId,
                contentId = channel.id,
                contentType = ContentType.LIVE,
                groupId = groupId
            )
            onDismissDialog()
            val message = if (result is Result.Error) R.string.home_msg_group_add_failed else R.string.home_msg_added_to_group
            _uiState.update { it.copy(userMessage = appContext.getString(message, channel.name, category.name)) }
        }
    }

    fun removeFromGroup(channel: Channel, category: Category) {
        if (!category.isVirtual || category.id in setOf(VirtualCategoryIds.FAVORITES, VirtualCategoryIds.RECENT)) return
        viewModelScope.launch {
            val groupId = -category.id
            channel.allVariantRawIds().forEach { id ->
                favoriteRepository.removeFavorite(
                    providerId = channel.providerId,
                    contentId = id,
                    contentType = ContentType.LIVE,
                    groupId = groupId
                )
            }
            onDismissDialog()
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.home_msg_removed_from_group, channel.name, category.name)) }
        }
    }

    fun moveChannel(channel: Channel, direction: Int) {
        val currentCategory = _uiState.value.selectedCategory ?: return
        if (!currentCategory.isVirtual || currentCategory.id == VirtualCategoryIds.RECENT) return

        val currentList = _localChannels.value.toMutableList()
        val index = currentList.indexOfFirst { it.id == channel.id }
        if (index == -1) return

        val newIndex = index + direction
        if (newIndex < 0 || newIndex >= currentList.size) return

        java.util.Collections.swap(currentList, index, newIndex)
        _localChannels.value = currentList

        viewModelScope.launch {
            val groupId = if (currentCategory.id == VirtualCategoryIds.FAVORITES) null else -currentCategory.id

            val favoritesFlow = if (groupId == null) {
                observeLiveFavorites(currentLiveProviderIds())
            } else {
                favoriteRepository.getFavoritesByGroup(groupId)
            }

            val favorites = favoritesFlow.first()
            val favoriteMap = favorites.associateBy { it.contentId }

            val reorderedFavorites = currentList.flatMap { ch ->
                ch.allVariantRawIds().mapNotNull(favoriteMap::get)
            }

            favoriteRepository.reorderFavorites(reorderedFavorites)
        }
    }

    fun userMessageShown() {
        _uiState.update { it.copy(userMessage = null) }
    }

    fun refreshData() {
        val provider = _uiState.value.provider ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            providerRepository.refreshProviderData(provider.id, force = true)
            tvInputChannelSyncManager.refreshTvInputCatalog()
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    fun onShowDialog(channel: Channel) {
        _uiState.update {
            it.copy(showDialog = true, selectedChannelForDialog = channel, dialogForeignGroupIds = emptySet())
        }
        viewModelScope.launch {
            val memberships = channel.allVariantRawIds()
                .flatMap { favoriteRepository.getGroupMemberships(channel.providerId, it, ContentType.LIVE) }
                .distinct()
            _uiState.update { it.copy(dialogGroupMemberships = memberships.map { groupId -> -kotlin.math.abs(groupId) }) }
        }
        viewModelScope.launch {
            val foreignGroupIds = currentLiveProviderIds()
                .filter { it != channel.providerId }
                .flatMap { favoriteRepository.getGroups(it, ContentType.LIVE).first() }
                .mapTo(mutableSetOf()) { -it.id }
            _uiState.update { it.copy(dialogForeignGroupIds = foreignGroupIds) }
        }
    }

    fun onDismissDialog() {
        _uiState.update { it.copy(showDialog = false, selectedChannelForDialog = null) }
    }

    fun moveM3uChannelToMovies(channel: Channel) {
        if (!isM3uUiContext()) return
        viewModelScope.launch {
            when (val result = m3uClassificationRepository.classifyChannel(
                providerId = channel.providerId,
                channelId = channel.id,
                target = M3uClassificationTarget.MOVIE
            )) {
                is Result.Success -> {
                    onDismissDialog()
                    _uiState.update { it.copy(userMessage = appContext.getString(R.string.home_msg_moved_to_movies, channel.name)) }
                }
                is Result.Error -> _uiState.update { it.copy(userMessage = result.message) }
                Result.Loading -> Unit
            }
        }
    }

    fun moveM3uChannelToSeries(channel: Channel, assignment: M3uSeriesAssignment) {
        if (!isM3uUiContext()) return
        viewModelScope.launch {
            when (val result = m3uClassificationRepository.classifyChannel(
                providerId = channel.providerId,
                channelId = channel.id,
                target = M3uClassificationTarget.SERIES,
                series = assignment
            )) {
                is Result.Success -> {
                    onDismissDialog()
                    _uiState.update { it.copy(userMessage = appContext.getString(R.string.home_msg_moved_to_series, channel.name)) }
                }
                is Result.Error -> _uiState.update { it.copy(userMessage = result.message) }
                Result.Loading -> Unit
            }
        }
    }

    fun loadM3uCategoryItems(category: Category, onLoaded: (List<M3uCategoryItem>) -> Unit) {
        if (!isM3uUiContext()) return
        val providerId = _uiState.value.provider?.id ?: return
        viewModelScope.launch {
            when (val result = m3uClassificationRepository.getCategoryItems(providerId, category.id)) {
                is Result.Success -> onLoaded(result.data)
                is Result.Error -> _uiState.update { it.copy(userMessage = result.message) }
                Result.Loading -> Unit
            }
        }
    }

    fun organizeM3uCategory(
        category: Category,
        target: M3uClassificationTarget,
        seriesAssignments: Map<Long, M3uSeriesAssignment> = emptyMap()
    ) {
        if (!isM3uUiContext()) return
        val providerId = _uiState.value.provider?.id ?: return
        viewModelScope.launch {
            when (val result = m3uClassificationRepository.classifyCategory(
                providerId = providerId,
                categoryId = category.id,
                target = target,
                seriesAssignments = seriesAssignments
            )) {
                is Result.Success -> {
                    dismissCategoryOptions()
                    _uiState.update { it.copy(userMessage = appContext.getString(R.string.home_msg_m3u_rule_saved)) }
                }
                is Result.Error -> _uiState.update { it.copy(userMessage = result.message) }
                Result.Loading -> Unit
            }
        }
    }

    private fun isM3uUiContext(): Boolean =
        !_uiState.value.isCombinedLiveSource && _uiState.value.provider?.type == ProviderType.M3U

    fun onShowHiddenChannelsDialog() {
        _uiState.update { it.copy(showHiddenChannelsDialog = true) }
    }

    fun onDismissHiddenChannelsDialog() {
        _uiState.update { it.copy(showHiddenChannelsDialog = false) }
    }

    suspend fun verifyPin(pin: String): Boolean {
        return preferencesRepository.verifyParentalPin(pin)
    }

    /** False when the PIN is needed before [channel] may go to split screen. */
    fun admitToSplitScreen(channel: Channel): Boolean {
        val state = _uiState.value
        fun lockedAt(level: Int, unlockedCategoryIds: Set<Long>) = isLiveHomeChannelLocked(
            channel, state.categories, state.selectedCategory, level, unlockedCategoryIds
        )
        if (!lockedAt(1, emptySet())) return true
        if (lockedAt(state.parentalControlLevel, state.unlockedCategoryIds) &&
            !parentalControlManager.isChannelUnlocked(channel.providerId, channel.id)
        ) {
            return false
        }
        unlockForSplitScreen(channel)
        return true
    }

    fun unlockForSplitScreen(channel: Channel) {
        parentalControlManager.unlockChannel(channel.providerId, channel.id)
    }

    /** Why the last PIN was rejected: no PIN set, a lockout, or a wrong PIN. */
    suspend fun explainRejectedPin(): com.streamvault.domain.usecase.ParentalPinRejection =
        com.streamvault.domain.usecase.parentalPinRejection(
            hasParentalPin = preferencesRepository.hasParentalPin.first(),
            lockoutRemainingMs = preferencesRepository.parentalPinLockoutRemainingMs()
        )

    suspend fun unlockCategoryWithPin(category: Category, pin: String): Result<Unit> {
        val bindings = combinedCategoriesById[category.id]?.bindings.orEmpty()
        val providerId = _uiState.value.provider?.id
            ?: bindings.firstOrNull()?.providerId
            ?: return Result.error("Locked category context is unavailable.")
        val result = unlockParentalCategory(
            UnlockParentalCategoryCommand(
                providerId = providerId,
                // A combined category's own id stands for no provider category.
                categoryId = bindings.firstOrNull()?.categoryId ?: category.id,
                pin = pin
            )
        )
        if (result is Result.Success) {
            if (bindings.isNotEmpty()) {
                // Every member category, and the combined id for the lock shown on the category itself.
                bindings.groupBy { it.providerId }.forEach { (memberId, members) ->
                    parentalControlManager.unlockCategories(
                        memberId,
                        members.map { it.categoryId }.toSet() + kotlin.math.abs(category.id)
                    )
                }
                unlockedCombinedCategoryId = category.id
            }
            selectCategory(category)
        }
        return result
    }

    fun setDefaultCategory(category: Category) {
        viewModelScope.launch {
            preferencesRepository.setDefaultCategory(category.id)
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.home_msg_set_default, category.name)) }
        }
    }

    fun consumeInitialChannelFocusRequest() {
        if (!_uiState.value.shouldAutoFocusFirstChannelOnEntry) return
        _uiState.update { it.copy(shouldAutoFocusFirstChannelOnEntry = false) }
    }

    /** The (provider, category) pairs a category action writes to; a combined category has one per member. */
    private fun categoryWriteTargets(category: Category): List<Pair<Long, Long>> {
        val state = _uiState.value
        return if (!state.isCombinedLiveSource) {
            listOfNotNull(state.provider?.id?.let { it to category.id })
        } else if (category.isVirtual) {
            emptyList()
        } else {
            combinedCategoriesById[category.id]?.bindings.orEmpty().map { it.providerId to it.categoryId }
        }
    }

    /** Only a provider's own category has a database row to lock; All Channels, Favorites, Recent and groups do not. */
    fun canToggleCategoryLock(category: Category): Boolean =
        !category.isVirtual && category.id != ChannelRepository.ALL_CHANNELS_ID &&
            categoryWriteTargets(category).isNotEmpty()

    fun toggleCategoryLock(category: Category) {
        if (!canToggleCategoryLock(category)) return
        val targets = categoryWriteTargets(category)
        viewModelScope.launch {
            val newStatus = !category.isUserProtected
            val results = targets.map { (providerId, categoryId) ->
                categoryRepository.setCategoryProtection(providerId, categoryId, category.type, newStatus)
            }
            // A new lock applies at once, so PIN unlocks given earlier are dropped.
            if (newStatus) {
                targets.forEach { (providerId, _) -> parentalControlManager.clearUnlockedCategories(providerId) }
            }
            val msg = if (results.any { it is Result.Error }) {
                appContext.getString(R.string.home_msg_lock_failed)
            } else {
                appContext.getString(
                    if (newStatus) R.string.home_msg_category_locked else R.string.home_msg_category_unlocked,
                    category.name
                )
            }
            _uiState.update { it.copy(userMessage = msg) }
        }
    }

    fun showCategoryOptions(category: Category) {
        _uiState.update { it.copy(selectedCategoryForOptions = category) }
    }

    fun dismissCategoryOptions() {
        _uiState.update { it.copy(selectedCategoryForOptions = null) }
    }

    fun hideCategory(category: Category) {
        if (category.isVirtual || category.id == ChannelRepository.ALL_CHANNELS_ID) return
        val targets = categoryWriteTargets(category).ifEmpty { return }
        viewModelScope.launch {
            targets.forEach { (providerId, categoryId) ->
                preferencesRepository.setCategoryHidden(
                    providerId = providerId,
                    type = ContentType.LIVE,
                    categoryId = categoryId,
                    hidden = true
                )
            }
            if (_uiState.value.selectedCategory?.id == category.id) {
                val fallbackCategory = _uiState.value.categories.firstOrNull { it.id != category.id }
                if (fallbackCategory != null) {
                    selectCategory(fallbackCategory)
                } else {
                    dismissCategoryOptions()
                }
            } else {
                dismissCategoryOptions()
            }
            _uiState.update { it.copy(userMessage = appContext.getString(R.string.home_msg_category_hidden, category.name)) }
        }
    }

    fun unhideCategory(category: Category) {
        if (_uiState.value.isCombinedLiveSource) return
        val providerId = _uiState.value.provider?.id ?: return
        viewModelScope.launch {
            preferencesRepository.setCategoryHidden(
                providerId = providerId,
                type = ContentType.LIVE,
                categoryId = category.id,
                hidden = false
            )
        }
    }

    fun unhideAllLiveCategories() {
        if (_uiState.value.isCombinedLiveSource) return
        val providerId = _uiState.value.provider?.id ?: return
        viewModelScope.launch {
            preferencesRepository.setHiddenCategoryIds(
                providerId = providerId,
                type = ContentType.LIVE,
                categoryIds = emptySet()
            )
        }
    }

    /**
     * Surfaces the list of currently-hidden Live channels for the active provider,
     * sorted by name. Mirrors the M5 `hiddenLiveCategories` pattern but uses
     * `getChannelsByIds` to resolve channel metadata (name) from the hidden id
     * set, since HomeViewModel does not retain an "all channels" snapshot in
     * memory.
     */
    val hiddenChannelsLiveTv: StateFlow<List<Channel>> =
        _uiState
            .map(::currentLiveProviderIds)
            .distinctUntilChanged()
            .flatMapLatest { providerIds ->
                if (providerIds.isEmpty()) flowOf(emptyList())
                else combine(providerIds.map(preferencesRepository::getHiddenChannelIds)) { sets ->
                    sets.flatMapTo(mutableSetOf<Long>()) { it }
                }
                    .flatMapLatest { hiddenIds ->
                        if (hiddenIds.isEmpty()) flowOf(emptyList())
                        else channelRepository.getChannelsByIds(hiddenIds.toList(), includeHidden = true)
                    }
                    .map { channels -> channels.sortedBy { it.name } }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    fun hideChannel(channel: Channel) {
        viewModelScope.launch {
            // Every variant of a grouped channel, or the group comes back as another one.
            channel.allVariantRawIds().forEach { id ->
                preferencesRepository.setChannelHidden(channel.providerId, id, true)
            }
            onDismissDialog()
        }
    }

    fun unhideChannel(channel: Channel) {
        viewModelScope.launch {
            channel.allVariantRawIds().forEach { id ->
                preferencesRepository.setChannelHidden(channel.providerId, id, false)
            }
        }
    }

    fun unhideAllChannels() {
        val providerIds = currentLiveProviderIds()
        viewModelScope.launch {
            providerIds.forEach { preferencesRepository.setHiddenChannelIds(it, emptySet()) }
        }
    }

    fun setShowAllChannelsCategory(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setShowAllChannelsCategory(enabled) }
    }

    fun setShowFavoritesCategory(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setShowFavoritesCategory(enabled) }
    }

    fun setShowRecentChannelsCategory(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setShowRecentChannelsCategory(enabled) }
    }

    fun clearRecentChannels() {
        // A combined source filtered to one provider clears only what the list shows.
        val providerIds = _uiState.value.selectedCombinedSourceProviderId?.let(::listOf)
            ?: currentLiveProviderIds()
        viewModelScope.launch {
            providerIds.forEach { playbackHistoryRepository.clearLiveHistoryForProvider(it) }
        }
    }

    fun removeChannelFromRecent(channel: Channel) {
        viewModelScope.launch {
            channel.allVariantRawIds().forEach { id ->
                playbackHistoryRepository.removeFromHistory(id, ContentType.LIVE, channel.providerId)
            }
        }
    }

    fun toggleCategoryPinned(category: Category) {
        if (category.isVirtual || category.id == ChannelRepository.ALL_CHANNELS_ID) return
        val currentState = _uiState.value
        val combinedProfileId = (currentState.activeLiveSource as? ActiveLiveSource.CombinedM3uSource)?.profileId
        val providerId = if (combinedProfileId == null) currentState.provider?.id ?: return else null
        val shouldPin = category.id !in currentState.pinnedCategoryIds
        viewModelScope.launch {
            val success = try {
                if (combinedProfileId != null) {
                    val profile = combinedM3uRepository.getProfile(combinedProfileId)
                    if (profile == null) {
                        _uiState.update { it.copy(userMessage = appContext.getString(R.string.live_order_save_failed)) }
                        false
                    } else {
                        val saved = preferencesRepository.getCombinedLiveCategoryOrder(profile.identityKey).first()
                        val pins = if (shouldPin) saved.pinnedCategoryIds + category.id else saved.pinnedCategoryIds - category.id
                        when (preferencesRepository.saveCombinedLiveCategoryOrder(
                            profile.identityKey,
                            saved.revision,
                            saved.copy(pinnedCategoryIds = pins)
                        )) {
                            is SaveLiveCategoryOrderResult.Saved -> true
                            is SaveLiveCategoryOrderResult.Conflict -> {
                                _uiState.update { it.copy(userMessage = appContext.getString(R.string.live_order_conflict)) }
                                false
                            }
                        }
                    }
                } else {
                    preferencesRepository.setCategoryPinned(
                        providerId = checkNotNull(providerId),
                        type = ContentType.LIVE,
                        categoryId = category.id,
                        pinned = shouldPin
                    )
                    true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(userMessage = appContext.getString(R.string.live_order_save_failed)) }
                false
            }
            if (!success) return@launch
            if (_uiState.value.activeLiveSource != currentState.activeLiveSource) return@launch
            dismissCategoryOptions()
            _uiState.update {
                it.copy(
                    userMessage = appContext.getString(
                        if (shouldPin) R.string.category_pinned else R.string.category_unpinned,
                        category.name
                    )
                )
            }
        }
    }

    fun useDefaultChannelOrder(category: Category) {
        val state = _uiState.value
        val provider = state.provider
        if ((!state.isCombinedLiveSource && provider == null) || category.id == VirtualCategoryIds.RECENT || state.isChannelReorderMode || state.isSavingChannelOrder) return
        if ((category.isAdult || category.isUserProtected) && state.parentalControlLevel in 1..2 && kotlin.math.abs(category.id) !in state.unlockedCategoryIds) return
        viewModelScope.launch {
            try {
                val combinedProfile = if (state.isCombinedLiveSource) {
                    val profileId = (state.activeLiveSource as? ActiveLiveSource.CombinedM3uSource)?.profileId ?: return@launch
                    combinedM3uRepository.getProfile(profileId) ?: return@launch
                } else null
                val group = if (category.isVirtual && category.id != VirtualCategoryIds.FAVORITES) {
                    favoriteRepository.getGroups(currentLiveProviderIds(state), ContentType.LIVE).first()
                        .singleOrNull { it.id == -category.id } ?: return@launch
                } else null
                val scope = when {
                    category.id == VirtualCategoryIds.FAVORITES && combinedProfile != null ->
                        LiveChannelOrderScope("combined:${combinedProfile.identityKey}", "live:favorites")
                    category.id == VirtualCategoryIds.FAVORITES -> liveFavoritesOrderScope(
                        com.streamvault.domain.policy.liveProviderOrderIdentity(checkNotNull(provider))
                    )
                    group != null -> liveCustomGroupOrderScope(
                        checkNotNull(providerRepository.getProvider(group.providerId)), group
                    )
                    combinedProfile != null -> combinedLiveChannelOrderScope(combinedProfile, category)
                    else -> liveChannelOrderScope(checkNotNull(provider), category)
                }
                val current = liveChannelOrderRepository.observe(scope).first()
                val result = liveChannelOrderRepository.save(scope, current.revision, current.copy(mode = LiveChannelOrderMode.USE_DEFAULT))
                if (_uiState.value.activeLiveSource == state.activeLiveSource) _uiState.update {
                    it.copy(userMessage = appContext.getString(if (result is LiveChannelOrderSaveResult.Saved)
                        R.string.live_order_saved else R.string.live_order_conflict))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_uiState.value.activeLiveSource == state.activeLiveSource) _uiState.update {
                    it.copy(userMessage = appContext.getString(R.string.live_order_save_failed))
                }
            }
        }
    }

    fun enterChannelReorderMode(category: Category) {
        if (category.id == VirtualCategoryIds.RECENT || _uiState.value.isSavingChannelOrder) return
        val state = _uiState.value
        if (!category.isVirtual && state.provider == null && !state.isCombinedLiveSource) return
        if ((category.isAdult || category.isUserProtected) && state.parentalControlLevel in 1..2 && kotlin.math.abs(category.id) !in state.unlockedCategoryIds) return
        dismissCategoryOptions()
        reorderLoadJob?.cancel()
        reorderLoadJob = viewModelScope.launch {
            try {
                val combinedProfile = if (state.isCombinedLiveSource) {
                    val profileId = (state.activeLiveSource as? ActiveLiveSource.CombinedM3uSource)?.profileId
                        ?: return@launch
                    combinedM3uRepository.getProfile(profileId) ?: return@launch
                } else null
                val currentProviderIds = currentLiveProviderIds(state)
                val group = if (category.isVirtual && category.id != VirtualCategoryIds.FAVORITES) {
                    favoriteRepository.getGroups(currentProviderIds, ContentType.LIVE).first()
                        .singleOrNull { it.id == -category.id } ?: return@launch
                } else null
                val scope = when {
                    category.id == VirtualCategoryIds.FAVORITES && combinedProfile != null ->
                        LiveChannelOrderScope("combined:${combinedProfile.identityKey}", "live:favorites")
                    category.id == VirtualCategoryIds.FAVORITES -> state.provider?.let {
                        liveFavoritesOrderScope(com.streamvault.domain.policy.liveProviderOrderIdentity(it))
                    }
                    group != null -> providerRepository.getProvider(group.providerId)?.let {
                        liveCustomGroupOrderScope(it, group)
                    }
                    !category.isVirtual && combinedProfile != null -> combinedLiveChannelOrderScope(combinedProfile, category)
                    !category.isVirtual -> state.provider?.let { liveChannelOrderScope(it, category) }
                    else -> null
                }
                val combinedProviderIdentity = linkedMapOf<Long, String>()
                if (combinedProfile != null) combinedProfile.members.filter { it.enabled }.forEach { member ->
                    providerRepository.getProvider(member.providerId)?.let { provider ->
                        combinedProviderIdentity[member.providerId] =
                            com.streamvault.domain.policy.liveProviderOrderIdentity(provider)
                    }
                }
                val orderKeySelector: (Channel) -> List<String> = if (
                    combinedProfile != null && (category.id == VirtualCategoryIds.FAVORITES || !category.isVirtual)
                ) {
                    { channel -> channel.liveOrderKeys(checkNotNull(combinedProviderIdentity[channel.providerId])) }
                } else {
                    { channel -> channel.liveOrderKeys() }
                }
                val settingsProviderId = group?.providerId ?: state.provider?.id ?: currentProviderIds.singleOrNull()
                val snapshot = when {
                    scope == null -> null
                    category.id == VirtualCategoryIds.FAVORITES && combinedProfile != null -> channelOrdering
                        .observeSettings(scope, currentProviderIds, combinedProviderIdentity).first()
                    settingsProviderId != null -> channelOrdering.observeSettings(scope, settingsProviderId).first()
                    else -> null
                }
                var saved = snapshot?.order ?: scope?.let { liveChannelOrderRepository.observe(it).first() } ?: LiveChannelOrder()
                val favoriteProvider = if (scope == null) currentProviderIds.singleOrNull() else null
                val favoriteSnapshot = if (favoriteProvider != null) {
                    val groupId = group?.id
                    (if (groupId == null) favoriteRepository.getFavorites(favoriteProvider, ContentType.LIVE).first()
                    else favoriteRepository.getFavoritesByGroup(groupId).first())
                        .filter { it.providerId == favoriteProvider && it.contentType == ContentType.LIVE && it.groupId == groupId }
                        .sortedWith(compareBy(Favorite::position, Favorite::id))
                } else null
                val complete = when {
                    category.isVirtual -> observeOrderedVirtualLiveChannels(category, state).first()
                    combinedProfile != null -> if (category.id == ChannelRepository.ALL_CHANNELS_ID) {
                        combinedM3uRepository.getCombinedAllChannels(combinedProfile.id).first()
                    } else {
                        val combinedCategory = combinedCategoriesById[category.id] ?: return@launch
                        combinedM3uRepository.getCombinedChannels(combinedProfile.id, combinedCategory).first()
                    }
                    else -> channelRepository.getChannelsByCategory(checkNotNull(state.provider).id, category.id).first()
                }
                if (scope != null && category.isVirtual) {
                    saved = liveChannelOrderRepository.observe(scope).first()
                }
                val channels = if (snapshot != null && !category.isVirtual) snapshot.apply(complete) else complete
                if (_uiState.value.activeLiveSource != state.activeLiveSource ||
                    _uiState.value.selectedCategory?.id != state.selectedCategory?.id) return@launch
                val visible = if (category.id == ChannelRepository.ALL_CHANNELS_ID) {
                    AdultContentVisibilityPolicy.filterForAggregatedSurface(channels, state.parentalControlLevel) { isAdult || isUserProtected }
                } else channels
                val baseKeys = if (scope != null) (saved.manualKeys + channels.flatMap(orderKeySelector)).distinct() else emptyList()
                reorderSession = ChannelReorderSession(state.activeLiveSource, category, scope, saved, visible, baseKeys,
                    orderKeySelector, favoriteSnapshot, favoriteProvider)
                _uiState.update {
                    it.copy(isChannelReorderMode = true, reorderCategory = category,
                        channelSearchQuery = "", filteredChannels = visible, hasChannels = visible.isNotEmpty(),
                        isLoading = false, hasMoreChannels = false, canUndoChannelReorder = false, canRedoChannelReorder = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(userMessage = appContext.getString(R.string.home_error_load_failed)) }
            }
        }
    }

    fun exitChannelReorderMode() {
        if (_uiState.value.isSavingChannelOrder) return
        reorderLoadJob?.cancel()
        reorderSession = null
        _uiState.update { it.copy(isChannelReorderMode = false, reorderCategory = null) }
        _decorationRequests.update { it + 1 }
        _uiState.value.selectedCategory?.let(::loadChannelsForCategory)
    }

    fun hasChannelOrderChanges(): Boolean = reorderSession?.draft?.hasChanges == true

    fun moveChannelUp(channel: Channel) = moveReorderChannel(channel, -1)
    fun moveChannelDown(channel: Channel) = moveReorderChannel(channel, 1)

    fun beginChannelReorderMove() {
        reorderSession?.let { it.pickupDraft = it.draft }
    }

    fun finishChannelReorderMove() {
        reorderSession?.pickupDraft = null
    }

    fun cancelChannelReorderMove() {
        val session = reorderSession ?: return
        if (_uiState.value.isSavingChannelOrder) return
        session.pickupDraft?.let { session.draft = it }
        session.pickupDraft = null
        publishReorderDraft(session)
    }

    private fun moveReorderChannel(channel: Channel, direction: Int) {
        val index = _uiState.value.filteredChannels.indexOfFirst { it.id == channel.id && it.providerId == channel.providerId }
        if (index >= 0) moveChannelToPosition(channel, index + direction + 1)
    }

    fun moveChannelToPosition(channel: Channel, position: Int) = moveChannelsToPosition(listOf(channel), position)

    fun moveChannelsToPosition(channels: List<Channel>, position: Int) {
        val state = _uiState.value
        val session = reorderSession ?: return
        val keys = channels.map { "${it.providerId}:${it.id}" }.toSet()
        if (!state.isChannelReorderMode || state.isSavingChannelOrder || keys.isEmpty() ||
            !session.draft.keys.containsAll(keys) || position !in 1..(session.draft.keys.size - keys.size + 1)) return
        session.draft = session.draft.moveToPosition(keys, position)
        publishReorderDraft(session)
    }

    fun undoChannelReorder() {
        val session = reorderSession ?: return
        if (_uiState.value.isSavingChannelOrder) return
        session.draft = session.draft.undo()
        publishReorderDraft(session)
    }

    fun redoChannelReorder() {
        val session = reorderSession ?: return
        if (_uiState.value.isSavingChannelOrder) return
        session.draft = session.draft.redo()
        publishReorderDraft(session)
    }

    private fun publishReorderDraft(session: ChannelReorderSession) {
        val byKey = session.original.associateBy { "${it.providerId}:${it.id}" }
        _uiState.update { it.copy(filteredChannels = session.draft.keys.map { key -> byKey.getValue(key) },
            canUndoChannelReorder = session.draft.canUndo, canRedoChannelReorder = session.draft.canRedo) }
    }

    fun saveChannelReorder() {
        val state = _uiState.value
        val session = reorderSession ?: return
        if (!state.isChannelReorderMode || state.isSavingChannelOrder || session.source != state.activeLiveSource) return
        val currentList = state.filteredChannels.toList()
        if (currentList.map { it.providerId to it.id } == session.original.map { it.providerId to it.id }) {
            exitChannelReorderMode()
            return
        }
        _uiState.update { it.copy(isSavingChannelOrder = true) }
        viewModelScope.launch {
            try {
                if (session.scope != null) {
                    val requested = session.saved.copy(mode = LiveChannelOrderMode.MANUAL,
                        manualKeys = mergeLiveOrderVisibleKeys(session.baseKeys, currentList.flatMap(session.orderKeySelector).distinct()))
                    when (liveChannelOrderRepository.save(session.scope, session.saved.revision, requested)) {
                        is LiveChannelOrderSaveResult.Conflict -> {
                            if (reorderSession === session) _uiState.update {
                                it.copy(isSavingChannelOrder = false, userMessage = appContext.getString(R.string.live_order_conflict))
                            }
                            return@launch
                        }
                        is LiveChannelOrderSaveResult.Saved -> Unit
                    }
                } else if (session.favoriteSnapshot != null && session.favoriteProviderId != null) {
                    val favorites = session.favoriteSnapshot
                    val visibleIds = currentList.flatMap { channel ->
                        val rawIds = channel.allVariantRawIds()
                        favorites.filter { it.contentId in rawIds }.map { it.id }
                    }.distinct()
                    val groupId = if (session.category.id == VirtualCategoryIds.FAVORITES) null else -session.category.id
                    val ids = mergeLiveCategoryPositions(favorites.map { it.id }, visibleIds)
                    when (favoriteRepository.reorderFavoritesIfUnchanged(session.favoriteProviderId, ContentType.LIVE, groupId, favorites, ids)) {
                        FavoriteOrderSaveResult.Saved -> Unit
                        FavoriteOrderSaveResult.Conflict -> {
                            if (reorderSession === session) _uiState.update {
                                it.copy(isSavingChannelOrder = false, userMessage = appContext.getString(R.string.live_order_conflict))
                            }
                            return@launch
                        }
                        FavoriteOrderSaveResult.Invalid -> error("Invalid favorite ordering")
                    }
                } else {
                    val category = session.category
                    val groupId = if (category.id == VirtualCategoryIds.FAVORITES) null else -category.id
                    val favorites = if (groupId == null) observeLiveFavorites(currentLiveProviderIds()).first()
                        else favoriteRepository.getFavoritesByGroup(groupId).first()
                    val byIdentity = favorites.associateBy { it.providerId to it.contentId }
                    val reordered = currentList.flatMap { channel ->
                        channel.allVariantRawIds().mapNotNull { byIdentity[channel.providerId to it] }
                    }
                    check(favoriteRepository.reorderFavorites(reordered) is Result.Success)
                }
                if (reorderSession === session) {
                    reorderSession = null
                    _uiState.update { it.copy(isSavingChannelOrder = false, isChannelReorderMode = false,
                        reorderCategory = null, userMessage = appContext.getString(R.string.live_order_saved)) }
                    _uiState.value.selectedCategory?.let(::loadChannelsForCategory)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (reorderSession === session) _uiState.update {
                    it.copy(isSavingChannelOrder = false, userMessage = appContext.getString(R.string.live_order_save_failed))
                }
            }
        }
    }

    private fun loadChannelsByOrderedIds(ids: List<Long>): Flow<List<Channel>> {
        if (ids.isEmpty()) return flowOf(emptyList())

        return channelRepository.getChannelsByIds(ids).map { unsorted ->
            unsorted.orderedByRequestedRawIds(ids)
        }
    }

    private suspend fun loadReorderChannels(category: Category): List<Channel> {
        if (!category.isVirtual || category.id == VirtualCategoryIds.RECENT) return emptyList()
        return observeOrderedVirtualLiveChannels(category, _uiState.value).first()
    }

    private fun List<PlaybackHistory>.toRecentLiveContentIds(): List<Long> =
        asSequence()
            .filter { it.contentType == ContentType.LIVE }
            .sortedByDescending { it.lastWatchedAt }
            .distinctBy { it.contentId }
            .map { it.contentId }
            .toList()

    private fun currentCombinedProviderIds(): List<Long> =
        _uiState.value.currentCombinedProfileMembers
            .filter { it.enabled }
            .map { it.providerId }

    private fun currentLiveProviderIds(state: HomeUiState = _uiState.value): List<Long> = when (val source = state.activeLiveSource) {
        is ActiveLiveSource.ProviderSource -> listOf(source.providerId)
        is ActiveLiveSource.CombinedM3uSource -> state.currentCombinedProfileMembers
            .filter { it.enabled }
            .map { it.providerId }
        null -> state.provider?.id?.let(::listOf).orEmpty()
    }

    private fun observeCurrentLiveFavorites(): Flow<List<Favorite>> =
        _uiState.map(::currentLiveProviderIds)
            .distinctUntilChanged()
            .flatMapLatest(::observeLiveFavorites)

    private fun observeLiveFavorites(providerIds: List<Long>): Flow<List<Favorite>> = when (providerIds.size) {
        0 -> flowOf(emptyList())
        1 -> favoriteRepository.getFavorites(providerIds.first(), ContentType.LIVE)
        else -> favoriteRepository.getFavorites(providerIds, ContentType.LIVE)
    }

    /** Migrates legacy favorite positions once, then applies the shared scoped mode to full membership. */
    private fun observeOrderedVirtualLiveChannels(category: Category, state: HomeUiState): Flow<List<Channel>> = flow {
        val providerIds = currentLiveProviderIds(state).distinct()
        val isFavorites = category.id == VirtualCategoryIds.FAVORITES
        val group = if (isFavorites) null else favoriteRepository.getGroups(providerIds, ContentType.LIVE)
            .first().singleOrNull { it.id == -category.id }
        if (!isFavorites && group == null) {
            emit(emptyList())
            return@flow
        }
        val combinedProfile = (state.activeLiveSource as? ActiveLiveSource.CombinedM3uSource)
            ?.let { combinedM3uRepository.getProfile(it.profileId) }
        val ownerProvider = group?.let { providerRepository.getProvider(it.providerId) }
        val favoriteScope = if (isFavorites) {
            when {
                combinedProfile != null -> LiveChannelOrderScope("combined:${combinedProfile.identityKey}", "live:favorites")
                else -> {
                    val providerId = providerIds.singleOrNull()
                    val provider = providerId?.let { providerRepository.getProvider(it) }
                    provider?.let { liveFavoritesOrderScope(com.streamvault.domain.policy.liveProviderOrderIdentity(it)) }
                }
            }
        } else {
            ownerProvider?.let { liveCustomGroupOrderScope(it, checkNotNull(group)) }
        }
        val orderScope = favoriteScope ?: run {
            emit(emptyList())
            return@flow
        }
        val identityById = if (isFavorites && combinedProfile != null) {
            providerIds.mapNotNull { id ->
                providerRepository.getProvider(id)?.let { id to com.streamvault.domain.policy.liveProviderOrderIdentity(it) }
            }.toMap()
        } else emptyMap()
        val keySelector: (Channel) -> List<String> = if (isFavorites && combinedProfile != null) {
            { channel -> channel.liveOrderKeys(checkNotNull(identityById[channel.providerId])) }
        } else {
            { channel -> channel.liveOrderKeys() }
        }
        val favoritesFlow = if (isFavorites) observeLiveFavorites(providerIds) else {
            favoriteRepository.getFavoritesByGroup(checkNotNull(group).id)
        }
        val scopedUsageProviders = if (isFavorites) providerIds else listOf(checkNotNull(group).providerId)
        emitAll(favoritesFlow.flatMapLatest { favorites ->
            val orderedFavorites = favorites.asSequence()
                .filter { it.contentType == ContentType.LIVE && it.groupId == group?.id && (group == null || it.providerId == group.providerId || isFavorites) }
                .sortedWith(compareBy<Favorite> { it.position }.thenBy { it.providerId }.thenBy { it.id })
                .toList()
            val ids = orderedFavorites.map { it.contentId }
            loadChannelsByOrderedIds(ids).flatMapLatest { completeRows ->
                flow {
                    if (completeRows.isEmpty()) {
                        emit(emptyList())
                        return@flow
                    }
                    val completeKeys = completeRows.flatMap(keySelector).distinct()
                    var saved = if (liveChannelOrderRepository.hasSavedOrder(orderScope)) {
                        liveChannelOrderRepository.observe(orderScope).first()
                    } else {
                        liveChannelOrderRepository.initializeIfAbsent(
                            orderScope,
                            LiveChannelOrder(
                                mode = LiveChannelOrderMode.MANUAL,
                                manualKeys = completeKeys
                            )
                        )
                    }
                    if (saved.manualKeys.isNotEmpty() || saved.mode == LiveChannelOrderMode.MANUAL) {
                        val reconciled = saved.reconcileVisibleMembership(ids, completeRows, completeKeys)
                        if (reconciled.manualKeys != saved.manualKeys) {
                            saved = when (val result = liveChannelOrderRepository.save(
                                orderScope,
                                saved.revision,
                                reconciled
                            )) {
                                is LiveChannelOrderSaveResult.Saved -> result.order
                                is LiveChannelOrderSaveResult.Conflict -> result.current
                            }
                        }
                    }
                    emitAll(channelOrdering.observeSettings(
                        orderScope,
                        scopedUsageProviders,
                        identityById
                    ).map { snapshot -> snapshot.apply(completeRows, keySelector) })
                }
            }
        })
    }

    private fun observeRecentLiveIds(providerIds: List<Long>, limit: Int): Flow<List<Long>> = when (providerIds.size) {
        0 -> flowOf(emptyList())
        1 -> playbackHistoryRepository.getRecentlyWatchedLiveByProvider(providerIds.first(), limit)
            .map { history -> history.toRecentLiveContentIds().take(limit) }
        else -> combine(providerIds.map { providerId ->
            playbackHistoryRepository.getRecentlyWatchedLiveByProvider(providerId, limit)
        }) { histories ->
            histories.toList()
                .flatMap { it }
                .asSequence()
                .filter { it.contentType == ContentType.LIVE }
                .sortedByDescending { it.lastWatchedAt }
                .distinctBy { it.providerId to it.contentId }
                .map { it.contentId }
                .take(limit)
                .toList()
        }
    }

    private fun resolveLiveWriteProviderId(preferredProviderId: Long? = null): Long? =
        preferredProviderId
            ?: _uiState.value.provider?.id
            ?: _uiState.value.selectedCombinedSourceProviderId
            ?: currentLiveProviderIds().singleOrNull()

    override fun onCleared() {
        epgJob?.cancel()
        loadChannelsJob?.cancel()
        categoriesJob?.cancel()
        recentChannelsJob?.cancel()
        clearPreview()
        super.onCleared()
    }
}

/**
 * Channels for the selected category. [hasMore] is null for sources that are not paged;
 * for paged sources it is decided before any in-memory filtering. [pageQuery] and
 * [pageLimit] identify which page request produced the list.
 */
private data class LoadedChannelList(
    val channels: List<Channel>,
    val hasMore: Boolean? = null,
    val pageQuery: String? = null,
    val pageLimit: Int = 0,
    /** The unsearched list [channels] were picked from; Group numbers count through it. Null: through [channels]. */
    val numberingList: List<Channel>? = null
)

/** Gives each channel the position it has in [wholeList]; a channel that is not in it gets no number. */
private fun List<Channel>.numberedAsIn(wholeList: List<Channel>): List<Channel> {
    val numbers = HashMap<Long, Int>()
    wholeList.forEachIndexed { index, channel ->
        channel.allVariantRawIds().forEach { numbers.getOrPut(it) { index + 1 } }
    }
    return map { channel ->
        val number = channel.allVariantRawIds().firstNotNullOfOrNull(numbers::get)
        if (number == null) channel.copy(number = 0, numberVisible = false) else channel.copy(number = number)
    }
}

/**
 * Non-paged sources ([pagedHasMore] null) ignore the browse/search limits and already hold every
 * row, so they report no further page; comparing their size to a limit no flow reads would stay
 * true forever once they hold that many rows.
 */
internal fun resolveHasMoreChannels(pagedHasMore: Boolean?): Boolean = pagedHasMore ?: false

/**
 * The channel loading state after a sync state change. While the selected category still waits for its first channel
 * list, the sync state leaves the flag alone: clearing it there showed "no channels" for a moment and made Live TV
 * drop the request to open on the default category's first channel.
 */
internal fun resolveLoadingForSyncState(
    isLoading: Boolean,
    hasChannels: Boolean,
    hasSelectedCategory: Boolean,
    isSyncing: Boolean,
    channelLoadPending: Boolean
): Boolean = when {
    hasChannels -> false
    isSyncing && hasSelectedCategory -> true
    channelLoadPending -> isLoading
    else -> isLoading && isSyncing
}

private data class CategorySelectionContext(
    val categories: List<Category>,
    val defaultCategoryId: Long?,
    val lastVisitedCategoryId: Long?,
    val pinnedCategoryIds: Set<Long>,
    val hiddenLiveCategories: List<Category>
)

/**
 * The category Live TV opens on when no default is saved: Favorites while it has channels, otherwise All channels,
 * otherwise the first category that has channels, so a first visit never lands on an empty list.
 */
internal fun fallbackLiveCategory(categories: List<Category>): Category? {
    categories.find { it.id == VirtualCategoryIds.FAVORITES && it.count > 0 }?.let { return it }
    categories.find { it.id == ChannelRepository.ALL_CHANNELS_ID }?.let { return it }
    return categories.firstOrNull { it.id != VirtualCategoryIds.FAVORITES && it.id != VirtualCategoryIds.RECENT && it.count > 0 }
        ?: categories.firstOrNull()
}
