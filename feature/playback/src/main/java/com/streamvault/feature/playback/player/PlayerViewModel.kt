package com.streamvault.feature.playback.player

import android.net.Uri
import android.os.SystemClock
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import com.streamvault.domain.settings.PlaybackQualityLimit
import com.streamvault.core.navigation.StremioPlaybackReference
import com.streamvault.core.navigation.PlaybackStartMode
import com.streamvault.core.navigation.StremioSubtitlePlaybackSource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.usecase.isPlaybackFinished
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.feature.playback.cast.CastPlaybackReportMode
import com.streamvault.domain.playback.isPlaybackComplete
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ChannelNumberingMode
import com.streamvault.domain.model.CombinedCategory
import com.streamvault.domain.model.CombinedM3uProfileMember
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.ExternalSubtitle
import com.streamvault.domain.model.LiveChannelObservedQuality
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingRecurrence
import com.streamvault.domain.model.RecordingFailureReasonCodes
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.stremio.StremioPlaybackHistory
import com.streamvault.domain.model.stremio.StremioMediaType
import com.streamvault.domain.model.stremio.stremioPlaybackContentKey
import com.streamvault.domain.repository.StremioAddonRepository
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.util.FailedPlaybackLinks
import com.streamvault.domain.model.VideoFormat
import com.streamvault.domain.settings.VodTrackPreferences
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.domain.manager.OpenSubtitlesAccountManager
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.usecase.DownloadExternalSubtitle
import com.streamvault.domain.usecase.GetExternalSubtitleLanguages
import com.streamvault.domain.usecase.SearchExternalSubtitles
import com.streamvault.player.AUDIO_VIDEO_OFFSET_MAX_MS
import com.streamvault.player.AUDIO_VIDEO_OFFSET_MIN_MS
import com.streamvault.player.PlaybackState
import com.streamvault.player.PlayerEngine
import com.streamvault.player.PlayerError
import com.streamvault.player.PlayerPreloadContentType
import com.streamvault.player.PlayerPreloadItem
import com.streamvault.player.PlayerSubtitleStyle
import com.streamvault.player.SubtitleTrackSource
import com.streamvault.player.timeshift.LiveTimeshiftBackend
import com.streamvault.player.timeshift.LiveTimeshiftState
import com.streamvault.player.timeshift.LiveTimeshiftStatus
import com.streamvault.player.timeshift.TimeshiftConfig
import com.streamvault.feature.playback.R
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModel @Inject constructor(
    @ApplicationContext
    internal val appContext: Context,
    internal val playerEngineCoordinator: PlayerEngineCoordinator,
    internal val playerPreparationCoordinator: PlayerPreparationCoordinator,
    internal val playerTimeshiftCoordinator: PlayerTimeshiftCoordinator,
    internal val epgCoordinator: PlayerEpgCoordinator,
    internal val guideTimelineCoordinator: PlayerGuideTimelineCoordinator,
    internal val playerChannelCoordinator: PlayerChannelCoordinator,
    internal val playerPlaylistCoordinator: PlayerPlaylistCoordinator,
    internal val playbackHistoryCoordinator: PlayerHistoryCoordinator,
    internal val playerProviderCoordinator: PlayerProviderCoordinator,
    internal val playerPreferencesCoordinator: PlayerPreferencesCoordinator,
    internal val playerPreviewCoordinator: PlayerPreviewCoordinator,
    internal val playerThumbnailCoordinator: PlayerThumbnailCoordinator,
    internal val playerRecordingCoordinator: PlayerRecordingCoordinator,
    internal val playerCastCoordinator: PlayerCastCoordinator,
    internal val playerTranslationCoordinator: PlayerTranslationCoordinator,
    internal val playerContentResolver: PlayerContentResolver,
    internal val playerPreloadWindowCoordinator: PlayerPreloadWindowCoordinator,
    internal val playerPlaybackContextCoordinator: PlayerPlaybackContextCoordinator,
    internal val playerRecoveryCoordinator: PlayerRecoveryCoordinator,
    internal val playerRecoveryExecutionCoordinator: PlayerRecoveryExecutionCoordinator,
    internal val stremioAddonRepository: StremioAddonRepository,
    internal val stremioStreamingService: com.streamvault.domain.model.stremio.StremioStreamingService = com.streamvault.domain.model.stremio.DisabledStremioStreamingService,
    internal val playerTraktCoordinator: PlayerTraktCoordinator,
    internal val searchExternalSubtitlesUseCase: SearchExternalSubtitles,
    internal val downloadExternalSubtitleUseCase: DownloadExternalSubtitle,
    internal val getExternalSubtitleLanguagesUseCase: GetExternalSubtitleLanguages,
    internal val openSubtitlesAccountManager: OpenSubtitlesAccountManager,
    internal val playbackWebhooks: com.streamvault.domain.playback.events.PlaybackWebhooks,
    internal val parentalControlManager: ParentalControlManager,
    internal val playerDownloadPlaybackGate: PlayerDownloadPlaybackGate,
    internal val savedStateHandle: androidx.lifecycle.SavedStateHandle,
) : ViewModel() {
    internal val webhookState = PlayerWebhookState()
    /** Connection-limit dialogs: zap vs recording, record another channel, scheduled recording due. */
    internal val connectionPromptController = PlayerConnectionPromptController(viewModelScope, playerRecordingCoordinator)
    /** True while a zap the viewer already approved is being committed, so it is not gated again. */
    internal var zapGateBypass = false
    internal var zapConnectionCheckJob: Job? = null
    /** A CH+/CH- answered by a query while the channel list is still loading. */
    internal var earlyZapJob: Job? = null
    /** Channel a pending connection check will tune to; CH+/CH- step from it, not the playing channel. */
    internal var zapPendingTargetChannelId: Long? = null
    companion object {
        private const val MIN_WATCHED_FOR_AUTO_PLAY_MS = 5_000L
        private const val QUALITY_NOTICE_SETTLE_MS = 700L
        private const val AUTO_PLAY_COUNTDOWN_SECONDS = 10
        private const val LOW_BANDWIDTH_THRESHOLD_BPS = 500_000L
        internal val PLAYBACK_TIMER_PRESETS_MINUTES = setOf(0, 15, 30, 45, 60, 90, 120)
        internal val PLAYBACK_SPEED_OPTIONS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        internal const val TIMER_TICK_MS = 1_000L
    }

    private val activePlayerEngineFlow = playerEngineCoordinator.activeEngine
    val activePlayerEngine: StateFlow<PlayerEngine> = activePlayerEngineFlow
    val playerEngine: PlayerEngine
        get() = activePlayerEngineFlow.value

    internal val showControlsFlow = MutableStateFlow(false)
    val showControls: StateFlow<Boolean> = showControlsFlow.asStateFlow()

    private val _isCatchUpPlayback = MutableStateFlow(false)
    val isCatchUpPlayback: StateFlow<Boolean> = _isCatchUpPlayback.asStateFlow()

    internal val showZapOverlayFlow = MutableStateFlow(false)
    val showZapOverlay: StateFlow<Boolean> = showZapOverlayFlow.asStateFlow()
    
    val currentProgram: StateFlow<Program?> = guideTimelineCoordinator.currentProgram
    val nextProgram: StateFlow<Program?> = guideTimelineCoordinator.nextProgram
    val programHistory: StateFlow<List<Program>> = guideTimelineCoordinator.programHistory
    val upcomingPrograms: StateFlow<List<Program>> = guideTimelineCoordinator.upcomingPrograms

    internal val currentChannelFlow = MutableStateFlow<com.streamvault.domain.model.Channel?>(null)
    val currentChannel: StateFlow<com.streamvault.domain.model.Channel?> = currentChannelFlow.asStateFlow()

    private val _currentSeries = MutableStateFlow<Series?>(null)
    internal var traktMovieSession: Long? = null
    internal var traktMovieIdentity: com.streamvault.domain.trakt.TraktMediaIdentity.MovieId? = null
    val currentSeries: StateFlow<Series?> = _currentSeries.asStateFlow()

    private val _currentEpisode = MutableStateFlow<Episode?>(null)
    val currentEpisode: StateFlow<Episode?> = _currentEpisode.asStateFlow()

    private val _nextEpisode = MutableStateFlow<Episode?>(null)
    val nextEpisode: StateFlow<Episode?> = _nextEpisode.asStateFlow()

    internal val _autoPlayCountdown = MutableStateFlow<AutoPlayCountdownUiState?>(null)
    val autoPlayCountdown: StateFlow<AutoPlayCountdownUiState?> = _autoPlayCountdown.asStateFlow()

    internal val _skipChapter = MutableStateFlow<SkipChapterUiState?>(null)
    val skipChapter: StateFlow<SkipChapterUiState?> = _skipChapter.asStateFlow()

    internal val playbackTitleFlow = MutableStateFlow("")
    val playbackTitle: StateFlow<String> = playbackTitleFlow.asStateFlow()

    internal val externalSubtitleSearchStateFlow = MutableStateFlow(ExternalSubtitleSearchUiState())
    val externalSubtitleSearchState: StateFlow<ExternalSubtitleSearchUiState> =
        externalSubtitleSearchStateFlow.asStateFlow()
    internal var externalSubtitleSearchJob: Job? = null
    internal var externalSubtitleDownloadJob: Job? = null
    
    internal val _resumePrompt = MutableStateFlow(ResumePromptState())
    val resumePrompt: StateFlow<ResumePromptState> = _resumePrompt.asStateFlow()

    internal val _aspectRatio = MutableStateFlow(AspectRatio.FIT)
    val aspectRatio: StateFlow<AspectRatio> = _aspectRatio.asStateFlow()

    internal val showChannelListOverlayFlow = MutableStateFlow(false)
    val showChannelListOverlay: StateFlow<Boolean> = showChannelListOverlayFlow.asStateFlow()

    internal val showEpgOverlayFlow = MutableStateFlow(false)
    val showEpgOverlay: StateFlow<Boolean> = showEpgOverlayFlow.asStateFlow()

    internal val showFullGuideOverlayFlow = MutableStateFlow(false)
    val showFullGuideOverlay: StateFlow<Boolean> = showFullGuideOverlayFlow.asStateFlow()

    internal val currentChannelFlowList = MutableStateFlow<List<com.streamvault.domain.model.Channel>>(emptyList())
    val currentChannelList: StateFlow<List<com.streamvault.domain.model.Channel>> = currentChannelFlowList.asStateFlow()

    internal val recentChannelsFlow = MutableStateFlow<List<com.streamvault.domain.model.Channel>>(emptyList())
    val recentChannels: StateFlow<List<com.streamvault.domain.model.Channel>> = recentChannelsFlow.asStateFlow()

    internal val _lastVisitedCategory = MutableStateFlow<Category?>(null)
    val lastVisitedCategory: StateFlow<Category?> = _lastVisitedCategory.asStateFlow()

    internal val showCategoryListOverlayFlow = MutableStateFlow(false)
    val showCategoryListOverlay: StateFlow<Boolean> = showCategoryListOverlayFlow.asStateFlow()

    internal val availableCategoriesFlow = MutableStateFlow<List<Category>>(emptyList())
    val availableCategories: StateFlow<List<Category>> = availableCategoriesFlow.asStateFlow()

    internal val parentalControlLevelFlow = MutableStateFlow(0)
    val parentalControlLevel: StateFlow<Int> = parentalControlLevelFlow.asStateFlow()

    // Channels and categories unlocked with the parental PIN during this player session. The
    // channel the player was opened on is added on entry because the opening screen gated it.
    // Both are emptied when the app relocks.
    internal val parentalSessionUnlockedChannelIds = mutableSetOf<Long>()
    internal val parentalSessionUnlockedCategoryIds = mutableSetOf<Long>()
    internal val parentalPinPromptFlow = MutableStateFlow<PlayerParentalPinPrompt?>(null)
    val parentalPinPrompt: StateFlow<PlayerParentalPinPrompt?> = parentalPinPromptFlow.asStateFlow()

    internal val activeCategoryIdFlow = MutableStateFlow(-1L)
    val activeCategoryId: StateFlow<Long> = activeCategoryIdFlow.asStateFlow()

    internal val displayChannelNumberFlow = MutableStateFlow(0)
    val displayChannelNumber: StateFlow<Int> = displayChannelNumberFlow.asStateFlow()

    internal val showChannelInfoOverlayFlow = MutableStateFlow(false)
    val showChannelInfoOverlay: StateFlow<Boolean> = showChannelInfoOverlayFlow.asStateFlow()

    internal val channelInfoOverlayModeFlow = MutableStateFlow(ChannelInfoOverlayMode.ACTIVE)
    val channelInfoOverlayMode: StateFlow<ChannelInfoOverlayMode> = channelInfoOverlayModeFlow.asStateFlow()

    internal val numericChannelInputFlow = MutableStateFlow<NumericChannelInputState?>(null)
    val numericChannelInput: StateFlow<NumericChannelInputState?> = numericChannelInputFlow.asStateFlow()

    internal val showDiagnosticsFlow = MutableStateFlow(false)
    val showDiagnostics: StateFlow<Boolean> = showDiagnosticsFlow.asStateFlow()

    internal val _playerNotice = MutableStateFlow<PlayerNoticeState?>(null)
    val playerNotice: StateFlow<PlayerNoticeState?> = _playerNotice.asStateFlow()
    /** Audio format of the item being cast that the TV probably cannot decode; shown once the cast starts. */
    internal var castUnsupportedAudioFormat: String? = null
    /** Whether the phone converts the audio of the media the receiver just loaded. */
    internal var castAudioConversion: com.streamvault.feature.playback.cast.CastAudioConversion =
        com.streamvault.feature.playback.cast.CastAudioConversion.NONE
    /** The last cast in this session had its audio converted; a zap made while casting converts too. */
    internal var lastCastConvertedAudio: Boolean = false
    /** A cast this screen asked for has not reached the receiver or failed yet. */
    internal var castLoadPending: Boolean = false
    /** The phone's own playback was stopped so the audio bridge is the only connection to the provider. */
    internal var castReleasedLocalPlayback: Boolean = false
    /**
     * An item chosen while casting that the receiver has not confirmed. The TV may still play an
     * earlier item of this player, so it is stopped if the phone has to take over.
     */
    internal var castSwitchPending: Boolean = false
    /** The cast ended while the app was in the background and the phone's player has nothing loaded. */
    internal var restartAfterCastOnForeground: Boolean = false
    private val _stremioSubtitlePickerState = MutableStateFlow(StremioSubtitlePickerState())
    val stremioSubtitlePickerState: StateFlow<StremioSubtitlePickerState> =
        _stremioSubtitlePickerState.asStateFlow()
    private val _playerDiagnostics = MutableStateFlow(PlayerDiagnosticsUiState())
    val playerDiagnostics: StateFlow<PlayerDiagnosticsUiState> = _playerDiagnostics.asStateFlow()
    internal val audioVideoOffsetPreviewMs = MutableStateFlow<Int?>(null)
    internal val _audioVideoOffsetUiState = MutableStateFlow(PlayerAudioVideoOffsetUiState())
    val audioVideoOffsetUiState: StateFlow<PlayerAudioVideoOffsetUiState> = _audioVideoOffsetUiState.asStateFlow()
    internal val seekTargetTracker = SeekTargetTracker()
    internal val _seekFeedback = MutableSharedFlow<SeekFeedbackEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val seekFeedback: SharedFlow<SeekFeedbackEvent> = _seekFeedback.asSharedFlow()
    internal val _aspectRatioChanges = MutableSharedFlow<AspectRatio>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val aspectRatioChanges: SharedFlow<AspectRatio> = _aspectRatioChanges.asSharedFlow()
    internal val _seekPreview = MutableStateFlow(SeekPreviewState())
    val seekPreview: StateFlow<SeekPreviewState> = _seekPreview.asStateFlow()
    private val _recordingItems = MutableStateFlow<List<RecordingItem>>(emptyList())
    val recordingItems: StateFlow<List<RecordingItem>> = _recordingItems.asStateFlow()
    private val currentChannelFlowRecording = MutableStateFlow<RecordingItem?>(null)
    val currentChannelRecording: StateFlow<RecordingItem?> = currentChannelFlowRecording.asStateFlow()
    private val _timeshiftUiState = MutableStateFlow(PlayerTimeshiftUiState())
    val timeshiftUiState: StateFlow<PlayerTimeshiftUiState> = _timeshiftUiState.asStateFlow()
    internal val _sleepTimerUiState = MutableStateFlow(SleepTimerUiState())
    val sleepTimerUiState: StateFlow<SleepTimerUiState> = _sleepTimerUiState.asStateFlow()
    internal val _playbackCompleted = MutableStateFlow(false)
    val playbackCompleted: StateFlow<Boolean> = _playbackCompleted.asStateFlow()
    internal val _sleepTimerExitEvent = MutableStateFlow(0)
    val sleepTimerExitEvent: StateFlow<Int> = _sleepTimerExitEvent.asStateFlow()
    val remoteShortcutPreferences = playerPreferencesCoordinator.remoteShortcutPreferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), com.streamvault.domain.model.RemoteShortcutPreferences())
    private val _playerPreferencesUiState = MutableStateFlow(PlayerPreferencesUiState())
    val playerPreferencesUiState: StateFlow<PlayerPreferencesUiState> = _playerPreferencesUiState.asStateFlow()
    private val _externalLaunchRequest = MutableStateFlow<ExternalPlayerLaunchRequest?>(null)
    internal val externalLaunchRequest: StateFlow<ExternalPlayerLaunchRequest?> = _externalLaunchRequest.asStateFlow()
    /** Set once an external launch could not happen so later re-preparations stay internal. */
    private var internalPlaybackForced = false
    /** Our stream was closed for another app; the item is prepared again when the user is back. */
    internal var awaitingReturnFromExternalPlayer = false
    /** A chosen live version or format whose link is still being resolved. */
    internal var liveStreamSwitchJob: Job? = null
    /** The next prepare brings that item back here, whatever the external player setting says. */
    internal var keepInternalForNextPrepare = false
    private var keptInternalNoticeVersion = -1L
    /** When the replay now loaded was opened: the live point its archive can have reached. */
    internal var catchUpPreparedAtMs = 0L
    private val _externalPlaybackUrl = MutableStateFlow("")
    val externalPlaybackUrl: StateFlow<String> = _externalPlaybackUrl.asStateFlow()
    private val _playbackResolutionUiState = MutableStateFlow<PlaybackResolutionUiState>(
        PlaybackResolutionUiState.Idle
    )
    val playbackResolutionUiState: StateFlow<PlaybackResolutionUiState> =
        _playbackResolutionUiState.asStateFlow()
    internal val recoveringFromError: StateFlow<Boolean> get() = playerRecoveryExecutionCoordinator.recovering

    internal var channelInfoHideJob: Job? = null
    internal var liveOverlayHideJob: Job? = null
    /** True while a live overlay side sheet (More, Subs, Audio, Delay) is open: it closes only by hand, never by the idle timer. */
    internal var liveOverlayAutoHidePaused = false
    /** The viewer pressed Stop, or a playback timer closes the player: no hand-back to the preview. */
    internal var stoppedByViewer = false
    internal var diagnosticsHideJob: Job? = null
    internal var numericInputCommitJob: Job? = null
    internal var numericInputFeedbackJob: Job? = null
    internal var playerNoticeHideJob: Job? = null
    internal var mutePersistJob: Job? = null
    internal var numericInputBuffer: String = ""
    internal val probePassedPlaybackKeys = mutableSetOf<String>()
    private val notifiedRecordingFailureIds = mutableSetOf<String>()
    internal val livePlaybackRecordCoordinator =
        LivePlaybackRecordCoordinator(playbackHistoryCoordinator::recordPlayback)
    private var currentStreamClassLabel: String = "Primary"
    internal var currentStremioPlaybackReference: StremioPlaybackReference? = null
    internal var currentStremioInlineSubtitles: List<StremioSubtitlePlaybackSource> = emptyList()
        private set
    /** Addon request headers of the current item, replayed by Retry and re-entry. */
    internal var currentStremioMediaRequestHeaders: Map<String, String> = emptyMap()
        private set
    /** Headers the user typed for a single-stream session, replayed by Retry and re-entry. */
    internal var currentRequestHeaders: Map<String, String> = emptyMap()
    /** DRM the user gave for the current single stream; replaces whatever the URL resolution found. */
    internal var currentSingleStreamDrm: com.streamvault.domain.model.StreamDrmSettings? = null
        private set
    /** True for a pasted-URL, play-only session: no provider, channel row, guide or history behind it. */
    internal val isSingleStreamFlow = MutableStateFlow(false)
    val isSingleStream: StateFlow<Boolean> = isSingleStreamFlow.asStateFlow()
    /** The stream's host, shown where a channel or programme name would be; null outside single-stream sessions. */
    internal val singleStreamLabelFlow = MutableStateFlow<String?>(null)
    val singleStreamLabel: StateFlow<String?> = singleStreamLabelFlow.asStateFlow()
    /** Route identity [prepareFromRoute] last prepared; matching it again means re-entry. */
    private var preparedRouteKey: Any? = null
    /** True after re-entry resumed the current item: the route's own metadata is stale. */
    private var routeMetadataSuperseded: Boolean = false
    /** Saved-state digest of [preparedRouteKey]; ties the process-death snapshot to its route. */
    internal var preparedRouteDigest: String? = null
        private set
    /** What was on screen before Android killed the process; consumed by the first route prepare. */
    private var pendingProcessRestore: PlayerProcessRestoreSnapshot? =
        PlayerProcessRestoreSnapshot.fromBundle(savedStateHandle.get<android.os.Bundle>(PLAYER_PROCESS_RESTORE_KEY))
    /** (content id, position) a process-death restore seeks to once that item is prepared. */
    internal var pendingProcessRestorePosition: Pair<Long, Long>? = null
    /** How the item on screen was asked to start; an external player gets the same. */
    internal var currentStartMode = PlaybackStartMode.PROMPT
    internal var retryPosition: RetryPosition? = null
    internal var variantAwaitingPlayback: VariantAwaitingPlayback? = null
    private var restoredInEarlierProcess =
        isSavedByEarlierProcess(savedStateHandle.get<android.os.Bundle>(PLAYER_PROCESS_RESTORE_KEY))
    internal var restoredChannelGate: RestoredChannelGate? = null
    private var stremioSubtitleLoadJob: Job? = null
    private var loadedStremioSubtitleLookupKey: String? = null
    internal var lastRecordedVariantObservationSignature: String? = null
    internal var lastRecordedVodVariantObservationSignature: String? = null
    internal val playbackSessionCoordinator = PlaybackSessionCoordinator(viewModelScope)
    internal val episodeSourceState = PlayerEpisodeSourceState()
    private val playerRecoveryExecutionPort = PlayerRecoveryExecutionPortAdapter(
        appPackageName = appContext.packageName,
        engineCoordinator = playerEngineCoordinator,
        recoveryState = playerRecoveryCoordinator,
        isActivePlaybackSession = { requestVersion, playbackUrl ->
            isActivePlaybackSession(requestVersion, playbackUrl)
        },
        tryAlternateStream = { channel, preferXtreamTsFallback, allowXtreamTsFallback ->
            tryAlternateStreamInternal(
                channel = channel,
                preferXtreamTsFallback = preferXtreamTsFallback,
                allowXtreamTsFallback = allowXtreamTsFallback
            )
        },
        tryNextCatchUpVariant = { tryNextCatchUpVariantInternal() },
        tryFallbackToAvcMovieVariant = { requestVersion, playbackUrl ->
            tryFallbackToAvcMovieVariant(requestVersion, playbackUrl)
        },
        tryRefreshXtreamPlaybackAfterAuthError = { error, requestVersion, playbackUrl ->
            tryRefreshXtreamPlaybackAfterAuthError(error, requestVersion, playbackUrl)
        },
        recordMovieVariantFailureObservation = { error ->
            recordMovieVariantFailureObservation(error)
        },
        updateDecoderModes = { audioMode, videoMode -> updateDecoderModes(audioMode, videoMode) },
        setLastFailureReason = { message -> setLastFailureReason(message) },
        appendRecoveryAction = { action -> appendRecoveryAction(action) },
        buildRecoveryActions = { recoveryType -> buildRecoveryActions(recoveryType) },
        showPlayerNotice = { message, recoveryType, actions, isRetryNotice ->
            showPlayerNotice(
                message = message,
                recoveryType = recoveryType,
                actions = actions,
                isRetryNotice = isRetryNotice
            )
        },
        showPlaybackFailure = { message -> showPlaybackFailure(message) },
        markStreamFailure = { streamUrl -> markStreamFailure(streamUrl) },
        incrementChannelErrorCount = { channelId ->
            playerChannelCoordinator.incrementChannelErrorCount(channelId)
        },
        logRepositoryFailure = { operation, result -> logRepositoryFailure(operation, result) },
        fallbackToPreviousChannel = { reason -> fallbackToPreviousChannel(reason) },
        hasLastChannel = { hasLastChannel() },
        onRecoveryExhausted = {
            // The error panel has the last word; the watchdog must not add its own notice later.
            zapBufferWatchdogJob?.cancel()
            finishWebhookPlayback(failed = true)
        },
        localizeMessage = { message -> message.resolve(appContext) },
        playIfForeground = { playIfForeground() },
        tryFallbackToAvcEpisodeVariant = { requestVersion, playbackUrl -> tryFallbackToAvcEpisodeVariant(requestVersion, playbackUrl) },
        handleEpisodeReplacementError = { error ->
            if (episodeSourceState.attempted && episodeSourceState.recoveryPending) {
                finishWebhookPlayback(failed = true)
                episodeSourceState.markFailed(episodeSourceState.token)
                playerEngine.stop()
                val type = classifyPlaybackError(error)
                setLastFailureReason(error.message)
                showPlayerNotice(resolvePlaybackErrorMessage(error).resolve(appContext), type, buildRecoveryActions(type))
                true
            } else false
        }
    )
    internal val prepareRequestVersion: Long
        get() = playbackSessionCoordinator.currentId
    internal var readySideEffectsRequestVersion: Long? = null
    internal val resumeChoiceGate = ResumeChoiceGate()
    internal var currentArtworkUrl: String?
        get() = playerPlaybackContextCoordinator.currentArtworkUrl
        set(value) {
            playerPlaybackContextCoordinator.currentArtworkUrl = value
        }
    internal var currentResolvedPlaybackUrl: String
        get() = playerPlaybackContextCoordinator.currentResolvedPlaybackUrl
        set(value) {
            playerPlaybackContextCoordinator.currentResolvedPlaybackUrl = value
            _externalPlaybackUrl.value = value.trim()
        }
    internal var currentResolvedStreamInfo: StreamInfo?
        get() = playerPlaybackContextCoordinator.currentResolvedStreamInfo
        set(value) {
            playerPlaybackContextCoordinator.currentResolvedStreamInfo = value
        }
    internal fun clearResolvedStream() {
        playerPlaybackContextCoordinator.clearResolvedStream()
        _externalPlaybackUrl.value = ""
    }
    internal var pendingCatchUpUrls: List<String>
        get() = playerPlaybackContextCoordinator.pendingCatchUpUrls
        set(value) {
            playerPlaybackContextCoordinator.pendingCatchUpUrls = value
        }
    internal var livePlaybackReadyForCurrentSession: Boolean = false

    /**
     * True once the live channel reached READY since the last zap or fresh channel open. Unlike
     * [livePlaybackReadyForCurrentSession] it survives the new sessions that alternate streams,
     * variant switches and Retry start, so recovery can tell "just zapped" from "played for a while".
     */
    internal var livePlaybackReadySinceLastZap: Boolean = false
    internal var terminalPlaybackCleanupStarted: Boolean = false
    internal var channelNumberingMode: ChannelNumberingMode = ChannelNumberingMode.GROUP
        set(value) {
            field = value
            rebuildChannelNumberIndex()
        }
    internal var playerControlsTimeoutMs: Long = 5_000L
    internal var liveOverlayTimeoutMs: Long = 6_000L
    internal var playerNoticeTimeoutMs: Long = 6_000L
    internal var diagnosticsTimeoutMs: Long = 15_000L
    private var preferredAudioDecoderMode: DecoderMode = DecoderMode.AUTO
    private var preferredVideoDecoderMode: DecoderMode = DecoderMode.AUTO
    private var preferredSurfaceMode: com.streamvault.domain.model.PlayerSurfaceMode =
        com.streamvault.domain.model.PlayerSurfaceMode.AUTO
    internal var timeshiftConfig: TimeshiftConfig = TimeshiftConfig()

    // Zapping state
    //
    // Invariant: `currentChannelIndex` is always -1 (no channel loaded) or a valid index
    // into `channelList`. Code that updates either field must maintain this relationship.
    // `channelList` is replaced asynchronously by the playlist flow collector; after
    // replacement, `currentChannelIndex` is recomputed in the same collector block,
    // so the invariant holds at rest. `changeChannel()` verifies the invariant at entry.
    /**
     * Ordered list of channels in the current category, set by the playlist [combine]
     * collector. Linked to [currentChannelIndex] ג€” see invariant comment above.
     */
    internal var channelList: List<com.streamvault.domain.model.Channel> = emptyList()
        set(value) {
            field = value
            rebuildChannelNumberIndex()
        }
    internal var channelNumberIndex: Map<Int, com.streamvault.domain.model.Channel> = emptyMap()
        private set

    private fun rebuildChannelNumberIndex() {
        channelNumberIndex = buildChannelNumberIndex(channelList, channelNumberingMode)
    }

    internal var currentChannelIndex = -1
    /** Last valid zapping index; CH+/CH- step from it when the playing channel left the list. */
    internal var channelAnchorIndex = -1
    /** Channel id the "channel not found" notice was last shown for (once per channel). */
    internal var channelNotFoundNoticeChannelId = -1L
    /** Collapses CH+/CH- key auto-repeat into a single zap. */
    internal val zapRepeatDebouncer = ZapRepeatDebouncer()
    /** The last watched live channel, kept by identity (id and provider), never by list index. */
    internal var previousChannel: com.streamvault.domain.model.Channel? = null
    internal var currentCategoryId: Long = -1
    internal var currentProviderId: Long
        get() = playerPlaybackContextCoordinator.currentProviderId
        set(value) {
            playerPlaybackContextCoordinator.currentProviderId = value
        }
    internal var currentCombinedProfileId: Long? = null
    internal var currentCombinedSourceFilterProviderId: Long? = null
    internal var currentContentId: Long
        get() = playerPlaybackContextCoordinator.currentContentId
        set(value) {
            playerPlaybackContextCoordinator.currentContentId = value
        }
    internal var currentContentType: ContentType
        get() = playerPlaybackContextCoordinator.currentContentType
        set(value) {
            playerPlaybackContextCoordinator.currentContentType = value
        }
    internal var currentTitle: String
        get() = playerPlaybackContextCoordinator.currentTitle
        set(value) {
            playerPlaybackContextCoordinator.currentTitle = value
        }
    internal var currentSeriesId: Long? = null
    internal var currentRemoteContentId: String? = null
    internal var currentRemoteSeriesId: String? = null
    private val currentPlaybackQualityScopeFlow = MutableStateFlow<ContentQualityScope?>(null)
    internal val shownQualityNoticeKeys = mutableSetOf<Any>()
    internal var shownQualityNoticeMessage: String? = null
    private val currentPlaybackQualityProviderIdFlow = MutableStateFlow<Long?>(null)
    internal val temporaryPlaybackQualityPreferenceFlow = MutableStateFlow<ScopedPlaybackQualityPreference?>(null)
    val temporaryPlaybackQualityPreference: StateFlow<ScopedPlaybackQualityPreference?> =
        temporaryPlaybackQualityPreferenceFlow.asStateFlow()
    internal val contentQualityScope: StateFlow<ContentQualityScope?> =
        currentPlaybackQualityScopeFlow.asStateFlow()
    val savedPlaybackQualityPreference: StateFlow<ScopedPlaybackQualityPreference?> =
        currentPlaybackQualityScopeFlow.flatMapLatest { scope ->
            if (scope == null) flowOf(null)
            else playerPreferencesCoordinator.getPlaybackQualityPreference(scope)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), null)
    val savedProviderPlaybackQualityPreference: StateFlow<ScopedPlaybackQualityPreference?> =
        currentPlaybackQualityProviderIdFlow.flatMapLatest { providerId ->
            providerId?.takeIf { it > 0L }
                ?.let(PlaybackQualityPreferenceScope::providerDefault)
                ?.let(playerPreferencesCoordinator::getPlaybackQualityPreference)
                ?: flowOf(null)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), null)
    /** Whether Settings hold any limit that this item could be freed from. */
    val hasGeneralQualityLimit: StateFlow<Boolean> =
        playerPreferencesCoordinator.playbackQualityPreferences.map { preferences ->
            listOf(preferences.profileLimit(), preferences.wifiLimit, preferences.ethernetLimit)
                .any { it != PlaybackQualityLimit.NONE }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), false)
    internal var currentSeasonNumber: Int? = null
    internal var currentEpisodeNumber: Int? = null
    internal var currentStableEpisodeId: Long? = null
    internal var activeVodTrackPreferences: VodTrackPreferences? = null
    internal val vodTrackPreferenceSaveMutex = Mutex()
    internal val playbackQualityPreferenceSaveMutex = Mutex()
    internal var isVirtualCategory: Boolean = false
    internal var currentCombinedProfileMembers: List<CombinedM3uProfileMember> = emptyList()
    internal var combinedCategoriesById: Map<Long, CombinedCategory> = emptyMap()
    private var lastObservedPlaybackState: PlaybackState = PlaybackState.IDLE

    internal var playlistJob: Job? = null
    /** Category the overlay is browsing; the zapping list ([channelList]) is left alone until a pick. */
    internal var overlayCategoryBrowse: PlayerOverlayCategoryBrowse? = null
    internal var overlayCategoryBrowseJob: Job? = null
    internal var recentChannelsJob: Job? = null
    internal var lastVisitedCategoryJob: Job? = null
    internal var controlsHideJob: Job? = null
    internal var controlsHeldForScrub = false
    internal var seekPreviewJob: Job? = null
    private var preloadWindowJob: Job? = null
    private var preloadWindowInFlightFingerprint: String? = null
    private var acceptedPreloadWindowFingerprint: String? = null
    private var lowBandwidthMonitorJob: Job? = null
    internal var progressTrackingJob: Job? = null
    internal var tokenRenewalJob: Job? = null
    internal var stopPlaybackTimerJob: Job? = null
    internal var idleStandbyTimerJob: Job? = null
    internal var zapOverlayJob: Job? = null
    internal var aspectRatioJob: Job? = null
    internal var zapBufferWatchdogJob: Job? = null
    internal var autoPlayCountdownJob: Job? = null
    internal var lastTriggeredCreditsChapterStartMs: Long? = null
    internal var creditsAutoPlayTriggeredForSession: Boolean = false
    /** Set when the last-seconds Up Next countdown (not a credits chapter) fired; cleared on seek-back. */
    internal var endOfEpisodeAutoPlayTriggered: Boolean = false
    internal val watchTimeTracker = PlaybackWatchTimeTracker()
    internal var zapAutoRevertEnabled: Boolean = true
    // Phone player settings. Only the phone gesture layer and frame read them; a television never does.
    internal val phoneRotateOnPlaybackStart = MutableStateFlow(false)
    internal val phonePlayerLevelGestures = MutableStateFlow(true)
    /** Setting: keep audio playing when the screen turns off or the app is left. */
    internal var continuePlaybackInBackground: Boolean = false
    /** True while playback deliberately continues in the background; drives the keep-alive service. */
    internal val backgroundPlaybackActive = MutableStateFlow(false)
    internal var backgroundPlaybackWatchJob: kotlinx.coroutines.Job? = null
    internal val phoneDoubleTapSeekMs = MutableStateFlow(SEEK_STEP_MS)
    internal var autoPlayNextEpisodeEnabled: Boolean = true
    internal var isAppInForeground: Boolean = true
    internal var isLiveUsageScreenActive: Boolean = false
    internal val liveUsageOwner = "primary:${java.util.UUID.randomUUID()}"
    internal var shouldResumeAfterForeground: Boolean = false
    /** A timer stopped playback while the app was hidden: what is still loading must not resume it. */
    internal var timerStoppedHiddenPlayback: Boolean = false
    /** A notice about lost rewind that nobody could see yet, with the playback session it is about. */
    internal var pendingRewindLostNotice: Pair<Long, String>? = null
    /** Next-episode autoplay that came due (or was counting down) while the app was hidden. */
    internal var deferredAutoPlay: DeferredAutoPlay? = null
    /** The completion just saved for the current item, so switching items doesn't save it back as in progress. */
    internal var persistedCompletion: PersistedCompletion? = null
    internal var seekPreviewRequestVersion: Long = 0L
    internal var lastMuteToggleAtMs: Long = 0L
    internal var stopPlaybackTimerEndsAtMs: Long = 0L
    internal var idleStandbyTimerEndsAtMs: Long = 0L
    private var defaultStopPlaybackTimerMinutes: Int = 0
    private var defaultIdleStandbyTimerMinutes: Int = 0
    internal var playbackTimerDefaultsApplied = false
    internal var sleepTimerExitEmitted = false
    internal var activeStalkerPlaybackProviderId: Long? = null
    internal val _liveTranslationAvailable = MutableStateFlow(false)
    val liveTranslationAvailable: StateFlow<Boolean> = _liveTranslationAvailable.asStateFlow()
    internal val _liveTranslationActive = MutableStateFlow(false)
    val liveTranslationActive: StateFlow<Boolean> = _liveTranslationActive.asStateFlow()
    internal val _liveTranslationDetectedLanguage = MutableStateFlow<String?>(null)
    val liveTranslationDetectedLanguage: StateFlow<String?> = _liveTranslationDetectedLanguage.asStateFlow()
    internal var castPlaybackReportMode: CastPlaybackReportMode = CastPlaybackReportMode.NONE
    /** True once a cast started from this player loaded on the receiver, until the session ends. */
    internal var castingFromThisPlayer: Boolean
        get() = castingFromThisPlayerFlow.value
        set(value) {
            castingFromThisPlayerFlow.value = value
        }
    private val castingFromThisPlayerFlow = MutableStateFlow(false)
    /** The viewer opened this title on this device while the TV goes on with another cast. */
    internal val playsBesideCast = MutableStateFlow(false)
    /** What the controls show: a player beside the cast has this device's controls and a Cast button. */
    val castControlsState: StateFlow<CastConnectionState> = combine(
        playerCastCoordinator.connectionState,
        playsBesideCast,
        castingFromThisPlayerFlow
    ) { state, beside, casting -> castControlsConnectionState(state, beside, casting) }.stateIn(viewModelScope, SharingStarted.Eagerly, playerCastCoordinator.connectionState.value)
    /** A title opened while the TV plays something else, held until the viewer says where it goes. */
    internal var castOpenGate: CastOpenGate? = null
    internal val castOpenPromptFlow = MutableStateFlow<CastOpenPrompt?>(null)
    internal val castOpenPrompt: StateFlow<CastOpenPrompt?> = castOpenPromptFlow.asStateFlow()
    /** The next prepare leaves the item on the TV and only takes its controls. */
    internal var takeOverNextPrepare: (() -> Unit)? = null
    internal var takenOverCast: TakenOverCast? = null
    /** Non-null while this player casts: the controls show and drive the receiver, not the phone. */
    val castPlayback: StateFlow<com.streamvault.feature.playback.cast.CastRemotePlayback?> =
        combine(castingFromThisPlayerFlow, playerCastCoordinator.remotePlayback) { casting, remote ->
            remote.takeIf { casting }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private var downloadPlaybackSlotActive = false
    private var currentPlaybackUsesDownloadSlot = false
    private var externalProviderPlaybackHold = false

    val castConnectionState: StateFlow<CastConnectionState> = playerCastCoordinator.connectionState

    private fun <T> activeEngineState(
        initialValue: T,
        selector: (PlayerEngine) -> StateFlow<T>
    ): StateFlow<T> = activePlayerEngineFlow
        .flatMapLatest(selector)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialValue)

    private fun <T> activeEngineFlowState(
        initialValue: T,
        selector: (PlayerEngine) -> Flow<T>
    ): StateFlow<T> = activePlayerEngineFlow
        .flatMapLatest(selector)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialValue)

    internal fun logRepositoryFailure(operation: String, result: com.streamvault.domain.model.Result<Unit>) {
        if (result is com.streamvault.domain.model.Result.Error) {
            android.util.Log.w("PlayerVM", "$operation failed: ${result.message}", result.exception)
        }
    }

    private fun applyTimeshiftState(state: LiveTimeshiftState) {
        val backendLabel = when (state.backend) {
            LiveTimeshiftBackend.DISK -> "Disk"
            LiveTimeshiftBackend.MEMORY -> "Memory"
            LiveTimeshiftBackend.NONE -> ""
        }
        val visibleForLiveUi = timeshiftConfig.enabled &&
            state.status != LiveTimeshiftStatus.DISABLED &&
            state.status != LiveTimeshiftStatus.UNSUPPORTED &&
            state.status != LiveTimeshiftStatus.FAILED
        // The rewind controls go away with the buffer, so only a notice can say why.
        if (isRewindLostBehindLive(_timeshiftUiState.value.engineState, state)) {
            val message = state.message.orEmpty()
            if (isAppInForeground) {
                showPlayerNotice(message = message)
            } else {
                pendingRewindLostNotice = prepareRequestVersion to message
            }
        }
        _timeshiftUiState.value = PlayerTimeshiftUiState(
            available = visibleForLiveUi,
            enabledForSession = timeshiftConfig.enabled,
            backendLabel = backendLabel,
            bufferedBehindLiveMs = state.currentOffsetFromLiveMs,
            bufferDepthMs = state.bufferedDurationMs.takeIf { it > 0L } ?: timeshiftConfig.depthMs,
            canSeekToLive = state.canSeekToLive,
            statusMessage = state.message.orEmpty(),
            engineState = state
        )
    }

    private fun maybeStartLiveTimeshift(streamInfoOverride: StreamInfo? = null) {
        playerTimeshiftCoordinator.startOrStop(
            request = PlayerTimeshiftCoordinator.Request(
                contentType = currentContentType,
                enabled = timeshiftConfig.enabled,
                streamClassLabel = currentStreamClassLabel,
                config = timeshiftConfig,
                streamInfoOverride = streamInfoOverride,
                currentResolvedStreamInfo = currentResolvedStreamInfo,
                currentResolvedPlaybackUrl = currentResolvedPlaybackUrl,
                currentStreamUrl = currentStreamUrl,
                playbackTitle = playbackTitleFlow.value,
                currentTitle = currentTitle,
                channelKey = currentChannel.value?.id?.toString()
                    ?: currentContentId.takeIf { it > 0L }?.toString()
            ),
            onUnavailable = {
                _timeshiftUiState.update {
                    it.copy(
                        available = false,
                        enabledForSession = timeshiftConfig.enabled,
                        statusMessage = appContext.getString(R.string.player_timeshift_unavailable)
                    )
                }
            },
            onPreparing = {
                _timeshiftUiState.update {
                    it.copy(
                        available = true,
                        enabledForSession = true,
                        statusMessage = appContext.getString(R.string.player_timeshift_preparing),
                        bufferDepthMs = timeshiftConfig.depthMs
                    )
                }
            }
        )
    }

    private val stremioEventDispatcher =
        StremioPlaybackEventDispatcher(stremioAddonRepository, playbackHistoryCoordinator::isIncognito)
    init {
        // Captured lazily when the activity saves its state, so the position is the current one.
        savedStateHandle.setSavedStateProvider(PLAYER_PROCESS_RESTORE_KEY) {
            val gate = restoredChannelGate
            processRestoreState(
                snapshot = if (gate == null) buildProcessRestoreSnapshot()?.toBundle() else gate.snapshot?.toBundle(),
                unlockPending = gate != null
            )
        }
        viewModelScope.launch {
            activePlayerEngineFlow.flatMapLatest { engine ->
                kotlinx.coroutines.flow.combine(engine.isPlaying, engine.playbackState) { playing, state -> playing to state }
            }.collect { (playing, state) ->
                playerDownloadPlaybackGate.onPlayerState(playing, state, isLocalMediaUrl(currentStreamUrl))
            }
        }
        observeCastPlaybackEvents()
        observeCastConnectionForLocalPlayback()
        viewModelScope.launch {
            // A preview adopted as the player is another engine, so each active one is told.
            activePlayerEngineFlow.collect { engine ->
                engine.setStreamLinkRefresher { failed -> refreshStreamLink(failed) }
            }
        }
        viewModelScope.launch {
            dropUnlocksOnRelock(
                parentalControlManager.clearGeneration,
                parentalSessionUnlockedChannelIds,
                parentalSessionUnlockedCategoryIds
            )
        }
        viewModelScope.launch {
            while (true) {
                stremioEventDispatcher.update(
                    currentStremioPlaybackReference.takeUnless { isResumeChoiceOpen },
                    playerEngine.currentPosition.value,
                    playerEngine.duration.value, playerEngine.isPlaying.value,
                    playerEngine.playbackState.value == PlaybackState.READY,
                    playerEngine.playbackState.value in setOf(PlaybackState.ENDED, PlaybackState.ERROR),
                    SystemClock.elapsedRealtime(), playerEngine.playbackSpeed.value
                )
                reportTraktPlayback()
                reportWebhookPlayback()
                reportLiveUsage()
                delay(500)
            }
        }
        viewModelScope.launch {
            currentChannelFlow.collect {
                refreshCurrentPlaybackQualityPreferenceScope()
                reportLiveUsage()
            }
        }
        viewModelScope.launch {
            _currentSeries.collect { refreshCurrentPlaybackQualityPreferenceScope() }
        }
        viewModelScope.launch {
            combine(
                currentPlaybackQualityProviderIdFlow,
                currentPlaybackQualityScopeFlow
            ) { providerId, contentScope -> providerId to contentScope }
                .flatMapLatest { (providerId, contentScope) ->
                    val providerPreference = providerId
                        ?.takeIf { it > 0L }
                        ?.let(PlaybackQualityPreferenceScope::providerDefault)
                        ?.let(playerPreferencesCoordinator::getPlaybackQualityPreference)
                        ?: flowOf(null)
                    val contentPreference = contentScope
                        ?.takeIf { it.scope.providerId == providerId }
                        ?.let(playerPreferencesCoordinator::getPlaybackQualityPreference)
                        ?: flowOf(null)
                    combine(providerPreference, contentPreference) { provider, content ->
                        provider to content
                    }.combine(temporaryPlaybackQualityPreferenceFlow) { (provider, content), temporary ->
                        Triple(provider, content, temporary)
                    }
                }
                // Until the first limits are read there is nothing to say; a preview being adopted has its own.
                .dropWhile { (provider, content, temporary) ->
                    provider == null && content == null && temporary == null
                }
                .combine(activePlayerEngineFlow) { preferences, engine -> engine to preferences }
                .collect { (engine, preferences) ->
                    engine.setScopedPlaybackQualityPreferences(
                        providerDefault = preferences.first,
                        contentPreference = preferences.second,
                        temporarySelection = preferences.third
                    )
                }
        }
        viewModelScope.launch {
            // Tracks and limits arrive separately while a stream starts; wait until they settle.
            activePlayerEngineFlow.flatMapLatest { it.playbackQualityNotice }
                .debounce(QUALITY_NOTICE_SETTLE_MS)
                .collect(::onPlaybackQualityNotice)
        }
        viewModelScope.launch {
            openSubtitlesAccountManager.account.collect { account ->
                externalSubtitleSearchStateFlow.update { it.copy(account = account) }
            }
        }
        viewModelScope.launch {
            activePlayerEngineFlow.flatMapLatest { it.error }.collect { error ->
                if (error != null) {
                    handlePlaybackError(error)
                }
            }
        }
        viewModelScope.launch {
            activePlayerEngineFlow.flatMapLatest { it.isPlaying }.collect { playing ->
                watchTimeTracker.onPlayingChanged(playing)
                reportLiveUsage()
                reportWebhookPlayback()
            }
        }
        viewModelScope.launch {
            activePlayerEngineFlow.flatMapLatest { it.playbackState }.collect { state ->
                reportLiveUsage()
                _playerDiagnostics.update { it.copy(playbackStateLabel = state.name.replace('_', ' ')) }
                clearPlaybackFailureOnRestart(state)
                if (state == PlaybackState.ENDED && lastObservedPlaybackState != PlaybackState.ENDED) {
                    reportTraktPlayback(state)
                    reportWebhookPlayback(state)
                    handlePlaybackEnded()
                }
                lastObservedPlaybackState = state
                if (state == PlaybackState.READY && readySideEffectsRequestVersion == prepareRequestVersion) {
                    zapBufferWatchdogJob?.cancel()
                    dismissRecoveredNoticeIfPresent()
                    retryPosition = null
                    if (currentContentType == ContentType.LIVE && !isCatchUpPlayback()) {
                        livePlaybackReadyForCurrentSession = true
                        livePlaybackReadySinceLastZap = true
                        reportLiveUsage()
                        recordActiveLivePlayback()
                        saveVariantThatPlayed()
                        currentChannelFlow.value?.sanitizedForPlayer()?.let { channel ->
                            if (channel.errorCount > 0) {
                                logRepositoryFailure(
                                    operation = "Reset channel error count",
                                    result = playerChannelCoordinator.resetChannelErrorCount(channel.id)
                                )
                            }
                        }
                    } else {
                        if (currentContentType != ContentType.LIVE) {
                            recordMovieVariantSuccessObservation()
                        }
                        refreshPreloadWindow(prepareRequestVersion)
                    }
                }
            }
        }
        viewModelScope.launch {
            combine(
                activePlayerEngineFlow.flatMapLatest { engine ->
                    combine(engine.currentPosition, engine.duration, engine.chapters) { positionMs, durationMs, chapters ->
                        Triple(positionMs, durationMs, chapters)
                    }
                },
                nextEpisode,
                playerPreferencesCoordinator.autoPlayNextEpisode
            ) { positionAndChapters, nextEpisode, autoPlayEnabled ->
                PlayerChapterObservation(
                    positionMs = positionAndChapters.first,
                    durationMs = positionAndChapters.second,
                    chapters = positionAndChapters.third,
                    nextEpisode = nextEpisode,
                    autoPlayEnabled = autoPlayEnabled
                )
            }.collect { observation ->
                if (currentContentType == ContentType.SERIES_EPISODE && playerEngine.playbackState.value == PlaybackState.READY) {
                    episodeSourceState.confirmResume(episodeSourceState.token, observation.positionMs)
                }
                _skipChapter.value = if (
                    readySideEffectsRequestVersion == prepareRequestVersion &&
                    currentContentType.isSkippableChapterContent()
                ) {
                    findSkippableChapterAction(
                        chapters = observation.chapters,
                        positionMs = observation.positionMs
                    )?.let { action ->
                        SkipChapterUiState(
                            type = action.type,
                            targetPositionMs = action.targetPositionMs
                        )
                    }
                } else {
                    null
                }
                handleCreditsChapterObservation(observation)
            }
        }
        viewModelScope.launch {
            activePlayerEngineFlow.flatMapLatest { it.retryStatus }.collect { status ->
                status ?: return@collect
                showRetryNotice(status)
            }
        }
        viewModelScope.launch {
            activePlayerEngineFlow.flatMapLatest { it.audioFocusDenied }.collect {
                showPlayerNotice(
                    message = appContext.getString(R.string.player_audio_focus_waiting),
                    durationMs = 8_000L
                )
            }
        }
        viewModelScope.launch {
            activePlayerEngineFlow.flatMapLatest { it.externalSubtitleFailures }.collect {
                showPlayerNotice(appContext.getString(R.string.player_subtitle_load_failed))
            }
        }
        viewModelScope.launch {
            playerRecordingCoordinator.connectionConflicts.collect { conflict ->
                onScheduledRecordingConflict(conflict)
            }
        }
        viewModelScope.launch {
            playerRecordingCoordinator.observeRecordingItems().collect { items ->
                handleRecordingStateChanges(previousItems = _recordingItems.value, newItems = items)
                _recordingItems.value = items
                refreshCurrentChannelRecording(items)
            }
        }
        viewModelScope.launch {
            combine(
                playerPreferencesCoordinator.playerSubtitleTextScale,
                playerPreferencesCoordinator.playerSubtitleTextColor,
                playerPreferencesCoordinator.playerSubtitleBackgroundColor
            ) { textScale, textColor, backgroundColor ->
                PlayerSubtitleStyle(
                    textScale = textScale,
                    foregroundColorArgb = textColor,
                    backgroundColorArgb = backgroundColor,
                    useEmbeddedStyles = false
                )
            }.combine(activePlayerEngineFlow) { style, engine -> engine to style }
                .collect { (engine, style) -> engine.setSubtitleStyle(style) }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.playerLiveTranslationEnabled.collect {
                refreshLiveTranslationAvailability()
            }
        }
        viewModelScope.launch {
            combine(
                playerPreferencesCoordinator.playerControlsTimeoutSeconds,
                playerPreferencesCoordinator.playerLiveOverlayTimeoutSeconds,
                playerPreferencesCoordinator.playerNoticeTimeoutSeconds,
                playerPreferencesCoordinator.playerDiagnosticsTimeoutSeconds
            ) { controlsSeconds, liveOverlaySeconds, noticeSeconds, diagnosticsSeconds ->
                PlayerUiTimeouts(
                    controlsMs = controlsSeconds * 1000L,
                    liveOverlayMs = liveOverlaySeconds * 1000L,
                    noticeMs = noticeSeconds * 1000L,
                    diagnosticsMs = diagnosticsSeconds * 1000L
                )
            }.collect { timeouts ->
                playerControlsTimeoutMs = timeouts.controlsMs
                liveOverlayTimeoutMs = timeouts.liveOverlayMs
                playerNoticeTimeoutMs = timeouts.noticeMs
                diagnosticsTimeoutMs = timeouts.diagnosticsMs
            }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.zapAutoRevert.collect { zapAutoRevertEnabled = it }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.phoneRotateOnPlaybackStart.collect { phoneRotateOnPlaybackStart.value = it }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.continuePlaybackInBackground.collect { continuePlaybackInBackground = it }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.phonePlayerLevelGestures.collect { phonePlayerLevelGestures.value = it }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.phoneDoubleTapSeekSeconds.collect { phoneDoubleTapSeekMs.value = it * 1_000L }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.autoPlayNextEpisode.collect { autoPlayNextEpisodeEnabled = it }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.parentalControlLevel.collect { parentalControlLevelFlow.value = it }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.defaultStopPlaybackTimerMinutes.collect {
                defaultStopPlaybackTimerMinutes = sanitizePlaybackTimerMinutes(it, PLAYBACK_TIMER_PRESETS_MINUTES)
            }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.defaultIdleStandbyTimerMinutes.collect {
                defaultIdleStandbyTimerMinutes = sanitizePlaybackTimerMinutes(it, PLAYBACK_TIMER_PRESETS_MINUTES)
            }
        }
        viewModelScope.launch {
            // While casting, media keys belong to the Cast session; this one would play on the phone.
            combine(playerPreferencesCoordinator.playerMediaSessionEnabled, castingFromThisPlayerFlow) { enabled, casting ->
                enabled && !casting
            }
                .combine(activePlayerEngineFlow) { enabled, engine -> engine to enabled }
                .collect { (engine, enabled) -> engine.setMediaSessionEnabled(enabled) }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.playerFastRetryOnTransientFailures
                .combine(activePlayerEngineFlow) { enabled, engine -> engine to enabled }
                .collect { (engine, enabled) -> engine.setFastRetryOnTransientFailures(enabled) }
        }
        viewModelScope.launch {
            // The offset collector below follows the engine's switch, so this also applies the offsets.
            playerPreferencesCoordinator.playerAudioVideoSyncEnabled
                .combine(activePlayerEngineFlow) { enabled, engine -> engine to enabled }
                .collect { (engine, enabled) -> engine.setAudioVideoSyncEnabled(enabled) }
        }
        viewModelScope.launch {
            currentChannelFlow
                .map { it?.id }
                .distinctUntilChanged()
                .collect { audioVideoOffsetPreviewMs.value = null }
        }
        viewModelScope.launch {
            val channelOffsetFlow = currentChannelFlow
                .map { it?.id?.takeIf { channelId -> channelId > 0L } }
                .distinctUntilChanged()
                .flatMapLatest { channelId ->
                    if (channelId == null) {
                        flowOf(null)
                    } else {
                        playerPreferencesCoordinator.observeAudioVideoOffsetForChannel(channelId)
                    }
                }

            combine(
                playerPreferencesCoordinator.playerAudioVideoOffsetMs,
                channelOffsetFlow,
                audioVideoOffsetPreviewMs,
                activePlayerEngineFlow.flatMapLatest { it.audioVideoSyncEnabled },
                activePlayerEngineFlow
            ) { globalOffset, channelOffset, previewOffset, enabled, engine ->
                val effectiveOffset = (previewOffset ?: channelOffset ?: globalOffset)
                    .coerceIn(AUDIO_VIDEO_OFFSET_MIN_MS, AUDIO_VIDEO_OFFSET_MAX_MS)
                AudioVideoOffsetSnapshot(
                    globalOffsetMs = globalOffset,
                    channelOverrideMs = channelOffset,
                    previewOffsetMs = previewOffset,
                    effectiveOffsetMs = effectiveOffset,
                    engine = engine,
                    enabled = enabled
                )
            }.collect { snapshot ->
                _audioVideoOffsetUiState.value = PlayerAudioVideoOffsetUiState(
                    globalOffsetMs = snapshot.globalOffsetMs,
                    channelOverrideMs = snapshot.channelOverrideMs,
                    previewOffsetMs = snapshot.previewOffsetMs,
                    effectiveOffsetMs = snapshot.effectiveOffsetMs
                )
                snapshot.engine.setAudioVideoOffsetMs(snapshot.effectiveOffsetMs)
                _playerDiagnostics.update {
                    it.copy(audioVideoOffsetMs = snapshot.effectiveOffsetMs)
                }
            }
        }
        viewModelScope.launch {
            combine(
                playerPreferencesCoordinator.playerTimeshiftEnabled,
                playerPreferencesCoordinator.playerTimeshiftDepthMinutes,
                playerPreferencesCoordinator.playerTimeshiftBackend
            ) { enabled, depthMinutes, backendPreference ->
                TimeshiftConfig(
                    enabled = enabled,
                    depthMinutes = depthMinutes,
                    backendPreference = backendPreference
                )
            }.collect { config ->
                timeshiftConfig = config
                _timeshiftUiState.update { current ->
                    current.copy(
                        enabledForSession = config.enabled,
                        bufferDepthMs = config.depthMs
                    )
                }
                maybeStartLiveTimeshift()
            }
        }
        viewModelScope.launch {
            activePlayerEngineFlow.flatMapLatest { it.timeshiftState }.collect(::applyTimeshiftState)
        }
        viewModelScope.launch {
            combine(
                combine(
                    playerPreferencesCoordinator.playerExternalPlaybackMode,
                    playerPreferencesCoordinator.appTimeFormat
                ) { externalPlaybackMode, timeFormat -> externalPlaybackMode to timeFormat },
                playerPreferencesCoordinator.playerLiveClockEnabled,
                playerPreferencesCoordinator.playerLiveClockPosition,
                playerPreferencesCoordinator.playerLiveClockSize,
                playerPreferencesCoordinator.playerLiveClockFont
            ) { (externalPlaybackMode, timeFormat), liveClockEnabled, liveClockPosition, liveClockSize, liveClockFont ->
                PlayerPreferencesUiState(
                    externalPlaybackMode = externalPlaybackMode,
                    timeFormat = timeFormat,
                    liveClockEnabled = liveClockEnabled,
                    liveClockPosition = liveClockPosition,
                    liveClockSize = liveClockSize,
                    liveClockFont = liveClockFont
                )
            }
                .combine(
                    combine(
                        playerPreferencesCoordinator.playerMovieClockEnabled,
                        playerPreferencesCoordinator.playerSeriesClockEnabled
                    ) { movieClockEnabled, seriesClockEnabled -> movieClockEnabled to seriesClockEnabled }
                ) { state, (movieClockEnabled, seriesClockEnabled) ->
                    state.copy(movieClockEnabled = movieClockEnabled, seriesClockEnabled = seriesClockEnabled)
                }
                .combine(playerPreferencesCoordinator.playerBackButtonVisibility) { state, backButtonVisibility ->
                    state.copy(backButtonVisibility = backButtonVisibility)
                }
                .combine(playerPreferencesCoordinator.playerConfirmClosePlayback) { state, confirmClosePlayback ->
                    state.copy(confirmClosePlayback = confirmClosePlayback)
                }
                .combine(playerPreferencesCoordinator.liveRemoteLayout) { state, liveRemoteLayout ->
                    state.copy(liveRemoteLayout = liveRemoteLayout)
                }
                .collect { state ->
                _playerPreferencesUiState.value = state
            }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.playerAudioDecoderMode
                .combine(playerPreferencesCoordinator.playerVideoDecoderMode) { audioMode, videoMode ->
                    audioMode to videoMode
                }
                .combine(activePlayerEngineFlow) { modes, engine -> engine to modes }
                .collect { (engine, modes) ->
                    val (audioMode, videoMode) = modes
                    preferredAudioDecoderMode = audioMode
                    preferredVideoDecoderMode = videoMode
                    if (!playerRecoveryCoordinator.softwareDecoderOverrideActive) {
                        engine.setDecoderModes(audioMode = audioMode, videoMode = videoMode)
                        if (engine === playerEngine) {
                            updateDecoderModes(audioMode = audioMode, videoMode = videoMode)
                        }
                    }
                }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.playerPlaybackBufferMode
                .combine(activePlayerEngineFlow) { mode, engine -> engine to mode }
                .collect { (engine, mode) ->
                    engine.setPlaybackBufferMode(mode)
                }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.playbackQualityPreferences
                .combine(activePlayerEngineFlow) { preferences, engine -> engine to preferences }
                .collect { (engine, preferences) ->
                    engine.setPlaybackQualityPreferences(preferences)
                }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.playerAudioOutputPreference
                .combine(activePlayerEngineFlow) { preference, engine -> engine to preference }
                .collect { (engine, preference) ->
                    engine.setAudioOutputPreference(preference)
                }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.playerForceStereoAudio
                .combine(activePlayerEngineFlow) { enabled, engine -> engine to enabled }
                .collect { (engine, enabled) ->
                    engine.setForceStereoAudio(enabled)
                }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.playerCompatibilityMemoryEnabled
                .combine(activePlayerEngineFlow) { enabled, engine -> engine to enabled }
                .collect { (engine, enabled) ->
                    engine.setCompatibilityMemoryEnabled(enabled)
                }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.playerSurfaceMode
                .combine(activePlayerEngineFlow) { mode, engine -> engine to mode }
                .collect { (engine, mode) ->
                    preferredSurfaceMode = mode
                    engine.setSurfaceMode(mode)
                }
        }
        viewModelScope.launch {
            playerPreferencesCoordinator.playerVodHttpProtocolMode
                .combine(activePlayerEngineFlow) { mode, engine -> engine to mode }
                .collect { (engine, mode) ->
                    engine.setVodHttpProtocolMode(mode)
                }
        }
        viewModelScope.launch {
            var lowBandwidthSinceMs: Long? = null
            var noticeShown = false
            activePlayerEngineFlow.flatMapLatest { it.playerStats }.collect { stats ->
                _playerDiagnostics.update {
                    it.copy(
                        activeDecoderName = stats.videoDecoderName,
                        activeAudioDecoderName = stats.audioDecoderName,
                        ffmpegAvailable = stats.ffmpegAvailable,
                        ffmpegVersion = stats.ffmpegVersion,
                        audioOutputPath = stats.audioOutputPath,
                        compatibilityDecisionSource = stats.compatibilityDecisionSource,
                        activeDecoderPolicy = stats.activeDecoderPolicy,
                        renderSurfaceType = stats.renderSurfaceType,
                        videoStallCount = stats.videoStallCount,
                        lastVideoFrameAgoMs = stats.lastVideoFrameAgoMs,
                        qualityPolicySources = stats.qualityPolicySources +
                            if (stats.decoderPressureHeight != null || stats.decoderPressureBitrateBps != null) {
                                setOf(com.streamvault.domain.settings.PlaybackQualityConstraintSource.DECODER_PRESSURE)
                            } else {
                                emptySet()
                            }
                    )
                }
                if (!playerEngine.isPlaying.value || currentContentType != ContentType.LIVE) {
                    lowBandwidthSinceMs = null
                    noticeShown = false
                    return@collect
                }
                val bps = stats.bandwidthEstimate
                if (bps in 1 until LOW_BANDWIDTH_THRESHOLD_BPS) {
                    if (lowBandwidthSinceMs == null) lowBandwidthSinceMs = SystemClock.elapsedRealtime()
                } else {
                    lowBandwidthSinceMs = null
                    noticeShown = false
                }
                val lowSince = lowBandwidthSinceMs
                if (lowSince != null && isLowBandwidthSustained(lowSince, SystemClock.elapsedRealtime()) && !noticeShown) {
                    noticeShown = true
                    showPlayerNotice(
                        message = appContext.getString(R.string.player_network_speed_low),
                        recoveryType = PlayerRecoveryType.NETWORK,
                        durationMs = 10_000L
                    )
                }
            }
        }
    }

    internal fun refreshCurrentPlaybackQualityPreferenceScope() {
        val liveChannel = if (currentContentType == ContentType.LIVE) {
            currentChannelFlow.value?.takeIf { channel ->
                channel.providerId > 0L &&
                    (channel.id == currentContentId || channel.selectedVariantId == currentContentId)
            } ?: channelList.firstOrNull { channel ->
                channel.providerId > 0L && channel.id == currentContentId
            }
        } else {
            null
        }
        val series = _currentSeries.value
        val providerId = liveChannel?.providerId?.takeIf { it > 0L } ?: currentProviderId
        val seriesRemoteId = currentRemoteSeriesId
            ?: series?.providerSeriesId?.trim()?.takeIf(String::isNotBlank)
            ?: series?.seriesId?.takeIf { it > 0L }?.toString()
        val scope = buildContentQualityScope(
            providerId = providerId,
            contentType = currentContentType,
            remoteContentId = currentRemoteContentId,
            remoteSeriesId = seriesRemoteId,
            liveLogicalGroupId = liveChannel?.logicalGroupId,
            liveRemoteStreamId = liveChannel?.currentVariant?.streamId?.takeIf { it > 0L }
                ?: liveChannel?.streamId
        )
        currentPlaybackQualityProviderIdFlow.value = providerId.takeIf { it > 0L }
        currentPlaybackQualityScopeFlow.value = scope
    }

    private fun handlePlaybackError(error: PlayerError) {
        val requestVersion = prepareRequestVersion
        val playbackUrl = resolvePlaybackIdentityUrl(
            currentResolvedPlaybackUrl = currentResolvedPlaybackUrl,
            currentStreamUrl = currentStreamUrl
        )
        playerRecoveryExecutionCoordinator.handlePlaybackError(
            request = PlayerRecoveryRequest(
                error = error,
                requestVersion = requestVersion,
                playbackUrl = playbackUrl,
                contentType = currentContentType,
                currentStreamUrl = currentStreamUrl,
                resolvedStreamInfo = currentResolvedStreamInfo,
                channel = currentChannelFlow.value?.sanitizedForPlayer(),
                isCatchUp = isCatchUpPlayback(),
                currentProgramHasArchive = currentProgram.value?.hasArchive == true,
                livePlaybackReady = livePlaybackReadySinceLastZap,
                requestedAudioDecoderMode = preferredAudioDecoderMode,
                requestedVideoDecoderMode = preferredVideoDecoderMode
            ),
            sessionScope = playbackSessionScope(requestVersion),
            port = playerRecoveryExecutionPort
        )
    }

    internal fun refreshCurrentChannelRecording(items: List<RecordingItem> = _recordingItems.value) {
        val channelId = currentChannelFlow.value?.id ?: -1L
        currentChannelFlowRecording.value = selectChannelRecording(items, currentProviderId, channelId)
    }

    private fun handleRecordingStateChanges(
        previousItems: List<RecordingItem>,
        newItems: List<RecordingItem>
    ) {
        val previousStatuses = previousItems.associateBy(RecordingItem::id)
        val failedNow = newItems.firstOrNull { item ->
            previousStatuses[item.id]?.status == RecordingStatus.RECORDING &&
                item.status == RecordingStatus.FAILED &&
                notifiedRecordingFailureIds.add(item.id)
        }

        notifiedRecordingFailureIds.retainAll(
            newItems.asSequence()
                .filter { it.status == RecordingStatus.FAILED }
                .map { it.id }
                .toSet()
        )

        failedNow?.let { item ->
            val title = item.programTitle?.takeIf { it.isNotBlank() } ?: item.channelName
            val detail = when (item.failureReason?.takeIf { it.isNotBlank() }) {
                RecordingFailureReasonCodes.LIVE_CAPTURE_OUTPUT_TOO_SLOW ->
                    appContext.getString(R.string.player_recording_failure_output_too_slow)
                RecordingFailureReasonCodes.SEPARATE_AUDIO ->
                    appContext.getString(R.string.player_recording_failure_separate_audio)
                RecordingFailureReasonCodes.FOREGROUND_SERVICE_TIME_LIMIT ->
                    appContext.getString(R.string.player_recording_failure_time_limit)
                null -> appContext.getString(R.string.player_recording_failure_provider_stopped)
                else -> item.failureReason.orEmpty()
            }
            showPlayerNotice(
                message = appContext.getString(R.string.player_recording_failed_for, title, detail),
                durationMs = maxOf(playerNoticeTimeoutMs, 8_000L)
            )
        }
    }

    val playerError: StateFlow<PlayerError?> by lazy(LazyThreadSafetyMode.NONE) {
        activeEngineFlowState(initialValue = null) { it.error }
    }

    val videoFormat: StateFlow<VideoFormat> = activeEngineState(VideoFormat(0, 0)) { it.videoFormat }

    val playerStats: StateFlow<com.streamvault.player.PlayerStats> =
        activeEngineState(com.streamvault.player.PlayerStats()) { it.playerStats }
    val availableAudioTracks: StateFlow<List<com.streamvault.player.PlayerTrack>> by lazy(LazyThreadSafetyMode.NONE) {
        // A converted cast has its own tracks: the phone's player is stopped.
        combine(
            activeEngineState(emptyList()) { it.availableAudioTracks },
            playerCastCoordinator.audioTracks,
            castingFromThisPlayerFlow
        ) { phone, cast, casting -> if (casting && cast.isNotEmpty()) castAudioMenu(cast) else phone }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }
    val availableSubtitleTracks: StateFlow<List<com.streamvault.player.PlayerTrack>> by lazy(LazyThreadSafetyMode.NONE) {
        activeEngineState(emptyList()) { it.availableSubtitleTracks }
    }
    val availableVideoQualities: StateFlow<List<com.streamvault.player.PlayerTrack>> by lazy(LazyThreadSafetyMode.NONE) {
        activeEngineState(emptyList()) { it.availableVideoTracks }
    }
    val isMuted: StateFlow<Boolean> = activeEngineState(false) { it.isMuted }
    val mediaTitle: StateFlow<String?> = activeEngineState<String?>(null) { it.mediaTitle }
    val playbackSpeed: StateFlow<Float> = activeEngineState(1f) { it.playbackSpeed }
    val audioVideoSyncEnabled: StateFlow<Boolean> = activeEngineState(false) { it.audioVideoSyncEnabled }
    val subtitleOffsetMs: StateFlow<Int> = activeEngineState(0) { it.subtitleOffsetMs }
    internal val subtitleTextScale = playerPreferencesCoordinator.playerSubtitleTextScale
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1f)
    internal val subtitleBackgroundColor = playerPreferencesCoordinator.playerSubtitleBackgroundColor
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0x80000000.toInt())

    val refreshRateMatchingEnabled: StateFlow<Boolean> by lazy(LazyThreadSafetyMode.NONE) {
        playerPreferencesCoordinator.playerRefreshRateMatchingEnabled
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    }

    val preventStandbyDuringPlayback: StateFlow<Boolean> by lazy(LazyThreadSafetyMode.NONE) {
        playerPreferencesCoordinator.preventStandbyDuringPlayback
            .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5000), true)
    }

    fun consumePlaybackCompleted() {
        _playbackCompleted.value = false
    }

    /** Undoes a per-stream software decoder fallback; must run before [beginPlaybackSession]. */
    internal fun restorePreferredDecoderModesAfterSoftwareFallback() {
        val restored = restorePreferredDecoderModesAfterSoftwareFallback(
            softwareFallbackActive = playerRecoveryCoordinator.softwareDecoderOverrideActive,
            preferredAudioMode = preferredAudioDecoderMode,
            preferredVideoMode = preferredVideoDecoderMode,
            setEngineModes = { audio, video -> playerEngine.setDecoderModes(audioMode = audio, videoMode = video) },
            updateDiagnostics = { audio, video -> updateDecoderModes(audioMode = audio, videoMode = video) }
        )
        if (restored) playerRecoveryCoordinator.softwareDecoderOverrideActive = false
    }

    internal fun beginPlaybackSession(): Long {
        _playbackCompleted.value = false
        // Another item was chosen meanwhile.
        awaitingReturnFromExternalPlayer = false
        val sessionId = playbackSessionCoordinator.begin().id
        episodeSourceState.reset(sessionId)
        lastTriggeredCreditsChapterStartMs = null
        creditsAutoPlayTriggeredForSession = false
        endOfEpisodeAutoPlayTriggered = false
        watchTimeTracker.reset()
        watchTimeTracker.onPlayingChanged(playerEngine.isPlaying.value)
        _skipChapter.value = null
        playerRecoveryCoordinator.beginSession(sessionId)
        playerRecoveryExecutionCoordinator.cancel()
        preloadWindowJob?.cancel()
        preloadWindowJob = null
        preloadWindowInFlightFingerprint = null
        tokenRenewalJob?.cancel()
        zapBufferWatchdogJob?.cancel()
        stopLiveTranslationSession()
        lastRecordedVariantObservationSignature = null
        lastRecordedVodVariantObservationSignature = null
        livePlaybackReadyForCurrentSession = false
        readySideEffectsRequestVersion = null
        // The countdown belongs to the item being left. Its job dies with the old session, so clear
        // what it showed too, whichever way the next item was picked.
        cancelAutoPlay()
        controlsHeldForScrub = false
        playerEngine.setScrubbingMode(false)
        return sessionId
    }

    internal fun clearPreloadWindow() {
        preloadWindowJob?.cancel()
        preloadWindowJob = null
        preloadWindowInFlightFingerprint = null
        acceptedPreloadWindowFingerprint = null
        playerEngine.clearPreloadWindow()
    }

    private data class PreloadWindowSnapshot(
        val providerId: Long,
        val current: PlayerPreloadItem,
        val neighborKeys: List<String>,
        val series: Series? = null,
        val episode: Episode? = null,
        val physicalEpisode: PhysicalEpisodeSource? = null,
        val selectedProgram: Program? = null,
        val channel: com.streamvault.domain.model.Channel? = null,
        val timelinePrograms: List<Program> = emptyList()
    )

    private fun buildPreloadWindowSnapshot(): PreloadWindowSnapshot? {
        val streamInfo = currentResolvedStreamInfo ?: return null
        val providerId = currentProviderId.takeIf { it > 0L } ?: return null

        if (currentContentType == ContentType.SERIES_EPISODE) {
            val series = currentSeries.value ?: return null
            val episode = currentEpisode.value ?: return null
            val neighbors = buildEpisodePreloadNeighbors(series, episode) ?: return null
            val physicalEpisode = episodeSourceState.source(episodeSourceState.token)
            val currentKey = physicalEpisode?.let(::physicalEpisodePreloadKey) ?: episodePreloadKey(providerId, episode)
            return PreloadWindowSnapshot(
                providerId = providerId,
                current = PlayerPreloadItem(
                    key = currentKey,
                    streamInfo = streamInfo,
                    contentType = PlayerPreloadContentType.VOD
                ),
                neighborKeys = neighbors.map { episodePreloadKey(providerId, it) },
                series = series,
                episode = episode,
                physicalEpisode = physicalEpisode
            )
        }

        if (!isCatchUpPlayback()) return null
        val selectedProgram = playerPlaybackContextCoordinator.selectedCatchUpProgram ?: return null
        val channel = currentChannelFlow.value ?: return null
        val timelinePrograms = buildCatchUpPreloadTimeline(
            programHistory = programHistory.value,
            currentProgram = currentProgram.value,
            upcomingPrograms = upcomingPrograms.value,
            selectedProgram = selectedProgram
        )
        val neighbors = buildCatchUpPreloadNeighbors(
            selectedProgram = selectedProgram,
            channel = channel,
            timelinePrograms = timelinePrograms,
            now = System.currentTimeMillis()
        ) ?: return null
        return PreloadWindowSnapshot(
            providerId = providerId,
            current = PlayerPreloadItem(
                key = catchUpPreloadKey(providerId, channel, selectedProgram),
                streamInfo = streamInfo,
                contentType = PlayerPreloadContentType.CATCH_UP
            ),
            neighborKeys = neighbors.map { catchUpPreloadKey(providerId, channel, it) },
            selectedProgram = selectedProgram,
            channel = channel,
            timelinePrograms = timelinePrograms
        )
    }

    internal fun refreshPreloadWindow(requestVersion: Long) {
        if (!isActivePlaybackSession(requestVersion)) return
        val snapshot = buildPreloadWindowSnapshot() ?: return
        val fingerprint = buildPreloadWindowRefreshFingerprint(
            contentType = snapshot.current.contentType,
            providerId = snapshot.providerId,
            currentKey = snapshot.current.key,
            neighborKeys = snapshot.neighborKeys,
            currentStreamInfo = snapshot.current.streamInfo
        )
        if (
            fingerprint == acceptedPreloadWindowFingerprint ||
            fingerprint == preloadWindowInFlightFingerprint
        ) {
            return
        }

        preloadWindowJob?.cancel()
        val episodeToken = episodeSourceState.token
        preloadWindowInFlightFingerprint = fingerprint
        preloadWindowJob = playbackSessionScope(requestVersion)?.launch {
            val window = when {
                snapshot.series != null && snapshot.episode != null ->
                    playerPreloadWindowCoordinator.buildEpisodeWindow(
                        current = snapshot.current,
                        series = snapshot.series,
                        currentEpisode = snapshot.episode,
                        providerId = snapshot.providerId,
                        isCurrent = { isActivePlaybackSession(requestVersion) && episodeSourceState.isCurrent(episodeToken) },
                        physicalCurrent = snapshot.physicalEpisode,
                        allowNeighborMedia = allowsEpisodeNeighborPreload(
                            playerProviderCoordinator.getProvider(snapshot.providerId)?.maxConnections
                        )
                    )

                snapshot.selectedProgram != null && snapshot.channel != null ->
                    playerPreloadWindowCoordinator.buildCatchUpWindow(
                        current = snapshot.current,
                        selectedProgram = snapshot.selectedProgram,
                        channel = snapshot.channel,
                        timelinePrograms = snapshot.timelinePrograms,
                        providerId = snapshot.providerId,
                        isCurrent = { isActivePlaybackSession(requestVersion) },
                        withReplayMetadata = { playerContentResolver.withReplayMetadata(snapshot.channel.id, it) }
                    )

                else -> null
            }
            if (window == null || !isActivePlaybackSession(requestVersion) || !episodeSourceState.isCurrent(episodeToken)) {
                if (preloadWindowInFlightFingerprint == fingerprint) {
                    preloadWindowInFlightFingerprint = null
                }
                return@launch
            }
            playerEngine.preloadWindow(window)
            android.util.Log.i(
                "PlayerVM",
                "preload-window submitted kind=${snapshot.current.contentType} " +
                    "currentKey=${snapshot.current.key} sourceCount=${window.items.size}"
            )
            if (preloadWindowInFlightFingerprint == fingerprint) {
                acceptedPreloadWindowFingerprint = fingerprint
                preloadWindowInFlightFingerprint = null
            }
        }
    }

    /**
     * Launches work owned by a playback session. UI-only jobs should continue to use
     * [viewModelScope]; preparation, recovery, renewal, and other session work belongs here.
     */
    internal fun launchPlaybackSession(
        requestVersion: Long = prepareRequestVersion,
        block: suspend () -> Unit
    ): Job? = playbackSessionCoordinator.launch(requestVersion, block)

    internal fun playbackSessionScope(requestVersion: Long = prepareRequestVersion): CoroutineScope? =
        playbackSessionCoordinator.scope(requestVersion)

    internal fun clearSeriesEpisodeContext() {
        currentSeriesId = null
        currentSeasonNumber = null
        currentEpisodeNumber = null
        currentStableEpisodeId = null
        _currentSeries.value = null
        _currentEpisode.value = null
        _nextEpisode.value = null
        cancelAutoPlay()
    }

    private suspend fun loadSeriesEpisodeContext(
        requestVersion: Long,
        providerId: Long,
        seriesId: Long,
        episodeId: Long,
        seasonNumber: Int?,
        episodeNumber: Int?
    ): Episode? {
        val episodeToken = episodeSourceState.token
        return when (val result = playerContentResolver.getSeriesDetails(providerId, seriesId)) {
            is Result.Success -> {
                if (!isActivePlaybackSession(requestVersion) || !episodeSourceState.isCurrent(episodeToken)) return null
                val series = result.data.sanitizedForPlayer()
                val resolution = buildSeriesEpisodeResolution(
                    series = series,
                    episodeId = episodeId,
                    seasonNumber = seasonNumber,
                    episodeNumber = episodeNumber,
                    currentContentType = currentContentType,
                    currentArtworkUrl = currentArtworkUrl,
                    episodeTitle = playerContentResolver::episodePlaybackTitle
                )
                _currentSeries.value = series
                _currentEpisode.value = resolution.resolvedEpisode
                _nextEpisode.value = resolution.nextEpisode
                currentSeriesId = seriesId
                currentSeasonNumber = resolution.resolvedSeasonNumber
                currentEpisodeNumber = resolution.resolvedEpisodeNumber
                if (resolution.resolvedEpisode != null && currentContentType == ContentType.SERIES_EPISODE) {
                    currentArtworkUrl = resolution.resolvedArtworkUrl
                    currentTitle = resolution.resolvedTitle ?: currentTitle
                    playbackTitleFlow.value = currentTitle
                    resolution.resolvedEpisode.id.takeIf { it > 0L }?.let { resolvedId ->
                        if (currentContentId != resolvedId) {
                            currentContentId = resolvedId
                        }
                    }
                    if (currentResolvedStreamInfo != null) {
                        refreshPreloadWindow(requestVersion)
                    }
                }
                resolution.resolvedEpisode
            }

            else -> {
                if (!isActivePlaybackSession(requestVersion) || !episodeSourceState.isCurrent(episodeToken)) return null
                _currentSeries.value = null
                _currentEpisode.value = null
                _nextEpisode.value = null
                currentSeriesId = seriesId
                currentSeasonNumber = seasonNumber
                currentEpisodeNumber = episodeNumber
                null
            }
        }
    }

    internal fun buildPlaybackHistorySnapshot(
        positionMs: Long,
        durationMs: Long
    ): PlaybackHistory? {
        // Single-stream sessions are play-only: no history, continue-watching or resume entry.
        if (isSingleStreamFlow.value) return null
        val progress = if (currentContentType == ContentType.SERIES_EPISODE) {
            episodeSourceState.progressSnapshot(episodeSourceState.token, positionMs, durationMs) ?: return null
        } else positionMs to durationMs
        return buildPlaybackHistorySnapshot(
        positionMs = progress.first,
        durationMs = progress.second,
        currentContentId = currentContentId,
        currentProviderId = currentProviderId,
        currentContentType = currentContentType,
        currentTitle = currentTitle,
        currentArtworkUrl = currentArtworkUrl,
        currentStreamUrl = currentStreamUrl,
        currentSeriesId = currentSeriesId,
        currentEpisode = _currentEpisode.value,
        currentSeasonNumber = currentSeasonNumber,
        currentEpisodeNumber = currentEpisodeNumber
    )
    }

    internal fun buildStremioPlaybackHistorySnapshot(
        positionMs: Long,
        durationMs: Long,
        watched: Boolean = false
    ): StremioPlaybackHistory? {
        val reference = currentStremioPlaybackReference ?: return null
        return buildStremioPlaybackHistorySnapshot(
            reference = reference,
            positionMs = positionMs,
            durationMs = durationMs,
            title = currentTitle,
            posterUrl = currentArtworkUrl,
            watched = watched
        )
    }

    fun loadStremioAddonSubtitles() = resolveStremioAddonSubtitles(forceRefresh = false)

    fun retryStremioAddonSubtitles() = resolveStremioAddonSubtitles(forceRefresh = true)

    fun selectStremioSubtitle(option: StremioPlayerSubtitleOption) {
        if (option !in _stremioSubtitlePickerState.value.options) return
        val uri = option.url.trim().toHttpUrlOrNull()?.toString()?.let { Uri.parse(it) } ?: return
        clearRememberedOpenSubtitleForCurrentContent()
        playerEngine.addExternalSubtitle(uri, option.languageTag, option.label, SubtitleTrackSource.STREMIO)
    }

    private fun resolveStremioAddonSubtitles(forceRefresh: Boolean) {
        val reference = currentStremioPlaybackReference ?: return
        val mediaType = StremioMediaType.fromTypeName(reference.mediaType)
        if (mediaType == StremioMediaType.UNKNOWN) return
        val lookupKey = listOf(
            reference.mediaType,
            reference.exactVideoId,
            reference.videoHash.orEmpty(),
            reference.videoSize?.toString().orEmpty(),
            reference.filename.orEmpty()
        ).joinToString("|")
        if (!forceRefresh && (
                loadedStremioSubtitleLookupKey == lookupKey || stremioSubtitleLoadJob?.isActive == true
            )
        ) return

        stremioSubtitleLoadJob?.cancel()
        loadedStremioSubtitleLookupKey = lookupKey
        _stremioSubtitlePickerState.update {
            it.copy(loading = true, failed = false)
        }
        stremioSubtitleLoadJob = viewModelScope.launch {
            try {
                val result = stremioAddonRepository.resolveSubtitles(
                    type = mediaType,
                    exactVideoId = reference.exactVideoId,
                    videoHash = reference.videoHash,
                    videoSize = reference.videoSize,
                    filename = reference.filename
                )
                if (currentStremioPlaybackReference != reference) return@launch
                _stremioSubtitlePickerState.value = StremioSubtitlePickerState(
                    enabled = true,
                    loading = false,
                    failed = result.failures.isNotEmpty(),
                    options = buildStremioPlayerSubtitleOptions(
                    inlineSourceLabel = appContext.getString(R.string.player_subtitle_source_stream),
                        inlineSubtitles = currentStremioInlineSubtitles,
                        addonSubtitles = result.results
                    )
                )
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                if (currentStremioPlaybackReference == reference) {
                    _stremioSubtitlePickerState.update { it.copy(loading = false, failed = true) }
                }
            }
        }
    }

    internal fun isActivePlaybackSession(
        requestVersion: Long,
        expectedLogicalUrl: String? = null
    ): Boolean = playbackSessionCoordinator.isCurrent(requestVersion) && matchesActivePlaybackSession(
        requestVersion = requestVersion,
        activeRequestVersion = prepareRequestVersion,
        expectedLogicalUrl = expectedLogicalUrl,
        currentResolvedPlaybackUrl = currentResolvedPlaybackUrl,
        currentStreamUrl = currentStreamUrl
    )

    internal fun requestEpg(
        providerId: Long,
        epgChannelId: String?,
        streamId: Long = 0L,
        internalChannelId: Long = 0L
    ) {
        val normalizedChannelId = epgChannelId?.trim()?.takeIf { it.isNotEmpty() }
        if (providerId <= 0L || (internalChannelId <= 0L && normalizedChannelId == null && streamId <= 0L)) {
            fetchEpg(providerId = -1L, internalChannelId = 0L, epgChannelId = null)
            return
        }

        val key = EpgRequestKey(
            providerId = providerId,
            internalChannelId = internalChannelId,
            epgChannelId = normalizedChannelId,
            streamId = streamId.takeIf { it > 0L } ?: 0L
        )
        fetchEpg(
            providerId = key.providerId,
            internalChannelId = key.internalChannelId,
            epgChannelId = key.epgChannelId,
            streamId = key.streamId
        )
    }

    internal suspend fun preparePlayer(
        streamInfo: com.streamvault.domain.model.StreamInfo,
        requestVersion: Long,
        probeBeforePlayback: Boolean = true,
        showFailureNotice: Boolean = true,
        preserveVodTrackPreferences: Boolean = false,
        episodeToken: EpisodeSourceToken = episodeSourceState.token,
        requiredSourceType: com.streamvault.player.playback.ResolvedStreamType? = null,
        requireAutoVideoSelection: Boolean = false,
        videoSelectionRevision: Long = episodeSourceState.manualVideoRevision
    ): Boolean {
        // Every path that would start the phone's own stream ends here, recovery and fallbacks too.
        // What the user chooses while casting is sent to the receiver by the caller.
        if (receiverHasPlayback) return false
        if (currentContentType == ContentType.MOVIE && currentRemoteContentId.isNullOrBlank() &&
            currentProviderId > 0L && currentContentId > 0L
        ) {
            val movieId = currentContentId
            val providerId = currentProviderId
            val movie = playerContentResolver.getMovie(movieId)
            if (!isActivePlaybackSession(requestVersion)) return false
            currentRemoteContentId = movie
                ?.takeIf { it.id == movieId && it.providerId == providerId }
                ?.streamId
                ?.takeIf { it > 0L }
                ?.toString()
        }
        refreshCurrentPlaybackQualityPreferenceScope()
        val externalMode = playerPreferencesCoordinator.playerExternalPlaybackMode.first()
        val deferToExternal = !internalPlaybackForced && externalMode.defersPlaybackToExternalPlayer()
        fun isCurrent() = isEpisodePreparationCurrent(episodeSourceState, episodeToken,
            isActivePlaybackSession(requestVersion), hasManualVideoTrackChoice(playerEngine.availableVideoTracks.value),
            videoSelectionRevision, requireAutoVideoSelection)
        if (!isCurrent()) return false

        if (!preserveVodTrackPreferences) {
            activeVodTrackPreferences = playerPreparationCoordinator.resolveVodTrackPreferences(
                contentType = currentContentType,
                providerId = currentProviderId,
                contentId = currentContentId,
                seriesId = currentSeriesId
            )
        }
        activeVodTrackPreferences = withoutMissingRememberedOpenSubtitle(activeVodTrackPreferences)

        val preparationResult = playerPreparationCoordinator.prepare(
            request = PlayerPreparationCoordinator.Request(
                streamInfo = streamInfo,
                contentType = currentContentType,
                providerId = currentProviderId,
                currentStreamUrl = currentStreamUrl,
                probePassedPlaybackKeys = probePassedPlaybackKeys.toSet(),
                probeBeforePlayback = probeBeforePlayback,
                audioVideoOffsetMs = _audioVideoOffsetUiState.value.effectiveOffsetMs,
                vodTrackPreferences = activeVodTrackPreferences,
                playbackQualityScope = currentPlaybackQualityScopeFlow.value,
                temporaryPlaybackQualityPreference = temporaryPlaybackQualityPreferenceFlow.value,
                requiredSourceType = requiredSourceType ?: episodeSourceState.source(episodeToken)?.let {
                    com.streamvault.player.playback.ResolvedStreamType.PROGRESSIVE
                },
                deferEngineToExternalPlayer = deferToExternal
            ),
            isCurrent = { isCurrent() }
        ) ?: return false

        if (preparationResult is PlayerPreparationCoordinator.Result.Failure) {
            if (!isCurrent()) return false
            FailedPlaybackLinks.report(streamInfo.url)
            val failureText = preparationResult.message.resolve(appContext)
            setLastFailureReason(failureText)
            if (showFailureNotice) {
                showPlayerNotice(
                    message = failureText,
                    recoveryType = preparationResult.recoveryType,
                    actions = buildRecoveryActions(preparationResult.recoveryType)
                )
            }
            return false
        }

        val success = preparationResult as PlayerPreparationCoordinator.Result.Success
        success.probeCacheKey?.let(probePassedPlaybackKeys::add)
        if (!isCurrent()) return false
        restoreRememberedOpenSubtitle()
        if (!isCurrent()) return false
        currentResolvedPlaybackUrl = success.streamInfo.url
        currentResolvedStreamInfo = success.streamInfo
        if (success.streamInfo.playbackContentKind == com.streamvault.domain.model.PlaybackContentKind.CATCH_UP) {
            catchUpPreparedAtMs = System.currentTimeMillis()
        }
        readySideEffectsRequestVersion = requestVersion
        refreshLiveTranslationAvailability()
        startTokenRenewalMonitoring(success.streamInfo.expirationTime)
        if (success.enginePrepared) {
            if (!isAppInForeground && !backgroundPlaybackActive.value) {
                // Engine.prepare auto-plays; the app was backgrounded while this was resolving.
                playerEngine.pause()
                shouldResumeAfterForeground = !timerStoppedHiddenPlayback
            }
            maybeStartLiveTimeshift(success.streamInfo)
        } else {
            _externalLaunchRequest.value = buildExternalLaunchRequest(
                url = success.streamInfo.url,
                showChooser = externalMode.showsExternalPlayerChooser()
            )
        }
        val keptInternalMessage = externalPlayerKeptInternalMessage(success.streamInfo)
        if (deferToExternal && keptInternalMessage != null && keptInternalNoticeVersion != requestVersion) {
            keptInternalNoticeVersion = requestVersion
            showPlayerNotice(message = appContext.getString(keptInternalMessage))
        }
        return true
    }

    /** For the overlay's button: null, with a notice, when the stream on screen has to stay here. */
    internal fun externalLaunchRequestFromOverlay(showChooser: Boolean): ExternalPlayerLaunchRequest? {
        val url = externalPlaybackUrl.value
        if (!isExternalPlayerLaunchableUrl(url)) return null
        currentResolvedStreamInfo?.let(::externalPlayerKeptInternalMessage)?.let { message ->
            showPlayerNotice(message = appContext.getString(message))
            return null
        }
        return buildExternalLaunchRequest(url, showChooser)
    }

    private fun buildExternalLaunchRequest(url: String, showChooser: Boolean) = ExternalPlayerLaunchRequest(
        url = url.trim(),
        showChooser = showChooser,
        requestVersion = prepareRequestVersion,
        headers = externalPlayerHeaders(currentResolvedStreamInfo),
        title = playbackTitleFlow.value.ifBlank { currentResolvedStreamInfo?.title.orEmpty() }
    )

    /** The screen is left right after the launch, so the write must not be cancelled with it. */
    internal fun onAutomaticExternalHandoff() {
        viewModelScope.launch { withContext(NonCancellable) { recordExternalPlaybackStart() } }
    }

    internal fun consumeExternalLaunchRequest(request: ExternalPlayerLaunchRequest) {
        _externalLaunchRequest.compareAndSet(request, null)
    }

    /** Falls back to the internal engine after an external launch failed or found no app. */
    internal fun playResolvedStreamInternally() {
        internalPlaybackForced = true
        val streamInfo = currentResolvedStreamInfo ?: return
        val requestVersion = prepareRequestVersion
        viewModelScope.launch {
            preparePlayer(streamInfo, requestVersion, probeBeforePlayback = false)
        }
    }

    fun prepare(
        streamUrl: String, 
        epgChannelId: String?, 
        internalChannelId: Long, 
        categoryId: Long = -1, 
        providerId: Long = -1, 
        isVirtual: Boolean = false,
        combinedProfileId: Long? = null,
        combinedSourceFilterProviderId: Long? = null,
        contentType: String = "CHANNEL",
        title: String = "",
        artworkUrl: String? = null,
        archiveStartMs: Long? = null,
        archiveEndMs: Long? = null,
        archiveTitle: String? = null,
        seriesId: Long? = null,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        episodeId: Long? = null,
        remoteContentId: String? = null,
        remoteSeriesId: String? = null,
        showResumePrompt: Boolean = true,
        startMode: PlaybackStartMode = PlaybackStartMode.PROMPT,
        stremioPlaybackReference: StremioPlaybackReference? = null,
        stremioMediaRequestHeaders: Map<String, String> = emptyMap(),
        isSingleStream: Boolean = false,
        requestHeaders: Map<String, String> = emptyMap(),
        singleStreamDrm: com.streamvault.domain.model.StreamDrmSettings? = null,
        stremioInlineSubtitles: List<StremioSubtitlePlaybackSource> = emptyList()
    ) {
        currentStartMode = startMode
        _resumePrompt.value = ResumePromptState()
        internalPlaybackForced = keepInternalForNextPrepare
        keepInternalForNextPrepare = false
        _externalLaunchRequest.value = null
        val takeOverOpen = takeOverNextPrepare
        takeOverNextPrepare = null
        takenOverCast = null
        adoptRunningConversion()
        val hasArchiveRequest = hasArchivePlaybackIdentity(
            contentType = contentType,
            archiveStartMs = archiveStartMs,
            archiveEndMs = archiveEndMs
        )
        _playbackResolutionUiState.value = if (
            hasArchiveRequest || contentType.equals(ContentType.LIVE.name, ignoreCase = true)
        ) {
            PlaybackResolutionUiState.Idle
        } else {
            PlaybackResolutionUiState.Resolving
        }
        finishWebhookPlayback()
        val contentSwitchFlush = queueContentSwitchProgressFlush()
        if (
            currentStremioPlaybackReference != stremioPlaybackReference ||
            currentStremioInlineSubtitles != stremioInlineSubtitles
        ) {
            stremioSubtitleLoadJob?.cancel()
            loadedStremioSubtitleLookupKey = null
            _stremioSubtitlePickerState.value = StremioSubtitlePickerState(
                enabled = stremioPlaybackReference != null,
                options = buildStremioPlayerSubtitleOptions(
                    stremioInlineSubtitles,
                    emptyList(),
                    appContext.getString(R.string.player_subtitle_source_stream)
                )
            )
        }
        currentStremioPlaybackReference = stremioPlaybackReference
        currentStremioInlineSubtitles = stremioInlineSubtitles
        currentStremioMediaRequestHeaders = stremioMediaRequestHeaders
        currentRequestHeaders = requestHeaders
        currentSingleStreamDrm = singleStreamDrm.takeIf { isSingleStream }
        isSingleStreamFlow.value = isSingleStream
        singleStreamLabelFlow.value = if (isSingleStream) singleStreamHostLabel(streamUrl) else null
        // Another item starts: the previous one's Now/Next must not show while the guide loads.
        if (internalChannelId != currentContentId) clearEpgState()
        // A fresh root open of an item is a new "just zapped" window; recovery sessions are not.
        livePlaybackReadySinceLastZap = false
        restorePreferredDecoderModesAfterSoftwareFallback()
        val requestVersion = beginPlaybackSession()
        if (takeOverOpen != null) takenOverCast = TakenOverCast(requestVersion, takeOverOpen)
        val shouldReloadPlaylist = applyPrepareSessionState(
            streamUrl = streamUrl,
            internalChannelId = internalChannelId,
            categoryId = categoryId,
            isVirtual = isVirtual,
            providerId = providerId,
            combinedProfileId = combinedProfileId,
            combinedSourceFilterProviderId = combinedSourceFilterProviderId,
            contentType = contentType,
            title = title,
            artworkUrl = artworkUrl,
            seriesId = seriesId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeId = episodeId,
            remoteContentId = remoteContentId,
            remoteSeriesId = remoteSeriesId,
            hasArchiveRequest = hasArchiveRequest,
            preferredAudioDecoderMode = preferredAudioDecoderMode,
            preferredVideoDecoderMode = preferredVideoDecoderMode,
            preferredSurfaceMode = preferredSurfaceMode
        )
        if (currentContentType == ContentType.LIVE && internalChannelId > 0L) {
            // The screen that opened the player already applied the parental lock to this channel.
            parentalSessionUnlockedChannelIds += internalChannelId
        }

        if (!hasArchiveRequest) {
            playbackSessionScope(requestVersion)?.launch {
                contentSwitchFlush?.join()
                if (!isActivePlaybackSession(requestVersion)) return@launch
                // Already on the TV: the controls are all this player needs.
                if (takeOverOpen != null) {
                    _playbackResolutionUiState.value = PlaybackResolutionUiState.Idle
                    // The episode list and Next still need the series.
                    val takenSeriesId = currentSeriesId
                    if (currentContentType == ContentType.SERIES_EPISODE && providerId > 0 && takenSeriesId != null) {
                        loadSeriesEpisodeContext(
                            requestVersion = requestVersion,
                            providerId = providerId,
                            seriesId = takenSeriesId,
                            episodeId = currentStableEpisodeId?.takeIf { it > 0 } ?: internalChannelId,
                            seasonNumber = seasonNumber,
                            episodeNumber = episodeNumber
                        )
                    }
                    return@launch
                }
                if (stremioPlaybackReference == null && !receiverHasPlayback &&
                    playerPreviewCoordinator.tryAdoptFullscreenHandoff(
                        channelId = internalChannelId,
                        providerId = providerId,
                        contentType = currentContentType,
                        audioVideoOffsetMs = _audioVideoOffsetUiState.value.effectiveOffsetMs,
                        isCurrent = { isActivePlaybackSession(requestVersion) },
                        onAdopted = { streamInfo ->
                            playerPreparationCoordinator.adoptStream(streamInfo)
                            currentResolvedPlaybackUrl = streamInfo.url
                            currentResolvedStreamInfo = streamInfo
                            readySideEffectsRequestVersion = requestVersion
                            probePassedPlaybackKeys.add(
                                resolvePlaybackProbeCacheKey(
                                    currentStreamUrl = currentStreamUrl,
                                    url = streamInfo.url
                                )
                            )
                        },
                        onStarted = { streamInfo ->
                            startTokenRenewalMonitoring(streamInfo.expirationTime)
                            maybeStartLiveTimeshift(streamInfo)
                        }
                    )) {
                    return@launch
                }
                var playbackLogicalUrl = streamUrl
                var playbackContentId = internalChannelId
                if (currentContentType == ContentType.SERIES_EPISODE && providerId > 0 && currentSeriesId != null) {
                    val providerType = playerProviderCoordinator.getProvider(providerId)?.type
                    // A downloaded episode keeps its file URL; a refreshed one would stream it instead.
                    val shouldAwaitRefreshedEpisode = !isLocalMediaUrl(streamUrl) &&
                        (providerType == ProviderType.STALKER_PORTAL ||
                            playerContentResolver.isInternalStreamUrl(streamUrl))
                    if (shouldAwaitRefreshedEpisode) {
                        val resolvedEpisode = loadSeriesEpisodeContext(
                            requestVersion = requestVersion,
                            providerId = providerId,
                            seriesId = currentSeriesId ?: -1L,
                            episodeId = currentStableEpisodeId?.takeIf { it > 0 } ?: internalChannelId,
                            seasonNumber = seasonNumber,
                            episodeNumber = episodeNumber
                        )
                        if (!isActivePlaybackSession(requestVersion, streamUrl)) return@launch
                        resolvedEpisode?.streamUrl
                            ?.takeIf { it.isNotBlank() }
                            ?.let { refreshedUrl -> playbackLogicalUrl = refreshedUrl }
                        resolvedEpisode?.id
                            ?.takeIf { it > 0L }
                            ?.let { resolvedId -> playbackContentId = resolvedId }
                    } else {
                        launch {
                            loadSeriesEpisodeContext(
                                requestVersion = requestVersion,
                                providerId = providerId,
                                seriesId = currentSeriesId ?: -1L,
                                episodeId = currentStableEpisodeId?.takeIf { it > 0 } ?: internalChannelId,
                                seasonNumber = seasonNumber,
                                episodeNumber = episodeNumber
                            )
                        }
                    }
                }
                val resolution = resolvePlaybackStreamResolution(
                    playbackLogicalUrl,
                    playbackContentId,
                    providerId,
                    currentContentType
                )
                if (!isActivePlaybackSession(requestVersion, streamUrl)) return@launch
                val resolvedStreamInfo = resolution.streamInfo
                val scopedHeaders = when (
                    val headerPolicy = resolveRequestHeaderPolicy(
                        streamUrl = streamUrl,
                        stremioPlaybackReference = stremioPlaybackReference,
                        stremioMediaRequestHeaders = stremioMediaRequestHeaders,
                        requestHeaders = requestHeaders
                    )
                ) {
                    RequestHeaderResolution.None -> null
                    RequestHeaderResolution.Invalid -> {
                        _playbackResolutionUiState.value = PlaybackResolutionUiState.Failure(
                            appContext.getString(
                                if (stremioPlaybackReference != null) {
                                    R.string.player_stremio_invalid_headers
                                } else {
                                    R.string.player_single_stream_invalid_headers
                                }
                            )
                        )
                        return@launch
                    }
                    is RequestHeaderResolution.Scoped -> headerPolicy.value
                }
                val streamInfo = resolvedStreamInfo?.let { resolved ->
                    scopedHeaders?.let { validated ->
                        resolved.copy(
                            headers = validated.headers,
                            requestHeadersOrigin = validated.origin
                        )
                    } ?: resolved
                }?.let { resolved ->
                    // The dialog checked the license, so a null here only means no DRM was given.
                    currentSingleStreamDrm?.toDrmInfo()?.let { drm ->
                        resolved.copy(drmInfo = drm.withStreamIdentity(resolved.userAgent, resolved.headers))
                    } ?: resolved
                }
                if (streamInfo == null) {
                    if (!isActivePlaybackSession(requestVersion, streamUrl)) return@launch
                    resolution.failureMessage?.let(::setLastFailureReason)
                    _playbackResolutionUiState.value = PlaybackResolutionUiState.Failure(
                        resolution.failureMessage
                            ?: appContext.getString(R.string.player_no_stream_url)
                    )
                    return@launch
                }
                // A magnet is only ready once its metadata has arrived, so keep "preparing" on screen.
                val isMagnet = streamInfo.url.startsWith("magnet:", ignoreCase = true)
                if (!isMagnet) _playbackResolutionUiState.value = PlaybackResolutionUiState.Idle
                currentStreamUrl = playbackLogicalUrl
                currentContentId = playbackContentId
                if (!isActivePlaybackSession(requestVersion, playbackLogicalUrl)) return@launch
                if (receiverHasPlayback) {
                    castInsteadOfPlaying(
                        streamInfo = streamInfo,
                        startMode = if (showResumePrompt && !isSingleStream) startMode else PlaybackStartMode.START_OVER,
                        requestVersion = requestVersion
                    )
                    return@launch
                }
                // Closed again below, or by the user's answer when the prompt is shown.
                if (showResumePrompt && !isSingleStream && startMode != PlaybackStartMode.START_OVER &&
                    currentContentType != ContentType.LIVE
                ) {
                    resumeChoiceGate.open(requestVersion)
                }
                val prepared = preparePlayer(streamInfo, requestVersion)
                if (isMagnet && isActivePlaybackSession(requestVersion, playbackLogicalUrl)) {
                    _playbackResolutionUiState.value = PlaybackResolutionUiState.Idle
                }
                if (!prepared) {
                    // No question will be asked. If a retry of this session plays, its progress counts.
                    resumeChoiceGate.settle(requestVersion)
                    return@launch
                }

                // Check for resume position after the player is fully prepared (VOD only).
                // Doing this after preparePlayer ensures pause() acts on the live player instance,
                // not a stale one that may have already been replaced by prepareInternal().
                val processRestorePositionMs = consumeProcessRestorePosition(playbackContentId)
                if (processRestorePositionMs != null && currentContentType != ContentType.LIVE) {
                    playerEngine.seekTo(processRestorePositionMs)
                } else if (showResumePrompt && !isSingleStream && startMode != PlaybackStartMode.START_OVER && currentContentType != ContentType.LIVE) {
                    val reference = currentStremioPlaybackReference
                    val contentKey = reference?.let {
                        stremioPlaybackContentKey(
                            mediaType = it.mediaType,
                            exactVideoId = it.exactVideoId,
                            parentSeriesId = it.parentSeriesId,
                            catalogOriginKey = it.catalogOriginKey
                        )
                    }
                    val stremioHistory = contentKey?.let {
                        playbackHistoryCoordinator.getStremioPlaybackHistory(it)
                    }
                    val providerHistory = if (
                        reference == null && currentContentId != -1L && currentProviderId != -1L
                    ) {
                        playbackHistoryCoordinator.getPlaybackHistory(
                            contentId = currentContentId,
                            contentType = currentContentType,
                            providerId = currentProviderId,
                            seriesId = currentSeriesId,
                            seasonNumber = currentSeasonNumber,
                            episodeNumber = currentEpisodeNumber
                        )
                    } else null
                    val resumePosition = stremioHistory?.takeUnless { it.watched }?.resumePositionMs
                        ?: providerHistory?.takeUnless { it.isPlaybackFinished() }?.resumePositionMs
                    val resumeDuration = stremioHistory?.totalDurationMs ?: providerHistory?.totalDurationMs
                    if (isActivePlaybackSession(requestVersion, playbackLogicalUrl)) {
                        when (val action = playbackResumeAction(startMode, resumePosition, resumeDuration)) {
                            PlaybackResumeAction.None -> Unit
                            is PlaybackResumeAction.Seek -> playerEngine.seekTo(action.positionMs)
                            is PlaybackResumeAction.Prompt -> {
                                playerEngine.pause()
                                _resumePrompt.value = ResumePromptState(
                                    show = true,
                                    positionMs = action.positionMs,
                                    title = currentTitle
                                )
                            }
                        }
                    }
                }
                if (!_resumePrompt.value.show) resumeChoiceGate.settle(requestVersion)
            }
        }
        
        // Only LIVE auto-hides this overlay. For VOD the flag would stay set and block D-pad seeks.
        if (currentContentType == ContentType.LIVE) openChannelInfoOverlay(ChannelInfoOverlayMode.PASSIVE)

        if (providerId > 0) {
            playbackSessionScope(requestVersion)?.launch {
                playerProviderCoordinator.getProvider(providerId)?.let { provider ->
                    _playerDiagnostics.update {
                        it.copy(
                            providerName = provider.name,
                            providerSourceLabel = when (provider.type) {
                                com.streamvault.domain.model.ProviderType.XTREAM_CODES -> "Xtream Codes"
                                com.streamvault.domain.model.ProviderType.M3U -> appContext.getString(R.string.player_provider_type_m3u)
                                com.streamvault.domain.model.ProviderType.STALKER_PORTAL -> "Stalker/MAG Portal"
                                com.streamvault.domain.model.ProviderType.JELLYFIN -> "Jellyfin"
                            }
                        )
                    }
                }
            }
        } else {
            // A single-stream session has no provider: the stream's host stands in for its name.
            _playerDiagnostics.update {
                it.copy(
                    providerName = if (isSingleStream) singleStreamHostLabel(streamUrl).orEmpty() else "",
                    providerSourceLabel = ""
                )
            }
        }
        
        finalizePreparedPlaybackContext(
            requestVersion = requestVersion,
            streamUrl = streamUrl,
            providerId = providerId,
            categoryId = categoryId,
            isVirtual = isVirtual,
            internalChannelId = internalChannelId,
            epgChannelId = epgChannelId,
            shouldReloadPlaylist = shouldReloadPlaylist,
            hasArchiveRequest = hasArchiveRequest,
            archiveStartMs = archiveStartMs,
            archiveEndMs = archiveEndMs,
            archiveTitle = archiveTitle,
            contentSwitchFlush = contentSwitchFlush
        )
    }

    /**
     * Prepares the screen's route item, unless this ViewModel already prepared this route and the
     * screen is only re-entering composition (back from Settings, activity recreation). Then the
     * player may have moved on (zapped channel, auto-advanced episode), so the item on screen
     * is resumed instead of restarting the route's original item from the beginning.
     */
    internal fun prepareFromRoute(
        routeKey: Any,
        contentType: String,
        channelId: Long,
        providerId: Long,
        categoryId: Long,
        castTarget: CastOpenTarget? = null,
        prepareRoute: () -> Unit
    ) {
        castOpenGate?.let { gate ->
            // Recreated while the question is open: it stays, and nothing starts.
            if (routeKey == preparedRouteKey) return
            castOpenGate = null
            castOpenPromptFlow.value = null
        }
        restoredChannelGate?.let { gate ->
            if (routeKey == preparedRouteKey) {
                openRestoredChannel(gate)
                return
            }
            restoredChannelGate = null
        }
        if (routeKey == preparedRouteKey && currentStreamUrl.isNotBlank()) {
            routeMetadataSuperseded = true
            resumeCurrentItemAfterReentry()
            return
        }
        // After process death this ViewModel is new but its SavedStateHandle still holds what was
        // on screen for this route; put that back instead of the route's original item.
        val restore = pendingProcessRestore.takeIf { preparedRouteKey == null }.matchingRoute(routeKey)
        pendingProcessRestore = null
        preparedRouteKey = routeKey
        preparedRouteDigest = playerRouteDigest(routeKey)
        routeMetadataSuperseded = restore != null
        val open = { if (restore != null) restoreAfterProcessDeath(restore) else prepareRoute() }
        val lockable = if (restore != null) {
            restoredChannel(restore.contentType, restore.internalChannelId, restore.providerId, restore.categoryId)
        } else {
            restoredChannel(contentType, channelId, providerId, categoryId)
        }.takeIf { restoredInEarlierProcess }
        // A recreated player carries on as it was; only a title the viewer opens may be asked about.
        val opened = castTarget.takeIf { restore == null && !restoredInEarlierProcess }
        restoredInEarlierProcess = false
        if (lockable != null) {
            openRestoredChannel(RestoredChannelGate(lockable, restore, open))
        } else if (opened != null) {
            openBesideCast(opened, open)
        } else {
            open()
        }
    }

    fun updatePreparedRouteMetadata(
        title: String,
        artworkUrl: String?,
        contentType: String,
        providerId: Long,
        internalChannelId: Long,
        archiveStartMs: Long?,
        archiveEndMs: Long?,
        archiveTitle: String?,
        seriesId: Long?,
        seasonNumber: Int?,
        episodeNumber: Int?
    ) {
        if (routeMetadataSuperseded) return
        currentTitle = resolveRouteDisplayTitle(
            title = title,
            contentType = contentType,
            archiveStartMs = archiveStartMs,
            archiveEndMs = archiveEndMs,
            archiveTitle = archiveTitle
        )
        playbackTitleFlow.value = currentTitle
        currentArtworkUrl = artworkUrl

        if (prepareRequestVersion <= 0L) return

        val normalizedSeriesId = seriesId?.takeIf { it > 0L }
        val resolvedContentType = try {
            ContentType.valueOf(contentType)
        } catch (_: Exception) {
            ContentType.LIVE
        }
        if (resolvedContentType != ContentType.SERIES_EPISODE || providerId <= 0L || internalChannelId <= 0L) {
            return
        }

        val requestVersion = prepareRequestVersion
        playbackSessionScope(requestVersion)?.launch {
            val identity = resolveSeriesEpisodeIdentity(
                providerId = providerId,
                internalChannelId = internalChannelId,
                seriesId = normalizedSeriesId,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                lookupEpisode = playerContentResolver::getEpisodeById
            ) ?: return@launch
            if (
                identity.seriesId == currentSeriesId &&
                identity.seasonNumber == currentSeasonNumber &&
                identity.episodeNumber == currentEpisodeNumber
            ) {
                return@launch
            }
            loadSeriesEpisodeContext(
                requestVersion = requestVersion,
                providerId = providerId,
                seriesId = identity.seriesId,
                episodeId = internalChannelId,
                seasonNumber = identity.seasonNumber,
                episodeNumber = identity.episodeNumber
            )
        }
    }

    internal fun applyProgramTimeline(programs: List<Program>, now: Long) {
        guideTimelineCoordinator.apply(
            programs = programs,
            now = now,
            channel = currentChannelFlow.value
        )
    }

    /** Drops a stale "could not resolve" panel when another item starts. */
    internal fun clearPlaybackResolutionFailure() {
        if (_playbackResolutionUiState.value is PlaybackResolutionUiState.Failure) {
            _playbackResolutionUiState.value = PlaybackResolutionUiState.Idle
        }
    }

    /** Puts up the error panel for a playback that failed for good. */
    internal fun showPlaybackFailure(message: String) {
        dismissPlayerNotice()
        // An engine that stayed in ERROR already has its own panel on screen.
        if (playerEngine.playbackState.value != PlaybackState.ERROR) {
            _playbackResolutionUiState.value =
                PlaybackResolutionUiState.Failure(message, duringPlayback = true)
        }
    }

    /** The engine can restart on its own (play() after a return to the app); uncover the video then. */
    private fun clearPlaybackFailureOnRestart(state: PlaybackState) {
        if (state != PlaybackState.BUFFERING && state != PlaybackState.READY) return
        val failure = _playbackResolutionUiState.value as? PlaybackResolutionUiState.Failure
        if (failure?.duringPlayback == true) clearPlaybackResolutionFailure()
    }

    internal fun clearEpgState() {
        guideTimelineCoordinator.clear()
    }

    // Store current URL to find index later
    internal var currentStreamUrl: String
        get() = playerPlaybackContextCoordinator.currentStreamUrl
        set(value) {
            playerPlaybackContextCoordinator.currentStreamUrl = value
        }

    private fun resolveCurrentLiveChannelIndex(): Int {
        currentChannelIndex = resolveLiveChannelIndex(
            channelList = channelList,
            currentChannelIndex = currentChannelIndex,
            currentContentId = currentContentId,
            currentStreamUrl = currentStreamUrl
        )
        return currentChannelIndex
    }

    internal fun wrappedChannelIndex(offset: Int): Int {
        val resolvedIndex = resolveCurrentLiveChannelIndex()
        return computeWrappedChannelIndex(
            resolvedIndex = resolvedIndex,
            channelCount = channelList.size,
            offset = offset
        )
    }

    internal fun markStreamFailure(streamUrl: String) {
        playerRecoveryCoordinator.markStreamFailure(streamUrl)
    }

    internal fun updateDecoderModes(audioMode: DecoderMode, videoMode: DecoderMode) {
        _playerDiagnostics.update {
            it.copy(
                audioDecoderMode = audioMode,
                videoDecoderMode = videoMode
            )
        }
    }

    internal fun updateStreamClass(label: String) {
        currentStreamClassLabel = label
        _isCatchUpPlayback.value = (label == "Catch-up")
        _playerDiagnostics.update { it.copy(streamClassLabel = label) }
    }

    internal fun updateChannelDiagnostics(channel: com.streamvault.domain.model.Channel) {
        _playerDiagnostics.update { currentState ->
            updateChannelDiagnosticsState(
                currentState = currentState,
                channel = channel,
                context = appContext
            )
        }
    }

    internal fun setLastFailureReason(message: String?) {
        _playerDiagnostics.update { it.copy(lastFailureReason = message?.takeIf { reason -> reason.isNotBlank() }) }
    }

    internal fun appendRecoveryAction(action: String) {
        if (action.isBlank()) return
        _playerDiagnostics.update { state ->
            state.copy(recentRecoveryActions = (listOf(action) + state.recentRecoveryActions).distinct().take(5))
        }
    }

    internal suspend fun resolvePlaybackStreamResolution(
        logicalUrl: String,
        internalContentId: Long,
        providerId: Long,
        contentType: ContentType
    ): PlayerPlaybackStreamResolution {
        val physical = episodeSourceState.source(episodeSourceState.token)
            ?.takeIf { contentType == ContentType.SERIES_EPISODE && providerId == currentProviderId &&
                internalContentId == currentContentId && logicalUrl == currentStreamUrl }
        if (physical != null) return playerContentResolver.resolvePhysicalEpisodeStream(physical, currentTitle)
        return playerContentResolver.resolvePlaybackStream(
            logicalUrl = logicalUrl,
            internalContentId = internalContentId,
            providerId = providerId,
            contentType = contentType,
            currentTitle = currentTitle,
            currentSeries = currentSeries.value,
            currentEpisode = currentEpisode.value
        )
    }

    internal suspend fun resolvePlaybackStreamInfo(
        logicalUrl: String,
        internalContentId: Long,
        providerId: Long,
        contentType: ContentType
    ): com.streamvault.domain.model.StreamInfo? {
        val resolution = resolvePlaybackStreamResolution(
            logicalUrl = logicalUrl,
            internalContentId = internalContentId,
            providerId = providerId,
            contentType = contentType
        )
        resolution.failureMessage?.let { failureMessage ->
            setLastFailureReason(failureMessage)
        }
        if (resolution.streamInfo == null) {
            return null
        }
        return resolution.streamInfo
    }

    internal suspend fun resolvePlaybackUrl(
        logicalUrl: String,
        internalContentId: Long,
        providerId: Long,
        contentType: ContentType
    ): String? = resolvePlaybackStreamInfo(
        logicalUrl = logicalUrl,
        internalContentId = internalContentId,
        providerId = providerId,
        contentType = contentType
    )?.url

    override fun onCleared() {
        playerDownloadPlaybackGate.release()
        finishWebhookPlayback()
        reportLiveUsage(stop = true)
        stremioEventDispatcher.close()
        playerTraktCoordinator.close()
        playbackSessionCoordinator.invalidate()
        val lastStream = currentResolvedStreamInfo
        super.onCleared()
        val handedBackToPreview = cleanupAfterCleared(playerEngineCoordinator.mainEngine)
        if (handedBackToPreview) {
            playerPreparationCoordinator.handBack(lastStream)
        } else {
            playerPreparationCoordinator.stopPlayback(lastStream)
        }
    }
}
