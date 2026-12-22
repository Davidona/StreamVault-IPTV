package com.streamvault.feature.playback.player

import com.streamvault.domain.model.LiveArrow
import com.streamvault.domain.model.PanelSide
import com.streamvault.domain.model.LiveKeyMap
import com.streamvault.core.ui.design.BrowseVisualStyle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.feature.playback.player.phone.LocalPlayerPhoneState
import com.streamvault.feature.playback.player.phone.PlayerPhoneLiveSideSheets
import com.streamvault.feature.playback.player.phone.PlayerPhoneZapBanner
import com.streamvault.feature.playback.player.overlay.ChannelInfoOverlay
import com.streamvault.feature.playback.player.overlay.ChannelListOverlay
import com.streamvault.feature.playback.player.overlay.CategoryListOverlay
import com.streamvault.feature.playback.player.overlay.categoryListChannelsKeyCode
import com.streamvault.feature.playback.player.overlay.channelListCategoriesKeyCode
import com.streamvault.feature.playback.player.overlay.EpgOverlay
import com.streamvault.feature.playback.player.overlay.PlayerNumericInputOverlay
import com.streamvault.feature.playback.player.overlay.TvTrackSheetInputs
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.VideoFormat
import com.streamvault.player.TrackType

/** Keeps live-only flow reads and overlays outside the player screen coordinator. */
private fun buildChannelInfoResolutionLabel(videoFormat: VideoFormat): String? {
    if (videoFormat.isEmpty || videoFormat.resolutionLabel.isBlank()) return null
    val frameRateLabel = videoFormat.frameRateLabel ?: return videoFormat.resolutionLabel
    return "${videoFormat.resolutionLabel} · ${frameRateLabel}fps"
}

@Composable
internal fun PlayerNumericInputOverlayHost(
    viewModel: PlayerViewModel,
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    if (!visible) return
    val numericChannelInput by viewModel.numericChannelInput.collectAsStateWithLifecycle()
    PlayerNumericInputOverlay(
        state = numericChannelInput,
        visible = visible,
        modifier = modifier
    )
}

