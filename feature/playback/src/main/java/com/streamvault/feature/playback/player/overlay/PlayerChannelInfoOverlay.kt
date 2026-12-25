package com.streamvault.feature.playback.player.overlay

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import com.streamvault.core.ui.platform.LocalCastAvailable
import com.streamvault.feature.playback.player.rememberSupportsPictureInPicture
import com.streamvault.domain.playback.archivePlaybackCapability
import com.streamvault.domain.playback.isArchivePlayable
import com.streamvault.feature.playback.player.PlayerTimeshiftUiState
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.RecordingStatus

@Composable
fun ChannelInfoOverlay(
    currentChannel: Channel?,
    displayChannelNumber: Int,
    currentProgram: Program?,
    nextProgram: Program?,
    focusRequester: FocusRequester,
    lastVisitedCategoryName: String?,
    onDismiss: () -> Unit,
    onOverlayInteracted: () -> Unit,
    onOpenFullEpg: () -> Unit,
    onOpenLastGroup: () -> Unit,
    currentRecordingStatus: RecordingStatus?,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onScheduleRecording: () -> Unit,
    onScheduleDailyRecording: () -> Unit,
    onScheduleWeeklyRecording: () -> Unit,
    onScheduleByTime: () -> Unit = {},
    onRestartProgram: () -> Unit,
    onOpenArchive: () -> Unit,
    onToggleAspectRatio: () -> Unit,
    onToggleDiagnostics: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekBackward: () -> Unit,
    onSeekForward: () -> Unit,
    onSeekToLiveEdge: () -> Unit,
    isPlaying: Boolean,
    currentAspectRatio: String,
    isDiagnosticsEnabled: Boolean,
    onOpenSplitScreen: () -> Unit = {},
    subtitleTrackCount: Int = 0,
    liveTranslationAvailable: Boolean = false,
    localSubtitleLoadingAvailable: Boolean = true,
    audioTrackCount: Int = 0,
    videoQualityCount: Int = 0,
    channelVariantCount: Int = 0,
    qualityOptionCount: Int = 0,
    isMuted: Boolean = false,
    onToggleMute: () -> Unit = {},
    trackSheetInputs: TvTrackSheetInputs = TvTrackSheetInputs(),
    onOpenVideoTracks: () -> Unit = {},
    onOpenVariants: () -> Unit = {},
    onOpenStreamFormats: () -> Unit = {},
    onOpenAudioVideoSync: () -> Unit = {},
    audioVideoSyncEnabled: Boolean = false,
    onEnterPictureInPicture: () -> Unit = {},
    isCastConnected: Boolean = false,
    onCast: () -> Unit = {},
    onStopCasting: () -> Unit = {},
    timeshiftUiState: PlayerTimeshiftUiState = PlayerTimeshiftUiState(),
    onTransientPanelVisibilityChanged: (Boolean) -> Unit = {},
    onSideSheetVisibilityChanged: (Boolean) -> Unit = {},
    panelCloseRequests: Int = 0,
    resolutionLabel: String? = null,
    showBackButton: Boolean = false,
    onBackToMenu: () -> Unit = {},
    isSingleStream: Boolean = false,
    singleStreamLabel: String? = null,
    /** Opens the "Add to playlist" dialog for a single stream; null when the app supplies no save handler. */
    onAddToPlaylist: (() -> Unit)? = null
) {
    val showTimeshiftControls = timeshiftUiState.available && !isCastConnected
    val archiveCapability = currentChannel?.archivePlaybackCapability()
    val canBrowseArchive = archiveCapability?.offersCatchUp == true
    val canRestartProgram = currentChannel != null &&
        currentProgram != null &&
        currentChannel.isArchivePlayable(currentProgram)
    val hasCatchUpOptions = canBrowseArchive || canRestartProgram
    val actionInputs = ChannelInfoActionInputs(
        showTimeshiftControls = showTimeshiftControls,
        subtitleTrackCount = subtitleTrackCount,
        liveTranslationAvailable = liveTranslationAvailable,
        localSubtitleLoadingAvailable = localSubtitleLoadingAvailable,
        audioTrackCount = audioTrackCount,
        videoQualityCount = videoQualityCount,
        channelVariantCount = channelVariantCount,
        qualityOptionCount = qualityOptionCount,
        audioVideoSyncEnabled = audioVideoSyncEnabled,
        isCastConnected = isCastConnected,
        pictureInPictureAvailable = rememberSupportsPictureInPicture(),
        castAvailable = LocalCastAvailable.current,
        lastVisitedCategoryName = lastVisitedCategoryName,
        recordingStatus = currentRecordingStatus,
        canRestartProgram = canRestartProgram,
        canBrowseArchive = canBrowseArchive,
        isSingleStream = isSingleStream,
        canSaveSingleStream = onAddToPlaylist != null
    )
    var expandedPanel by remember { mutableStateOf<ChannelInfoPanel?>(null) }

    LaunchedEffect(showTimeshiftControls, hasCatchUpOptions) {
        expandedPanel = when (expandedPanel) {
            ChannelInfoPanel.LIVE_DVR -> expandedPanel.takeIf { showTimeshiftControls }
            ChannelInfoPanel.CATCH_UP -> expandedPanel.takeIf { hasCatchUpOptions }
            else -> expandedPanel
        }
    }

    LaunchedEffect(expandedPanel) {
        onTransientPanelVisibilityChanged(expandedPanel != null)
    }

    LaunchedEffect(panelCloseRequests) {
        if (panelCloseRequests > 0) expandedPanel = null
    }

    val sideSheetOpen = expandedPanel?.isSideSheet == true
    LaunchedEffect(sideSheetOpen) {
        onSideSheetVisibilityChanged(sideSheetOpen)
    }

    DisposableEffect(Unit) {
        onDispose {
            onTransientPanelVisibilityChanged(false)
            onSideSheetVisibilityChanged(false)
        }
    }

    BackHandler {
        if (expandedPanel != null) {
            expandedPanel = null
        } else {
            onDismiss()
        }
    }

    TvChannelInfoOverlay(
        currentChannel = currentChannel,
        displayChannelNumber = displayChannelNumber,
        currentProgram = currentProgram,
        nextProgram = nextProgram,
        singleStreamLabel = singleStreamLabel,
        actionInputs = actionInputs,
        expandedPanel = expandedPanel,
        onExpandedPanelChange = { expandedPanel = it },
        playPauseFocusRequester = focusRequester,
        isPlaying = isPlaying,
        isMuted = isMuted,
        currentAspectRatio = currentAspectRatio,
        isDiagnosticsEnabled = isDiagnosticsEnabled,
        resolutionLabel = resolutionLabel,
        variantLabel = currentChannel?.currentVariant
            ?.takeIf { channelVariantCount > 1 }
            ?.attributes
            ?.toOverlayBadgeLabel()
            ?.takeIf { it.isNotBlank() },
        timeshiftUiState = timeshiftUiState,
        showBackButton = showBackButton,
        trackSheetInputs = trackSheetInputs,
        callbacks = TvChannelInfoCallbacks(
            onDismiss = onDismiss,
            onOverlayInteracted = onOverlayInteracted,
            onBackToMenu = onBackToMenu,
            onOpenFullEpg = onOpenFullEpg,
            onOpenLastGroup = onOpenLastGroup,
            onStartRecording = onStartRecording,
            onStopRecording = onStopRecording,
            onScheduleRecording = onScheduleRecording,
            onScheduleDailyRecording = onScheduleDailyRecording,
            onScheduleWeeklyRecording = onScheduleWeeklyRecording,
            onScheduleByTime = onScheduleByTime,
            onRestartProgram = onRestartProgram,
            onOpenArchive = onOpenArchive,
            onToggleAspectRatio = onToggleAspectRatio,
            onToggleDiagnostics = onToggleDiagnostics,
            onTogglePlayPause = onTogglePlayPause,
            onSeekBackward = onSeekBackward,
            onSeekForward = onSeekForward,
            onSeekToLiveEdge = onSeekToLiveEdge,
            onOpenSplitScreen = onOpenSplitScreen,
            onToggleMute = onToggleMute,
            onOpenVideoTracks = onOpenVideoTracks,
            onOpenVariants = onOpenVariants,
            onOpenStreamFormats = onOpenStreamFormats,
            onOpenAudioVideoSync = onOpenAudioVideoSync,
            onEnterPictureInPicture = onEnterPictureInPicture,
            onCast = onCast,
            onStopCasting = onStopCasting,
            onAddToPlaylist = { onAddToPlaylist?.invoke() }
        )
    )
}

private fun com.streamvault.domain.model.LiveChannelVariantAttributes.toOverlayBadgeLabel(): String {
    val parts = buildList {
        resolutionLabel?.let(::add)
        codecLabel?.takeIf { it == "HEVC" || it == "AV1" }?.let(::add)
        frameRate?.takeIf { it >= 50 }?.let { add("${it}fps") }
        if (isHdr) {
            add("HDR")
        }
        sourceHint?.takeIf { it == "Backup" || it == "Alternate" || it == "Lite" || it == "Mobile" }?.let(::add)
    }
    return parts.joinToString(" ")
}
