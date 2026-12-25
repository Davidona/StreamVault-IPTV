package com.streamvault.feature.playback.player

import com.streamvault.domain.model.StreamDrmSettings
import com.streamvault.domain.model.resolveLiveKeyMap
import com.streamvault.core.navigation.PlaybackStartMode

import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.unit.dp
import androidx.compose.animation.*
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import com.streamvault.feature.playback.player.phone.LocalPlayerPhoneState
import com.streamvault.feature.playback.player.phone.PlayerPhoneState
import com.streamvault.feature.playback.player.phone.PlayerTouchLockLayer
import com.streamvault.feature.playback.player.phone.restartAutoHideOnTouch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.*
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.theme.*
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.LiveKeyAction
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.VideoFormat
import com.streamvault.domain.repository.EpgRepository
import com.streamvault.player.PlaybackState
import com.streamvault.player.PLAYER_TRACK_AUTO_ID
import com.streamvault.player.PlayerEngine
import com.streamvault.player.PlayerError
import com.streamvault.player.PlayerRenderSurfaceType
import com.streamvault.player.PlayerSurfaceResizeMode
import com.streamvault.player.PlayerTrack
import com.streamvault.player.TrackType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.feature.playback.api.PlaybackPictureInPictureState
import com.streamvault.feature.playback.api.ExternalPlaybackSubject
import com.streamvault.feature.playback.api.ExternalPlayerLaunchOutcome
import com.streamvault.feature.playback.api.PlaybackPlatformHost
import com.streamvault.feature.playback.api.PlaybackSingleStreamSaveContent
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.platform.ExactAlarmPromptDialog
import com.streamvault.core.ui.platform.RecordingConfirmDialog
import com.streamvault.core.ui.platform.rememberRecordingConfirmGate
import com.streamvault.core.ui.platform.rememberExactAlarmGate
import com.streamvault.core.ui.platform.rememberNotificationPermissionGate
import com.streamvault.feature.playback.player.overlay.ChannelInfoOverlay
import com.streamvault.feature.playback.player.overlay.CategoryListOverlay
import com.streamvault.feature.playback.player.overlay.ChannelListOverlay
import com.streamvault.feature.playback.player.overlay.DiagnosticsOverlay
import com.streamvault.feature.playback.player.overlay.EpgOverlay
import com.streamvault.feature.playback.player.overlay.PlayerErrorOverlay
import com.streamvault.feature.playback.player.overlay.PlayerNoticeBanner
import com.streamvault.feature.playback.player.overlay.PlayerResumePrompt
import com.streamvault.feature.playback.player.overlay.PlayerClosePlaybackConfirmation
import com.streamvault.feature.playback.player.overlay.PlayerScheduleByTimeDialog
import com.streamvault.feature.playback.player.overlay.PlayerScheduleByTimeLabels
import com.streamvault.feature.playback.player.overlay.PlayerAspectRatioToast
import com.streamvault.feature.playback.player.overlay.SeekFeedbackHost
import com.streamvault.feature.playback.player.overlay.PlayerBackButton
import com.streamvault.feature.playback.player.overlay.PlayerBackButtonPlacement
import com.streamvault.feature.playback.player.overlay.playerBackButtonPlacement
import com.streamvault.feature.playback.player.overlay.PlayerNumericInputOverlay
import com.streamvault.feature.playback.player.overlay.PlayerResolutionBadge
import com.streamvault.feature.playback.player.overlay.PlayerSleepTimerWarningOverlay
import com.streamvault.feature.playback.player.overlay.NextEpisodeCountdownOverlay
import com.streamvault.feature.playback.player.overlay.SkipChapterOverlay
import com.streamvault.feature.playback.player.LiveClockOverlay
import com.streamvault.feature.playback.player.phone.PlayerGestureLayer
import com.streamvault.feature.playback.player.phone.PlayerPhoneFrame
import com.streamvault.feature.playback.player.phone.PlayerPhoneLiveLowerArea
import com.streamvault.feature.playback.player.phone.PlayerPhoneVodLowerArea
import com.streamvault.feature.playback.player.phone.rememberPlayerOverlayPlacement
import com.streamvault.feature.playback.player.phone.rememberPlayerPictureInPictureControls
import com.streamvault.feature.playback.player.phone.runPictureInPictureAction
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.StremioPlaybackReference
import com.streamvault.core.navigation.StremioSubtitlePlaybackSource
import com.streamvault.core.ui.platform.launchPicker