@Composable
internal fun BoxScope.PlayerLiveOverlayHost(
    viewModel: PlayerViewModel,
    /** Decides the physical side each panel docks on and the categories key inside the channel list. */
    liveKeyMap: LiveKeyMap,
    sideOverlayWidth: Dp,
    channelListOverlayWidth: Dp,
    epgOverlayWidth: Dp,
    showChannelListOverlay: Boolean,
    showCategoryListOverlay: Boolean,
    showEpgOverlay: Boolean,
    showChannelInfoOverlay: Boolean,
    showBackButton: Boolean = false,
    onBackToMenu: () -> Unit = {},
    currentChannel: Channel?,
    internalChannelId: Long,
    displayChannelNumber: Int,
    channelListFocusRequester: FocusRequester,
    categoryListFocusRequester: FocusRequester,
    channelInfoFocusRequester: FocusRequester,
    isPlaying: Boolean,
    aspectRatioLabel: String,
    showDiagnostics: Boolean,
    videoFormat: VideoFormat,
    onOpenModal: (PlayerModal) -> Unit,
    onPickLocalSubtitle: () -> Unit,
    onEnterPictureInPicture: () -> Unit,
    onRunRecordingAction: (() -> Unit) -> Unit,
    onRunScheduleAction: (() -> Unit) -> Unit,
    onStopRecording: () -> Unit,
    onOpenCastRouteChooser: () -> Unit,
    onTransientPanelVisibilityChanged: (Boolean) -> Unit,
    onScheduleByTime: () -> Unit = {},
    channelInfoPanelCloseRequests: Int = 0,
    /** Opens "Add to playlist" for a single stream; null when the app supplies no save handler. */
    onAddToPlaylist: (() -> Unit)? = null
) {
    val availableCategories by viewModel.availableCategories.collectAsStateWithLifecycle()
    val parentalControlLevel by viewModel.parentalControlLevel.collectAsStateWithLifecycle()
    val activeCategoryId by viewModel.activeCategoryId.collectAsStateWithLifecycle()
    val currentChannelList by viewModel.currentChannelList.collectAsStateWithLifecycle()
    val recentChannels by viewModel.recentChannels.collectAsStateWithLifecycle()
    val lastVisitedCategory by viewModel.lastVisitedCategory.collectAsStateWithLifecycle()
    val currentProgram by viewModel.currentProgram.collectAsStateWithLifecycle()
    val nextProgram by viewModel.nextProgram.collectAsStateWithLifecycle()
    val upcomingPrograms by viewModel.upcomingPrograms.collectAsStateWithLifecycle()

    // Panels dock on physical sides (AbsoluteAlignment, physical slide offsets) so the key that opens
    // a panel points at it in every locale; Start/End would mirror a second time in RTL.
    val channelListOnLeft = liveKeyMap.channelListSide == PanelSide.LEFT
    val guideOnLeft = liveKeyMap.guideSide == PanelSide.LEFT
    val channelListAlignment = if (channelListOnLeft) AbsoluteAlignment.TopLeft else AbsoluteAlignment.TopRight
    val guideAlignment = if (guideOnLeft) AbsoluteAlignment.TopLeft else AbsoluteAlignment.TopRight
    val channelListCategoriesKeyCode = channelListCategoriesKeyCode(liveKeyMap)
    val categoryListChannelsKeyCode = categoryListChannelsKeyCode(liveKeyMap)

    BrowseVisualStyle {
        // The phone layouts replace the side overlays with touch sheets and the channel panel with a small
        // banner (the phone controls carry the panel's actions). Everything else keeps the overlays below.
        if (LocalPlayerPhoneState.current != null) {
            PlayerPhoneLiveSideSheets(
                viewModel = viewModel,
                showChannelListOverlay = showChannelListOverlay,
                showCategoryListOverlay = showCategoryListOverlay,
                showEpgOverlay = showEpgOverlay,
                currentChannel = currentChannel,
                internalChannelId = internalChannelId,
                displayChannelNumber = displayChannelNumber,
                onOpenArchive = {
                    onOpenModal(PlayerModal.ProgramHistory)
                    viewModel.closeOverlays()
                }
            )
            PlayerPhoneZapBanner(
                visible = showChannelInfoOverlay,
                currentChannel = currentChannel,
                displayChannelNumber = displayChannelNumber,
                currentProgram = currentProgram
            )
        } else {
        AnimatedVisibility(
            visible = showChannelListOverlay,
            enter = slideInHorizontally(initialOffsetX = { if (channelListOnLeft) -it else it }),
            exit = slideOutHorizontally(targetOffsetX = { if (channelListOnLeft) -it else it }),
            modifier = Modifier
                .align(channelListAlignment)
                .fillMaxHeight()
                .width(channelListOverlayWidth)
                .focusGroup()
        ) {
            ChannelListOverlay(
                channels = currentChannelList,
                recentChannels = recentChannels,
                currentChannelId = currentChannel?.id ?: internalChannelId,
                overlayFocusRequester = channelListFocusRequester,
                lastVisitedCategoryName = lastVisitedCategory?.name,
                onOpenLastGroup = viewModel::openLastVisitedCategory,
                onSelectChannel = viewModel::zapToChannel,
                onOpenCategories = viewModel::openCategoryListOverlay,
                categoriesKeyCode = channelListCategoriesKeyCode,
                onDismiss = viewModel::closeOverlays,
                onOverlayInteracted = viewModel::onLiveOverlayInteraction
            )
        }

        AnimatedVisibility(
            visible = showCategoryListOverlay,
            enter = slideInHorizontally(initialOffsetX = { if (channelListOnLeft) -it else it }),
            exit = slideOutHorizontally(targetOffsetX = { if (channelListOnLeft) -it else it }),
            modifier = Modifier
                .align(channelListAlignment)
                .fillMaxHeight()
                .width(channelListOverlayWidth)
                .focusGroup()
        ) {
            CategoryListOverlay(
                categories = availableCategories,
                currentCategoryId = activeCategoryId,
                overlayFocusRequester = categoryListFocusRequester,
                isCategoryLocked = { category ->
                    parentalControlLevel in 1..2 && (category.isAdult || category.isUserProtected)
                },
                onSelectCategory = viewModel::selectCategoryFromOverlay,
                channelsKeyCode = categoryListChannelsKeyCode,
                onDismiss = viewModel::closeOverlays,
                onOverlayInteracted = viewModel::onLiveOverlayInteraction
            )
        }

        AnimatedVisibility(
            visible = showEpgOverlay,
            enter = slideInHorizontally(initialOffsetX = { if (guideOnLeft) -it else it }),
            exit = slideOutHorizontally(targetOffsetX = { if (guideOnLeft) -it else it }),
            modifier = Modifier
                .align(guideAlignment)
                .fillMaxHeight()
                .width(epgOverlayWidth)
                .focusGroup()
        ) {
            EpgOverlay(
                currentChannel = currentChannel,
                displayChannelNumber = displayChannelNumber,
                currentProgram = currentProgram,
                nextProgram = nextProgram,
                upcomingPrograms = upcomingPrograms,
                onDismiss = viewModel::closeOverlays,
                onOpenArchiveBrowser = {
                    onOpenModal(PlayerModal.ProgramHistory)
                    viewModel.closeOverlays()
                },
                onOverlayInteracted = viewModel::onLiveOverlayInteraction
            )
        }

        AnimatedVisibility(
            visible = showChannelInfoOverlay,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .focusGroup()
        ) {
            val availableAudioTracks by viewModel.availableAudioTracks.collectAsStateWithLifecycle()
            val availableSubtitleTracks by viewModel.availableSubtitleTracks.collectAsStateWithLifecycle()
            val availableVideoQualities by viewModel.availableVideoQualities.collectAsStateWithLifecycle()
            val liveTranslationAvailable by viewModel.liveTranslationAvailable.collectAsStateWithLifecycle()
            val liveTranslationActive by viewModel.liveTranslationActive.collectAsStateWithLifecycle()
            val subtitleOffsetMs by viewModel.subtitleOffsetMs.collectAsStateWithLifecycle()
            val currentChannelRecording by viewModel.currentChannelRecording.collectAsStateWithLifecycle()
            val isMuted by viewModel.isMuted.collectAsStateWithLifecycle()
            val audioVideoSyncEnabled by viewModel.audioVideoSyncEnabled.collectAsStateWithLifecycle()
            val castConnectionState by viewModel.castConnectionState.collectAsStateWithLifecycle()
            val timeshiftUiState by viewModel.timeshiftUiState.collectAsStateWithLifecycle()
            val isSingleStream by viewModel.isSingleStream.collectAsStateWithLifecycle()
            val singleStreamLabel by viewModel.singleStreamLabel.collectAsStateWithLifecycle()

            ChannelInfoOverlay(
                currentChannel = currentChannel,
                displayChannelNumber = displayChannelNumber,
                currentProgram = currentProgram,
                nextProgram = nextProgram,
                focusRequester = channelInfoFocusRequester,
                lastVisitedCategoryName = lastVisitedCategory?.name,
                onDismiss = viewModel::closeChannelInfoOverlay,
                onOverlayInteracted = viewModel::onLiveOverlayInteraction,
                onOpenFullEpg = {
                    viewModel.closeChannelInfoOverlay()
                    viewModel.openEpgOverlay()
                },
                onOpenLastGroup = {
                    viewModel.closeChannelInfoOverlay()
                    viewModel.openLastVisitedCategory()
                },
                currentRecordingStatus = currentChannelRecording?.status,
                onStartRecording = { onRunRecordingAction(viewModel::startManualRecording) },
                onStopRecording = onStopRecording,
                onScheduleRecording = { onRunScheduleAction(viewModel::scheduleRecording) },
                onScheduleDailyRecording = { onRunScheduleAction(viewModel::scheduleDailyRecording) },
                onScheduleWeeklyRecording = { onRunScheduleAction(viewModel::scheduleWeeklyRecording) },
                onScheduleByTime = onScheduleByTime,
                onRestartProgram = viewModel::restartCurrentProgram,
                onOpenArchive = { onOpenModal(PlayerModal.ProgramHistory) },
                onToggleAspectRatio = viewModel::toggleAspectRatio,
                onToggleDiagnostics = viewModel::toggleDiagnostics,
                onTogglePlayPause = { if (isPlaying) viewModel.pause() else viewModel.play() },
                onSeekBackward = viewModel::seekBackward,
                onSeekForward = viewModel::seekForward,
                onSeekToLiveEdge = viewModel::seekToLiveEdge,
                isPlaying = isPlaying,
                currentAspectRatio = aspectRatioLabel,
                isDiagnosticsEnabled = showDiagnostics,
                onOpenSplitScreen = { onOpenModal(PlayerModal.Split) },
                subtitleTrackCount = availableSubtitleTracks.size,
                liveTranslationAvailable = liveTranslationAvailable,
                audioTrackCount = availableAudioTracks.size,
                videoQualityCount = availableVideoQualities.size,
                channelVariantCount = currentChannel?.variants?.size ?: 0,
                isMuted = isMuted,
                onToggleMute = viewModel::toggleMute,
                onOpenSubtitleTracks = { onOpenModal(PlayerModal.TrackSelection(TrackType.TEXT)) },
                onOpenAudioTracks = { onOpenModal(PlayerModal.TrackSelection(TrackType.AUDIO)) },
                onOpenVideoTracks = { onOpenModal(PlayerModal.TrackSelection(TrackType.VIDEO)) },
                trackSheetInputs = TvTrackSheetInputs(
                    subtitleTracks = availableSubtitleTracks,
                    audioTracks = availableAudioTracks,
                    liveTranslationAvailable = liveTranslationAvailable,
                    liveTranslationActive = liveTranslationActive,
                    subtitleOffsetMs = subtitleOffsetMs,
                    onSelectSubtitle = { trackId ->
                        viewModel.deactivateLiveTranslation()
                        viewModel.selectSubtitleTrack(trackId)
                    },
                    onSelectAudio = viewModel::selectAudioTrack,
                    onSelectLiveTranslation = {
                        viewModel.selectSubtitleTrack(null)
                        viewModel.activateLiveTranslation()
                    },
                    onAdjustSubtitleOffset = viewModel::adjustSubtitleOffset,
                    onResetSubtitleOffset = viewModel::resetSubtitleOffset,
                    onLoadLocalSubtitle = onPickLocalSubtitle
                ),
                onOpenVariants = { onOpenModal(PlayerModal.VariantSelection) },
                onOpenAudioVideoSync = { onOpenModal(PlayerModal.AudioVideoOffset) },
                audioVideoSyncEnabled = audioVideoSyncEnabled,
                onEnterPictureInPicture = onEnterPictureInPicture,
                isCastConnected = castConnectionState == CastConnectionState.CONNECTED,
                onCast = { viewModel.castCurrentMedia(onOpenCastRouteChooser) },
                onStopCasting = viewModel::stopCasting,
                timeshiftUiState = timeshiftUiState,
                onTransientPanelVisibilityChanged = onTransientPanelVisibilityChanged,
                onSideSheetVisibilityChanged = viewModel::setLiveOverlayAutoHidePaused,
                panelCloseRequests = channelInfoPanelCloseRequests,
                resolutionLabel = buildChannelInfoResolutionLabel(videoFormat),
                showBackButton = showBackButton,
                onBackToMenu = onBackToMenu,
                isSingleStream = isSingleStream,
                singleStreamLabel = singleStreamLabel,
                onAddToPlaylist = onAddToPlaylist
            )
        }
        }
    }
}
