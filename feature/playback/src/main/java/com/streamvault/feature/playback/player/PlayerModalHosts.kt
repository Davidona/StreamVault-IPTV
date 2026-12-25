package com.streamvault.feature.playback.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.stringResource
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.ui.components.dialogs.ProgramHistoryDialog
import com.streamvault.feature.playback.player.overlay.ChannelVariantSelectionDialog
import com.streamvault.feature.playback.player.overlay.PlayerAudioVideoOffsetDialog
import com.streamvault.feature.playback.player.overlay.PlayerSleepTimerDialog
import com.streamvault.feature.playback.player.overlay.PlayerSpeedSelectionDialog
import com.streamvault.feature.playback.player.overlay.PlayerSubtitleOffsetDialog
import com.streamvault.feature.playback.player.overlay.PlayerTrackSelectionDialog
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Program
import com.streamvault.player.TrackType

@Composable
internal fun PlayerTopLevelModalHost(
    viewModel: PlayerViewModel,
    isInPictureInPictureMode: Boolean,
    showProgramHistory: Boolean,
    onDismissProgramHistory: () -> Unit,
    onSelectProgramHistory: (Program) -> Unit,
    showSplitDialog: Boolean,
    currentChannel: Channel?,
    onDismissSplitDialog: () -> Unit,
    onLaunchMultiView: () -> Unit,
    splitScreenPlanner: @Composable (Channel, () -> Unit, () -> Unit) -> Unit,
) {
    if (!isInPictureInPictureMode && showProgramHistory) {
        val programHistory by viewModel.programHistory.collectAsStateWithLifecycle()
        ProgramHistoryDialog(
            programs = programHistory,
            onDismiss = onDismissProgramHistory,
            onProgramSelect = onSelectProgramHistory
        )
    }

    if (showSplitDialog && currentChannel != null) {
        splitScreenPlanner(currentChannel, onDismissSplitDialog, onLaunchMultiView)
    }
}