private const val CLOSE_PLAYBACK_CONFIRM_GUARD_MS = 350L
private const val TRAKT_STATUS_BADGE_DURATION_MS = 3_000L

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun PlayerScreen(
    streamUrl: String,
    title: String,
    artworkUrl: String? = null,
    epgChannelId: String? = null,
    internalChannelId: Long = -1L,
    categoryId: Long? = null,
    providerId: Long? = null,
    isVirtual: Boolean = false,
    combinedProfileId: Long? = null,
    combinedSourceFilterProviderId: Long? = null,
    contentType: String = "LIVE",
    archiveStartMs: Long? = null,
    archiveEndMs: Long? = null,
    archiveTitle: String? = null,
    seriesId: Long? = null,
    seasonNumber: Int? = null,
    episodeNumber: Int? = null,
    episodeId: Long? = null,
    remoteContentId: String? = null,
    remoteSeriesId: String? = null,
    startMode: PlaybackStartMode = PlaybackStartMode.PROMPT,
    externalLaunchId: Long? = null,
    stremioPlaybackReference: StremioPlaybackReference? = null,
    stremioMediaRequestHeaders: Map<String, String> = emptyMap(),
    isSingleStream: Boolean = false,
    requestHeaders: Map<String, String> = emptyMap(),
    /** DRM the user gave for a single stream; null without DRM. */
    singleStreamDrm: StreamDrmSettings? = null,
    stremioInlineSubtitles: List<StremioSubtitlePlaybackSource> = emptyList(),
    returnDestination: AppDestination? = null,
    onBack: () -> Unit,
    onNavigate: ((AppDestination) -> Unit)? = null,
    onPlaybackCompleted: () -> Unit = onBack,
    playbackPlatformHost: PlaybackPlatformHost? = null,
    singleStreamSaveContent: PlaybackSingleStreamSaveContent? = null,
    splitScreenPlanner: @Composable (Channel, () -> Unit, () -> Unit) -> Unit = { _, _, _ -> },
    viewModel: PlayerViewModel = hiltViewModel()
) {
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val isTelevisionDevice = rememberIsTelevisionDevice()
    // The phone layouts replace the television channel panel with a passive banner (hidden on the upright page),
    // so Back must not spend a press on closing it there.
    val phonePlayerLayout = currentAppLayout().isPhone
    val appSpacing = LocalAppSpacing.current
    val sideOverlayWidth = if (screenWidth < 700.dp) {
        (screenWidth * 0.62f).coerceIn(220.dp, 300.dp)
    } else if (!isTelevisionDevice && screenWidth < 1280.dp) {
        (screenWidth * 0.4f).coerceIn(320.dp, 420.dp)
    } else {
        350.dp
    }
    val channelListOverlayWidth = if (isTelevisionDevice) {
        appSpacing.channelListOverlayWidth
    } else {
        sideOverlayWidth
    }
    val epgOverlayWidth = if (screenWidth < 700.dp) {
        (screenWidth * 0.68f).coerceIn(240.dp, 320.dp)
    } else if (!isTelevisionDevice && screenWidth < 1280.dp) {
        (screenWidth * 0.46f).coerceIn(360.dp, 500.dp)
    } else {
        400.dp
    }
    val notificationPermissionGate = rememberNotificationPermissionGate(
        onNotificationsBlocked = { message -> viewModel.showPlayerNotice(message = message) },
        reminderBlockedMessage = stringResource(R.string.notification_permission_reminder_required),
        recordingBlockedMessage = stringResource(R.string.notification_permission_recording_alert_required)
    )
    // Scheduled recordings only: "record now" needs no exact alarm.
    val exactAlarmGate = rememberExactAlarmGate()
    ExactAlarmPromptDialog(exactAlarmGate)
    val recordingConfirmGate = rememberRecordingConfirmGate()
    RecordingConfirmDialog(recordingConfirmGate)
    val stopRecording: () -> Unit = { viewModel.stopCurrentRecording(recordingConfirmGate) }
    val runScheduleAction: (() -> Unit) -> Unit = { action ->
        exactAlarmGate.runScheduleAction { notificationPermissionGate.runRecordingAction(action) }
    }
    val isInPictureInPictureMode = playbackPlatformHost
        ?.pictureInPictureMode
        ?.collectAsState(initial = false)
        ?.value
        ?: false
    val playerEngine by viewModel.activePlayerEngine.collectAsStateWithLifecycle()
    val playbackState by playerEngine.playbackState.collectAsStateWithLifecycle()
    val isPlaying by playerEngine.isPlaying.collectAsStateWithLifecycle()
    val castPlayback by viewModel.castPlayback.collectAsStateWithLifecycle()
    // What the transport controls act on. Picture-in-picture and the like stay with the phone's engine.
    val controlsIsPlaying = castPlayback?.isPlaying ?: isPlaying
    val renderSurfaceType by playerEngine.renderSurfaceType.collectAsStateWithLifecycle()
    val showControls by viewModel.showControls.collectAsStateWithLifecycle()
    val videoFormat by viewModel.videoFormat.collectAsStateWithLifecycle()
    val playerError by viewModel.playerError.collectAsStateWithLifecycle()
    val playbackResolutionUiState by viewModel.playbackResolutionUiState.collectAsStateWithLifecycle()
    val recoveringFromError by viewModel.recoveringFromError.collectAsStateWithLifecycle()
    // Not while another source is being tried: the panel would flash up and take the focus.
    val engineErrorVisible = playbackResolutionUiState == PlaybackResolutionUiState.Idle &&
        playbackState == PlaybackState.ERROR && !recoveringFromError
    val traktTrackingStatus by viewModel.playerTraktCoordinator.status.collectAsStateWithLifecycle()
    val currentChannel by viewModel.currentChannel.collectAsStateWithLifecycle()
    val autoPlayCountdown by viewModel.autoPlayCountdown.collectAsStateWithLifecycle()
    val skipChapter by viewModel.skipChapter.collectAsStateWithLifecycle()
    val resumePrompt by viewModel.resumePrompt.collectAsStateWithLifecycle()
    val playerPreferencesUiState by viewModel.playerPreferencesUiState.collectAsStateWithLifecycle()
    
    val isCatchUpPlayback by viewModel.isCatchUpPlayback.collectAsStateWithLifecycle()
    val onlineSubtitleSearchAvailable = !isCatchUpPlayback && contentType in setOf("VOD", "MOVIE", "SERIES_EPISODE")
    val showChannelListOverlay by viewModel.showChannelListOverlay.collectAsStateWithLifecycle()
    val showCategoryListOverlay by viewModel.showCategoryListOverlay.collectAsStateWithLifecycle()
    val showEpgOverlay by viewModel.showEpgOverlay.collectAsStateWithLifecycle()
    val displayChannelNumber by viewModel.displayChannelNumber.collectAsStateWithLifecycle()
    val showChannelInfoOverlay by viewModel.showChannelInfoOverlay.collectAsStateWithLifecycle()
    val channelInfoOverlayMode by viewModel.channelInfoOverlayMode.collectAsStateWithLifecycle()
    val aspectRatio by viewModel.aspectRatio.collectAsStateWithLifecycle()
    val aspectRatioContext = androidx.compose.ui.platform.LocalContext.current
    val aspectRatioChangeLabels = remember(viewModel, aspectRatioContext) {
        viewModel.aspectRatioChanges.map { aspectRatioContext.getString(it.labelRes) }
    }
    val aspectRatioName = stringResource(aspectRatio.labelRes)
    val showDiagnostics by viewModel.showDiagnostics.collectAsStateWithLifecycle()
    val playerNotice by viewModel.playerNotice.collectAsStateWithLifecycle()
    val preventStandbyDuringPlayback by viewModel.preventStandbyDuringPlayback.collectAsStateWithLifecycle()
    val sleepTimerExitEvent by viewModel.sleepTimerExitEvent.collectAsStateWithLifecycle()
    val playbackCompleted by viewModel.playbackCompleted.collectAsStateWithLifecycle()
    val playerPreferences by viewModel.playerPreferencesUiState.collectAsStateWithLifecycle()
    val pickerContext = androidx.compose.ui.platform.LocalContext.current
    val localSubtitlePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let(viewModel::loadLocalSrtSubtitle)
    }
    val pickLocalSubtitle: () -> Unit = {
        localSubtitlePicker.launchPicker(
            pickerContext,
            arrayOf(
                "application/x-subrip", "text/vtt", "text/x-ssa", "text/x-ass", "application/x-ass",
                "text/plain", "application/octet-stream"
            )
        )
    }

    DisposableEffect(viewModel) {
        onDispose { viewModel.clearSeekPreview() }
    }

    var modalState by remember { mutableStateOf(PlayerModalState()) }
    var channelInfoSubPanelOpen by remember { mutableStateOf(false) }
    // Remote Back is consumed here before the overlay's BackHandler sees it, so panel closes are signalled down.
    var channelInfoPanelCloseRequests by remember { mutableIntStateOf(0) }
    var showClosePlaybackConfirmation by rememberSaveable { mutableStateOf(false) }
    val connectionPrompt by viewModel.connectionPromptController.prompt.collectAsStateWithLifecycle()
    val castOpenPrompt by viewModel.castOpenPrompt.collectAsStateWithLifecycle()
    var showScheduleByTimeDialog by remember { mutableStateOf(false) }
    var showSaveDialog by rememberSaveable { mutableStateOf(false) }
    val canSaveSingleStream = isSingleStream && singleStreamSaveContent != null
    val openSaveDialog: (() -> Unit)? = if (canSaveSingleStream) ({ showSaveDialog = true }) else null
    var closePlaybackConfirmationOpenedAtMs by remember { mutableStateOf(0L) }
    var closeRequestedByStopKey by rememberSaveable { mutableStateOf(false) }
    var showTransientTraktStatus by remember { mutableStateOf(false) }

    LaunchedEffect(isInPictureInPictureMode) {
        if (isInPictureInPictureMode) {
            modalState = modalState.dismiss()
            showClosePlaybackConfirmation = false
        }
    }
    
    val focusRequester = remember { FocusRequester() }
    val channelListFocusRequester = remember { FocusRequester() }
    val categoryListFocusRequester = remember { FocusRequester() }
    val playButtonFocusRequester = remember { FocusRequester() }
    val vodPanelOpenerFocus = remember { VodPanelOpenerFocus() }
    val quickActionsFocusRequester = remember { FocusRequester() }
    val channelInfoFocusRequester = remember { FocusRequester() }
    val layoutDirection = LocalLayoutDirection.current
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val enterPictureInPicture = remember(playbackPlatformHost) {
        {
            playbackPlatformHost?.enterPictureInPicture()
            Unit
        }
    }

    val externalLaunchContext = androidx.compose.ui.platform.LocalContext.current
    val externalPlayerChooserTitle = stringResource(R.string.player_open_in_external_player)
    val leaveAfterExternalHandoff by androidx.compose.runtime.rememberUpdatedState(onBack)
    val externalLaunchScope = androidx.compose.runtime.rememberCoroutineScope()
    val launchExternalPlayer = remember(playbackPlatformHost, viewModel, externalLaunchContext) {
        var pendingLaunch: kotlinx.coroutines.Job? = null
        fun launchNow(
            request: ExternalPlayerLaunchRequest,
            fallbackToInternal: Boolean,
            playback: ExternalPlaybackSubject?
        ) {
            val outcome = playbackPlatformHost?.launchExternalPlayer(
                url = request.url,
                chooserTitle = externalPlayerChooserTitle.takeIf { request.showChooser },
                headers = request.headers,
                title = request.title,
                playback = playback
            ) ?: ExternalPlayerLaunchOutcome.NO_HANDLER
            when (outcome) {
                ExternalPlayerLaunchOutcome.LAUNCHED ->
                    if (leavesPlayerAfterExternalLaunch(outcome, fallbackToInternal)) {
                        viewModel.onAutomaticExternalHandoff()
                        leaveAfterExternalHandoff()
                    } else {
                        viewModel.handOffPlaybackToExternalPlayer()
                    }
                ExternalPlayerLaunchOutcome.NO_HANDLER -> {
                    viewModel.showPlayerNotice(
                        message = externalLaunchContext.getString(
                            if (fallbackToInternal) R.string.player_external_player_not_found_internal
                            else R.string.player_external_player_not_found
                        )
                    )
                    if (fallbackToInternal) viewModel.playResolvedStreamInternally()
                }
                ExternalPlayerLaunchOutcome.INVALID_URL,
                ExternalPlayerLaunchOutcome.FAILED -> {
                    viewModel.showPlayerNotice(
                        message = externalLaunchContext.getString(
                            if (fallbackToInternal) R.string.player_external_player_failed_internal
                            else R.string.player_external_player_failed
                        )
                    )
                    if (fallbackToInternal) viewModel.playResolvedStreamInternally()
                }
            }
        }
        { request: ExternalPlayerLaunchRequest, fallbackToInternal: Boolean ->
            // A second press while the history is read must not start a second player.
            if (pendingLaunch?.isActive != true) {
                pendingLaunch = externalLaunchScope.launch {
                    val playback = viewModel.externalPlaybackSubject(automaticHandoff = fallbackToInternal)
                    // The viewer may have moved to another item meanwhile.
                    if (request.requestVersion == viewModel.prepareRequestVersion) {
                        launchNow(request, fallbackToInternal, playback)
                    }
                }
            }
            Unit
        }
    }
    val externalLaunchRequest by viewModel.externalLaunchRequest.collectAsStateWithLifecycle()
    LaunchedEffect(externalLaunchRequest) {
        val request = externalLaunchRequest ?: return@LaunchedEffect
        viewModel.consumeExternalLaunchRequest(request)
        launchExternalPlayer(request, true)
    }
    val openExternalPlayerFromOverlay: (() -> Unit)? = playbackPlatformHost?.let {
        {
            // An explicit request from the overlay always lets the user pick the app unless
            // the setting says to use the default one.
            val showChooser = playerPreferences.externalPlaybackMode !=
                com.streamvault.domain.model.ExternalPlaybackMode.EXTERNAL_PLAYER
            viewModel.externalLaunchRequestFromOverlay(showChooser)?.let { launchExternalPlayer(it, false) }
            Unit
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocusSafely()
    }

    LaunchedEffect(traktTrackingStatus) {
        if (traktTrackingStatus == PlayerTraktTrackingStatus.HIDDEN) {
            showTransientTraktStatus = false
        } else {
            showTransientTraktStatus = true
            delay(TRAKT_STATUS_BADGE_DURATION_MS)
            showTransientTraktStatus = false
        }
    }

    // Buttons of the picture-in-picture window. A television has no such window and drops them.
    val pictureInPictureControls = rememberPlayerPictureInPictureControls(
        contentType, isCatchUpPlayback, isSingleStream, isPlaying
    )
    DisposableEffect(playbackPlatformHost, viewModel) {
        playbackPlatformHost?.setPictureInPictureActionHandler(viewModel::runPictureInPictureAction)
        onDispose { playbackPlatformHost?.setPictureInPictureActionHandler(null) }
    }

    LaunchedEffect(playbackPlatformHost, streamUrl, playbackState, isPlaying, videoFormat.width, videoFormat.height, videoFormat.pixelWidthHeightRatio, pictureInPictureControls) {
        playbackPlatformHost?.updatePictureInPictureState(
            PlaybackPictureInPictureState(
                enabled = streamUrl.isNotBlank()
                    && playbackState != PlaybackState.ERROR
                    && (isPlaying || playbackState == PlaybackState.READY || playbackState == PlaybackState.BUFFERING),
                isPlaying = isPlaying,
                videoWidth = videoFormat.width,
                videoHeight = videoFormat.height,
                pixelWidthHeightRatio = videoFormat.pixelWidthHeightRatio,
                controls = pictureInPictureControls
            )
        )
    }

    LaunchedEffect(playbackCompleted) {
        if (playbackCompleted) {
            viewModel.consumePlaybackCompleted()
            onPlaybackCompleted()
        }
    }

    LaunchedEffect(sleepTimerExitEvent) {
        if (sleepTimerExitEvent > 0) {
            viewModel.consumeSleepTimerExitEvent()
            onBack()
        }
    }

    val refreshRateMatchingEnabled by viewModel.refreshRateMatchingEnabled.collectAsStateWithLifecycle()
    val refreshRatePlaybackSpeed by playerEngine.playbackSpeed.collectAsStateWithLifecycle()
    val refreshRateCastState by viewModel.castControlsState.collectAsStateWithLifecycle()
    PlayerRefreshRateHost(
        engine = playerEngine,
        enabled = refreshRateMatchingEnabled,
        frameRate = videoFormat.frameRate,
        playbackSpeed = refreshRatePlaybackSpeed,
        playbackState = playbackState,
        pictureInPicture = isInPictureInPictureMode,
        casting = refreshRateCastState == CastConnectionState.CONNECTED || refreshRateCastState == CastConnectionState.CONNECTING
    )

    PlayerLifecycleHost(
        playbackPlatformHost = playbackPlatformHost,
        playbackState = playbackState,
        isPlaying = isPlaying,
        isInPictureInPictureMode = isInPictureInPictureMode,
        showControls = showControls,
        preventStandbyDuringPlayback = preventStandbyDuringPlayback,
        viewModel = viewModel,
        onFinishedInExternalPlayer = onBack
    )

    // Consolidated focus management for all overlays
    // A passive channel info overlay (shown after a channel change) takes no focus: the root keeps
    // it, so every key keeps its clear-screen meaning. Only an active one counts as a focus owner.
    val channelInfoActive = showChannelInfoOverlay && channelInfoOverlayMode == ChannelInfoOverlayMode.ACTIVE
    val channelInfoPassive = showChannelInfoOverlay && channelInfoOverlayMode == ChannelInfoOverlayMode.PASSIVE
    val liveOverlayVisible = contentType == "LIVE" && (showChannelListOverlay || showCategoryListOverlay || showEpgOverlay || channelInfoActive)
    val channelInfoOverlayVisible = contentType == "LIVE" && showChannelInfoOverlay
    val nextEpisodeCountdownVisible = !isInPictureInPictureMode && autoPlayCountdown != null
    // The error panel owns focus (its Retry button), so the root must not take it back.
    val errorOverlayVisible = playbackResolutionUiState is PlaybackResolutionUiState.Failure ||
        engineErrorVisible
    // Held here so that Back and the lock layer see the phone player's touch lock. A playback error suspends the
    // lock, so its buttons and Back can be used to get out.
    val playerPhoneState = remember { PlayerPhoneState() }
    val touchLockActive = playerPhoneState.locked && !errorOverlayVisible
    val anyOverlayVisible = liveOverlayVisible || nextEpisodeCountdownVisible || modalState.hasVisibleModal || showDiagnostics || showClosePlaybackConfirmation || connectionPrompt != null || castOpenPrompt != null || errorOverlayVisible
    val backButtonHasBlockingOverlay =
        (liveOverlayVisible && !channelInfoOverlayVisible) ||
            nextEpisodeCountdownVisible ||
            modalState.hasVisibleModal ||
            showDiagnostics ||
            resumePrompt.show ||
            castOpenPrompt != null ||
            playbackResolutionUiState != PlaybackResolutionUiState.Idle ||
            playbackState == PlaybackState.ERROR
    val backButtonPlacement = playerBackButtonPlacement(
        mode = playerPreferencesUiState.backButtonVisibility,
        controlsVisible = showControls,
        hasBlockingOverlay = backButtonHasBlockingOverlay,
        isInPictureInPictureMode = isInPictureInPictureMode,
        channelInfoOverlayVisible = channelInfoOverlayVisible
    )

    LaunchedEffect(contentType, showCategoryListOverlay, showChannelListOverlay, showEpgOverlay, channelInfoActive) {
        if (contentType == "LIVE" && (showCategoryListOverlay || showChannelListOverlay || showEpgOverlay || channelInfoActive)) {
            // Give overlays a moment to animate in before requesting focus
            delay(150)
            when {
                showCategoryListOverlay -> categoryListFocusRequester.requestFocusSafely(tag = "PlayerScreen", target = "Category list overlay")
                showChannelListOverlay -> channelListFocusRequester.requestFocusSafely(tag = "PlayerScreen", target = "Channel list overlay")
                channelInfoActive -> channelInfoFocusRequester.requestFocusSafely(tag = "PlayerScreen", target = "Channel info overlay")
            }
        }
    }

    LaunchedEffect(anyOverlayVisible) {
        if (!anyOverlayVisible) {
            // Restore focus to main player when all overlays are gone
            focusRequester.requestFocusSafely(tag = "PlayerScreen", target = "Player root")
        }
    }

    LaunchedEffect(
        playbackState,
        videoFormat.width,
        videoFormat.height,
        videoFormat.bitrate,
        videoFormat.frameRate,
        currentChannel?.selectedVariantId
    ) {
        viewModel.recordLiveVariantObservation(playbackState, videoFormat)
    }

    PlayerTopLevelModalHost(
        viewModel = viewModel,
        isInPictureInPictureMode = isInPictureInPictureMode,
        showProgramHistory = modalState.showProgramHistory,
        onDismissProgramHistory = { modalState = modalState.dismiss() },
        onSelectProgramHistory = { program ->
            viewModel.playCatchUp(program)
            modalState = modalState.dismiss()
        },
        showSplitDialog = modalState.showSplitDialog,
        currentChannel = currentChannel,
        onDismissSplitDialog = { modalState = modalState.dismiss() },
        splitScreenPlanner = splitScreenPlanner,
        onLaunchMultiView = {
            modalState = modalState.dismiss()
            viewModel.handOffPlaybackToMultiView()
            onNavigate?.invoke(AppDestination.MultiView)
        }
    )

    val prepareIdentity = buildPlayerPrepareIdentity(
        streamUrl = streamUrl,
        epgChannelId = epgChannelId,
        internalChannelId = internalChannelId,
        categoryId = categoryId,
        providerId = providerId,
        isVirtual = isVirtual,
        combinedProfileId = combinedProfileId,
        combinedSourceFilterProviderId = combinedSourceFilterProviderId,
        contentType = contentType,
        archiveStartMs = archiveStartMs,
        archiveEndMs = archiveEndMs,
        stremioPlaybackReference = stremioPlaybackReference,
        stremioMediaRequestHeaders = stremioMediaRequestHeaders,
        isSingleStream = isSingleStream,
        requestHeaders = requestHeaders,
        singleStreamDrm = singleStreamDrm,
        stremioInlineSubtitles = stremioInlineSubtitles
    )

    LaunchedEffect(prepareIdentity, startMode, externalLaunchId) {
        // Re-entering composition for the same route resumes what is on screen (a zapped channel,
        // an auto-advanced episode) instead of restarting the route's original item.
        viewModel.prepareFromRoute(
            routeKey = Triple(prepareIdentity, startMode, externalLaunchId),
            contentType = contentType,
            channelId = internalChannelId,
            providerId = providerId ?: -1,
            categoryId = categoryId ?: -1,
            castTarget = buildCastOpenTarget(
                streamUrl = streamUrl,
                contentType = contentType,
                internalChannelId = internalChannelId,
                seriesId = seriesId,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                archiveStartMs = archiveStartMs,
                archiveEndMs = archiveEndMs,
                startMode = startMode,
                stremioPlaybackReference = stremioPlaybackReference,
                isSingleStream = isSingleStream,
                hasScopedHeaders = requestHeaders.isNotEmpty() || stremioMediaRequestHeaders.isNotEmpty(),
                hasDrm = isSingleStream && singleStreamDrm != null
            )
        ) {
            viewModel.prepare(
                streamUrl = streamUrl,
                epgChannelId = epgChannelId,
                internalChannelId = internalChannelId,
                categoryId = categoryId ?: -1,
                providerId = providerId ?: -1,
                isVirtual = isVirtual,
                combinedProfileId = combinedProfileId,
                combinedSourceFilterProviderId = combinedSourceFilterProviderId,
                contentType = contentType,
                title = title,
                artworkUrl = artworkUrl,
                archiveStartMs = archiveStartMs,
                archiveEndMs = archiveEndMs,
                archiveTitle = archiveTitle,
                seriesId = seriesId,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                episodeId = episodeId,
                remoteContentId = remoteContentId,
                remoteSeriesId = remoteSeriesId,
                startMode = startMode,
                stremioPlaybackReference = stremioPlaybackReference,
                stremioMediaRequestHeaders = stremioMediaRequestHeaders,
                isSingleStream = isSingleStream,
                requestHeaders = requestHeaders,
                singleStreamDrm = singleStreamDrm,
                stremioInlineSubtitles = stremioInlineSubtitles
            )
        }
    }

    LaunchedEffect(title, artworkUrl, archiveTitle, seriesId, seasonNumber, episodeNumber, prepareIdentity) {
        viewModel.updatePreparedRouteMetadata(
            title = title,
            artworkUrl = artworkUrl,
            contentType = contentType,
            providerId = providerId ?: -1L,
            internalChannelId = internalChannelId,
            archiveStartMs = archiveStartMs,
            archiveEndMs = archiveEndMs,
            archiveTitle = archiveTitle,
            seriesId = seriesId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber
        )
    }

    LaunchedEffect(showControls) {
        if (showControls) {
            delay(100)
            if (contentType == "LIVE") {
                quickActionsFocusRequester.requestFocusSafely(tag = "PlayerScreen", target = "Player quick actions")
            } else {
                playButtonFocusRequester.requestFocusSafely(tag = "PlayerScreen", target = "Player transport")
            }
        } else {
            viewModel.cancelControlsAutoHide()
            focusRequester.requestFocusSafely(tag = "PlayerScreen", target = "Player root")
        }
    }

    LaunchedEffect(modalState.active, showControls, contentType) {
        if (modalState.active == null && showControls) {
            delay(100)
            if (contentType == "LIVE") {
                quickActionsFocusRequester.requestFocusSafely(
                    tag = "PlayerScreen",
                    target = "Player quick actions after modal"
                )
            } else if (!vodPanelOpenerFocus.restore()) {
                playButtonFocusRequester.requestFocusSafely(
                    tag = "PlayerScreen",
                    target = "Player transport after modal"
                )
            }
        } else if (modalState.active == null) {
            // Controls hidden while the panel closed: the next show must start on play/pause, not a stale opener.
            vodPanelOpenerFocus.forget()
        }
    }

    LaunchedEffect(showControls, modalState) {
        if (!showControls) {
            viewModel.cancelControlsAutoHide()
        } else if (modalState.hasVisibleModal) {
            viewModel.cancelControlsAutoHide()
        } else {
            viewModel.hideControlsAfterDelay()
        }
    }

    val handlePlayerNoticeAction: (PlayerNoticeAction) -> Unit = remember(returnDestination, onNavigate) {
        { action ->
            if (action == PlayerNoticeAction.OPEN_GUIDE && returnDestination != null && onNavigate != null) {
                viewModel.dismissPlayerNotice()
                onNavigate(returnDestination)
            } else {
                viewModel.runPlayerNoticeAction(action)
            }
        }
    }

    RetryOnNetworkReturn(active = engineErrorVisible && isCuredByNetworkReturn(playerError)) {
        handlePlayerNoticeAction(PlayerNoticeAction.RETRY)
    }

    fun openClosePlaybackConfirmation() {
        closePlaybackConfirmationOpenedAtMs = System.currentTimeMillis()
        closeRequestedByStopKey = false
        showClosePlaybackConfirmation = true
    }

    fun closePlayback() {
        if (closeRequestedByStopKey) viewModel.stopPlaybackByViewer()
        onBack()
    }

    // Stop still asks first when the viewer wants that; a second Stop confirms.
    fun handleStopKey() {
        // Nothing plays behind the cast question: there is nothing to confirm.
        if (castOpenPrompt != null) {
            onBack()
        } else if (playerPreferences.confirmClosePlayback && !showClosePlaybackConfirmation) {
            openClosePlaybackConfirmation()
            closeRequestedByStopKey = true
        } else {
            closeRequestedByStopKey = true
            showClosePlaybackConfirmation = false
            closePlayback()
        }
    }

    // With nothing focused the Stop key never reaches the key handlers below.
    androidx.compose.runtime.SideEffect { playbackPlatformHost?.setStopKeyHandler { handleStopKey() } }
    androidx.compose.runtime.DisposableEffect(playbackPlatformHost) {
        onDispose { playbackPlatformHost?.setStopKeyHandler(null) }
    }

    // The BACK press that opens the confirmation can still deliver a tail event
    // (for example the matching ACTION_UP, or a back callback for the same
    // press) to the freshly shown dialog. Ignore cancels that arrive within the
    // same press window so a single BACK opens the dialog instead of toggling it.
    fun dismissClosePlaybackConfirmation() {
        if (System.currentTimeMillis() - closePlaybackConfirmationOpenedAtMs < CLOSE_PLAYBACK_CONFIRM_GUARD_MS) {
            return
        }
        showClosePlaybackConfirmation = false
    }

    val handleBackPress: () -> Unit = {
            when (playerBackActionAtEvent {
                PlayerBackNavigationState(
                    hasCastOpenPrompt = castOpenPrompt != null,
                    hasConnectionPrompt = connectionPrompt != null,
                    showClosePlaybackConfirmation = showClosePlaybackConfirmation,
                    touchLocked = playerPhoneState.locked && !errorOverlayVisible,
                    hasPendingNumericChannelInput = viewModel.hasPendingNumericChannelInput(),
                    hasAutoPlayCountdown = autoPlayCountdown != null,
                    hasPlayerNotice = playerNotice != null,
                    showProgramHistory = modalState.showProgramHistory,
                    showSplitDialog = modalState.showSplitDialog,
                    showEpisodePicker = modalState.showEpisodePicker,
                    showChapterSelection = modalState.showChapterSelection,
                    showPlaybackSettings = modalState.showPlaybackSettings,
                    showSpeedSelection = modalState.showSpeedSelection,
                    showAudioVideoOffsetDialog = modalState.showAudioVideoOffsetDialog,
                    showSubtitleOffsetDialog = modalState.showSubtitleOffsetDialog,
                    showStopPlaybackTimerDialog = modalState.showStopPlaybackTimerDialog,
                    showIdleStandbyTimerDialog = modalState.showIdleStandbyTimerDialog,
                    hasTrackSelection = modalState.trackSelection != null,
                    showSubtitleSearch = modalState.showSubtitleSearch,
                    showVariantSelection = modalState.showVariantSelection,
                    showDiagnostics = showDiagnostics,
                    showChannelInfoOverlay = showChannelInfoOverlay && !phonePlayerLayout,
                    channelInfoSubPanelOpen = channelInfoSubPanelOpen,
                    showChannelListOverlay = showChannelListOverlay,
                    showCategoryListOverlay = showCategoryListOverlay,
                    showEpgOverlay = showEpgOverlay,
                    showControls = showControls
                )
            }) {
                PlayerBackAction.LEAVE_CAST_QUESTION -> onBack()
                PlayerBackAction.ANSWER_CONNECTION_PROMPT -> viewModel.connectionPromptController.onBack()
                PlayerBackAction.SHOW_UNLOCK_BUTTON -> playerPhoneState.showUnlockButton()
                PlayerBackAction.CLEAR_NUMERIC_CHANNEL_INPUT -> viewModel.clearNumericChannelInput()
                PlayerBackAction.CANCEL_AUTO_PLAY -> viewModel.cancelAutoPlay()
                PlayerBackAction.DISMISS_PLAYER_NOTICE -> viewModel.dismissPlayerNotice()
                PlayerBackAction.CLOSE_PROGRAM_HISTORY -> modalState = modalState.dismiss()
                PlayerBackAction.CLOSE_SPLIT_DIALOG -> modalState = modalState.dismiss()
                PlayerBackAction.CLOSE_EPISODE_PICKER -> modalState = modalState.dismiss()
                PlayerBackAction.CLOSE_CHAPTER_SELECTION -> modalState = modalState.dismiss()
                PlayerBackAction.CLOSE_PLAYBACK_SETTINGS -> modalState = modalState.dismiss()
                PlayerBackAction.CLOSE_SPEED_SELECTION -> modalState = modalState.dismiss()
                PlayerBackAction.CLOSE_AUDIO_VIDEO_OFFSET_DIALOG -> {
                    modalState = modalState.dismiss()
                    viewModel.dismissAudioVideoOffsetPreview()
                }
                PlayerBackAction.CLOSE_SUBTITLE_OFFSET_DIALOG -> modalState = modalState.dismiss()
                PlayerBackAction.CLOSE_STOP_PLAYBACK_TIMER -> modalState = modalState.dismiss()
                PlayerBackAction.CLOSE_IDLE_STANDBY_TIMER -> modalState = modalState.dismiss()
                PlayerBackAction.CLOSE_VARIANT_SELECTION -> modalState = modalState.dismiss()
                PlayerBackAction.CLOSE_TRACK_SELECTION -> modalState = modalState.dismiss()
                PlayerBackAction.CLOSE_SUBTITLE_SEARCH -> {
                    viewModel.cancelExternalSubtitleSearch()
                    modalState = modalState.dismiss()
                }
                PlayerBackAction.TOGGLE_DIAGNOSTICS -> viewModel.toggleDiagnostics()
                PlayerBackAction.CLOSE_CHANNEL_INFO_PANEL -> channelInfoPanelCloseRequests++
                PlayerBackAction.CLOSE_CHANNEL_INFO -> viewModel.closeChannelInfoOverlay()
                PlayerBackAction.CLOSE_LIVE_OVERLAYS -> viewModel.closeOverlays()
                PlayerBackAction.TOGGLE_CONTROLS -> viewModel.toggleControls()
                PlayerBackAction.CANCEL_CLOSE_PLAYBACK -> dismissClosePlaybackConfirmation()
                PlayerBackAction.NAVIGATE_BACK -> {
                    if (playerPreferences.confirmClosePlayback) {
                        openClosePlaybackConfirmation()
                    } else {
                        onBack()
                    }
                }
            }
    }

    // Always on: with predictive back (Android 16) no Back key reaches the key handlers, not even
    // while the resume question is open.
    BackHandler {
        handleBackPress()
    }

    val playerInputState = {
        PlayerInputState(
            contentType = contentType,
            isCatchUpPlayback = isCatchUpPlayback,
            isRtl = isRtl,
            nextEpisodeCountdownVisible = nextEpisodeCountdownVisible,
            showChannelListOverlay = showChannelListOverlay,
            showCategoryListOverlay = showCategoryListOverlay,
            showEpgOverlay = showEpgOverlay,
            showChannelInfoOverlay = showChannelInfoOverlay,
            channelInfoSubPanelOpen = channelInfoSubPanelOpen,
            showDiagnostics = showDiagnostics,
            showTrackSelection = modalState.trackSelection != null,
            showVariantSelection = modalState.showVariantSelection,
            showSpeedSelection = modalState.showSpeedSelection,
            showAudioVideoOffsetDialog = modalState.showAudioVideoOffsetDialog,
            showSubtitleOffsetDialog = modalState.showSubtitleOffsetDialog,
            showStopPlaybackTimerDialog = modalState.showStopPlaybackTimerDialog,
            showIdleStandbyTimerDialog = modalState.showIdleStandbyTimerDialog,
            showProgramHistory = modalState.showProgramHistory,
            showSplitDialog = modalState.showSplitDialog,
            showEpisodePicker = modalState.showEpisodePicker,
            showControls = showControls,
            hasPendingNumericChannelInput = viewModel.hasPendingNumericChannelInput(),
            canOpenEpisodePicker = contentType == "SERIES_EPISODE" &&
                viewModel.currentSeries.value?.seasons.sanitizedForPlayer()
                    ?.any { it.episodes.isNotEmpty() } == true,
            showClosePlaybackConfirmation = showClosePlaybackConfirmation,
            showConnectionPrompt = connectionPrompt != null || castOpenPrompt != null,
            showResumePrompt = resumePrompt.show,
            showErrorOverlay = errorOverlayVisible,
            channelInfoPassive = channelInfoPassive,
            liveRemoteLayout = playerPreferences.liveRemoteLayout,
            phoneControls = phonePlayerLayout
        )
    }

    val liveKeyMap = remember(playerPreferences.liveRemoteLayout, isRtl) {
        resolveLiveKeyMap(playerPreferences.liveRemoteLayout, isRtl)
    }

    // Tells a tap from a hold on Live TV panel keys that have a hold action (see LiveHoldGate).
    val liveHoldGate = remember { LiveHoldGate() }
    LaunchedEffect(anyOverlayVisible, showControls) {
        if (anyOverlayVisible || showControls) liveHoldGate.cancelPendingTap()
    }
    val runLiveHoldVerdict: (LiveHoldVerdict) -> Boolean = { verdict ->
        when (verdict) {
            LiveHoldVerdict.NotGated -> false
            LiveHoldVerdict.Swallow -> true
            is LiveHoldVerdict.RunTap -> {
                when (verdict.action) {
                    PlayerInputAction.OpenChannelList -> viewModel.openChannelListOverlay()
                    PlayerInputAction.OpenEpg -> viewModel.openEpgOverlay()
                    PlayerInputAction.ZapToLastChannelOrNotify -> viewModel.zapToLastChannelOrNotify()
                    PlayerInputAction.OpenCategoryList -> viewModel.openCategoryListOverlay()
                    PlayerInputAction.OpenAudioTracks ->
                        modalState = modalState.open(PlayerModal.TrackSelection(TrackType.AUDIO))
                    PlayerInputAction.OpenSubtitleTracks ->
                        modalState = modalState.open(PlayerModal.TrackSelection(TrackType.TEXT))
                    else -> Unit
                }
                true
            }
            is LiveHoldVerdict.RunHold -> {
                when (verdict.action) {
                    LiveKeyAction.NONE -> Unit
                    LiveKeyAction.CHANNEL_LIST -> viewModel.openChannelListOverlay()
                    LiveKeyAction.GUIDE -> viewModel.openEpgOverlay()
                    LiveKeyAction.LAST_CHANNEL -> viewModel.zapToLastChannelOrNotify()
                    LiveKeyAction.CATEGORIES -> viewModel.openCategoryListOverlay()
                    LiveKeyAction.AUDIO_TRACK ->
                        modalState = modalState.open(PlayerModal.TrackSelection(TrackType.AUDIO))
                    LiveKeyAction.SUBTITLES ->
                        modalState = modalState.open(PlayerModal.TrackSelection(TrackType.TEXT))
                }
                true
            }
        }
    }

    // Television values on a television and on a tablet on its side; tighter ones in the phone layouts.
    val overlayPlacement = rememberPlayerOverlayPlacement()
    // Phones and tablets: an upright window puts the video in a band at the top with a page under it. A
    // television gets the content below with nothing around it.
    PlayerPhoneFrame(
        isInPictureInPictureMode = isInPictureInPictureMode,
        rotateOnStart = viewModel.phoneRotateOnPlaybackStart,
        state = playerPhoneState,
        lowerContent = {
            if (contentType == "LIVE") {
                PlayerPhoneLiveLowerArea(
                    viewModel = viewModel,
                    currentChannel = currentChannel,
                    internalChannelId = internalChannelId,
                    displayChannelNumber = displayChannelNumber,
                    onOpenArchive = { modalState = modalState.open(PlayerModal.ProgramHistory) }
                )
            } else {
                PlayerPhoneVodLowerArea(
                    viewModel = viewModel,
                    title = title,
                    contentType = contentType,
                    onOpenSubtitleTracks = { modalState = modalState.open(PlayerModal.TrackSelection(TrackType.TEXT)) },
                    onOpenAudioTracks = { modalState = modalState.open(PlayerModal.TrackSelection(TrackType.AUDIO)) },
                    onOpenPlaybackSettings = { modalState = modalState.open(PlayerModal.PlaybackSettings) },
                    onOpenChapters = { modalState = modalState.open(PlayerModal.ChapterSelection) }
                )
            }
        }
    ) {
    // The phone controls let touches on their empty areas through to the gesture layer, so the auto-hide countdown
    // is restarted here, on the parent of both.
    val phoneState = LocalPlayerPhoneState.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (phoneState != null) {
                    Modifier.restartAutoHideOnTouch {
                        if (!phoneState.sheetOpen && !phoneState.gestureActive && !modalState.hasVisibleModal) {
                            viewModel.notifyUserActivity()
                            viewModel.refreshControlsAutoHide()
                        }
                    }
                } else {
                    Modifier
                }
            )
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusProperties {
                // Only allow focus on the main background when no overlays are active
                canFocus = !anyOverlayVisible && !showControls
            }
            .focusable()
            .pointerInput(contentType, anyOverlayVisible, showControls) {
                detectTapGestures {
                    viewModel.notifyUserActivity()
                    when {
                        anyOverlayVisible -> return@detectTapGestures
                        showControls -> viewModel.toggleControls()
                        contentType == "LIVE" && !isCatchUpPlayback ->
                            viewModel.openChannelInfoOverlay(ChannelInfoOverlayMode.ACTIVE)
                        else -> viewModel.toggleControls()
                    }
                }
            }
            // --- Key handler ownership ---
            // onPreviewKeyEvent (top-down): DPAD_UP, DPAD_DOWN, CHANNEL_UP, CHANNEL_DOWN
            //   for live-TV channel zapping when no overlay/dialog is open. Fires BEFORE
            //   child composables see the event, so overlays that consume DPAD_UP/DOWN
            //   internally get priority (early returns above).
            // onKeyEvent (bottom-up): all other keys ג€” DPAD_CENTER, BACK, MEDIA_*,
            //   numeric digits, MUTE, GUIDE, INFO, MENU, and the CHANNEL_UP/DOWN
            //   fallback for non-LIVE content types or when channelInfoSubPanelOpen.
            // CHANNEL_UP/DOWN appear in BOTH handlers. onPreviewKeyEvent intercepts them
            // first for live content with no sub-panel; onKeyEvent handles the remaining
            // cases (non-LIVE content, sub-panel open). This is intentional ג€” the preview
            // handler returns false for those remaining cases, letting onKeyEvent run.
            .onPreviewKeyEvent { event ->
                val nativeEvent = event.nativeKeyEvent
                val inputKey = playerInputKey(nativeEvent)
                when (nativeEvent.action) {
                    KeyEvent.ACTION_UP ->
                        return@onPreviewKeyEvent runLiveHoldVerdict(liveHoldGate.onKeyUp(inputKey.liveArrow()))
                    KeyEvent.ACTION_DOWN -> Unit
                    else -> return@onPreviewKeyEvent false
                }
                viewModel.notifyUserActivity()
                val inputState = playerInputState()
                // Every key-down goes through the gate: another key abandons a pending press.
                val holdVerdict = liveHoldGate.onKeyDown(
                    arrow = inputKey.liveArrow(),
                    repeatCount = nativeEvent.repeatCount,
                    isLongPress = nativeEvent.isLongPress,
                    request = if (!anyOverlayVisible && !showControls) liveHoldRequest(inputState, inputKey) else null
                )
                if (holdVerdict != LiveHoldVerdict.NotGated) {
                    return@onPreviewKeyEvent runLiveHoldVerdict(holdVerdict)
                }
                val decision = playerPreviewInputDecision(
                    state = inputState,
                    key = inputKey
                )
                if (decision.notifyLiveOverlayInteraction) {
                    viewModel.onLiveOverlayInteraction()
                }
                when (decision.action) {
                    PlayerInputAction.PlayNext -> {
                        viewModel.stepLiveChannelFromKey(1, event.nativeKeyEvent.repeatCount > 0)
                        true
                    }
                    PlayerInputAction.PlayPrevious -> {
                        viewModel.stepLiveChannelFromKey(-1, event.nativeKeyEvent.repeatCount > 0)
                        true
                    }
                    else -> false
                }
            }
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) {
                    return@onKeyEvent false
                }
                viewModel.notifyUserActivity()
                val decision = playerInputDecisionAtEvent(
                    stateProvider = playerInputState,
                    key = playerInputKey(event.nativeKeyEvent)
                )
                if (decision.notifyLiveOverlayInteraction) {
                    viewModel.onLiveOverlayInteraction()
                }
                when (val action = decision.action) {
                    PlayerInputAction.Pass -> false
                    PlayerInputAction.Consume -> true
                    PlayerInputAction.CancelAutoPlay -> {
                        viewModel.cancelAutoPlay()
                        true
                    }
                    PlayerInputAction.DismissAudioVideoOffset -> {
                        modalState = modalState.dismiss()
                        viewModel.dismissAudioVideoOffsetPreview()
                        true
                    }
                    PlayerInputAction.DismissSubtitleOffset -> {
                        modalState = modalState.dismiss()
                        true
                    }
                    PlayerInputAction.CloseSpeedSelection -> {
                        modalState = modalState.dismiss()
                        true
                    }
                    PlayerInputAction.CloseVariantSelection -> {
                        modalState = modalState.dismiss()
                        true
                    }
                    PlayerInputAction.CloseStopIdleTimersAndTrackSelection -> {
                        modalState = modalState.dismiss()
                        true
                    }
                    PlayerInputAction.CommitNumericChannelInput -> {
                        viewModel.commitNumericChannelInput()
                        true
                    }
                    PlayerInputAction.OpenChannelInfo -> {
                        viewModel.openChannelInfoOverlay(ChannelInfoOverlayMode.ACTIVE)
                        true
                    }
                    PlayerInputAction.CloseChannelInfoPanel -> {
                        channelInfoPanelCloseRequests++
                        true
                    }
                    PlayerInputAction.CloseChannelInfo -> {
                        viewModel.closeChannelInfoOverlay()
                        true
                    }
                    PlayerInputAction.OpenChannelList -> {
                        viewModel.openChannelListOverlay()
                        true
                    }
                    PlayerInputAction.OpenCategoryList -> {
                        viewModel.openCategoryListOverlay()
                        true
                    }
                    PlayerInputAction.OpenEpg -> {
                        viewModel.openEpgOverlay()
                        true
                    }
                    PlayerInputAction.SeekBackward -> {
                        viewModel.seekBackward()
                        true
                    }
                    PlayerInputAction.SeekForward -> {
                        viewModel.seekForward()
                        true
                    }
                    PlayerInputAction.ToggleControls -> {
                        viewModel.toggleControls()
                        true
                    }
                    PlayerInputAction.TogglePlayback -> {
                        if (controlsIsPlaying) viewModel.pause() else viewModel.play()
                        true
                    }
                    PlayerInputAction.Play -> {
                        viewModel.play()
                        true
                    }
                    PlayerInputAction.Pause -> {
                        viewModel.pause()
                        true
                    }
                    PlayerInputAction.PlayNextEpisode -> {
                        viewModel.playNextEpisodeNow()
                        true
                    }
                    PlayerInputAction.ToggleMute -> {
                        viewModel.toggleMute()
                        true
                    }
                    PlayerInputAction.PlayNext -> {
                        viewModel.stepLiveChannelFromKey(1, event.nativeKeyEvent.repeatCount > 0)
                        true
                    }
                    PlayerInputAction.PlayPrevious -> {
                        viewModel.stepLiveChannelFromKey(-1, event.nativeKeyEvent.repeatCount > 0)
                        true
                    }
                    PlayerInputAction.ZapToLastChannel -> {
                        viewModel.zapToLastChannel()
                        true
                    }
                    PlayerInputAction.ZapToLastChannelOrNotify -> {
                        viewModel.zapToLastChannelOrNotify()
                        true
                    }
                    PlayerInputAction.OpenAudioTracks -> {
                        modalState = modalState.open(PlayerModal.TrackSelection(TrackType.AUDIO))
                        true
                    }
                    PlayerInputAction.OpenSubtitleTracks -> {
                        modalState = modalState.open(PlayerModal.TrackSelection(TrackType.TEXT))
                        true
                    }
                    PlayerInputAction.ShowEpisodePicker -> {
                        modalState = modalState.open(PlayerModal.EpisodePicker)
                        true
                    }
                    is PlayerInputAction.InputNumericDigit -> {
                        viewModel.inputNumericChannelDigit(action.digit)
                        true
                    }
                    PlayerInputAction.DelegateBack -> {
                        handleBackPress()
                        true
                    }
                    PlayerInputAction.CancelClosePlayback -> {
                        dismissClosePlaybackConfirmation()
                        true
                    }
                    PlayerInputAction.StopPlayback -> {
                        // A held key must not answer the question it has just opened.
                        if (event.nativeKeyEvent.repeatCount == 0) handleStopKey()
                        true
                    }
                }
            }
    ) {
        // ExoPlayer Video Surface
        PlayerVideoSurface(
            playerEngine = playerEngine,
            resizeMode = aspectRatio.toPlayerSurfaceResizeMode(),
            surfaceType = renderSurfaceType,
            modifier = Modifier.fillMaxSize()
        )

        // Touch gestures for the phone layouts; composes nothing on a television or a tablet on its side.
        PlayerGestureLayer(
            viewModel = viewModel,
            playerEngine = playerEngine,
            contentType = contentType,
            isCatchUpPlayback = isCatchUpPlayback,
            isSingleStream = isSingleStream,
            isPlaying = controlsIsPlaying,
            showControls = showControls,
            // The channel banner is not a reason to swallow a tap: the tap opens the controls over it.
            anyOverlayVisible = anyOverlayVisible && !(channelInfoOverlayVisible &&
                !showChannelListOverlay && !showCategoryListOverlay && !showEpgOverlay &&
                !nextEpisodeCountdownVisible && !showDiagnostics && !errorOverlayVisible),
            modifier = Modifier.fillMaxSize()
        )

        if (backButtonPlacement == PlayerBackButtonPlacement.STANDALONE) {
            PlayerBackButton(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(18.dp)
            )
        }

        // Buffering indicator
        if (playbackState == PlaybackState.BUFFERING) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 64.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Row(
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        color = Primary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.player_buffering),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = playerNotice != null && !(playbackState == PlaybackState.BUFFERING && playerNotice?.isRetryNotice == false),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = overlayPlacement.noticeTop)
        ) {
            PlayerNoticeBanner(
                notice = playerNotice,
                onDismiss = viewModel::dismissPlayerNotice,
                onAction = handlePlayerNoticeAction
            )
        }

        PlayerRecordingIndicatorHost(
            viewModel = viewModel,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 18.dp, top = 18.dp)
        )

        AnimatedVisibility(
            visible = traktTrackingStatus != PlayerTraktTrackingStatus.HIDDEN &&
                (showControls || showTransientTraktStatus) && !isInPictureInPictureMode,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(250)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 18.dp, top = 70.dp)
        ) {
            PlayerTraktStatusOverlay(status = traktTrackingStatus)
        }

        when (val resolutionState = playbackResolutionUiState) {
            PlaybackResolutionUiState.Resolving -> Box(
                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.82f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CircularProgressIndicator(color = Primary)
                    Text(
                        text = stringResource(R.string.player_preparing_playback),
                        color = Color.White,
                    )
                }
            }
            is PlaybackResolutionUiState.Failure -> PlayerErrorOverlay(
                playerError = PlayerError.SourceError(resolutionState.message),
                contentType = contentType,
                hasAlternateStream = resolutionState.duringPlayback && viewModel.hasAlternateStream(),
                hasLastChannel = resolutionState.duringPlayback && viewModel.hasLastChannel(),
                onAction = handlePlayerNoticeAction,
                onBack = onBack
            )
            PlaybackResolutionUiState.Idle -> Unit
        }

        // Engine error overlay
        if (engineErrorVisible) {
            PlayerErrorOverlay(
                playerError = playerError,
                contentType = contentType,
                hasAlternateStream = viewModel.hasAlternateStream(),
                hasLastChannel = viewModel.hasLastChannel(),
                onAction = handlePlayerNoticeAction,
                onBack = onBack
            )
        }

        if (shouldShowPlayerClock(
                contentType = contentType,
                isCatchUpPlayback = isCatchUpPlayback,
                isInPictureInPictureMode = isInPictureInPictureMode,
                liveEnabled = playerPreferences.liveClockEnabled,
                movieEnabled = playerPreferences.movieClockEnabled,
                seriesEnabled = playerPreferences.seriesClockEnabled
            )
        ) {
            LiveClockOverlay(
                timeFormat = playerPreferences.timeFormat,
                position = playerPreferences.liveClockPosition,
                size = playerPreferences.liveClockSize,
                font = playerPreferences.liveClockFont,
                modifier = Modifier.padding(24.dp)
            )
        }

        PlayerControlsOverlayHost(
            playerEngine = playerEngine,
            viewModel = viewModel,
            visible = showControls,
            title = title,
            contentType = contentType,
            isCatchUpPlayback = isCatchUpPlayback,
            onlineSubtitleSearchAvailable = onlineSubtitleSearchAvailable,
            isPlaying = controlsIsPlaying,
            currentChannel = currentChannel,
            currentChannelName = currentChannel?.name,
            displayChannelNumber = displayChannelNumber,
            aspectRatioLabel = aspectRatioName,
            playButtonFocusRequester = playButtonFocusRequester,
            vodPanelOpenerFocus = vodPanelOpenerFocus,
            quickActionsFocusRequester = quickActionsFocusRequester,
            modifier = Modifier.fillMaxSize(),
            onOpenArchive = { modalState = modalState.open(PlayerModal.ProgramHistory) },
            onOpenSubtitleTracks = { modalState = modalState.open(PlayerModal.TrackSelection(TrackType.TEXT)) },
            onOpenAudioTracks = { modalState = modalState.open(PlayerModal.TrackSelection(TrackType.AUDIO)) },
            onOpenVideoTracks = { modalState = modalState.open(PlayerModal.TrackSelection(TrackType.VIDEO)) },
            onOpenPlaybackSpeed = { modalState = modalState.open(PlayerModal.SpeedSelection) },
            onOpenStopPlaybackTimer = { modalState = modalState.open(PlayerModal.StopPlaybackTimer) },
            onOpenIdleStandbyTimer = { modalState = modalState.open(PlayerModal.IdleStandbyTimer) },
            onOpenAudioVideoSync = { modalState = modalState.open(PlayerModal.AudioVideoOffset) },
            onOpenEpisodes = { modalState = modalState.open(PlayerModal.EpisodePicker) },
            onOpenChapters = { modalState = modalState.open(PlayerModal.ChapterSelection) },
            onOpenPlaybackSettings = { modalState = modalState.open(PlayerModal.PlaybackSettings) },
            modalVisible = modalState.hasVisibleModal,
            showChapterSheet = modalState.showChapterSelection,
            showPlaybackSettingsSheet = modalState.showPlaybackSettings,
            onDismissVodSheet = { modalState = modalState.dismiss() },
            onOpenSplitScreen = { modalState = modalState.open(PlayerModal.Split) },
            onEnterPictureInPicture = enterPictureInPicture,
            onRunRecordingAction = notificationPermissionGate::runRecordingAction,
            onRunScheduleAction = runScheduleAction,
            onStopRecording = stopRecording,
            onOpenCastRouteChooser = { playbackPlatformHost?.openCastRouteChooser() },
            onOpenExternalPlayer = openExternalPlayerFromOverlay,
            onScheduleByTime = { showScheduleByTimeDialog = true },
            onAddToPlaylist = openSaveDialog,
            showBackButton = backButtonPlacement == PlayerBackButtonPlacement.CONTROLS_TOP_BAR,
            onBackToMenu = onBack
        )

        PlayerNumericInputOverlayHost(
            viewModel = viewModel,
            visible = contentType == "LIVE" && !showControls,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 40.dp)
        )

        PlayerAspectRatioToast(
            aspectRatioChanges = aspectRatioChangeLabels,
            allowVisible = !showControls || isVodPlayback(contentType, isCatchUpPlayback),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 32.dp)
        )

        SeekFeedbackHost(
            events = viewModel.seekFeedback,
            controlsVisible = showControls
        )

        // VOD shows the same decoded-format chips as its overlay (flashed at start, then faded), so a
        // second badge with a different label would contradict them. Live keeps its resolution badge.
        if (isVodPlayback(contentType, isCatchUpPlayback)) {
            val startBadges = remember(videoFormat) { vodStreamBadges(videoFormat) }
            VodStartBadges(
                badges = startBadges,
                streamUrl = streamUrl,
                isReady = playbackState == PlaybackState.READY,
                frameRateKnown = videoFormat.frameRate > 0f,
                controlsVisible = showControls,
                modifier = Modifier.align(Alignment.TopEnd)
            )
        } else {
            PlayerResolutionBadgeHost(
                viewModel = viewModel,
                streamUrl = streamUrl,
                videoFormat = videoFormat,
                controlsVisible = showControls,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(32.dp)
            )
        }

        PlayerSleepTimerWarningHost(
            viewModel = viewModel,
            isInPictureInPictureMode = isInPictureInPictureMode,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 88.dp)
        )

        val skipChapterState = skipChapter
        if (!isInPictureInPictureMode && !resumePrompt.show && playbackState != PlaybackState.ERROR && skipChapterState != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = overlayPlacement.promptEnd, bottom = overlayPlacement.promptBottom)
            ) {
                SkipChapterOverlay(
                    chapterType = skipChapterState.type,
                    onSkip = { viewModel.seekTo(skipChapterState.targetPositionMs) }
                )
            }
        }

        // Auto-Play Next Episode countdown overlay
        val countdownState = autoPlayCountdown
        if (!isInPictureInPictureMode && countdownState != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = overlayPlacement.promptEnd, bottom = overlayPlacement.promptBottom)
            ) {
                NextEpisodeCountdownOverlay(
                    nextEpisode = countdownState.episode,
                    secondsRemaining = countdownState.secondsRemaining,
                    onPlayNow = { viewModel.playNextEpisodeNow() },
                    onCancel = { viewModel.cancelAutoPlay() }
                )
            }
        }

        // Resume Prompt Dialog
        if (!isInPictureInPictureMode && resumePrompt.show) {
            PlayerResumePrompt(
                title = resumePrompt.title,
                onStartOver = { viewModel.dismissResumePrompt(resume = false) },
                onResume = { viewModel.dismissResumePrompt(resume = true) }
            )
        }

        if (!isInPictureInPictureMode) {
            PlayerParentalPinDialogHost(viewModel = viewModel)
            castOpenPrompt?.let { prompt ->
                PlayerCastOpenDialog(
                    prompt = prompt,
                    onPlayOnTv = viewModel::sendOpenedTitleToTv,
                    onPlayHere = viewModel::playBesideReceiver,
                    onBack = onBack,
                )
            }
            connectionPrompt?.let { prompt ->
                PlayerConnectionPromptDialog(
                    prompt = prompt,
                    onPrimary = viewModel.connectionPromptController::confirmPrimary,
                    onSecondary = viewModel.connectionPromptController::confirmSecondary,
                )
            }
        }

        // Close Playback Confirmation
        if (showClosePlaybackConfirmation) {
            PlayerClosePlaybackConfirmation(
                onConfirm = {
                    showClosePlaybackConfirmation = false
                    closePlayback()
                },
                onCancel = { showClosePlaybackConfirmation = false }
            )
        }

        if (showSaveDialog && canSaveSingleStream && singleStreamSaveContent != null) {
            val saveEntry = remember(streamUrl, title, requestHeaders, singleStreamDrm) {
                buildSingleStreamSaveEntry(streamUrl, title, requestHeaders, singleStreamDrm)
            }
            singleStreamSaveContent(saveEntry) { showSaveDialog = false }
        }
        // Closing the dialog hands focus back to the player root, as every other player dialog does.
        var saveDialogWasShown by remember { mutableStateOf(false) }
        LaunchedEffect(showSaveDialog) {
            if (showSaveDialog) {
                saveDialogWasShown = true
            } else if (saveDialogWasShown) {
                saveDialogWasShown = false
                focusRequester.requestFocusSafely(tag = "PlayerScreen", target = "Player root after save dialog")
            }
        }

        if (showScheduleByTimeDialog) {
            val scheduleDialogNow = remember { System.currentTimeMillis() }
            PlayerScheduleByTimeDialog(
                channelName = currentChannel?.name.orEmpty(),
                now = scheduleDialogNow,
                labels = PlayerScheduleByTimeLabels(
                    title = stringResource(R.string.player_schedule_by_time_title),
                    start = stringResource(R.string.player_schedule_by_time_start),
                    duration = stringResource(R.string.player_schedule_by_time_duration),
                    repeat = stringResource(R.string.player_schedule_by_time_repeat),
                    once = stringResource(R.string.player_schedule_by_time_once),
                    daily = stringResource(R.string.player_schedule_by_time_daily),
                    weekly = stringResource(R.string.player_schedule_by_time_weekly),
                    confirm = stringResource(R.string.player_schedule_by_time_confirm),
                    cancel = stringResource(R.string.player_schedule_by_time_cancel),
                    windowFormat = stringResource(R.string.time_range_format),
                    durationHoursMinutes = stringResource(R.string.player_schedule_by_time_duration_hm),
                    durationHours = stringResource(R.string.player_schedule_by_time_duration_h),
                    durationMinutes = stringResource(R.string.player_schedule_by_time_duration_m)
                ),
                onDismiss = { showScheduleByTimeDialog = false },
                onConfirm = { startMs, endMs, recurrence ->
                    showScheduleByTimeDialog = false
                    runScheduleAction {
                        viewModel.scheduleRecordingByTime(startMs, endMs, recurrence)
                    }
                }
            )
        }
        
        PlayerControlsModalHost(
            viewModel = viewModel,
            isInPictureInPictureMode = isInPictureInPictureMode,
            showTrackSelection = modalState.trackSelection,
            showSubtitleSearch = modalState.showSubtitleSearch,
            onlineSubtitleSearchAvailable = onlineSubtitleSearchAvailable,
            showVariantSelection = modalState.showVariantSelection,
            currentChannel = currentChannel,
            showSpeedSelection = modalState.showSpeedSelection,
            showStopPlaybackTimerDialog = modalState.showStopPlaybackTimerDialog,
            showIdleStandbyTimerDialog = modalState.showIdleStandbyTimerDialog,
            canSaveChannel = currentChannel != null,
            showAudioVideoOffsetDialog = modalState.showAudioVideoOffsetDialog,
            showSubtitleOffsetDialog = modalState.showSubtitleOffsetDialog,
            showEpisodePicker = modalState.showEpisodePicker,
            fallbackEpisodeId = internalChannelId,
            fallbackSeasonNumber = seasonNumber,
            onOpenSubtitleSearch = { modalState = modalState.open(PlayerModal.SubtitleSearch) },
            onOpenSubtitleOffset = { modalState = modalState.open(PlayerModal.SubtitleOffset) },
            onPickLocalSubtitle = pickLocalSubtitle,
            onOpenSettings = {
                onNavigate?.invoke(AppDestination.Settings(openOpenSubtitlesSignIn = true))
            },
            onDismissModal = { modalState = modalState.dismiss() }
        )

        // --- Overlays ---
        PlayerDiagnosticsHost(
            viewModel = viewModel,
            visible = showDiagnostics,
            isInPictureInPictureMode = isInPictureInPictureMode,
            modifier = Modifier.align(Alignment.TopStart).padding(32.dp)
        )
        if (contentType == "LIVE") {
            PlayerLiveOverlayHost(
                viewModel = viewModel,
                liveKeyMap = liveKeyMap,
                sideOverlayWidth = sideOverlayWidth,
                channelListOverlayWidth = channelListOverlayWidth,
                epgOverlayWidth = epgOverlayWidth,
                showChannelListOverlay = showChannelListOverlay,
                showCategoryListOverlay = showCategoryListOverlay,
                showEpgOverlay = showEpgOverlay,
                showChannelInfoOverlay = showChannelInfoOverlay,
                showBackButton = backButtonPlacement == PlayerBackButtonPlacement.CHANNEL_INFO_OVERLAY,
                onBackToMenu = onBack,
                currentChannel = currentChannel,
                internalChannelId = internalChannelId,
                displayChannelNumber = displayChannelNumber,
                channelListFocusRequester = channelListFocusRequester,
                categoryListFocusRequester = categoryListFocusRequester,
                channelInfoFocusRequester = channelInfoFocusRequester,
                isPlaying = controlsIsPlaying,
                aspectRatioLabel = aspectRatioName,
                showDiagnostics = showDiagnostics,
                videoFormat = videoFormat,
                onOpenModal = { modal -> modalState = modalState.open(modal) },
                onPickLocalSubtitle = pickLocalSubtitle,
                onEnterPictureInPicture = enterPictureInPicture,
                onRunRecordingAction = notificationPermissionGate::runRecordingAction,
                onRunScheduleAction = runScheduleAction,
                onStopRecording = stopRecording,
                onOpenCastRouteChooser = { playbackPlatformHost?.openCastRouteChooser() },
                onScheduleByTime = { showScheduleByTimeDialog = true },
                onAddToPlaylist = openSaveDialog,
                onTransientPanelVisibilityChanged = { channelInfoSubPanelOpen = it },
                channelInfoPanelCloseRequests = channelInfoPanelCloseRequests
            )
        }

        // Last, so it covers every overlay above.
        if (touchLockActive && !isInPictureInPictureMode) {
            PlayerTouchLockLayer(state = playerPhoneState, onUnlock = viewModel::notifyUserActivity)
        }
    }
    }
}

