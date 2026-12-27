package com.streamvault.feature.live.epg

import com.streamvault.core.ui.localization.AppliedAppLocale
import com.streamvault.domain.util.SearchableList
import com.streamvault.domain.util.runSuspendCatching
import com.streamvault.domain.playback.isArchivePlayable
import com.streamvault.feature.live.presentation.epg.liveGuideMetadataSearch
import com.streamvault.feature.live.presentation.model.guideLookupKey
import com.streamvault.feature.live.presentation.model.guideRowKey
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import kotlin.coroutines.cancellation.CancellationException
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.LiveCategoryOrder
import com.streamvault.domain.model.LiveChannelOrder
import com.streamvault.domain.model.LiveChannelOrderMode
import com.streamvault.domain.model.LiveChannelOrderScope
import com.streamvault.domain.policy.applyLiveCategorySections
import com.streamvault.domain.policy.applyProviderCategoryDisplayPreferences
import com.streamvault.domain.policy.combinedLiveChannelOrderScope
import com.streamvault.domain.policy.liveCustomGroupOrderScope
import com.streamvault.domain.policy.liveFavoritesOrderScope
import com.streamvault.domain.policy.liveOrderKeys
import com.streamvault.domain.policy.reconcileVisibleMembership
import com.streamvault.domain.policy.liveProviderOrderIdentity
import com.streamvault.domain.playback.hasAnyRawId
import com.streamvault.domain.playback.orderedByRequestedRawIds
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ProgramReminderManager
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ChannelEpgMapping
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.CombinedCategory
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.EpgOverrideCandidate
import com.streamvault.domain.model.Favorite
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.overlapsWindow
import com.streamvault.domain.model.shiftedByMinutes
import com.streamvault.domain.model.storedGuideWindow
import com.streamvault.domain.model.ProgramReminder
import com.streamvault.domain.model.ProgramReminderDeliveryState
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.domain.repository.EpgSourceRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.LiveStreamProgramRequest
import com.streamvault.domain.repository.LiveChannelOrderSaveResult
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.model.RecordingRecurrence
import com.streamvault.domain.model.RecordingConflictException
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingRequest
import com.streamvault.domain.model.Result
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.usecase.GetCustomCategories
import com.streamvault.domain.usecase.ObserveLiveChannelOrdering
import com.streamvault.domain.usecase.ScheduleRecording
import com.streamvault.domain.usecase.ScheduleRecordingCommand
import com.streamvault.domain.usecase.recordingRequestStartMs
import com.streamvault.data.manager.recording.recordingMessageText
import com.streamvault.data.preferences.PreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import android.app.Application
import com.streamvault.feature.live.R
import com.streamvault.player.applyLivePlaybackQualityLimits
import com.streamvault.player.di.PreviewPlayerEngine
import com.streamvault.feature.live.api.LivePreviewHandoffPort
import com.streamvault.feature.live.api.LivePreviewOrigin
import com.streamvault.feature.live.api.LivePreviewStreamPreparer
import com.streamvault.feature.live.preview.PreviewStreamHolder
import com.streamvault.player.PlaybackState
import com.streamvault.player.PlayerEngine
import com.streamvault.feature.live.presentation.epg.guidePrimeTimeAnchor
import com.streamvault.feature.live.presentation.epg.jumpGuideAnchorToDay
import com.streamvault.feature.live.presentation.epg.shiftGuideAnchorByDays
import com.streamvault.feature.live.presentation.epg.GuideChannelMode
import com.streamvault.feature.live.presentation.epg.GuideDensity
import com.streamvault.feature.live.presentation.epg.programReminderDeliveryIssue
import com.streamvault.feature.live.presentation.epg.programReminderReasonRes
import com.streamvault.feature.live.presentation.epg.isLiveGuideCategoryAccessible
import com.streamvault.feature.live.presentation.epg.isLiveGuideChannelLocked
import com.streamvault.feature.live.presentation.epg.resolveUnlockedCombinedCategoryIds
import com.streamvault.feature.live.presentation.epg.resolveLiveGuideCategorySelection
import com.streamvault.feature.live.presentation.epg.countMissingLiveGuideEntries
import com.streamvault.feature.live.presentation.epg.countLiveGuideChannelsWithSchedule
import com.streamvault.feature.live.presentation.epg.hasUpcomingLiveGuideData
import com.streamvault.feature.live.presentation.model.GuideCacheKey
import com.streamvault.feature.live.presentation.model.GuideCachePolicy
import javax.inject.Provider as InjectProvider

data class RecordingConflictInfo(
    val conflictingItems: List<RecordingItem>,
    val pendingRequest: RecordingRequest,
    val programTitle: String
)

data class EpgUiState(
    val currentProviderName: String? = null,
    val providerSourceLabel: String = "",
    val providerArchiveSummary: String = "",
    val combinedProfileId: Long? = null,
    val categories: List<Category> = emptyList(),
    val selectedCategoryId: Long = ChannelRepository.ALL_CHANNELS_ID,
    val programSearchQuery: String = "",
    val showScheduledOnly: Boolean = false,
    val selectedChannelMode: GuideChannelMode = GuideChannelMode.ALL,
    val selectedDensity: GuideDensity = GuideDensity.COMPACT,
    val parentalControlLevel: Int = 0,
    val showFavoritesOnly: Boolean = false,
    val favoriteChannelIds: Set<Long> = emptySet(),
    val channels: List<Channel> = emptyList(),
    val programsByChannel: Map<String, List<Program>> = emptyMap(),
    val isInitialLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val totalChannelCount: Int = 0,
    val channelsWithSchedule: Int = 0,
    val failedScheduleCount: Int = 0,
    val lastUpdatedAt: Long? = null,
    val isGuideStale: Boolean = false,
    val guideAnchorTime: Long = DEFAULT_NOW,
    /** True while the window tracks the clock; navigation then reopens on "now" instead of this anchor. */
    val isFollowingNow: Boolean = true,
    val guideWindowStart: Long = DEFAULT_NOW - EpgViewModel.LOOKBACK_MS,
    val guideWindowEnd: Long = DEFAULT_NOW + EpgViewModel.LOOKAHEAD_MS,
    val recordingMessage: String? = null,
    val reminderMessage: String? = null,
    val pendingRecordingConflict: RecordingConflictInfo? = null,
    val hasMoreChannels: Boolean = false,
    // A filter matched nothing in the loaded pages and automatic paging stopped.
    val canLoadMoreFilteredChannels: Boolean = false,
    // Counts loaded rows before schedule/search filters, so a filtered page still advances paging.
    val loadedChannelCount: Int = 0,
    val isLoadingMoreChannels: Boolean = false,
    val previewPlayerEngine: PlayerEngine? = null,
    val isPreviewLoading: Boolean = false,
    val previewErrorMessage: String? = null,
    val previewChannelId: Long? = null,
    val focusRestoreGeneration: Int = 0,
) {
    companion object {
        private val DEFAULT_NOW = System.currentTimeMillis()
    }
}

data class EpgOverrideUiState(
    val channel: Channel? = null,
    val currentMapping: ChannelEpgMapping? = null,
    val searchQuery: String = "",
    val candidates: List<EpgOverrideCandidate> = emptyList(),
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val error: String? = null
)

data class ProgramReminderUiState(
    val providerId: Long = 0L,
    val channelId: String = "",
    val programTitle: String = "",
    val programStartTime: Long = 0L,
    val isScheduled: Boolean = false,
    val isLoading: Boolean = false
) {
    fun matches(providerId: Long, channelId: String, programTitle: String, programStartTime: Long): Boolean =
        this.providerId == providerId &&
            this.channelId == channelId &&
            this.programTitle == programTitle &&
            this.programStartTime == programStartTime
}

private data class GuideProgramsResult(
    val programsByChannel: Map<String, List<Program>>,
    val failedCount: Int
)

private data class GuideChannelSelection(
    val channels: List<Channel>,
    val favoriteChannelIds: Set<Long>
)

private data class GuideBaseRequest(
    val categories: List<Category>,
    val hiddenCategoryIds: Set<Long>,
    val resolvedCategoryId: Long,
    val parentalControlLevel: Int,
    val anchorTime: Long,
    val favoritesOnly: Boolean,
    val windowStart: Long,
    val windowEnd: Long,
    val guideSourcePolicy: GuideSourcePolicy? = null
)

private data class GuideBaseSnapshot(
    val providerId: Long,
    val currentProviderName: String,
    val providerSourceLabel: String,
    val providerArchiveSummary: String,
    val categories: List<Category>,
    val selectedCategoryId: Long,
    val parentalControlLevel: Int,
    val showFavoritesOnly: Boolean,
    val favoriteChannelIds: Set<Long>,
    val allChannels: List<Channel>,
    val visibleChannels: List<Channel>,
    val baseProgramsByChannel: Map<String, List<Program>>,
    val failedScheduleCount: Int,
    val lastUpdatedAt: Long,
    val baseChannelsWithSchedule: Int,
    val baseGuideStale: Boolean,
    val guideAnchorTime: Long,
    val guideWindowStart: Long,
    val guideWindowEnd: Long,
    val hiddenCategoryIds: Set<Long> = emptySet(),
    val hasMoreChannels: Boolean = false,
    val guideSourcePolicy: GuideSourcePolicy? = null
)

private data class GuideDisplaySnapshot(
    val channels: List<Channel>,
    val programsByChannel: Map<String, List<Program>>,
    val totalChannelCount: Int,
    val channelsWithSchedule: Int,
    val isGuideStale: Boolean
)

private data class GuideBaseComputation(
    val guideResult: GuideProgramsResult,
    val now: Long,
    val channelsWithSchedule: Int,
    val hasUpcomingData: Boolean
)

private data class GuideSelectionRequest(
    val requestedCategoryId: Long,
    val favoritesOnly: Boolean,
    val parentalControlLevel: Int,
    val unlockedCategoryIds: Set<Long>,
    val isStartupSelection: Boolean
)

private data class CombinedGuideDependencies(
    val combinedCategories: List<CombinedCategory>,
    val providerIds: List<Long>,
    val customCategories: List<Category>,
    val selection: Pair<GuideSelectionSeed, Int>
)

private data class CombinedGuideRequest(
    val request: GuideBaseRequest,
    val providerIds: List<Long>
)

private data class GuideFallbackContext(
    val providerId: Long,
    val selectedCategoryId: Long,
    val guideAnchorTime: Long,
    val guideWindowStart: Long,
    val guideWindowEnd: Long,
    val visibleChannelIds: List<Long>,
    val guideSourcePolicy: GuideSourcePolicy?
)