@Composable
internal fun PlayerControlsModalHost(
    viewModel: PlayerViewModel,
    isInPictureInPictureMode: Boolean,
    showTrackSelection: TrackType?,
    showSubtitleSearch: Boolean,
    onlineSubtitleSearchAvailable: Boolean,
    showVariantSelection: Boolean,
    currentChannel: Channel?,
    showSpeedSelection: Boolean,
    showStopPlaybackTimerDialog: Boolean,
    showIdleStandbyTimerDialog: Boolean,
    canSaveChannel: Boolean,
    showAudioVideoOffsetDialog: Boolean,
    showSubtitleOffsetDialog: Boolean,
    showEpisodePicker: Boolean,
    fallbackEpisodeId: Long,
    fallbackSeasonNumber: Int?,
    onOpenSubtitleSearch: () -> Unit,
    onOpenSubtitleOffset: () -> Unit,
    onPickLocalSubtitle: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissModal: () -> Unit,
) {
    val castConnectionState by viewModel.castConnectionState.collectAsStateWithLifecycle()
    val isCastConnected = castConnectionState == com.streamvault.feature.playback.cast.CastConnectionState.CONNECTED

    if (showAudioVideoOffsetDialog) {
        val audioVideoSyncEnabled by viewModel.audioVideoSyncEnabled.collectAsStateWithLifecycle()
        val audioVideoOffsetState by viewModel.audioVideoOffsetUiState.collectAsStateWithLifecycle()
        LaunchedEffect(audioVideoSyncEnabled) {
            if (!audioVideoSyncEnabled) {
                onDismissModal()
                viewModel.dismissAudioVideoOffsetPreview()
            }
        }
        if (!isInPictureInPictureMode) {
            PlayerAudioVideoOffsetDialog(
                visible = audioVideoSyncEnabled && castConnectionState != com.streamvault.feature.playback.cast.CastConnectionState.CONNECTED,
                state = audioVideoOffsetState,
                canSaveChannel = canSaveChannel,
                onDismiss = {
                    onDismissModal()
                    viewModel.dismissAudioVideoOffsetPreview()
                },
                onAdjust = viewModel::adjustAudioVideoOffset,
                onReset = viewModel::resetAudioVideoOffsetPreview,
                onSaveForChannel = viewModel::saveAudioVideoOffsetForChannel,
                onSaveAsGlobal = viewModel::saveAudioVideoOffsetAsGlobal,
                onUseGlobal = viewModel::useGlobalAudioVideoOffset
            )
        }
    }

    if (!isInPictureInPictureMode && showTrackSelection != null) {
        LaunchedEffect(showTrackSelection) {
            if (showTrackSelection == TrackType.TEXT) viewModel.loadStremioAddonSubtitles()
        }
        val availableAudioTracks by viewModel.availableAudioTracks.collectAsStateWithLifecycle()
        val availableSubtitleTracks by viewModel.availableSubtitleTracks.collectAsStateWithLifecycle()
        val availableVideoQualities by viewModel.availableVideoQualities.collectAsStateWithLifecycle()
        val contentQualityScope by viewModel.contentQualityScope.collectAsStateWithLifecycle()
        val savedQualityPreference by viewModel.savedPlaybackQualityPreference.collectAsStateWithLifecycle()
        val savedProviderQualityPreference by viewModel.savedProviderPlaybackQualityPreference.collectAsStateWithLifecycle()
        val temporaryQualityPreference by viewModel.temporaryPlaybackQualityPreference.collectAsStateWithLifecycle()
        val hasGeneralQualityLimit by viewModel.hasGeneralQualityLimit.collectAsStateWithLifecycle()
        val videoFormat by viewModel.videoFormat.collectAsStateWithLifecycle()
        val liveTranslationAvailable by viewModel.liveTranslationAvailable.collectAsStateWithLifecycle()
        val liveTranslationActive by viewModel.liveTranslationActive.collectAsStateWithLifecycle()
        val stremioSubtitlePicker by viewModel.stremioSubtitlePickerState.collectAsStateWithLifecycle()
        val subtitleOffsetMs by viewModel.subtitleOffsetMs.collectAsStateWithLifecycle()
        val blockedPassthroughMimeTypes by viewModel.blockedPassthroughMimeTypes.collectAsStateWithLifecycle()
        val audioOutputPreference by viewModel.audioOutputPreference.collectAsStateWithLifecycle()
        val audioEscapeHatch = remember(availableAudioTracks, blockedPassthroughMimeTypes, audioOutputPreference, isCastConnected) {
            resolveAudioPassthroughEscapeHatch(
                tracks = availableAudioTracks,
                blockedPassthroughMimeTypes = blockedPassthroughMimeTypes,
                audioOutputPreference = audioOutputPreference,
                isCastConnected = isCastConnected,
            )
        }
        if (viewModel.currentContentType != com.streamvault.domain.model.ContentType.LIVE &&
            showTrackSelection != TrackType.VIDEO) {
            val textScale by viewModel.subtitleTextScale.collectAsStateWithLifecycle()
            val backgroundColor by viewModel.subtitleBackgroundColor.collectAsStateWithLifecycle()
            VodTrackSelectionSheet(
                trackType = showTrackSelection,
                tracks = if (showTrackSelection == TrackType.TEXT) availableSubtitleTracks else availableAudioTracks,
                offsetMs = subtitleOffsetMs,
                textScale = textScale,
                backgroundColor = backgroundColor,
                onlineAvailable = onlineSubtitleSearchAvailable,
                stremioSubtitlePicker = stremioSubtitlePicker,
                audioEscapeHatch = audioEscapeHatch,
                onForceSoftwareAudioForCodec = viewModel::forceSoftwareAudioForCodec,
                onResetPassthroughForCodec = viewModel::resetPassthroughForCodec,
                onDismiss = onDismissModal,
                onSelectTrack = { id ->
                    if (showTrackSelection == TrackType.TEXT) {
                        viewModel.deactivateLiveTranslation()
                        viewModel.selectSubtitleTrack(id)
                    } else if (id != null) viewModel.selectAudioTrack(id)
                },
                onSearchOnline = onOpenSubtitleSearch,
                onLoadLocal = { onDismissModal(); onPickLocalSubtitle() },
                onAdjustOffset = viewModel::adjustSubtitleOffset,
                onResetOffset = viewModel::resetSubtitleOffset,
                onSetTextScale = viewModel::setSubtitleTextScale,
                onSetOpacity = viewModel::setSubtitleBackgroundOpacity,
                onSelectStremioSubtitle = viewModel::selectStremioSubtitle,
                onRetryStremioSubtitles = viewModel::retryStremioAddonSubtitles,
            )
        } else {
            PlayerTrackSelectionDialog(
                trackType = showTrackSelection,
                audioTracks = availableAudioTracks,
                subtitleTracks = availableSubtitleTracks,
                videoTracks = availableVideoQualities,
                isCastConnected = isCastConnected,
                liveTranslationAvailable = liveTranslationAvailable,
                liveTranslationActive = liveTranslationActive,
                stremioSubtitlePicker = stremioSubtitlePicker,
                onlineSubtitleSearchAvailable = onlineSubtitleSearchAvailable,
                subtitleOffsetMs = subtitleOffsetMs,
                // The receiver picks its own quality while casting, so limits would do nothing.
                qualityLimitItems = if (isCastConnected) {
                    emptyList()
                } else {
                    val selectedQuality = availableVideoQualities.firstOrNull { it.isSelected }
                    buildPlayerQualityLimitItems(
                        isLive = viewModel.currentContentType == com.streamvault.domain.model.ContentType.LIVE,
                        canLimitContent = contentQualityScope != null,
                        canLimitProvider = viewModel.currentProviderId > 0L,
                        currentHeight = videoFormat.height.takeIf { it > 0 }
                            ?: selectedQuality?.videoHeight?.takeIf { it > 0 },
                        currentBitrateBps = selectedQuality?.videoBitrateBps?.takeIf { it > 0L }
                            ?: videoFormat.bitrate.takeIf { it > 0 }?.toLong(),
                        contentPreference = savedQualityPreference,
                        providerPreference = savedProviderQualityPreference,
                        temporaryPreference = temporaryQualityPreference,
                        hasGeneralLimit = hasGeneralQualityLimit
                    )
                },
                onQualityLimitAction = viewModel::applyQualityLimitAction,
                audioEscapeHatch = audioEscapeHatch,
                onForceSoftwareAudioForCodec = viewModel::forceSoftwareAudioForCodec,
                onResetPassthroughForCodec = viewModel::resetPassthroughForCodec,
                onDismiss = onDismissModal,
                onSelectAudio = viewModel::selectAudioTrack,
                onSelectVideo = { viewModel.selectVideoQuality(it) },
                onTrySelectVideo = viewModel::selectVideoQuality,
                onSelectSubtitle = { trackId ->
                    viewModel.deactivateLiveTranslation()
                    viewModel.selectSubtitleTrack(trackId)
                },
                onSelectLiveTranslation = {
                    viewModel.selectSubtitleTrack(null)
                    viewModel.activateLiveTranslation()
                },
                onSelectStremioSubtitle = viewModel::selectStremioSubtitle,
                onRetryStremioSubtitles = viewModel::retryStremioAddonSubtitles,
                onSearchOnlineSubtitles = onOpenSubtitleSearch,
                onOpenSubtitleOffset = onOpenSubtitleOffset,
                onLoadLocalSubtitle = {
                    onDismissModal()
                    onPickLocalSubtitle()
                },
            )
        }
    }
    if (!isInPictureInPictureMode && showSubtitleOffsetDialog) {
        val subtitleOffsetMs by viewModel.subtitleOffsetMs.collectAsStateWithLifecycle()
        PlayerSubtitleOffsetDialog(
            visible = true,
            offsetMs = subtitleOffsetMs,
            onDismiss = onDismissModal,
            onAdjust = viewModel::adjustSubtitleOffset,
            onReset = viewModel::resetSubtitleOffset
        )
    }
    if (!isInPictureInPictureMode && showSubtitleSearch) {
        PlayerExternalSubtitleSearchDialog(
            viewModel = viewModel,
            onDismiss = {
                viewModel.cancelExternalSubtitleSearch()
                onDismissModal()
            },
            onOpenSettings = {
                viewModel.cancelExternalSubtitleSearch()
                onDismissModal()
                onOpenSettings()
            }
        )
    }
    if (!isInPictureInPictureMode && showVariantSelection) {
        ChannelVariantSelectionDialog(
            visible = true,
            channel = currentChannel,
            onDismiss = onDismissModal,
            onSelectVariant = viewModel::selectLiveVariant
        )
    }
    if (!isInPictureInPictureMode && showSpeedSelection) {
        val playbackSpeed by viewModel.playbackSpeed.collectAsStateWithLifecycle()
        PlayerSpeedSelectionDialog(
            visible = true,
            selectedSpeed = playbackSpeed,
            onDismiss = onDismissModal,
            onSelectSpeed = viewModel::setPlaybackSpeed
        )
    }
    if (!isInPictureInPictureMode && showStopPlaybackTimerDialog) {
        val sleepTimerUiState by viewModel.sleepTimerUiState.collectAsStateWithLifecycle()
        PlayerSleepTimerDialog(
            visible = true,
            title = stringResource(R.string.player_stop_playback_after),
            selectedMinutes = sleepTimerUiState.stopTimerMinutes,
            onDismiss = onDismissModal,
            onSelectMinutes = { minutes ->
                viewModel.notifyUserActivity()
                viewModel.setStopPlaybackTimer(minutes)
                onDismissModal()
            }
        )
    }
    if (!isInPictureInPictureMode && showIdleStandbyTimerDialog) {
        val sleepTimerUiState by viewModel.sleepTimerUiState.collectAsStateWithLifecycle()
        PlayerSleepTimerDialog(
            visible = true,
            title = stringResource(R.string.player_idle_standby_after),
            selectedMinutes = sleepTimerUiState.idleTimerMinutes,
            onDismiss = onDismissModal,
            onSelectMinutes = { minutes ->
                viewModel.notifyUserActivity()
                viewModel.setIdleStandbyTimer(minutes)
                onDismissModal()
            }
        )
    }
    if (!isInPictureInPictureMode && showEpisodePicker) {
        val currentSeries by viewModel.currentSeries.collectAsStateWithLifecycle()
        val currentEpisode by viewModel.currentEpisode.collectAsStateWithLifecycle()
        val seasons = remember(currentSeries) {
            currentSeries?.seasons.sanitizedForPlayer().orEmpty()
        }
        VodEpisodeSheet(
            seasons = seasons,
            currentEpisodeId = currentEpisode?.id ?: fallbackEpisodeId,
            currentSeasonNumber = currentEpisode?.seasonNumber ?: fallbackSeasonNumber,
            onDismiss = onDismissModal,
            onSelectEpisode = { episode ->
                onDismissModal()
                viewModel.playEpisode(episode)
            }
        )
    }
}