private fun playerInputKey(event: KeyEvent): PlayerInputKey = when (event.keyCode) {
    KeyEvent.KEYCODE_DPAD_CENTER -> PlayerInputKey.DpadCenter
    KeyEvent.KEYCODE_ENTER -> PlayerInputKey.Enter
    KeyEvent.KEYCODE_NUMPAD_ENTER -> PlayerInputKey.NumpadEnter
    KeyEvent.KEYCODE_DPAD_LEFT -> PlayerInputKey.DpadLeft
    KeyEvent.KEYCODE_DPAD_RIGHT -> PlayerInputKey.DpadRight
    KeyEvent.KEYCODE_DPAD_UP -> PlayerInputKey.DpadUp
    KeyEvent.KEYCODE_DPAD_DOWN -> PlayerInputKey.DpadDown
    KeyEvent.KEYCODE_DPAD_UP_RIGHT -> PlayerInputKey.DpadUpRight
    KeyEvent.KEYCODE_DPAD_DOWN_LEFT -> PlayerInputKey.DpadDownLeft
    KeyEvent.KEYCODE_BACK -> PlayerInputKey.Back
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> PlayerInputKey.MediaPlayPause
    KeyEvent.KEYCODE_MEDIA_PLAY -> PlayerInputKey.MediaPlay
    KeyEvent.KEYCODE_MEDIA_PAUSE -> PlayerInputKey.MediaPause
    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> PlayerInputKey.MediaFastForward
    KeyEvent.KEYCODE_MEDIA_REWIND -> PlayerInputKey.MediaRewind
    KeyEvent.KEYCODE_MEDIA_NEXT -> PlayerInputKey.MediaNext
    KeyEvent.KEYCODE_MEDIA_STOP -> PlayerInputKey.MediaStop
    KeyEvent.KEYCODE_MUTE,
    KeyEvent.KEYCODE_VOLUME_MUTE -> PlayerInputKey.Mute(event.repeatCount > 0)
    KeyEvent.KEYCODE_CHANNEL_UP -> PlayerInputKey.ChannelUp
    KeyEvent.KEYCODE_CHANNEL_DOWN -> PlayerInputKey.ChannelDown
    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> PlayerInputKey.MediaPrevious
    KeyEvent.KEYCODE_GUIDE -> PlayerInputKey.Guide
    KeyEvent.KEYCODE_INFO -> PlayerInputKey.Info
    KeyEvent.KEYCODE_MENU -> PlayerInputKey.Menu
    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> PlayerInputKey.Digit(event.keyCode - KeyEvent.KEYCODE_0)
    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 ->
        PlayerInputKey.Digit(event.keyCode - KeyEvent.KEYCODE_NUMPAD_0)
    else -> PlayerInputKey.Other
}

private fun AspectRatio.toPlayerSurfaceResizeMode(): PlayerSurfaceResizeMode = when (this) {
    AspectRatio.FIT -> PlayerSurfaceResizeMode.FIT
    AspectRatio.FILL -> PlayerSurfaceResizeMode.FILL
    AspectRatio.ZOOM -> PlayerSurfaceResizeMode.ZOOM
}