/** The programme the guide was opened for, such as a Search result; [isLocked] when it needs the parental PIN first. */
data class GuideProgramTarget(val channel: Channel, val program: Program, val isLocked: Boolean)

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class EpgViewModel @Inject constructor(
    private val liveChannelOrderRepository: com.streamvault.domain.repository.LiveChannelOrderRepository,
    private val providerRepository: ProviderRepository,
    private val combinedM3uRepository: CombinedM3uRepository,
    private val channelRepository: ChannelRepository,
    private val epgRepository: EpgRepository,
    private val epgSourceRepository: EpgSourceRepository,
    private val favoriteRepository: FavoriteRepository,
    private val preferencesRepository: PreferencesRepository,
    private val parentalControlManager: ParentalControlManager,
    private val programReminderManager: ProgramReminderManager,
    private val getCustomCategories: GetCustomCategories,
    private val scheduleRecording: ScheduleRecording,
    private val recordingManager: RecordingManager,
    @param:PreviewPlayerEngine private val playerEngineProvider: InjectProvider<PlayerEngine>,
    private val pluginManager: LivePreviewStreamPreparer,
    private val livePreviewHandoffManager: LivePreviewHandoffPort,
    application: Application,
    private val liveWatchUsageRepository: com.streamvault.domain.repository.LiveWatchUsageRepository? = null,
    private val clock: GuideClock = GuideClock(),
    private val savedState: SavedStateHandle = SavedStateHandle(),
    private val previewGate: com.streamvault.domain.manager.LivePreviewConnectionGate? = null,
) : ViewModel() {

    private val appContext = application

    companion object {
        const val MAX_CHANNELS = 60
        private const val NAVIGATION_FAVORITES_APPLIED = "navigationFavoritesApplied"
        private const val NAVIGATION_TARGET_APPLIED = "navigationTargetApplied"
        private const val MAX_EXTERNAL_SEARCH_SCOPE_IDS = 2_000
        private const val XTREAM_GUIDE_FALLBACK_CHUNK_SIZE = 12
        private const val MAX_XTREAM_GUIDE_FALLBACK_PROGRAMS = 6
        const val LOOKBACK_MS = 60 * 60 * 1000L
        const val LOOKAHEAD_MS = 6 * 60 * 60 * 1000L
        const val HALF_HOUR_SHIFT_MS = 30 * 60 * 1000L
        const val WINDOW_SHIFT_MS = 3 * 60 * 60 * 1000L
        const val PAGE_SHIFT_MS = LOOKBACK_MS + LOOKAHEAD_MS
        const val DAY_SHIFT_MS = 24 * 60 * 60 * 1000L
        const val PRIME_TIME_HOUR = 20
        const val NO_ACTIVE_PROVIDER = "NO_ACTIVE_PROVIDER"

        /** A following guide re-anchors to now once now passes the middle of its window. */
        const val FOLLOW_NOW_REANCHOR_MS = (LOOKAHEAD_MS - LOOKBACK_MS) / 2

        /**
         * Returns the saved guide anchor only when the window it opens still shows the current
         * time (the anchor is at most [LOOKAHEAD_MS] old and at most [LOOKBACK_MS] ahead).
         * Older or far-future anchors, such as "Tomorrow" chosen days ago, return null so the
         * guide opens on "now".
         */
        /**
         * A restored anchor (saved, or carried back from the player) cannot say whether it came from
         * "now" or from a user jump. One in the recent past, no further back than the re-anchor point,
         * is what a following guide leaves behind, so it keeps following; anything else stays put.
         */
        fun isFollowingNowAnchor(anchorMs: Long, nowMs: Long): Boolean =
            anchorMs in (nowMs - FOLLOW_NOW_REANCHOR_MS)..nowMs

        /** How far ahead a programme can start for the guide to open at it (see [applyNavigationContext]). */
        private const val MAX_PROGRAM_TARGET_AHEAD_MS = 48 * 60 * 60 * 1000L

        fun restorableGuideAnchor(savedAnchorMs: Long?, nowMs: Long): Long? {
            val saved = savedAnchorMs?.takeIf { it > 0L } ?: return null
            return saved.takeIf { it in (nowMs - LOOKAHEAD_MS)..(nowMs + LOOKBACK_MS) }
        }
    }

    private val _uiState = MutableStateFlow(EpgUiState())
    val uiState: StateFlow<EpgUiState> = _uiState.asStateFlow()

    private val selectedCategoryId = MutableStateFlow(ChannelRepository.ALL_CHANNELS_ID)
    private val guideAnchorTime = MutableStateFlow(clock.nowMs())
    // True while the window tracks the clock (open, Jump to now, anchor restored to now); any
    // user-chosen time stops it. Read by the ticker thread, hence volatile.
    @Volatile private var followingNow = true
    // Rows the grid last reported on screen; a time shift reloads programmes around them first.
    @Volatile private var lastVisibleChannelIds: List<Long> = emptyList()
    private val showScheduledOnly = MutableStateFlow(false)
    private val selectedChannelMode = MutableStateFlow(GuideChannelMode.ALL)
    // Moves on each clock tick while a time-based channel mode is on, so its list is filtered again.
    private val channelModeClock = MutableStateFlow(0L)
    private val selectedDensity = MutableStateFlow(GuideDensity.COMPACT)
    private val showFavoritesOnly = MutableStateFlow(false)
    private val programSearchQuery = MutableStateFlow("")
    /** Dispatcher for searching the names of a long channel list off the main thread. */
    internal var computeDispatcher: CoroutineDispatcher = Dispatchers.Default
    @Volatile
    internal var guideMetadataSearch: SearchableList<Channel>? = null
        private set
    private val startupCategoryId = MutableStateFlow<Long?>(null)
    // Navigation arguments win over restored preferences. restoreGuidePreferences() reads several
    // DataStore values and can finish after applyNavigationContext(), so it must not overwrite them.
    private var navigationCategoryApplied = false
    private var navigationAnchorApplied = false
    // These two are applied once. They are saved, so a restored guide does not apply its route again.
    private var navigationFavoritesApplied: Boolean
        get() = savedState[NAVIGATION_FAVORITES_APPLIED] ?: false
        set(value) { savedState[NAVIGATION_FAVORITES_APPLIED] = value }
    private var navigationTargetApplied: Boolean
        get() = savedState[NAVIGATION_TARGET_APPLIED] ?: false
        set(value) { savedState[NAVIGATION_TARGET_APPLIED] = value }
    // The route decided the filter in this instance, so the saved preference must not overwrite it.
    private var navigationSetFavorites = false
    // The channel the guide was opened for. A combined source has categories of its own, so there the requested
    // category, which is the channel's provider category, is looked up through it. Until the user picks a category.
    private var navigationTargetChannelId: Long? = null
    private val _programTarget = MutableStateFlow<GuideProgramTarget?>(null)
    val programTarget: StateFlow<GuideProgramTarget?> = _programTarget.asStateFlow()
    private val refreshNonce = MutableStateFlow(0)
    private val baseGuideSnapshot = MutableStateFlow<GuideBaseSnapshot?>(null)
    private val _overrideUiState = MutableStateFlow(EpgOverrideUiState())
    val overrideUiState: StateFlow<EpgOverrideUiState> = _overrideUiState.asStateFlow()
    private val _programReminderUiState = MutableStateFlow(ProgramReminderUiState())
    val programReminderUiState: StateFlow<ProgramReminderUiState> = _programReminderUiState.asStateFlow()
    private var overrideSearchJob: Job? = null
    private var guideFallbackJob: Job? = null
    private var guideFallbackContext: GuideFallbackContext? = null
    // Channels waiting for, or already handed to, the running fallback job (main thread only).
    private val guideFallbackQueue = LinkedHashMap<Long, Channel>()
    private val guideFallbackRequested = HashSet<Long>()
    private val sessionEmptyGuideKeys = mutableSetOf<GuideCacheKey>()
    private val persistedEmptyGuideKeys = mutableMapOf<Long, Map<String, Long>>()
    private var loadMoreJob: Job? = null
    @Volatile private var emptyFilterPageStreak: Int = 0
    // Pages of visibleChannels added by a focus jump without programme data, keyed to the
    // allChannels instance they belong to (a refresh replaces it and resets the bookkeeping).
    private var gapPagesOwner: List<Channel>? = null
    private val pendingGapPages = mutableSetOf<Int>()
    private val inFlightGapPages = mutableSetOf<Int>()
    private var combinedCategoriesById: Map<Long, CombinedCategory> = emptyMap()
    private var previewPlayerEngine: PlayerEngine? = null
    private val previewStreams = PreviewStreamHolder(pluginManager::stop)
    private var previewSessionVersion: Long = 0L
    private var previewPlaybackJob: Job? = null
    private var previewErrorJob: Job? = null
    /** Resolves and starts the preview stream; cancelled with the preview so it cannot start later. */
    private var previewLoadJob: Job? = null

    init {
        restoreGuidePreferences()
        observeGuideBase()
        observeGuidePresentation()
        observeEmptyFilteredGuide()
        observeReminderDeliveryIssues()
        observeFollowNow()
        // A hand-picked match whose programmes were not stored gets them some time later.
        viewModelScope.launch {
            epgSourceRepository.observePinnedProgrammeFetches().collect { refresh() }
        }
        viewModelScope.launch {
            livePreviewHandoffManager.reverseHandoffOrigin.collect { origin ->
                if (origin == LivePreviewOrigin.GUIDE) {
                    resumePreviewFromHandoff()
                }
            }
        }
    }

    private fun observeFollowNow() {
        viewModelScope.launch(clock.tickContext) {
            while (true) {
                clock.awaitTick()
                if (followingNow && clock.nowMs() > guideAnchorTime.value + FOLLOW_NOW_REANCHOR_MS) {
                    jumpToNow()
                }
                if (selectedChannelMode.value != GuideChannelMode.ALL) {
                    channelModeClock.value = clock.nowMs()
                }
            }
        }
    }

    private fun observeReminderDeliveryIssues() {
        viewModelScope.launch {
            programReminderManager.observeUpcomingReminders()
                .map(::programReminderDeliveryIssue)
                .distinctUntilChanged()
                .collectLatest { issue ->
                    if (issue != null) {
                        val reason = appContext.getString(programReminderReasonRes(issue.reason))
                        val message = appContext.getString(
                            R.string.epg_reminder_not_delivered,
                            issue.programTitle,
                            reason
                        )
                        _uiState.update { it.copy(reminderMessage = message) }
                    }
                }
        }
    }

    fun selectCategory(categoryId: Long) {
        startupCategoryId.value = null
        navigationTargetChannelId = null
        if (selectedCategoryId.value == categoryId) return
        baseGuideSnapshot.value?.providerId?.takeIf { it > 0L }?.let { providerId ->
            parentalControlManager.retainUnlockedCategory(
                providerId = providerId,
                categoryId = categoryId.takeIf { it > 0L && it != ChannelRepository.ALL_CHANNELS_ID }
            )
        }
        selectedCategoryId.value = categoryId
    }

    fun updateProgramSearchQuery(query: String) {
        // The search path loads the programmes it needs itself; do not bulk-load every gap page here.
        programSearchQuery.value = query
    }

    fun clearProgramSearch() {
        if (programSearchQuery.value.isBlank()) return
        programSearchQuery.value = ""
    }

    suspend fun verifyPin(pin: String): Boolean =
        preferencesRepository.verifyParentalPin(pin)

    /** Why the last PIN was rejected: no PIN set, a lockout, or a wrong PIN. */
    suspend fun explainRejectedPin(): com.streamvault.domain.usecase.ParentalPinRejection =
        com.streamvault.domain.usecase.parentalPinRejection(
            hasParentalPin = preferencesRepository.hasParentalPin.first(),
            lockoutRemainingMs = preferencesRepository.parentalPinLockoutRemainingMs()
        )

    fun previewChannel(channel: Channel) {
        if (_uiState.value.previewChannelId == channel.id && _uiState.value.previewPlayerEngine != null) return
        val version = ++previewSessionVersion
        val engine = previewPlayerEngine ?: playerEngineProvider.get().also { previewPlayerEngine = it }
        previewPlaybackJob?.cancel()
        previewErrorJob?.cancel()
        previewLoadJob?.cancel()
        yieldToRecordings(engine)
        _uiState.update {
            it.copy(
                previewChannelId = channel.id,
                previewPlayerEngine = engine,
                isPreviewLoading = true,
                previewErrorMessage = null
            )
        }
        // Only a message about the player goes away when it plays again, not one about loading the channel.
        var playerFailed = false
        previewPlaybackJob = viewModelScope.launch {
            engine.playbackState.collectLatest { state ->
                if (!isActivePreviewSession(version, channel.id)) return@collectLatest
                if (state == PlaybackState.ERROR) playerFailed = true
                val recovered = state == PlaybackState.READY && playerFailed
                if (recovered) playerFailed = false
                _uiState.update { s ->
                    s.copy(
                        isPreviewLoading = state == PlaybackState.IDLE || state == PlaybackState.BUFFERING,
                        previewErrorMessage = when {
                            recovered -> null
                            state == PlaybackState.ERROR && s.previewErrorMessage.isNullOrBlank() ->
                                appContext.getString(R.string.live_preview_failed)
                            else -> s.previewErrorMessage
                        }
                    )
                }
            }
        }
        previewErrorJob = viewModelScope.launch {
            engine.error.collectLatest { error ->
                if (!isActivePreviewSession(version, channel.id)) return@collectLatest
                if (error != null) {
                    playerFailed = true
                    _uiState.update {
                        it.copy(
                            isPreviewLoading = false,
                            previewErrorMessage = error.message.ifBlank { appContext.getString(R.string.live_preview_failed) }
                        )
                    }
                }
            }
        }
        previewLoadJob = viewModelScope.launch {
            if (!mayPreview(channel.providerId, engine, version, channel.id)) return@launch
            when (val result = channelRepository.getStreamInfo(channel)) {
                is Result.Success -> {
                    if (!isActivePreviewSession(version, channel.id)) return@launch
                    val preparedStreamInfo = when (val r = pluginManager.prepare(result.data)) {
                        is Result.Success -> r.data
                        is Result.Error -> {
                            if (!isActivePreviewSession(version, channel.id)) return@launch
                            _uiState.update {
                                it.copy(isPreviewLoading = false, previewErrorMessage = r.message.ifBlank { appContext.getString(R.string.live_preview_failed) })
                            }
                            return@launch
                        }
                        Result.Loading -> result.data
                    }
                    if (!isActivePreviewSession(version, channel.id)) {
                        previewStreams.discard(preparedStreamInfo)
                        return@launch
                    }
                    previewStreams.accept(preparedStreamInfo)
                    engine.stop()
                    engine.setDecoderModes(
                        audioMode = preferencesRepository.playerAudioDecoderMode.first(),
                        videoMode = preferencesRepository.playerVideoDecoderMode.first()
                    )
                    engine.setSurfaceMode(preferencesRepository.playerSurfaceMode.first())
                    engine.setForceStereoAudio(preferencesRepository.playerForceStereoAudio.first())
                    engine.applyLivePlaybackQualityLimits(preferencesRepository, channel)
                    engine.setPlaybackBufferMode(preferencesRepository.playerPlaybackBufferMode.first())
                    // A recording may have started meanwhile.
                    if (!mayPreview(channel.providerId, engine, version, channel.id)) return@launch
                    engine.prepare(preparedStreamInfo)
                    engine.setVolume(1f)
                    engine.play()
                    livePreviewHandoffManager.registerPreviewSession(
                        channel = channel,
                        streamInfo = preparedStreamInfo,
                        engine = engine,
                        origin = LivePreviewOrigin.GUIDE
                    )
                    previewGate?.opened(this@EpgViewModel, channel.providerId) {
                        isActivePreviewSession(version, channel.id)
                    }
                }
                is Result.Error -> {
                    if (!isActivePreviewSession(version, channel.id)) return@launch
                    _uiState.update { it.copy(isPreviewLoading = false, previewErrorMessage = result.message) }
                }
                Result.Loading -> Unit
            }
        }
    }

    fun beginPreviewHandoff(channel: Channel): Boolean {
        val engine = previewPlayerEngine ?: return false
        if (_uiState.value.previewChannelId != channel.id) return false
        if (!livePreviewHandoffManager.beginFullscreenHandoff(channel.id, engine)) return false
        previewStreams.handOff()
        // Opening full screen: a recording must not stop this player any more.
        engine.setConnectionYield(null)
        previewGate?.closed(this)

        previewSessionVersion++
        previewPlaybackJob?.cancel()
        previewErrorJob?.cancel()
        previewLoadJob?.cancel()
        previewPlaybackJob = null
        previewErrorJob = null
        previewPlayerEngine = null
        _uiState.update {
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
        val session = livePreviewHandoffManager.consumeReverseHandoff(LivePreviewOrigin.GUIDE) ?: return
        val engine = session.engine
        previewSessionVersion++
        val version = previewSessionVersion
        previewPlaybackJob?.cancel()
        previewErrorJob?.cancel()
        previewLoadJob?.cancel()
        previewPlaybackJob = null
        previewErrorJob = null
        previewPlayerEngine?.stop()
        previewPlayerEngine?.release()
        previewStreams.accept(session.streamInfo)
        previewPlayerEngine = engine
        engine.setMediaSessionEnabled(false)
        engine.setAudioFocusBypassed(true)
        yieldToRecordings(engine)
        engine.setForegroundPlayback(false)
        engine.play()
        livePreviewHandoffManager.registerPreviewSession(
            channelId = session.channelId,
            providerId = session.providerId,
            streamInfo = session.streamInfo,
            engine = engine,
            origin = LivePreviewOrigin.GUIDE
        )
        _uiState.update {
            it.copy(
                previewChannelId = session.channelId,
                focusRestoreGeneration = it.focusRestoreGeneration + 1,
                previewPlayerEngine = engine,
                isPreviewLoading = false,
                previewErrorMessage = null
            )
        }
        previewPlaybackJob = viewModelScope.launch {
            engine.playbackState.collectLatest { state ->
                if (!isActivePreviewSession(version, session.channelId)) return@collectLatest
                if (state == PlaybackState.ERROR && _uiState.value.previewErrorMessage == null) {
                    _uiState.update { it.copy(previewErrorMessage = appContext.getString(R.string.live_preview_failed)) }
                } else if (state == PlaybackState.READY) {
                    _uiState.update { it.copy(previewErrorMessage = null) }
                }
            }
        }
        previewLoadJob = viewModelScope.launch {
            if (!mayPreview(session.providerId, engine, version, session.channelId, session.channelId)) return@launch
            previewGate?.opened(this@EpgViewModel, session.providerId) {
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
        previewLoadJob?.cancel()
        livePreviewHandoffManager.clear(engine)
        previewStreams.release()
        engine.stop()
        previewGate?.closed(this)
        _uiState.update {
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
        val engine = previewPlayerEngine ?: return
        previewSessionVersion++
        previewPlaybackJob?.cancel()
        previewErrorJob?.cancel()
        previewLoadJob?.cancel()
        previewPlaybackJob = null
        previewErrorJob = null
        livePreviewHandoffManager.clear(engine)
        previewStreams.release()
        previewGate?.closed(this)
        engine.stop()
        engine.release()
        previewPlayerEngine = null
        _uiState.update {
            it.copy(
                previewChannelId = null,
                previewPlayerEngine = null,
                isPreviewLoading = false,
                previewErrorMessage = null
            )
        }
    }

    /**
     * Call before navigating to the fullscreen player. If `channel` matches the current preview,
     * hands the engine off; otherwise releases the preview so two streams can't run in parallel.
     */
    fun handoffOrClearForFullscreen(channel: Channel) {
        if (!beginPreviewHandoff(channel)) clearPreview()
    }

    private fun isActivePreviewSession(version: Long, channelId: Long): Boolean =
        version == previewSessionVersion && _uiState.value.previewChannelId == channelId

    override fun onCleared() {
        super.onCleared()
        previewPlaybackJob?.cancel()
        previewErrorJob?.cancel()
        previewStreams.release()
        previewPlayerEngine?.stop()
        previewPlayerEngine?.release()
        previewPlayerEngine = null
    }

    fun unlockCategory(categoryId: Long) {
        if (_uiState.value.combinedProfileId != null) {
            // Combined guide: the category id is synthetic, so unlock it for every member provider.
            // One call per provider: each call replaces what was unlocked for that provider.
            combinedCategoriesById[categoryId]?.bindings.orEmpty()
                .groupBy { it.providerId }
                .forEach { (providerId, bindings) ->
                    parentalControlManager.unlockCategories(providerId, bindings.map { it.categoryId }.toSet())
                }
            return
        }
        val providerId = baseGuideSnapshot.value?.providerId?.takeIf { it > 0L } ?: return
        parentalControlManager.unlockCategory(providerId, categoryId)
    }

    /** After the PIN for one channel: its own category, which in a combined guide is not the one listed. */
    fun unlockCategoryOf(channel: Channel) {
        val categoryId = channel.categoryId ?: return
        parentalControlManager.unlockCategory(channel.providerId, categoryId)
    }

    fun refresh() {
        refreshNonce.update { it + 1 }
    }

    private fun isGuideFilterActive(): Boolean =
        showScheduledOnly.value || selectedChannelMode.value != GuideChannelMode.ALL

    private fun canPageGuideChannels(snapshot: GuideBaseSnapshot): Boolean =
        resolveGuideHasMoreChannels(
            baseHasMore = snapshot.hasMoreChannels,
            searchActive = programSearchQuery.value.isNotBlank(),
            filterActive = isGuideFilterActive(),
            consecutiveEmptyPages = emptyFilterPageStreak
        )

    /** When a filter hides every loaded row there is no grid to ask for the next page, so ask here. */
    private fun observeEmptyFilteredGuide() {
        viewModelScope.launch {
            _uiState.map { state ->
                state.loadedChannelCount.takeIf {
                    state.channels.isEmpty() && state.hasMoreChannels && !state.isLoadingMoreChannels &&
                        it == baseGuideSnapshot.value?.visibleChannels?.size
                }
            }.distinctUntilChanged().collect { if (it != null) requestMoreChannels() }
        }
    }

    fun loadMoreFilteredChannels() {
        emptyFilterPageStreak = 0
        _uiState.update {
            it.copy(hasMoreChannels = true, canLoadMoreFilteredChannels = false, isInitialLoading = true)
        }
    }

    fun requestMoreChannels() {
        val snapshot = baseGuideSnapshot.value ?: return
        if (!canPageGuideChannels(snapshot)) return
        if (loadMoreJob?.isActive == true) return
        val start = snapshot.visibleChannels.size
        val end = minOf(snapshot.allChannels.size, start + MAX_CHANNELS)
        if (end <= start) {
            baseGuideSnapshot.update { it?.copy(hasMoreChannels = false) }
            return
        }
        startChannelRangeLoad(snapshot, programsFrom = start, newVisibleEnd = end)
    }

    /**
     * Loads, in one request, the page containing [channelId] (used to restore focus on a far-away
     * channel). Returns true when a load was started and the caller should wait for it; false when
     * no paging is needed or possible (channel already loaded, unknown to this category, search
     * active), in which case the caller should focus what it has.
     *
     * Channels between the loaded range and the target page are added without programme data, so
     * the cost is one page of programmes rather than one page per skipped page.
     */
    fun requestChannelWindow(channelId: Long): Boolean {
        val snapshot = baseGuideSnapshot.value ?: return false
        if (!canPageGuideChannels(snapshot)) return false
        val plan = planGuideChannelJump(
            allChannels = snapshot.allChannels,
            visibleCount = snapshot.visibleChannels.size,
            targetChannelId = channelId,
            pageSize = MAX_CHANNELS
        ) ?: return false
        startChannelRangeLoad(snapshot, programsFrom = plan.programsFrom, newVisibleEnd = plan.newVisibleEnd)
        return true
    }

    /**
     * Loads programmes for pages of [GuideBaseSnapshot.visibleChannels] that a focus jump added
     * without programme data. [first] and [last] are indexes into the visible channels. Idempotent:
     * pages already loaded or in flight are skipped.
     */
    fun ensureProgrammesForRange(first: Int, last: Int) {
        baseGuideSnapshot.value?.visibleChannels?.let { visible ->
            if (last >= first && first in visible.indices) {
                lastVisibleChannelIds = visible.subList(first, minOf(visible.size, last + 1)).map(Channel::id)
            }
        }
        if (pendingGapPages.isEmpty() || last < first) return
        ensureGapPages((first / MAX_CHANNELS..last / MAX_CHANNELS).toSet())
    }

    /** Grid entry point: the ids of the rows currently on screen. */
    fun ensureProgrammesForChannels(channelIds: List<Long>) {
        if (channelIds.isNotEmpty()) lastVisibleChannelIds = channelIds
        if (pendingGapPages.isEmpty() || channelIds.isEmpty()) return
        val snapshot = baseGuideSnapshot.value ?: return
        val wanted = channelIds.toHashSet()
        val pages = mutableSetOf<Int>()
        snapshot.allChannels.forEachIndexed { index, channel ->
            if (channel.id in wanted) pages.add(index / MAX_CHANNELS)
        }
        if (pages.isNotEmpty()) ensureGapPages(pages)
    }

    private fun ensureGapPages(pages: Set<Int>) {
        val snapshot = baseGuideSnapshot.value ?: return
        if (gapPagesOwner !== snapshot.allChannels) {
            pendingGapPages.clear()
            inFlightGapPages.clear()
            gapPagesOwner = null
            return
        }
        val toLoad = pages.filter { page ->
            page in pendingGapPages && page !in inFlightGapPages &&
                page * MAX_CHANNELS < snapshot.visibleChannels.size
        }.sorted()
        if (toLoad.isEmpty()) return
        inFlightGapPages.addAll(toLoad)
        val channels = toLoad.flatMap { page ->
            snapshot.allChannels.subList(
                page * MAX_CHANNELS,
                minOf(snapshot.allChannels.size, (page + 1) * MAX_CHANNELS)
            )
        }
        viewModelScope.launch {
            try {
                val programs = loadGuideProgramsForSnapshot(snapshot, channels)
                var applied = false
                baseGuideSnapshot.update { s ->
                    applied = s != null &&
                        s.allChannels === snapshot.allChannels &&
                        s.providerId == snapshot.providerId &&
                        s.guideWindowStart == snapshot.guideWindowStart &&
                        s.guideWindowEnd == snapshot.guideWindowEnd
                    if (applied) s?.copy(baseProgramsByChannel = s!!.baseProgramsByChannel + programs.programsByChannel) else s
                }
                if (applied && gapPagesOwner === snapshot.allChannels) {
                    pendingGapPages.removeAll(toLoad.toSet())
                    if (!isGuideFilterActive()) {
                        baseGuideSnapshot.value?.let { enrichGuideSnapshot(it, channels) }
                    }
                }
            } finally {
                inFlightGapPages.removeAll(toLoad.toSet())
            }
        }
    }

    private fun startChannelRangeLoad(
        snapshot: GuideBaseSnapshot,
        programsFrom: Int,
        newVisibleEnd: Int
    ) {
        loadMoreJob?.cancel()
        val loadedChannels = snapshot.allChannels.subList(programsFrom, newVisibleEnd).toList()
        val isJump = programsFrom != snapshot.visibleChannels.size
        _uiState.update { it.copy(isLoadingMoreChannels = true) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                val programs = loadGuideProgramsForSnapshot(snapshot, loadedChannels)
                val current = baseGuideSnapshot.value ?: return@launch
                // Discard a page if the underlying guide changed while it was loading. Snapshots
                // copy() these lists untouched, so reference equality is a cheap, safe check.
                if (current.providerId != snapshot.providerId ||
                    current.selectedCategoryId != snapshot.selectedCategoryId ||
                    current.guideWindowStart != snapshot.guideWindowStart ||
                    current.guideWindowEnd != snapshot.guideWindowEnd ||
                    !sameChannelIds(current.allChannels, snapshot.allChannels) ||
                    !sameChannelIds(current.visibleChannels, snapshot.visibleChannels)
                ) return@launch
                val newVisible = current.allChannels.subList(0, newVisibleEnd).toList()
                baseGuideSnapshot.update { s ->
                    s?.copy(
                        visibleChannels = newVisible,
                        baseProgramsByChannel = s.baseProgramsByChannel + programs.programsByChannel,
                        hasMoreChannels = newVisible.size < s.allChannels.size
                    )
                }
                if (isJump) {
                    // A republish may have replaced the list instance with identical content; own the live one.
                    val liveChannels = baseGuideSnapshot.value?.allChannels ?: current.allChannels
                    if (gapPagesOwner !== liveChannels) {
                        pendingGapPages.clear()
                        inFlightGapPages.clear()
                        gapPagesOwner = liveChannels
                    }
                    val firstGapPage = (snapshot.visibleChannels.size + MAX_CHANNELS - 1) / MAX_CHANNELS
                    for (page in firstGapPage until programsFrom / MAX_CHANNELS) pendingGapPages.add(page)
                    // A filter hides rows without programmes, so the skipped pages must load now.
                    if (isGuideFilterActive()) loadAllPendingGapPages()
                }
                // Pages loaded only to feed a filter must not trigger network fallbacks; they are
                // enriched when the filter is cleared (see observeGuidePresentation).
                if (!isGuideFilterActive()) {
                    baseGuideSnapshot.value?.let { enrichGuideSnapshot(it, if (isJump) loadedChannels else null) }
                }
            } finally {
                if (loadMoreJob === self) {
                    loadMoreJob = null
                    _uiState.update { it.copy(isLoadingMoreChannels = false) }
                }
            }
        }
        loadMoreJob = job
        job.start()
    }

    private fun sameChannelIds(a: List<Channel>, b: List<Channel>): Boolean {
        if (a === b) return true
        if (a.size != b.size) return false
        for (index in a.indices) if (a[index].id != b[index].id) return false
        return true
    }

    private suspend fun loadGuideProgramsForSnapshot(
        snapshot: GuideBaseSnapshot,
        channels: List<Channel>
    ): GuideProgramsResult =
        if (snapshot.providerId > 0L) {
            loadGuidePrograms(
                providerId = snapshot.providerId,
                channels = channels,
                windowStart = snapshot.guideWindowStart,
                windowEnd = snapshot.guideWindowEnd
            )
        } else {
            loadCombinedGuidePrograms(
                channels = channels,
                windowStart = snapshot.guideWindowStart,
                windowEnd = snapshot.guideWindowEnd
            )
        }

    /** A manual match is an external one, which these guide policies never use. */
    suspend fun canAdjustEpgMatch(providerId: Long): Boolean {
        val policy = providerRepository.getProvider(providerId)?.guideSourcePolicy
        return policy != GuideSourcePolicy.PROVIDER_ONLY && policy != GuideSourcePolicy.DISABLED
    }

    fun openEpgOverride(channel: Channel) {
        _overrideUiState.value = EpgOverrideUiState(
            channel = channel,
            isLoading = true
        )
        loadEpgOverrideCandidates(channel = channel, query = "", refreshMapping = true)
    }

    fun dismissEpgOverride() {
        overrideSearchJob?.cancel()
        _overrideUiState.value = EpgOverrideUiState()
    }

    fun loadProgramReminderState(channel: Channel, program: Program) {
        val providerId = program.providerId.takeIf { it > 0L } ?: channel.providerId
        val channelId = program.channelId
        if (providerId <= 0L || channelId.isBlank()) {
            _programReminderUiState.value = ProgramReminderUiState()
            return
        }
        _programReminderUiState.update {
            it.copy(
                providerId = providerId,
                channelId = channelId,
                programTitle = program.title,
                programStartTime = program.startTime,
                isLoading = true
            )
        }
        viewModelScope.launch {
            val scheduled = programReminderManager.isReminderScheduled(
                providerId = providerId,
                channelId = channelId,
                programTitle = program.title,
                programStartTime = program.startTime
            )
            _programReminderUiState.value = ProgramReminderUiState(
                providerId = providerId,
                channelId = channelId,
                programTitle = program.title,
                programStartTime = program.startTime,
                isScheduled = scheduled,
                isLoading = false
            )
        }
    }

    fun toggleProgramReminder(channel: Channel, program: Program) {
        val providerId = program.providerId.takeIf { it > 0L } ?: channel.providerId
        val channelId = program.channelId
        if (providerId <= 0L || channelId.isBlank()) return
        val currentState = _programReminderUiState.value
        val isScheduled = currentState.matches(providerId, channelId, program.title, program.startTime) &&
            currentState.isScheduled
        _programReminderUiState.update {
            it.copy(
                providerId = providerId,
                channelId = channelId,
                programTitle = program.title,
                programStartTime = program.startTime,
                isLoading = true
            )
        }
        viewModelScope.launch {
            val result = if (isScheduled) {
                programReminderManager.cancelReminder(
                    providerId = providerId,
                    channelId = channelId,
                    programTitle = program.title,
                    programStartTime = program.startTime
                )
            } else {
                programReminderManager.scheduleReminder(
                    providerId = providerId,
                    channelId = channelId,
                    channelName = channel.name,
                    program = program
                )
            }
            if (result is Result.Error) {
                val message = appContext.getString(
                    when {
                        isScheduled -> R.string.epg_reminder_remove_failed
                        program.startTime <= System.currentTimeMillis() -> R.string.epg_reminder_program_started
                        else -> R.string.epg_reminder_set_failed
                    }
                )
                _uiState.update { it.copy(reminderMessage = message) }
            }
            loadProgramReminderState(channel, program)
        }
    }

    fun scheduleRecording(channel: Channel, program: Program, recurrence: RecordingRecurrence = RecordingRecurrence.NONE) {
        // When the program is airing now, capture starts immediately. Free the provider connection
        // the guide preview is holding, or on single-connection Xtream accounts the capture would
        // be a second connection and get a 403. Recording from the guide means "record without
        // watching", so dropping the preview is intended; it only restarts on an explicit click.
        // Future programs schedule for later, so leave the preview running.
        if (program.startTime <= System.currentTimeMillis()) {
            clearPreview()
        }
        viewModelScope.launch {
            val command = ScheduleRecordingCommand(
                contentType = ContentType.LIVE,
                providerId = channel.providerId,
                channel = channel,
                streamUrl = channel.streamUrl,
                currentProgram = program,
                nextProgram = null,
                recurrence = recurrence
            )
            val result = scheduleRecording(command)
            when (result) {
                is Result.Success -> {
                    val message = scheduledRecordingMessage(result.data.id, program.title)
                    _uiState.update { it.copy(recordingMessage = message) }
                }
                is Result.Error -> {
                    if (result.exception is RecordingConflictException) {
                        val scheduledStartMs =
                            recordingRequestStartMs(program.startTime, System.currentTimeMillis(), recurrence)
                        val conflicts = recordingManager.getConflictingRecordings(
                            scheduledStartMs, program.endTime, channel.providerId
                        )
                        if (conflicts.isNotEmpty()) {
                            _uiState.update {
                                it.copy(
                                    pendingRecordingConflict = RecordingConflictInfo(
                                        conflictingItems = conflicts,
                                        pendingRequest = RecordingRequest(
                                            providerId = channel.providerId,
                                            channelId = channel.id,
                                            channelName = channel.name,
                                            streamUrl = channel.streamUrl,
                                            scheduledStartMs = scheduledStartMs,
                                            scheduledEndMs = program.endTime,
                                            programTitle = program.title,
                                            recurrence = recurrence
                                        ),
                                        programTitle = program.title ?: channel.name
                                    )
                                )
                            }
                            return@launch
                        }
                    }
                    val notice = when {
                        result.exception is RecordingConflictException ->
                            appContext.getString(R.string.epg_recording_conflict_notice)
                        // The schedule use case words its own refusals in English.
                        else -> (recordingMessageText(appContext, result.message) ?: result.message).ifBlank {
                            appContext.getString(R.string.epg_recording_failed_notice)
                        }
                    }
                    _uiState.update { it.copy(recordingMessage = notice) }
                }
                else -> {}
            }
        }
    }

    fun forceScheduleRecording() {
        val conflict = _uiState.value.pendingRecordingConflict ?: return
        viewModelScope.launch {
            val result = recordingManager.forceScheduleRecording(conflict.pendingRequest)
            val message = when (result) {
                is Result.Success -> scheduledRecordingMessage(result.data.id, conflict.programTitle)
                is Result.Error -> result.message
                    ?: appContext.getString(R.string.epg_recording_failed_notice)
                else -> return@launch
            }
            _uiState.update { it.copy(recordingMessage = message, pendingRecordingConflict = null) }
        }
    }

    /** Warns on Android 15+ when the recording is projected to exceed the background allowance. */
    private suspend fun scheduledRecordingMessage(recordingId: String, title: String?): String {
        val mayStopEarly = runSuspendCatching { recordingManager.mayExceedBackgroundTimeAllowance(recordingId) }
            .getOrDefault(false)
        return appContext.getString(
            if (mayStopEarly) R.string.epg_recording_scheduled_time_limit_notice else R.string.epg_recording_scheduled_notice,
            title
        )
    }

    fun dismissRecordingConflict() {
        _uiState.update { it.copy(pendingRecordingConflict = null) }
    }

    fun clearRecordingMessage() {
        _uiState.update { it.copy(recordingMessage = null) }
    }

    fun clearReminderMessage() {
        _uiState.update { it.copy(reminderMessage = null) }
    }

    fun reconcileProgramReminders() {
        viewModelScope.launch {
            programReminderManager.restoreScheduledReminders()
        }
    }

    fun updateEpgOverrideSearch(query: String) {
        val channel = _overrideUiState.value.channel ?: return
        _overrideUiState.update {
            it.copy(
                searchQuery = query,
                isLoading = true,
                error = null
            )
        }
        loadEpgOverrideCandidates(channel = channel, query = query, refreshMapping = false)
    }

    fun applyEpgOverride(candidate: EpgOverrideCandidate) {
        val channel = _overrideUiState.value.channel ?: return
        viewModelScope.launch {
            _overrideUiState.update { it.copy(isSaving = true, error = null) }
            when (val result = epgSourceRepository.applyManualOverride(
                providerId = channel.providerId,
                channelId = channel.id,
                epgSourceId = candidate.epgSourceId,
                xmltvChannelId = candidate.xmltvChannelId
            )) {
                is com.streamvault.domain.model.Result.Error -> {
                    _overrideUiState.update { it.copy(isSaving = false, error = result.message) }
                }
                else -> reloadAfterEpgMatchChange(channel)
            }
        }
    }

    fun clearEpgOverride() {
        val channel = _overrideUiState.value.channel ?: return
        viewModelScope.launch {
            _overrideUiState.update { it.copy(isSaving = true, error = null) }
            when (val result = epgSourceRepository.clearManualOverride(channel.providerId, channel.id)) {
                is com.streamvault.domain.model.Result.Error -> {
                    _overrideUiState.update { it.copy(isSaving = false, error = result.message) }
                }
                else -> reloadAfterEpgMatchChange(channel)
            }
        }
    }

    /** Drops only this channel's old programmes; the loaded rows stay, so focus and scroll do too. */
    private fun reloadAfterEpgMatchChange(channel: Channel) {
        guideFallbackJob?.cancel()
        channel.guideRowKey()?.let { key ->
            baseGuideSnapshot.update { it?.copy(baseProgramsByChannel = it.baseProgramsByChannel - key) }
        }
        dismissEpgOverride()
        refresh()
    }

    fun jumpToNow() {
        updateGuideAnchorTime(clock.nowMs(), followNow = true)
    }

    fun jumpForwardHalfHour() {
        updateGuideAnchorTime(guideAnchorTime.value + HALF_HOUR_SHIFT_MS)
    }

    fun jumpBackwardHalfHour() {
        updateGuideAnchorTime((guideAnchorTime.value - HALF_HOUR_SHIFT_MS).coerceAtLeast(0L))
    }

    fun jumpForward() {
        updateGuideAnchorTime(guideAnchorTime.value + WINDOW_SHIFT_MS)
    }

    fun jumpBackward() {
        updateGuideAnchorTime((guideAnchorTime.value - WINDOW_SHIFT_MS).coerceAtLeast(0L))
    }

    fun pageBackward() {
        updateGuideAnchorTime((guideAnchorTime.value - PAGE_SHIFT_MS).coerceAtLeast(0L))
    }

    fun pageForward() {
        updateGuideAnchorTime(guideAnchorTime.value + PAGE_SHIFT_MS)
    }

    fun jumpToTomorrow() {
        updateGuideAnchorTime(shiftGuideAnchorByDays(clock.nowMs(), 1))
    }

    fun jumpToPrimeTime() {
        updateGuideAnchorTime(guidePrimeTimeAnchor(guideAnchorTime.value, PRIME_TIME_HOUR))
    }

    fun jumpToPreviousDay() {
        updateGuideAnchorTime(shiftGuideAnchorByDays(guideAnchorTime.value, -1).coerceAtLeast(0L))
    }

    fun jumpToNextDay() {
        updateGuideAnchorTime(shiftGuideAnchorByDays(guideAnchorTime.value, 1))
    }

    fun jumpToDay(dayStartMillis: Long) {
        updateGuideAnchorTime(jumpGuideAnchorToDay(guideAnchorTime.value, dayStartMillis))
    }

    fun toggleScheduledOnly() {
        val enabled = !showScheduledOnly.value
        showScheduledOnly.value = enabled
        if (enabled) loadAllPendingGapPages()
        viewModelScope.launch {
            preferencesRepository.setGuideScheduledOnly(enabled)
        }
    }

    fun selectChannelMode(mode: GuideChannelMode) {
        selectedChannelMode.value = mode
        if (mode != GuideChannelMode.ALL) loadAllPendingGapPages()
        viewModelScope.launch {
            preferencesRepository.setGuideChannelMode(mode.name)
        }
    }

    fun selectDensity(density: GuideDensity) {
        selectedDensity.value = density
        viewModelScope.launch {
            preferencesRepository.setGuideDensity(density.name)
        }
    }

    fun toggleFavoritesOnly() {
        val enabled = !showFavoritesOnly.value
        showFavoritesOnly.value = enabled
        viewModelScope.launch {
            preferencesRepository.setGuideFavoritesOnly(enabled)
        }
    }

    fun applyNavigationContext(
        categoryId: Long?,
        anchorTime: Long?,
        favoritesOnly: Boolean?,
        channelId: Long? = null
    ) {
        if (channelId != null && anchorTime != null) {
            openAtProgram(channelId, categoryId, anchorTime)
            return
        }
        categoryId?.let { requested ->
            navigationCategoryApplied = true
            startupCategoryId.value = null
            selectedCategoryId.value = requested
        }
        anchorTime?.takeIf { it > 0L }?.let { requested ->
            navigationAnchorApplied = true
            // A route anchor can be hours old (back from the player after a long session); apply
            // the same staleness rule as the saved anchor and fall back to following now.
            val usable = restorableGuideAnchor(requested, clock.nowMs())
            if (usable != null) {
                followingNow = isFollowingNowAnchor(usable, clock.nowMs())
                guideAnchorTime.value = usable
            } else {
                followingNow = true
                guideAnchorTime.value = clock.nowMs()
            }
        }
        // A route without the filter carries false, so only true is a choice. It is applied once: the screen asks
        // again when it comes back, which must not undo a later toggle.
        if (favoritesOnly == true && !navigationFavoritesApplied) {
            navigationFavoritesApplied = true
            navigationSetFavorites = true
            showFavoritesOnly.value = true
        }
    }

    /**
     * Opens the guide on one programme: its category, its time and its details. Unlike a restored anchor the time may
     * be far ahead, because the user just chose it. Once only: the screen asks again when it comes back from the player.
     */
    private fun openAtProgram(channelId: Long, categoryId: Long?, startTime: Long) {
        if (navigationTargetApplied) return
        navigationTargetApplied = true
        navigationTargetChannelId = channelId
        navigationCategoryApplied = true
        navigationAnchorApplied = true
        navigationFavoritesApplied = true
        navigationSetFavorites = true
        startupCategoryId.value = null
        selectedCategoryId.value = categoryId ?: ChannelRepository.ALL_CHANNELS_ID
        showFavoritesOnly.value = false
        val now = clock.nowMs()
        val anchor = startTime.takeIf { it in now..(now + MAX_PROGRAM_TARGET_AHEAD_MS) }
            ?: restorableGuideAnchor(startTime, now)
            ?: now
        followingNow = isFollowingNowAnchor(anchor, now)
        guideAnchorTime.value = anchor
        viewModelScope.launch {
            val channel = channelRepository.getChannel(channelId) ?: return@launch
            val programs = loadGuidePrograms(channel.providerId, listOf(channel), startTime, startTime + 1L)
                .programsByChannel.values.flatten()
            val program = programs.firstOrNull { it.startTime == startTime }
                ?: programs.firstOrNull { startTime in it.startTime until it.endTime }
                ?: return@launch
            _programTarget.value = GuideProgramTarget(channel, program, isLocked = needsPin(channel))
        }
    }

    val unlockedCategoriesByProvider: StateFlow<Map<Long, Set<Long>>>
        get() = parentalControlManager.unlockedCategoriesByProvider

    fun onProgramTargetOpened() {
        _programTarget.value = null
    }

    /** False for a category already unlocked, as it is when Search asked for the PIN before opening the guide. */
    private suspend fun needsPin(channel: Channel): Boolean {
        val level = preferencesRepository.parentalControlLevel.first()
        val categories = channelRepository.getCategories(channel.providerId).first().associateBy { it.id }
        val unlocked = parentalControlManager.unlockedCategoriesForProvider(channel.providerId).first()
        return isLiveGuideChannelLocked(channel, categories, level, unlocked)
    }

    /** The category of a combined source that holds the provider category the guide was opened for. */
    private suspend fun requestedCombinedCategory(requestedId: Long, combined: List<CombinedCategory>): Long {
        val targetChannelId = navigationTargetChannelId ?: return requestedId
        if (requestedId == ChannelRepository.ALL_CHANNELS_ID) return requestedId
        val providerId = channelRepository.getChannel(targetChannelId)?.providerId
        return combined.firstOrNull { category ->
            category.bindings.any { it.providerId == providerId && it.categoryId == requestedId }
        }?.category?.id ?: ChannelRepository.ALL_CHANNELS_ID
    }

    private fun observeGuideBase() {
        viewModelScope.launch {
            combine(
                combinedM3uRepository.getActiveLiveSource(),
                providerRepository.getActiveProvider(),
                // Category names and summaries are resolved strings.
                AppliedAppLocale.languageTag
            ) { activeSource, activeProvider, language ->
                Triple(
                    activeSource ?: activeProvider?.id?.let { ActiveLiveSource.ProviderSource(it) },
                    activeProvider,
                    language
                )
            }.distinctUntilChanged().collectLatest { (activeSource, activeProvider) ->
                if (activeSource == null && activeProvider == null) {
                    guideFallbackJob?.cancel()
                    baseGuideSnapshot.value = null
                    _uiState.update {
                        it.copy(
                            currentProviderName = null,
                            providerSourceLabel = "",
                            providerArchiveSummary = "",
                            combinedProfileId = null,
                            categories = emptyList(),
                            channels = emptyList(),
                            programsByChannel = emptyMap(),
                            isInitialLoading = false,
                            isRefreshing = false,
                            error = NO_ACTIVE_PROVIDER,
                            totalChannelCount = 0,
                            channelsWithSchedule = 0,
                            failedScheduleCount = 0,
                            lastUpdatedAt = null,
                            isGuideStale = false,
                            guideAnchorTime = System.currentTimeMillis(),
                            guideWindowStart = System.currentTimeMillis() - LOOKBACK_MS,
                            guideWindowEnd = System.currentTimeMillis() + LOOKAHEAD_MS
                        )
                    }
                    return@collectLatest
                }

                when (activeSource) {
                    is ActiveLiveSource.ProviderSource -> {
                        _uiState.update { it.copy(combinedProfileId = null) }
                        val provider = activeProvider?.takeIf { it.id == activeSource.providerId }
                            ?: providerRepository.getProvider(activeSource.providerId)
                            ?: return@collectLatest
                        observeSingleProviderGuide(provider)
                    }
                    is ActiveLiveSource.CombinedM3uSource -> {
                        _uiState.update { it.copy(combinedProfileId = activeSource.profileId) }
                        observeCombinedGuide(activeSource.profileId)
                    }
                    null -> Unit
                }
            }
        }
    }

    private suspend fun observeSingleProviderGuide(provider: com.streamvault.domain.model.LegacyProvider) {
        combine(
            channelRepository.getCategories(provider.id),
            getCustomCategories(provider.id, ContentType.LIVE),
            preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.LIVE),
            preferencesRepository.getLiveCategoryOrder(provider.id)
        ) { providerCategories, customCategories, hiddenCategoryIds, categoryOrder ->
            GuideCategoryData(
                providerCategories = providerCategories,
                customCategories = customCategories,
                hiddenCategoryIds = hiddenCategoryIds,
                categoryOrder = categoryOrder
            )
        }.combine(preferencesRepository.showAllChannelsCategory) { data, showAll ->
            data.copy(showAllChannels = showAll)
        }
            .combine(
                guideSelectionStateFlow().combine(
                    parentalControlManager.unlockedCategoriesForProvider(provider.id)
                ) { (selection, parentalControlLevel), unlockedCategoryIds ->
                    GuideSelectionRequest(
                        requestedCategoryId = selection.requestedCategoryId,
                        favoritesOnly = selection.favoritesOnly,
                        parentalControlLevel = parentalControlLevel,
                        unlockedCategoryIds = unlockedCategoryIds,
                        isStartupSelection = selection.isStartupSelection
                    )
                }
            ) { categoryData, selection ->
                val visibleProviderCategories = applyProviderCategoryDisplayPreferences(
                    categories = categoryData.providerCategories.filter { it.id != ChannelRepository.ALL_CHANNELS_ID },
                    hiddenCategoryIds = categoryData.hiddenCategoryIds,
                    sortMode = categoryData.categoryOrder.sortMode,
                    manualCategoryIds = categoryData.categoryOrder.normalIds
                )
                val orderedCategories = applyLiveCategorySections(buildGuideCategoryList(
                    providerCategories = visibleProviderCategories,
                    customCategories = categoryData.customCategories,
                    showAllChannels = categoryData.showAllChannels
                ), categoryData.categoryOrder.pinnedCategoryIds, categoryData.categoryOrder)
                val resolvedCategoryId = resolveGuideCategorySelection(
                    requestedCategoryId = selection.requestedCategoryId,
                    categories = orderedCategories,
                    parentalControlLevel = selection.parentalControlLevel,
                    unlockedCategoryIds = selection.unlockedCategoryIds,
                    fallbackFromEmptyFavorites = selection.isStartupSelection
                )
                GuideBaseRequest(
                    categories = orderedCategories,
                    hiddenCategoryIds = categoryData.hiddenCategoryIds,
                    resolvedCategoryId = resolvedCategoryId,
                    parentalControlLevel = selection.parentalControlLevel,
                    anchorTime = guideAnchorTime.value,
                    favoritesOnly = selection.favoritesOnly,
                    windowStart = guideAnchorTime.value - LOOKBACK_MS,
                    windowEnd = guideAnchorTime.value + LOOKAHEAD_MS,
                    guideSourcePolicy = provider.guideSourcePolicy
                )
            }.collectLatest { request ->
                val categories = request.categories
                val hasVisibleGuide = _uiState.value.channels.isNotEmpty() || _uiState.value.programsByChannel.isNotEmpty()
                val providerSourceLabel = buildProviderSourceLabel(provider)
                val providerArchiveSummary = buildProviderArchiveSummary(provider)
                _uiState.update {
                    it.copy(
                        currentProviderName = provider.name,
                        providerSourceLabel = providerSourceLabel,
                        providerArchiveSummary = providerArchiveSummary,
                        categories = categories,
                        parentalControlLevel = request.parentalControlLevel,
                        showFavoritesOnly = request.favoritesOnly,
                        selectedCategoryId = request.resolvedCategoryId,
                        guideAnchorTime = request.anchorTime,
                        guideWindowStart = request.windowStart,
                        guideWindowEnd = request.windowEnd,
                        isInitialLoading = !hasVisibleGuide,
                        isRefreshing = hasVisibleGuide,
                        error = null
                    )
                }

                combine(loadGuideChannelsForProvider(provider.id, request), favoriteRepository.getFavorites(provider.id, ContentType.LIVE)) { loadedChannels, favorites ->
                    val favoriteIds = favorites.map { it.contentId }.toSet()
                    // A custom group is loaded whole; every other list is already limited to favorites.
                    val isGroup = request.resolvedCategoryId < 0L &&
                        request.resolvedCategoryId != ChannelRepository.ALL_CHANNELS_ID
                    val preferredChannels = if (request.favoritesOnly && isGroup) {
                        loadedChannels.filter { it.hasAnyRawId(favoriteIds) }
                    } else {
                        loadedChannels
                    }
                    GuideChannelSelection(
                        // Inside a real category the list is that category's members, including channels
                        // whose primary category (the first M3U group) is hidden.
                        channels = if (request.resolvedCategoryId >= 0L && !request.favoritesOnly) {
                            preferredChannels
                        } else {
                            preferredChannels.filterNot { channel -> channel.categoryId in request.hiddenCategoryIds }
                        },
                        favoriteChannelIds = preferredChannels.withShownFavoriteIds(favoriteIds)
                    )
                }.distinctUntilChanged().collectLatest { channelSelection ->
                    publishGuideWindows(
                        providerId = provider.id,
                        providerName = provider.name,
                        providerSourceLabel = providerSourceLabel,
                        providerArchiveSummary = providerArchiveSummary,
                        categories = categories,
                        baseRequest = request,
                        channelSelection = channelSelection
                    ) { channels, windowStart, windowEnd ->
                        loadGuidePrograms(
                            providerId = provider.id,
                            channels = channels,
                            windowStart = windowStart,
                            windowEnd = windowEnd
                        )
                    }
                }
            }
    }

    /** Adds the id each grouped favourite is shown under, so the grid marks it whichever variant was saved. */
    private fun List<Channel>.withShownFavoriteIds(favoriteIds: Set<Long>): Set<Long> =
        favoriteIds + filter { it.hasAnyRawId(favoriteIds) }.map { it.id }

    private suspend fun observeCombinedGuide(profileId: Long) {
        val profileIdentity = combinedM3uRepository.getProfile(profileId)?.identityKey ?: return
        val providerIdsFlow = combinedProviderIdsFlow(profileId)
        combine(
            combinedM3uRepository.getCombinedCategories(profileId),
            providerIdsFlow,
            providerIdsFlow.flatMapLatest { providerIds ->
                getCustomCategories(providerIds, ContentType.LIVE)
            },
            guideSelectionStateFlow()
        ) { combinedCategories, providerIds, customCategories, selection ->
            combinedCategoriesById = combinedCategories.associateBy { it.category.id }
            CombinedGuideDependencies(
                combinedCategories = combinedCategories,
                providerIds = providerIds,
                customCategories = customCategories,
                selection = selection
            )
        }.combine(preferencesRepository.getCombinedLiveCategoryOrder(profileIdentity)) { data, order ->
            data to order
        }.combine(preferencesRepository.showAllChannelsCategory) { (data, order), showAllChannels ->
            Triple(data, order, showAllChannels)
        }.combine(parentalControlManager.unlockedCategoriesByProvider) { (data, order, showAllChannels), unlockedByProvider ->
            val categories = applyLiveCategorySections(buildGuideCategoryList(
                providerCategories = data.combinedCategories.map { it.category },
                customCategories = data.customCategories,
                showAllChannels = showAllChannels
            ), order.pinnedCategoryIds, order)
            val resolvedCategoryId = resolveGuideCategorySelection(
                requestedCategoryId = requestedCombinedCategory(
                    data.selection.first.requestedCategoryId,
                    data.combinedCategories
                ),
                categories = categories,
                parentalControlLevel = data.selection.second,
                unlockedCategoryIds = resolveUnlockedCombinedCategoryIds(
                    data.combinedCategories,
                    unlockedByProvider
                ),
                fallbackFromEmptyFavorites = data.selection.first.isStartupSelection
            )
            CombinedGuideRequest(
                request = GuideBaseRequest(
                    categories = categories,
                    hiddenCategoryIds = emptySet(),
                    resolvedCategoryId = resolvedCategoryId,
                    parentalControlLevel = data.selection.second,
                    anchorTime = guideAnchorTime.value,
                    favoritesOnly = data.selection.first.favoritesOnly,
                    windowStart = guideAnchorTime.value - LOOKBACK_MS,
                    windowEnd = guideAnchorTime.value + LOOKAHEAD_MS
                ),
                providerIds = data.providerIds
            )
        }.collectLatest { combinedRequest ->
            val request = combinedRequest.request
            val providerIds = combinedRequest.providerIds
            val categories = request.categories
            val profile = combinedM3uRepository.getProfile(profileId)
            val combinedSourceLabel = appContext.getString(R.string.epg_source_combined_m3u)
            val combinedArchiveSummary = appContext.getString(R.string.epg_archive_summary_combined)
            val profileName = profile?.name ?: combinedSourceLabel
            val hasVisibleGuide = _uiState.value.channels.isNotEmpty() || _uiState.value.programsByChannel.isNotEmpty()
            _uiState.update {
                it.copy(
                    currentProviderName = profileName,
                    providerSourceLabel = combinedSourceLabel,
                    providerArchiveSummary = combinedArchiveSummary,
                    categories = categories,
                    parentalControlLevel = request.parentalControlLevel,
                    showFavoritesOnly = request.favoritesOnly,
                    selectedCategoryId = request.resolvedCategoryId,
                    guideAnchorTime = request.anchorTime,
                    guideWindowStart = request.windowStart,
                    guideWindowEnd = request.windowEnd,
                    isInitialLoading = !hasVisibleGuide,
                    isRefreshing = hasVisibleGuide,
                    error = null
                )
            }

            combine(
                combinedGuideChannels(profileId, request.resolvedCategoryId, providerIds),
                observeLiveFavorites(providerIds)
            ) { channels, favorites ->
                val favoriteIds = favorites.map { it.contentId }.toSet()
                val preferredChannels = if (request.favoritesOnly) {
                    channels.filter { it.hasAnyRawId(favoriteIds) }
                } else {
                    channels
                }
                GuideChannelSelection(
                    channels = preferredChannels,
                    favoriteChannelIds = preferredChannels.withShownFavoriteIds(favoriteIds)
                )
            }.collectLatest { channelSelection ->
                publishGuideWindows(
                    providerId = 0L,
                    providerName = profileName,
                    providerSourceLabel = combinedSourceLabel,
                    providerArchiveSummary = combinedArchiveSummary,
                    categories = categories,
                    baseRequest = request,
                    channelSelection = channelSelection
                ) { channels, windowStart, windowEnd ->
                    loadCombinedGuidePrograms(
                        channels = channels,
                        windowStart = windowStart,
                        windowEnd = windowEnd
                    )
                }
            }
        }
    }

    private fun combinedGuideChannels(
        profileId: Long,
        categoryId: Long,
        providerIds: List<Long>
    ): Flow<List<Channel>> {
        val membership = if (categoryId == ChannelRepository.ALL_CHANNELS_ID) {
            combinedM3uRepository.getCombinedAllChannels(profileId)
        } else if (categoryId == VirtualCategoryIds.FAVORITES || categoryId < 0L) {
            return loadVirtualGuideChannels(providerIds, categoryId, profileId)
        } else {
            val combinedCategory = combinedCategoriesById[categoryId]
            if (combinedCategory == null) {
                kotlinx.coroutines.flow.flowOf(emptyList<Channel>())
            } else {
                combinedM3uRepository.getCombinedChannels(profileId, combinedCategory)
            }
        }
        return orderCombinedGuideChannels(profileId, categoryId, providerIds, membership)
    }

    private fun orderCombinedGuideChannels(
        profileId: Long,
        categoryId: Long,
        providerIds: List<Long>,
        membership: Flow<List<Channel>>
    ): Flow<List<Channel>> = flow {
        val profile = combinedM3uRepository.getProfile(profileId)
        val category = if (categoryId == ChannelRepository.ALL_CHANNELS_ID) {
            Category(categoryId, name = "", type = ContentType.LIVE)
        } else combinedCategoriesById[categoryId]?.category
        if (profile == null || category == null) {
            emitAll(membership)
            return@flow
        }
        val identities = providerIds.distinct().mapNotNull { id ->
            providerRepository.getProvider(id)?.let { id to liveProviderOrderIdentity(it) }
        }.toMap()
        val scope = combinedLiveChannelOrderScope(profile, category)
        val keySelector: (Channel) -> List<String> = { channel ->
            identities[channel.providerId]?.let(channel::liveOrderKeys) ?: channel.liveOrderKeys()
        }
        val ordering = ObserveLiveChannelOrdering(
            providerRepository,
            liveChannelOrderRepository,
            preferencesRepository,
            liveWatchUsageRepository
        )
        emitAll(combine(
            membership,
            ordering.observeSettings(scope, providerIds, identities)
        ) { rows, snapshot -> snapshot.apply(rows, keySelector) })
    }

    private fun guideSelectionSeedFlow(): Flow<GuideSelectionSeed> =
        combine(
            selectedCategoryId,
            startupCategoryId,
            showFavoritesOnly,
            refreshNonce
        ) { requestedCategoryId, startupSelectionId, favoritesOnly, _ ->
            // The anchor is deliberately not part of the selection: a time shift must not restart
            // the channel queries (see publishGuideWindows).
            GuideSelectionSeed(
                requestedCategoryId = startupSelectionId ?: requestedCategoryId,
                favoritesOnly = favoritesOnly,
                isStartupSelection = startupSelectionId != null
            )
        }

    private fun guideSelectionStateFlow(): Flow<Pair<GuideSelectionSeed, Int>> =
        guideSelectionSeedFlow().combine(preferencesRepository.parentalControlLevel) { selection, parentalControlLevel ->
            selection to parentalControlLevel
        }

    /**
     * Publishes the guide for one channel selection, then follows the guide anchor. A time shift
     * only re-runs programme loading here; the channel selection (and its repository queries) stays
     * collected. After the first window of a selection, a shift reloads programmes only for pages
     * around the rows on screen and leaves the rest as pending gap pages that
     * [ensureProgrammesForChannels] fills as rows scroll into view. With a search or filter active
     * every retained page is loaded, because hidden rows could never trigger their own load.
     */
    private suspend fun publishGuideWindows(
        providerId: Long,
        providerName: String,
        providerSourceLabel: String,
        providerArchiveSummary: String,
        categories: List<Category>,
        baseRequest: GuideBaseRequest,
        channelSelection: GuideChannelSelection,
        loadPrograms: suspend (List<Channel>, Long, Long) -> GuideProgramsResult
    ) {
        var firstWindow = true
        guideAnchorTime.collectLatest { anchor ->
            val windowShift = !firstWindow
            firstWindow = false
            val request = baseRequest.copy(
                anchorTime = anchor,
                windowStart = anchor - LOOKBACK_MS,
                windowEnd = anchor + LOOKAHEAD_MS
            )
            _uiState.update {
                it.copy(
                    guideAnchorTime = request.anchorTime,
                    isFollowingNow = followingNow,
                    guideWindowStart = request.windowStart,
                    guideWindowEnd = request.windowEnd,
                    isRefreshing = if (windowShift) it.channels.isNotEmpty() else it.isRefreshing
                )
            }
            val visibleChannelLimit = retainedGuideChannelLimit(providerId, request.resolvedCategoryId)
            val visibleChannels = channelSelection.channels.take(visibleChannelLimit)
            // Also applies to a republish that retains a far-jumped list: never reload every row at once.
            val loadPages = if (visibleChannels.size > MAX_CHANNELS &&
                !isGuideFilterActive() &&
                programSearchQuery.value.isBlank()
            ) {
                priorityGuidePages(visibleChannels)
            } else {
                null
            }
            val loadChannels = loadPages?.flatMap { page ->
                visibleChannels.subList(page * MAX_CHANNELS, minOf(visibleChannels.size, (page + 1) * MAX_CHANNELS))
            } ?: visibleChannels
            val guideResult = loadPrograms(loadChannels, request.windowStart, request.windowEnd)
            publishGuideSnapshot(
                providerId = providerId,
                providerName = providerName,
                providerSourceLabel = providerSourceLabel,
                providerArchiveSummary = providerArchiveSummary,
                categories = categories,
                request = request,
                channelSelection = channelSelection,
                guideResult = guideResult,
                visibleChannelLimit = visibleChannelLimit,
                programChannels = loadChannels
            )
            // Pending pages belong to the previous window; this publish replaces them.
            pendingGapPages.clear()
            inFlightGapPages.clear()
            gapPagesOwner = null
            if (loadPages != null) {
                val totalPages = (visibleChannels.size + MAX_CHANNELS - 1) / MAX_CHANNELS
                val skipped = (0 until totalPages).filter { it !in loadPages }
                if (skipped.isNotEmpty()) {
                    gapPagesOwner = channelSelection.channels
                    pendingGapPages.addAll(skipped)
                }
            }
            baseGuideSnapshot.value?.let { enrichGuideSnapshot(it, loadChannels.takeIf { loadPages != null }) }
            finalizeStartupCategory(request.resolvedCategoryId)
        }
    }

    /** Pages of [visibleChannels] on screen (page 0 before the grid reports) plus one page either side. */
    private fun priorityGuidePages(visibleChannels: List<Channel>): Set<Int> {
        val totalPages = (visibleChannels.size + MAX_CHANNELS - 1) / MAX_CHANNELS
        val onScreen = lastVisibleChannelIds.toHashSet()
        val seedPages = if (onScreen.isEmpty()) {
            setOf(0)
        } else {
            visibleChannels.withIndex()
                .filter { it.value.id in onScreen }
                .map { it.index / MAX_CHANNELS }
                .toSet()
                .ifEmpty { setOf(0) }
        }
        return seedPages
            .flatMap { listOf(it - 1, it, it + 1) }
            .filter { it in 0 until totalPages }
            .toSortedSet()
    }

    /** Loads every page a window shift left pending, for when a search or filter needs all rows. */
    private fun loadAllPendingGapPages() {
        if (pendingGapPages.isEmpty()) return
        ensureGapPages(pendingGapPages.toSet())
    }

    /**
     * Rows to publish for a guide snapshot. A republish for the same provider and category
     * (channel/favourite flow re-emission, anchor change, refresh, EPG override) keeps the
     * pages the user already loaded instead of dropping back to the first page.
     */
    private fun retainedGuideChannelLimit(providerId: Long, categoryId: Long): Int {
        val previous = baseGuideSnapshot.value
            ?.takeIf { it.providerId == providerId && it.selectedCategoryId == categoryId }
            ?: return MAX_CHANNELS
        return previous.visibleChannels.size.coerceAtLeast(MAX_CHANNELS)
    }

    private suspend fun publishGuideSnapshot(
        providerId: Long,
        providerName: String,
        providerSourceLabel: String,
        providerArchiveSummary: String,
        categories: List<Category>,
        request: GuideBaseRequest,
        channelSelection: GuideChannelSelection,
        guideResult: GuideProgramsResult,
        visibleChannelLimit: Int = MAX_CHANNELS,
        // Rows whose programmes were requested for this window; stats ignore the lazily filled rest.
        programChannels: List<Channel>? = null
    ) {
        val visibleChannels = channelSelection.channels.take(visibleChannelLimit)
        val statChannels = programChannels ?: visibleChannels
        val computedNow = System.currentTimeMillis()
        // Room/preferences can emit again while on-demand enrichment is still running.
        // Keep usable schedules for this exact window instead of flashing empty rows.
        val previous = baseGuideSnapshot.value?.takeIf {
            it.providerId == providerId &&
                it.selectedCategoryId == request.resolvedCategoryId &&
                it.guideSourcePolicy == request.guideSourcePolicy &&
                it.guideWindowStart == request.windowStart &&
                it.guideWindowEnd == request.windowEnd
        }
        val previousChannels = previous?.visibleChannels.orEmpty().associateBy(Channel::id)
        val retainedPrograms = visibleChannels.mapNotNull { channel ->
            val key = channel.guideRowKey() ?: return@mapNotNull null
            val previousChannel = previousChannels[channel.id] ?: return@mapNotNull null
            if (previousChannel.providerId != channel.providerId ||
                previousChannel.streamId != channel.streamId ||
                previousChannel.epgChannelId != channel.epgChannelId ||
                previousChannel.epgShiftMinutes != channel.epgShiftMinutes
            ) return@mapNotNull null
            val programs = previous?.baseProgramsByChannel?.get(key).orEmpty().filter {
                it.endTime > request.windowStart && it.startTime < request.windowEnd
            }
            if (programs.isEmpty()) null else key to programs
        }.toMap()
        val programsByChannel = retainedPrograms + guideResult.programsByChannel.filterValues { it.isNotEmpty() }
        val computedChannelsWithSchedule = statChannels.count { channel ->
            channel.guideRowKey()
                ?.let { lookupKey -> programsByChannel[lookupKey].orEmpty().isNotEmpty() }
                ?: false
        }
        val computedHasUpcomingData = programsByChannel.values.any { programs ->
            programs.any { program -> program.endTime > request.windowStart }
        }
        baseGuideSnapshot.value = GuideBaseSnapshot(
            providerId = providerId,
            currentProviderName = providerName,
            providerSourceLabel = providerSourceLabel,
            providerArchiveSummary = providerArchiveSummary,
            categories = categories,
            selectedCategoryId = request.resolvedCategoryId,
            parentalControlLevel = request.parentalControlLevel,
            showFavoritesOnly = request.favoritesOnly,
            favoriteChannelIds = channelSelection.favoriteChannelIds,
            allChannels = channelSelection.channels,
            visibleChannels = visibleChannels,
            baseProgramsByChannel = programsByChannel,
            failedScheduleCount = countMissingLiveGuideEntries(statChannels, programsByChannel),
            lastUpdatedAt = computedNow,
            baseChannelsWithSchedule = computedChannelsWithSchedule,
            baseGuideStale = statChannels.isNotEmpty() && (computedChannelsWithSchedule == 0 || !computedHasUpcomingData),
            guideAnchorTime = request.anchorTime,
            guideWindowStart = request.windowStart,
            guideWindowEnd = request.windowEnd,
            guideSourcePolicy = request.guideSourcePolicy,
            hiddenCategoryIds = request.hiddenCategoryIds,
            hasMoreChannels = channelSelection.channels.size > visibleChannels.size
        )
    }

    private fun loadEpgOverrideCandidates(channel: Channel, query: String, refreshMapping: Boolean) {
        overrideSearchJob?.cancel()
        overrideSearchJob = viewModelScope.launch {
            val mapping = if (refreshMapping) {
                epgSourceRepository.getChannelMapping(channel.providerId, channel.id)
            } else {
                _overrideUiState.value.currentMapping
            }
            val candidates = epgSourceRepository.getOverrideCandidates(
                providerId = channel.providerId,
                query = query
            )
            _overrideUiState.update {
                it.copy(
                    channel = channel,
                    currentMapping = mapping,
                    searchQuery = query,
                    candidates = candidates,
                    isLoading = false,
                    isSaving = false,
                    error = null
                )
            }
        }
    }

    private fun observeGuidePresentation() {
        viewModelScope.launch {
            var lastFilterKey: List<Any?>? = null
            var lastLoadedCount = 0
            var lastDisplayedCount = 0
            var lastFilterActive = false
            combine(
                baseGuideSnapshot,
                programSearchQuery.debounce(150L),
                showScheduledOnly,
                combine(selectedChannelMode, channelModeClock) { mode, _ -> mode },
                selectedDensity
            ) { baseSnapshot, searchQuery, scheduledOnly, channelMode, density ->
                GuidePresentationState(
                    baseSnapshot = baseSnapshot,
                    searchQuery = searchQuery.trim(),
                    scheduledOnly = scheduledOnly,
                    channelMode = channelMode,
                    density = density
                )
            }.collectLatest { presentation ->
                val baseSnapshot = presentation.baseSnapshot ?: run {
                    _uiState.update {
                        it.copy(
                            programSearchQuery = presentation.searchQuery,
                            showScheduledOnly = presentation.scheduledOnly,
                            selectedChannelMode = presentation.channelMode,
                            selectedDensity = presentation.density
                        )
                    }
                    return@collectLatest
                }

                val displaySnapshot = buildGuideDisplaySnapshot(
                    baseSnapshot = baseSnapshot,
                    searchQuery = presentation.searchQuery,
                    scheduledOnly = presentation.scheduledOnly,
                    channelMode = presentation.channelMode
                )

                val searchActive = presentation.searchQuery.isNotBlank()
                val filterActive = presentation.scheduledOnly || presentation.channelMode != GuideChannelMode.ALL
                val filterKey = listOf(
                    baseSnapshot.providerId,
                    baseSnapshot.selectedCategoryId,
                    baseSnapshot.showFavoritesOnly,
                    baseSnapshot.guideAnchorTime,
                    baseSnapshot.guideWindowStart,
                    presentation.scheduledOnly,
                    presentation.channelMode
                )
                val loadedCount = baseSnapshot.visibleChannels.size
                emptyFilterPageStreak = nextEmptyFilterPageStreak(
                    previous = emptyFilterPageStreak,
                    filterActive = filterActive,
                    filterKeyChanged = filterKey != lastFilterKey,
                    loadedGrew = loadedCount > lastLoadedCount,
                    displayedGrew = displaySnapshot.channels.size > lastDisplayedCount
                )
                lastFilterKey = filterKey
                lastLoadedCount = loadedCount
                lastDisplayedCount = displaySnapshot.channels.size
                // Pages loaded while a filter was active skipped network enrichment.
                if (lastFilterActive && !filterActive && !searchActive) enrichGuideSnapshot(baseSnapshot)
                lastFilterActive = filterActive

                val hasMore = resolveGuideHasMoreChannels(
                    baseHasMore = baseSnapshot.hasMoreChannels,
                    searchActive = searchActive,
                    filterActive = filterActive,
                    consecutiveEmptyPages = emptyFilterPageStreak
                )
                val filterMatchedNothing = filterActive && !searchActive && displaySnapshot.channels.isEmpty()

                _uiState.update {
                    it.copy(
                        currentProviderName = baseSnapshot.currentProviderName,
                        providerSourceLabel = baseSnapshot.providerSourceLabel,
                        providerArchiveSummary = baseSnapshot.providerArchiveSummary,
                        categories = baseSnapshot.categories,
                        selectedCategoryId = baseSnapshot.selectedCategoryId,
                        parentalControlLevel = baseSnapshot.parentalControlLevel,
                        programSearchQuery = presentation.searchQuery,
                        showScheduledOnly = presentation.scheduledOnly,
                        selectedChannelMode = presentation.channelMode,
                        selectedDensity = presentation.density,
                        showFavoritesOnly = baseSnapshot.showFavoritesOnly,
                        favoriteChannelIds = baseSnapshot.favoriteChannelIds,
                        channels = displaySnapshot.channels,
                        programsByChannel = displaySnapshot.programsByChannel,
                        // Still looking through later pages: show loading, not "no channels".
                        isInitialLoading = filterMatchedNothing && hasMore,
                        isRefreshing = false,
                        error = null,
                        totalChannelCount = displaySnapshot.totalChannelCount,
                        channelsWithSchedule = displaySnapshot.channelsWithSchedule,
                        failedScheduleCount = baseSnapshot.failedScheduleCount,
                        lastUpdatedAt = baseSnapshot.lastUpdatedAt,
                        isGuideStale = displaySnapshot.isGuideStale,
                        guideAnchorTime = baseSnapshot.guideAnchorTime,
                        guideWindowStart = baseSnapshot.guideWindowStart,
                        guideWindowEnd = baseSnapshot.guideWindowEnd,
                        hasMoreChannels = hasMore,
                        canLoadMoreFilteredChannels = filterMatchedNothing && !hasMore && baseSnapshot.hasMoreChannels,
                        loadedChannelCount = loadedCount
                    )
                }
            }
        }
    }

    private fun restoreGuidePreferences() {
        viewModelScope.launch {
            preferencesRepository.guideDensity.first()
                ?.let { saved ->
                    GuideDensity.entries.firstOrNull { it.name == saved }?.let { density ->
                        selectedDensity.value = density
                    }
                }
            preferencesRepository.guideChannelMode.first()
                ?.let { saved ->
                    GuideChannelMode.entries.firstOrNull { it.name == saved }?.let { mode ->
                        selectedChannelMode.value = mode
                    }
                }
            val defaultCategoryId = preferencesRepository.guideDefaultCategoryId.first() ?: VirtualCategoryIds.FAVORITES
            val favoritesOnly = preferencesRepository.guideFavoritesOnly.first()
            val scheduledOnly = preferencesRepository.guideScheduledOnly.first()
            val restoredAnchor = restorableGuideAnchor(
                savedAnchorMs = preferencesRepository.guideAnchorTime.first(),
                nowMs = clock.nowMs()
            )
            // Checked after the last suspension: navigation arguments may have arrived meanwhile.
            if (!navigationCategoryApplied) startupCategoryId.value = defaultCategoryId
            if (!navigationSetFavorites) showFavoritesOnly.value = favoritesOnly
            showScheduledOnly.value = scheduledOnly
            if (!navigationAnchorApplied) restoredAnchor?.let {
                followingNow = isFollowingNowAnchor(it, clock.nowMs())
                guideAnchorTime.value = it
            }
        }
    }

    private fun buildProviderSourceLabel(provider: com.streamvault.domain.model.LegacyProvider): String {
        return appContext.getString(
            when (provider.type) {
                com.streamvault.domain.model.ProviderType.XTREAM_CODES -> R.string.epg_source_xtream
                com.streamvault.domain.model.ProviderType.M3U -> R.string.epg_source_m3u_playlist
                com.streamvault.domain.model.ProviderType.STALKER_PORTAL -> R.string.epg_source_stalker
                com.streamvault.domain.model.ProviderType.JELLYFIN -> R.string.epg_source_jellyfin
            }
        )
    }

    private fun buildProviderArchiveSummary(provider: com.streamvault.domain.model.LegacyProvider): String {
        val hasXmltv = provider.epgUrl.isNotBlank()
        return appContext.getString(
            when (provider.type) {
                com.streamvault.domain.model.ProviderType.XTREAM_CODES -> R.string.epg_archive_summary_xtream
                com.streamvault.domain.model.ProviderType.M3U ->
                    if (hasXmltv) R.string.epg_archive_summary_m3u else R.string.epg_archive_summary_m3u_limited
                com.streamvault.domain.model.ProviderType.STALKER_PORTAL ->
                    if (hasXmltv) R.string.epg_archive_summary_stalker else R.string.epg_archive_summary_stalker_fallback
                com.streamvault.domain.model.ProviderType.JELLYFIN ->
                    if (hasXmltv) R.string.epg_archive_summary_jellyfin_xmltv else R.string.epg_archive_summary_jellyfin_server
            }
        )
    }

    private fun updateGuideAnchorTime(anchorTimeMs: Long, followNow: Boolean = false) {
        followingNow = followNow
        guideAnchorTime.value = anchorTimeMs
        viewModelScope.launch {
            // A following guide has nothing to restore: without a saved anchor it reopens on "now"
            // however long the app was away.
            if (followNow) {
                preferencesRepository.clearGuideAnchorTime()
            } else {
                preferencesRepository.setGuideAnchorTime(anchorTimeMs)
            }
        }
    }

    private fun buildGuideCategoryList(
        providerCategories: List<Category>,
        customCategories: List<Category>,
        showAllChannels: Boolean = true
    ): List<Category> {
        val favoritesCategory = customCategories.find { it.id == VirtualCategoryIds.FAVORITES }
        return buildList {
            if (favoritesCategory != null) {
                add(favoritesCategory)
            }
            addAll(customCategories.filter { it.id != VirtualCategoryIds.FAVORITES })
            if (showAllChannels) {
                add(
                    Category(
                        id = ChannelRepository.ALL_CHANNELS_ID,
                        name = appContext.getString(R.string.home_all_channels),
                        type = ContentType.LIVE,
                        count = providerCategories.sumOf(Category::countForTotals)
                    )
                )
            }
            addAll(providerCategories)
        }
    }

    private fun loadGuideChannelsForProvider(
        providerId: Long,
        request: GuideBaseRequest
    ) = when (request.resolvedCategoryId) {
        ChannelRepository.ALL_CHANNELS_ID -> loadPreferredGuideChannels(
            providerId = providerId,
            categoryId = request.resolvedCategoryId,
            favoritesOnly = request.favoritesOnly
        )

        VirtualCategoryIds.FAVORITES -> loadVirtualGuideChannels(
            providerIds = listOf(providerId),
            categoryId = request.resolvedCategoryId
        )

        in Long.MIN_VALUE..<0L -> loadVirtualGuideChannels(
            providerIds = listOf(providerId),
            categoryId = request.resolvedCategoryId
        )

        else -> loadPreferredGuideChannels(
            providerId = providerId,
            categoryId = request.resolvedCategoryId,
            favoritesOnly = request.favoritesOnly
        )
    }

    /** Shares the TV and phone Favorites/group order with the guide, migrating legacy positions once. */
    private fun loadVirtualGuideChannels(
        providerIds: List<Long>,
        categoryId: Long,
        profileId: Long? = null
    ): Flow<List<Channel>> = flow {
        val distinctProviderIds = providerIds.distinct()
        val isFavorites = categoryId == VirtualCategoryIds.FAVORITES
        val group = if (isFavorites) null else favoriteRepository.getGroups(distinctProviderIds, ContentType.LIVE)
            .first().singleOrNull { it.id == -categoryId }
        if (!isFavorites && group == null) {
            emit(emptyList())
            return@flow
        }
        val combinedProfile = profileId?.let { combinedM3uRepository.getProfile(it) }
        val ownerProvider = group?.let { providerRepository.getProvider(it.providerId) }
            ?: distinctProviderIds.singleOrNull()?.let { providerRepository.getProvider(it) }
        val scope = when {
            isFavorites && combinedProfile != null ->
                LiveChannelOrderScope("combined:${combinedProfile.identityKey}", "live:favorites")
            isFavorites -> ownerProvider?.let { liveFavoritesOrderScope(liveProviderOrderIdentity(it)) }
            group != null && ownerProvider != null -> liveCustomGroupOrderScope(ownerProvider, group)
            else -> null
        }
        val membership = if (isFavorites) {
            observeLiveFavorites(distinctProviderIds)
                .map { rows -> rows.filter { it.contentType == ContentType.LIVE && it.groupId == null }
                    .sortedWith(compareBy<Favorite> { it.position }.thenBy { it.providerId }.thenBy { it.id })
                    .map { it.contentId } }
                .flatMapLatest { ids -> loadGuideChannelsByOrderedIds(ids).map { ids to it } }
        } else {
            favoriteRepository.getFavoritesByGroup(checkNotNull(group).id)
                .map { rows -> rows.filter { it.providerId == group.providerId && it.contentType == ContentType.LIVE && it.groupId == group.id }
                    .sortedWith(compareBy(Favorite::position, Favorite::id))
                    .map { it.contentId } }
                .flatMapLatest { ids -> loadGuideChannelsByOrderedIds(ids, group.providerId).map { ids to it } }
        }
        if (scope == null) {
            emitAll(membership.map { it.second })
            return@flow
        }
        val combinedFavorites = isFavorites && combinedProfile != null
        val scopeProviderIds = if (combinedFavorites) distinctProviderIds else listOfNotNull(group?.providerId ?: ownerProvider?.id)
        val providerIdentities = if (combinedFavorites) {
            scopeProviderIds.mapNotNull { id -> providerRepository.getProvider(id)?.let { id to liveProviderOrderIdentity(it) } }.toMap()
        } else emptyMap()
        val keySelector: (Channel) -> List<String> = if (combinedFavorites) {
            { channel -> providerIdentities[channel.providerId]?.let(channel::liveOrderKeys) ?: channel.liveOrderKeys() }
        } else {
            { channel -> channel.liveOrderKeys() }
        }
        val ordering = ObserveLiveChannelOrdering(
            providerRepository,
            liveChannelOrderRepository,
            preferencesRepository,
            liveWatchUsageRepository
        )
        emitAll(membership.flatMapLatest { (ids, rows) ->
            flow {
                if (rows.isEmpty() && !liveChannelOrderRepository.hasSavedOrder(scope)) {
                    emit(emptyList())
                    return@flow
                }
                val completeKeys = rows.flatMap(keySelector).distinct()
                var saved = if (liveChannelOrderRepository.hasSavedOrder(scope)) {
                    liveChannelOrderRepository.observe(scope).first()
                } else {
                    liveChannelOrderRepository.initializeIfAbsent(
                        scope,
                        LiveChannelOrder(LiveChannelOrderMode.MANUAL, completeKeys)
                    )
                }
                if (saved.manualKeys.isNotEmpty() || saved.mode == LiveChannelOrderMode.MANUAL) {
                    val reconciled = saved.reconcileVisibleMembership(ids, rows, completeKeys)
                    if (reconciled.manualKeys != saved.manualKeys) {
                        saved = when (val result = liveChannelOrderRepository.save(scope, saved.revision, reconciled)) {
                            is LiveChannelOrderSaveResult.Saved -> result.order
                            is LiveChannelOrderSaveResult.Conflict -> result.current
                        }
                    }
                }
                emitAll(ordering.observeSettings(scope, scopeProviderIds, providerIdentities)
                    .map { snapshot -> snapshot.apply(rows, keySelector) })
            }
        })
    }

    private fun loadPreferredGuideChannels(
        providerId: Long,
        categoryId: Long,
        favoritesOnly: Boolean
    ): Flow<List<Channel>> {
        val membership = if (favoritesOnly) {
            favoriteRepository.getFavorites(providerId, ContentType.LIVE)
                .map { favorites -> favorites.sortedBy { it.position }.map { it.contentId } }
                .flatMapLatest { favoriteIds ->
                    val favoriteChannels = loadGuideChannelsByOrderedIds(favoriteIds, providerId)
                    if (categoryId == ChannelRepository.ALL_CHANNELS_ID) favoriteChannels
                    else combine(favoriteChannels, channelRepository.getChannelsByCategory(providerId, categoryId)) { orderedFavorites, categoryChannels ->
                        val categoryChannelIds = categoryChannels.map(Channel::id).toHashSet()
                        orderedFavorites.filter { it.id in categoryChannelIds }
                    }
                }
        } else {
            combine(
                channelRepository.getChannelsPreferringHealthy(providerId, categoryId),
                favoriteRepository.getFavorites(providerId, ContentType.LIVE)
            ) { channels, _ -> channels }
        }
        return com.streamvault.domain.usecase.ObserveLiveChannelOrdering(providerRepository, liveChannelOrderRepository,
            preferencesRepository, liveWatchUsageRepository)(providerId, categoryId, membership)
    }

    private fun combinedProviderIdsFlow(profileId: Long): kotlinx.coroutines.flow.Flow<List<Long>> = kotlinx.coroutines.flow.flow {
        emit(combinedM3uRepository.getProfile(profileId)?.members.orEmpty())
    }.map { members ->
        members.filter { it.enabled }.map { it.providerId }
    }

    private fun observeLiveFavorites(providerIds: List<Long>): kotlinx.coroutines.flow.Flow<List<Favorite>> = when (providerIds.size) {
        0 -> kotlinx.coroutines.flow.flowOf(emptyList())
        1 -> favoriteRepository.getFavorites(providerIds.first(), ContentType.LIVE)
        else -> favoriteRepository.getFavorites(providerIds, ContentType.LIVE)
    }

    private fun loadGuideChannelsByOrderedIds(ids: List<Long>, providerId: Long? = null) =
        if (ids.isEmpty()) {
            kotlinx.coroutines.flow.flowOf(emptyList())
        } else {
            channelRepository.getChannelsByIds(ids).map { unsorted ->
                val filtered = providerId?.let { requiredProviderId ->
                    unsorted.filter { it.providerId == requiredProviderId }
                } ?: unsorted
                filtered.orderedByRequestedRawIds(ids)
            }
        }

    private fun finalizeStartupCategory(resolvedCategoryId: Long) {
        if (startupCategoryId.value == null) return
        startupCategoryId.value = null
        selectedCategoryId.value = resolvedCategoryId
    }

    private suspend fun loadGuidePrograms(
        providerId: Long,
        channels: List<Channel>,
        windowStart: Long,
        windowEnd: Long
    ): GuideProgramsResult {
        if (channels.isEmpty()) {
            return GuideProgramsResult(emptyMap(), failedCount = 0)
        }

        // 1. Try the multi-source resolved path first.
        val channelIds = channels.map { it.id }
        val sentinelLookupKeys = channels
            .filter(GuideCachePolicy::isSentinelChannel)
            .flatMap { channel ->
                listOfNotNull(
                    GuideCachePolicy.cacheKey(providerId, channel)?.lookupKey,
                    channel.epgChannelId?.trim()?.takeIf(String::isNotBlank)
                )
            }
            .toSet()
        val resolvedPrograms: Map<String, List<Program>> = runSuspendCatching {
            epgRepository.getResolvedProgramsForChannels(providerId, channelIds, windowStart, windowEnd)
        }.getOrElse { emptyMap() }
            .filterKeys { it !in sentinelLookupKeys }
            .byGuideRowKey(channels)

        // 2. For channels not covered by resolution, fall back to legacy provider-native query.
        val unresolvedChannels = channels.filterNot(GuideCachePolicy::isSentinelChannel).filter { channel ->
            val key = channel.guideRowKey()
            key == null || resolvedPrograms[key].isNullOrEmpty()
        }
        val legacyPrograms: Map<String, List<Program>> = if (unresolvedChannels.isNotEmpty()) {
            val fallbackProviderKeys = unresolvedChannels
                .flatMap { channel -> channel.providerProgramLookupKeys() }
                .distinct()
            runSuspendCatching {
                if (fallbackProviderKeys.isEmpty()) {
                    emptyMap()
                } else {
                    val (fetchStart, fetchEnd) = unresolvedChannels.storedGuideWindowFor(windowStart, windowEnd)
                    val providerPrograms = epgRepository.getProgramsForChannelsSnapshot(
                        providerId,
                        fallbackProviderKeys,
                        fetchStart,
                        fetchEnd
                    )
                    mapProviderProgramsByGuideKey(unresolvedChannels, providerPrograms, windowStart, windowEnd)
                }
            }.getOrElse { emptyMap() }
        } else {
            emptyMap()
        }

        val programsByChannel = resolvedPrograms + legacyPrograms
        return GuideProgramsResult(
            programsByChannel = programsByChannel,
            failedCount = countMissingLiveGuideEntries(channels, programsByChannel)
        )
    }

    private suspend fun loadCombinedGuidePrograms(
        channels: List<Channel>,
        windowStart: Long,
        windowEnd: Long
    ): GuideProgramsResult {
        if (channels.isEmpty()) {
            return GuideProgramsResult(emptyMap(), failedCount = 0)
        }
        val groupedPrograms = channels.groupBy { it.providerId }
            .mapValues { (_, providerChannels) ->
                providerChannels
            }

        val mergedProgramsByChannel = buildMap<String, List<Program>> {
            groupedPrograms.forEach { (providerId, providerChannels) ->
                val result = loadGuidePrograms(
                    providerId = providerId,
                    channels = providerChannels,
                    windowStart = windowStart,
                    windowEnd = windowEnd
                )
                putAll(result.programsByChannel)
            }
        }
        val guideKeys = channels.mapNotNull(Channel::guideRowKey).distinct()
        return GuideProgramsResult(
            programsByChannel = mergedProgramsByChannel,
            failedCount = countMissingLiveGuideEntries(channels, mergedProgramsByChannel)
        )
    }

    private fun scheduleGuideFallbackEnrichment(
        snapshotContext: GuideFallbackContext,
        channels: List<Channel>,
        existingProgramsByChannel: Map<String, List<Program>>
    ) {
        val previousContext = guideFallbackContext
        if (guideFallbackJob?.isActive == true && previousContext != null &&
            previousContext.sameWindowAs(snapshotContext)
        ) {
            // Same window, more rows (a gap page or a focus jump): feed the running job instead of
            // skipping the new channels or cancelling the enrichment already under way.
            guideFallbackContext = snapshotContext
            channels.forEach { channel ->
                if (guideFallbackRequested.add(channel.id)) guideFallbackQueue[channel.id] = channel
            }
            return
        }
        guideFallbackJob?.cancel()
        guideFallbackQueue.clear()
        guideFallbackRequested.clear()
        if (channels.isEmpty()) {
            guideFallbackContext = null
            return
        }
        guideFallbackContext = snapshotContext
        channels.forEach { channel ->
            guideFallbackRequested.add(channel.id)
            guideFallbackQueue[channel.id] = channel
        }

        guideFallbackJob = viewModelScope.launch {
            val fallbackProgramsByChannel = linkedMapOf<String, List<Program>>()
            // Checking the queue and finishing happen without a suspension in between, so a channel
            // queued while this job runs is always either picked up here or starts a new job.
            while (guideFallbackQueue.isNotEmpty()) {
                val batch = guideFallbackQueue.values.toList()
                guideFallbackQueue.clear()
                batch.groupBy(Channel::providerId).forEach { (providerId, providerChannels) ->
                    val provider = providerRepository.getProvider(providerId) ?: return@forEach
                    val providerPrograms = fetchXtreamGuideFallback(
                        provider = provider,
                        providerId = providerId,
                        channels = providerChannels,
                        existingProgramsByChannel =
                            (baseGuideSnapshot.value?.baseProgramsByChannel ?: existingProgramsByChannel) +
                                fallbackProgramsByChannel,
                        windowStart = snapshotContext.guideWindowStart,
                        windowEnd = snapshotContext.guideWindowEnd,
                        onPartial = { partial ->
                            fallbackProgramsByChannel.putAll(partial)
                            publishGuideFallbackUpdate(guideFallbackContext ?: snapshotContext, fallbackProgramsByChannel)
                        }
                    )
                    fallbackProgramsByChannel.putAll(providerPrograms)
                }
                ensureActive()
                publishGuideFallbackUpdate(guideFallbackContext ?: snapshotContext, fallbackProgramsByChannel)
            }
        }
    }

    private fun GuideFallbackContext.sameWindowAs(other: GuideFallbackContext): Boolean =
        providerId == other.providerId &&
            selectedCategoryId == other.selectedCategoryId &&
            guideAnchorTime == other.guideAnchorTime &&
            guideWindowStart == other.guideWindowStart &&
            guideWindowEnd == other.guideWindowEnd &&
            guideSourcePolicy == other.guideSourcePolicy

    private fun enrichGuideSnapshot(snapshot: GuideBaseSnapshot, channelsToEnrich: List<Channel>? = null) {
        scheduleGuideFallbackEnrichment(
            snapshotContext = GuideFallbackContext(
                providerId = snapshot.providerId,
                selectedCategoryId = snapshot.selectedCategoryId,
                guideAnchorTime = snapshot.guideAnchorTime,
                guideWindowStart = snapshot.guideWindowStart,
                guideWindowEnd = snapshot.guideWindowEnd,
                visibleChannelIds = snapshot.visibleChannels.map(Channel::id),
                guideSourcePolicy = snapshot.guideSourcePolicy
            ),
            channels = channelsToEnrich ?: snapshot.visibleChannels,
            existingProgramsByChannel = snapshot.baseProgramsByChannel
        )
    }

    private fun publishGuideFallbackUpdate(
        snapshotContext: GuideFallbackContext,
        fallbackProgramsByChannel: Map<String, List<Program>>
    ) {
        if (fallbackProgramsByChannel.isEmpty()) return
        baseGuideSnapshot.update { currentSnapshot ->
            if (currentSnapshot == null || !currentSnapshot.matches(snapshotContext)) {
                return@update currentSnapshot
            }

            val mergedProgramsByChannel = currentSnapshot.baseProgramsByChannel + fallbackProgramsByChannel
            val visibleChannels = currentSnapshot.visibleChannels
            val channelsWithSchedule = countLiveGuideChannelsWithSchedule(visibleChannels, mergedProgramsByChannel)
            val hasUpcomingData = hasUpcomingLiveGuideData(mergedProgramsByChannel, currentSnapshot.guideWindowStart)

            currentSnapshot.copy(
                baseProgramsByChannel = mergedProgramsByChannel,
                failedScheduleCount = countMissingLiveGuideEntries(visibleChannels, mergedProgramsByChannel),
                lastUpdatedAt = System.currentTimeMillis(),
                baseChannelsWithSchedule = channelsWithSchedule,
                baseGuideStale = visibleChannels.isNotEmpty() && (channelsWithSchedule == 0 || !hasUpcomingData)
            )
        }
    }

    private suspend fun fetchXtreamGuideFallback(
        provider: com.streamvault.domain.model.LegacyProvider,
        providerId: Long,
        channels: List<Channel>,
        existingProgramsByChannel: Map<String, List<Program>>,
        windowStart: Long,
        windowEnd: Long,
        onPartial: suspend (Map<String, List<Program>>) -> Unit
    ): Map<String, List<Program>> {
        if (provider.guideSourcePolicy == GuideSourcePolicy.EXTERNAL_ONLY ||
            provider.guideSourcePolicy == GuideSourcePolicy.DISABLED
        ) {
            return emptyMap()
        }
        if (
            provider.type != com.streamvault.domain.model.ProviderType.XTREAM_CODES &&
            provider.type != com.streamvault.domain.model.ProviderType.STALKER_PORTAL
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
            existingProgramsByChannel = existingProgramsByChannel,
            now = System.currentTimeMillis()
        )
        if (fallbackChannels.isEmpty()) {
            return emptyMap()
        }

        val resolvedPrograms = linkedMapOf<String, List<Program>>()
        fallbackChannels.chunked(XTREAM_GUIDE_FALLBACK_CHUNK_SIZE).forEach { chunk ->
            val requests = chunk.map { channel ->
                LiveStreamProgramRequest(
                    streamId = channel.streamId,
                    epgChannelId = channel.epgChannelId
                )
            }
            val programsByRequest = providerRepository.getProgramsForLiveStreams(
                providerId = providerId,
                requests = requests,
                limit = MAX_XTREAM_GUIDE_FALLBACK_PROGRAMS
            )
            val partial = linkedMapOf<String, List<Program>>()
            chunk.forEach { channel ->
                val request = LiveStreamProgramRequest(
                    streamId = channel.streamId,
                    epgChannelId = channel.epgChannelId
                )
                val result = programsByRequest[request]
                val returnedPrograms = (result as? Result.Success)?.data.orEmpty()
                val programs = returnedPrograms
                    .filter { program -> program.endTime > windowStart && program.startTime < windowEnd }
                    .sortedBy(Program::startTime)
                val cacheKey = GuideCachePolicy.cacheKey(providerId, channel) ?: return@forEach
                if (result is Result.Success) {
                    if (returnedPrograms.isEmpty()) {
                        markEmptyGuideKeys(providerId, setOf(cacheKey.lookupKey))
                    } else {
                        clearEmptyGuideKeys(providerId, setOf(cacheKey.lookupKey))
                    }
                }
                if (programs.isNotEmpty()) {
                    channel.guideRowKey()?.let { rowKey -> partial[rowKey] = programs }
                }
            }
            resolvedPrograms.putAll(partial)
            onPartial(resolvedPrograms.toMap())
        }
        return resolvedPrograms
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

    private fun GuideBaseSnapshot.matches(context: GuideFallbackContext): Boolean =
        providerId == context.providerId &&
            selectedCategoryId == context.selectedCategoryId &&
            guideSourcePolicy == context.guideSourcePolicy &&
            guideAnchorTime == context.guideAnchorTime &&
            guideWindowStart == context.guideWindowStart &&
            guideWindowEnd == context.guideWindowEnd &&
            // Rows may have been appended since the context was captured; the earlier ones still match.
            visibleChannels.size >= context.visibleChannelIds.size &&
            context.visibleChannelIds.indices.all { visibleChannels[it].id == context.visibleChannelIds[it] }

    private suspend fun buildGuideDisplaySnapshot(
        baseSnapshot: GuideBaseSnapshot,
        searchQuery: String,
        scheduledOnly: Boolean,
        channelMode: GuideChannelMode
    ): GuideDisplaySnapshot {
        val normalizedQuery = searchQuery.trim()
        val (candidateChannels, candidateProgramsByChannel) = if (normalizedQuery.isBlank()) {
            guideMetadataSearch = null
            baseSnapshot.visibleChannels to baseSnapshot.baseProgramsByChannel
        } else {
            buildSearchGuideSnapshot(baseSnapshot, normalizedQuery)
        }

        val nowMs = clock.nowMs()
        // A following guide's anchor can be hours old; the selected time is then the present.
        val selectedTimeMs = if (followingNow) nowMs else baseSnapshot.guideAnchorTime
        val displayChannels = candidateChannels.filter { channel ->
            val programs = channel.guideRowKey()
                ?.let { lookupKey -> candidateProgramsByChannel[lookupKey].orEmpty() }
                .orEmpty()
            val matchesScheduled = !scheduledOnly || programs.isNotEmpty()
            val matchesMode = when (channelMode) {
                GuideChannelMode.ALL -> true
                GuideChannelMode.ANCHORED -> programs.any { program ->
                    selectedTimeMs in program.startTime until program.endTime
                }
                GuideChannelMode.ARCHIVE_READY -> programs.any { program ->
                    channel.isArchivePlayable(program, nowMs)
                }
            }
            matchesScheduled && matchesMode
        }
        val channelsWithSchedule = candidateChannels.count { channel ->
            channel.guideRowKey()
                ?.let { lookupKey -> candidateProgramsByChannel[lookupKey].orEmpty().isNotEmpty() }
                ?: false
        }
        val hasUpcomingData = candidateProgramsByChannel.values.any { programs ->
            programs.any { program -> program.endTime > baseSnapshot.guideWindowStart }
        }

        return GuideDisplaySnapshot(
            channels = displayChannels,
            programsByChannel = candidateProgramsByChannel,
            totalChannelCount = candidateChannels.size,
            channelsWithSchedule = channelsWithSchedule,
            isGuideStale = candidateChannels.isNotEmpty() && (channelsWithSchedule == 0 || !hasUpcomingData)
        )
    }

    private suspend fun buildSearchGuideSnapshot(
        baseSnapshot: GuideBaseSnapshot,
        searchQuery: String
    ): Pair<List<Channel>, Map<String, List<Program>>> {
        val scopedChannels = loadGuideSearchScopeChannels(baseSnapshot)
        val metadataMatchedLookupKeys = withContext(computeDispatcher) {
            // The scope is read again for every query; its folded names are kept while it stays the same.
            val search = guideMetadataSearch?.takeIf { it.items == scopedChannels } ?: liveGuideMetadataSearch(scopedChannels)
            guideMetadataSearch = search
            search.filter(searchQuery).mapNotNull(Channel::guideRowKey).toSet()
        }

        val isCombinedScope = baseSnapshot.providerId == 0L
        val providerScopes = searchProviderScopes(baseSnapshot, scopedChannels, isCombinedScope)
        val mergedCategoryBindings = if (isCombinedScope && baseSnapshot.selectedCategoryId > 0L) {
            combinedCategoriesById[baseSnapshot.selectedCategoryId]?.bindings.orEmpty()
        } else {
            emptyList()
        }
        // One bounded repository query per member provider (a single query for non-combined guides).
        val repositoryMatchedProgramsByGuideKey = linkedMapOf<String, List<Program>>()
        providerScopes.forEach { (providerId, providerChannels) ->
            val providerCategoryId = if (isCombinedScope) {
                mergedCategoryBindings.filter { it.providerId == providerId }
                    .singleOrNull()?.categoryId
            } else {
                baseSnapshot.selectedCategoryId.takeIf { it >= 0L }
            }
            val (searchStart, searchEnd) = providerChannels.storedGuideWindowFor(
                baseSnapshot.guideWindowStart,
                baseSnapshot.guideWindowEnd
            )
            val matched = epgRepository.searchPrograms(
                providerId = providerId,
                query = searchQuery,
                startTime = searchStart,
                endTime = searchEnd,
                categoryId = providerCategoryId
            ).first().groupBy { it.channelId }
            repositoryMatchedProgramsByGuideKey.putAll(
                mapProviderProgramsByGuideKey(
                    channels = providerChannels,
                    programsByProviderKey = matched,
                    windowStart = baseSnapshot.guideWindowStart,
                    windowEnd = baseSnapshot.guideWindowEnd
                )
            )
            // searchPrograms only covers the provider's own guide; external XMLTV guides (including a
            // playlist's url-tvg) are searched through their channel mappings.
            val externalMatched = searchExternalGuidePrograms(
                providerId = providerId,
                providerChannels = providerChannels,
                searchQuery = searchQuery,
                baseSnapshot = baseSnapshot
            )
            externalMatched.forEach { (guideKey, programs) ->
                val merged = (programs + repositoryMatchedProgramsByGuideKey[guideKey].orEmpty())
                    .distinctBy { program -> Triple(program.title, program.startTime, program.endTime) }
                    .sortedBy(Program::startTime)
                repositoryMatchedProgramsByGuideKey[guideKey] = merged
            }
        }

        val repositoryMatchedLookupKeys = repositoryMatchedProgramsByGuideKey.keys
        val matchedChannels = scopedChannels.filter { channel ->
            val lookupKey = channel.guideRowKey()
            lookupKey in metadataMatchedLookupKeys || lookupKey in repositoryMatchedLookupKeys
        }.distinctBy(Channel::guideRowKey).take(MAX_CHANNELS)
        val matchedLookupKeys = matchedChannels.mapNotNull(Channel::guideRowKey)

        val missingMetadataChannels = matchedChannels.filter { channel ->
            val lookupKey = channel.guideRowKey()
            lookupKey in metadataMatchedLookupKeys && lookupKey !in baseSnapshot.baseProgramsByChannel
        }
        // The same resolved-then-provider load as the grid, so external XMLTV guides are included.
        val missingMetadataPrograms =
            loadGuideProgramsForSnapshot(baseSnapshot, missingMetadataChannels).programsByChannel

        val matchedPrograms = matchedLookupKeys.associateWith { lookupKey ->
            if (lookupKey in metadataMatchedLookupKeys) {
                baseSnapshot.baseProgramsByChannel[lookupKey]
                    ?: missingMetadataPrograms[lookupKey]
                    ?: emptyList()
            } else {
                repositoryMatchedProgramsByGuideKey[lookupKey].orEmpty()
            }
        }
        return matchedChannels to matchedPrograms
    }

    /** External-guide search hits for [providerChannels], keyed by guide lookup key. */
    private suspend fun searchExternalGuidePrograms(
        providerId: Long,
        providerChannels: List<Channel>,
        searchQuery: String,
        baseSnapshot: GuideBaseSnapshot
    ): Map<String, List<Program>> {
        if (providerId <= 0L || providerChannels.isEmpty()) return emptyMap()
        val channelsById = providerChannels.associateBy(Channel::id)
        // A category scope is passed to SQL; a very large scope (All Channels) is filtered here instead.
        val scopeIds = channelsById.keys.toList().takeIf { it.size <= MAX_EXTERNAL_SEARCH_SCOPE_IDS }
        val matched: Map<Long, List<Program>>? = try {
            epgRepository.searchResolvedPrograms(
                providerId = providerId,
                query = searchQuery,
                startTime = baseSnapshot.guideWindowStart,
                endTime = baseSnapshot.guideWindowEnd,
                channelIds = scopeIds
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // Same tolerance as the resolved guide load: an unreadable external guide just adds no hits.
            null
        }
        return matched.orEmpty().mapNotNull { (channelId, programs) ->
            val guideKey = channelsById[channelId]?.guideRowKey() ?: return@mapNotNull null
            if (programs.isEmpty()) null else guideKey to programs
        }.toMap()
    }

    /** Rekeys one provider's repository result for the guide maps, see [guideRowKey]. */
    private fun Map<String, List<Program>>.byGuideRowKey(channels: List<Channel>): Map<String, List<Program>> =
        channels.mapNotNull { channel ->
            val rowKey = channel.guideRowKey() ?: return@mapNotNull null
            val programs = channel.guideLookupKey()?.let(::get) ?: return@mapNotNull null
            rowKey to programs
        }.toMap()

    private fun searchProviderScopes(
        baseSnapshot: GuideBaseSnapshot,
        channels: List<Channel>,
        isCombinedScope: Boolean
    ): List<Pair<Long, List<Channel>>> =
        if (isCombinedScope) {
            channels.groupBy(Channel::providerId).toList()
        } else {
            listOf(baseSnapshot.providerId to channels)
        }

    private fun Channel.providerProgramLookupKeys(): List<String> = buildList {
        epgChannelId?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
        streamId.takeIf { it > 0L }?.toString()?.let(::add)
    }.distinct()

    /**
     * Provider-native programmes are keyed by XMLTV id, which channels such as "Eurosport +1" share with
     * another channel. Each channel applies its own `tvg-shift` offset ([Channel.epgShiftMinutes]) here, and
     * the result is cut back to `[windowStart, windowEnd)`; the repository query must have used
     * [storedGuideWindowFor] so shifted programmes that only reach the window after the offset are present.
     */
    private fun mapProviderProgramsByGuideKey(
        channels: List<Channel>,
        programsByProviderKey: Map<String, List<Program>>,
        windowStart: Long,
        windowEnd: Long
    ): Map<String, List<Program>> = channels.mapNotNull { channel ->
        val guideKey = channel.guideRowKey() ?: return@mapNotNull null
        val programs = channel.providerProgramLookupKeys()
            .flatMap { providerKey -> programsByProviderKey[providerKey].orEmpty() }
            .distinctBy { program -> Triple(program.id, program.startTime, program.endTime) }
            .map { program -> program.shiftedByMinutes(channel.epgShiftMinutes) }
            .filter { program -> program.overlapsWindow(windowStart, windowEnd) }
        if (programs.isEmpty()) null else guideKey to programs
    }.toMap()

    /** Repository window to request for [this] channels so per-channel offsets still cover the guide window. */
    private fun List<Channel>.storedGuideWindowFor(windowStart: Long, windowEnd: Long): Pair<Long, Long> =
        storedGuideWindow(windowStart, windowEnd, map(Channel::epgShiftMinutes).distinct())

    private suspend fun loadGuideSearchScopeChannels(baseSnapshot: GuideBaseSnapshot): List<Channel> {
        if (baseSnapshot.providerId == 0L) {
            // Combined M3U guide: the snapshot already holds the selected (All / merged / virtual)
            // category's channels from every member provider; provider 0 owns nothing.
            return baseSnapshot.allChannels
        }
        val rawChannels = when {
            baseSnapshot.showFavoritesOnly || baseSnapshot.selectedCategoryId < 0L -> baseSnapshot.allChannels
            baseSnapshot.selectedCategoryId == ChannelRepository.ALL_CHANNELS_ID ->
                channelRepository.getChannels(baseSnapshot.providerId).first()
            else -> channelRepository.getChannelsByCategory(baseSnapshot.providerId, baseSnapshot.selectedCategoryId).first()
        }
        if (baseSnapshot.selectedCategoryId >= 0L && !baseSnapshot.showFavoritesOnly) {
            // A real category lists its own members, including ones whose primary category is hidden.
            return rawChannels
        }
        if (baseSnapshot.selectedCategoryId != ChannelRepository.ALL_CHANNELS_ID) {
            return rawChannels.filterNot { channel ->
                channel.categoryId != null && channel.categoryId in baseSnapshot.hiddenCategoryIds
            }
        }

        val accessibleCategoryIds = baseSnapshot.categories.filter { category ->
            isGuideCategoryAccessible(
                category = category,
                parentalControlLevel = baseSnapshot.parentalControlLevel,
                unlockedCategoryIds = emptySet()
            )
        }.map(Category::id).toSet()

        return rawChannels.filterNot { channel ->
            channel.categoryId != null && channel.categoryId in baseSnapshot.hiddenCategoryIds
        }.filter { channel ->
            channel.categoryId == null || channel.categoryId in accessibleCategoryIds
        }
    }

    private fun resolveGuideCategorySelection(
        requestedCategoryId: Long,
        categories: List<Category>,
        parentalControlLevel: Int,
        unlockedCategoryIds: Set<Long>,
        fallbackFromEmptyFavorites: Boolean = false
    ): Long = resolveLiveGuideCategorySelection(
        requestedCategoryId = requestedCategoryId,
        categories = categories,
        parentalControlLevel = parentalControlLevel,
        unlockedCategoryIds = unlockedCategoryIds,
        fallbackFromEmptyFavorites = fallbackFromEmptyFavorites
    )

    private fun isGuideCategoryAccessible(
        category: Category,
        parentalControlLevel: Int,
        unlockedCategoryIds: Set<Long>
    ): Boolean = isLiveGuideCategoryAccessible(category, parentalControlLevel, unlockedCategoryIds)
}

private data class GuidePresentationState(
    val baseSnapshot: GuideBaseSnapshot?,
    val searchQuery: String,
    val scheduledOnly: Boolean,
    val channelMode: GuideChannelMode,
    val density: GuideDensity
)

private data class GuideSelectionSeed(
    val requestedCategoryId: Long,
    val favoritesOnly: Boolean,
    val isStartupSelection: Boolean
)

private data class GuideCategoryData(
    val providerCategories: List<Category>,
    val customCategories: List<Category>,
    val hiddenCategoryIds: Set<Long>,
    val categoryOrder: LiveCategoryOrder,
    val showAllChannels: Boolean = true
)
