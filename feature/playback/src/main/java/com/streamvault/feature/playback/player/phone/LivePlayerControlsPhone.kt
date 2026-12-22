package com.streamvault.feature.playback.player.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.List as ChannelListIcon
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.focus.FocusRequester
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.time.LocalUiTimeFormat
import com.streamvault.core.ui.time.createTimeFormat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.player.PlayerTimeshiftUiState
import com.streamvault.feature.playback.player.SeekPreviewState
import com.streamvault.feature.playback.player.SleepTimerUiState
import com.streamvault.feature.playback.player.formatVodDuration
import com.streamvault.feature.playback.player.rememberSupportsPictureInPicture
import kotlinx.coroutines.delay
import java.util.Date

private val ChannelLogoSize = 36.dp
private val ChannelLogoCorner = 8.dp
private val LiveDotSize = 8.dp
private val LiveDotRing = 2.dp
private val StatusIconSize = 16.dp
private val ProgressBarThickness = 4.dp
private val ProgressRowHeight = 32.dp

/** The programme progress bar of a live channel is refreshed this often while the controls show. */
private const val ProgressRefreshMs = 30_000L

/** A buffer this shallow, or a position this close to the live edge, counts as "live" (the television's limits). */
private const val MinScrubbableBufferMs = 2_000L
private const val LiveEdgeOffsetMs = 2_000L
private const val LiveEdgeFraction = 0.995f

/**
 * Phone controls for live channels and catch-up, drawn over the video (plan section 8.2). It replaces
 * `PlayerControlsOverlay` when the phone state exists; the parameters are the same plus the channel-zapping ones.
 * Nothing shows while picture-in-picture or the touch lock is on. Focus requesters and key handling of the
 * television overlay are not used: everything here is touch.
 */
@Composable
internal fun LivePlayerControlsPhone(
    visible: Boolean,
    title: String,
    contentType: String,
    isCatchUpPlayback: Boolean = false,
    isPlaying: Boolean,
    currentProgram: Program?,
    currentChannel: Channel?,
    currentChannelName: String?,
    displayChannelNumber: Int,
    currentPosition: Long,
    duration: Long,
    aspectRatioLabel: String,
    subtitleTrackCount: Int,
    liveTranslationAvailable: Boolean = false,
    audioTrackCount: Int,
    videoQualityCount: Int,
    currentRecordingStatus: RecordingStatus?,
    isMuted: Boolean,
    playbackSpeed: Float = 1f,
    mediaTitle: String?,
    sleepTimerUiState: SleepTimerUiState = SleepTimerUiState(),
    timeshiftUiState: PlayerTimeshiftUiState = PlayerTimeshiftUiState(),
    playButtonFocusRequester: FocusRequester,
    quickActionsFocusRequester: FocusRequester = FocusRequester(),
    onClose: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekBackward: () -> Unit,
    onSeekForward: () -> Unit,
    onRestartProgram: () -> Unit,
    onOpenArchive: () -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onScheduleRecording: () -> Unit,
    onScheduleDailyRecording: () -> Unit = {},
    onScheduleWeeklyRecording: () -> Unit = {},
    onScheduleByTime: () -> Unit = {},
    onToggleAspectRatio: () -> Unit,
    onOpenSubtitleTracks: () -> Unit,
    onOpenAudioTracks: () -> Unit,
    onOpenVideoTracks: () -> Unit,
    onOpenPlaybackSpeed: () -> Unit = {},
    onOpenStopPlaybackTimer: () -> Unit = {},
    onOpenIdleStandbyTimer: () -> Unit = {},
    onOpenAudioVideoSync: () -> Unit = {},
    audioVideoSyncEnabled: Boolean = false,
    showEpisodesAction: Boolean = false,
    onOpenEpisodes: () -> Unit = {},
    onOpenSplitScreen: () -> Unit,
    onEnterPictureInPicture: () -> Unit = {},
    onToggleMute: () -> Unit,
    isCastConnected: Boolean = false,
    onCast: () -> Unit = {},
    onStopCasting: () -> Unit = {},
    onSeekToLiveEdge: () -> Unit = {},
    onSeekToPosition: (Long) -> Unit = {},
    onSetScrubbingMode: (Boolean) -> Unit = {},
    showExternalPlayerAction: Boolean = false,
    onOpenExternalPlayer: () -> Unit = {},
    seekPreview: SeekPreviewState = SeekPreviewState(),
    onSeekPreviewPositionChanged: (Long?) -> Unit = {},
    clockLabelOverride: String? = null,
    onUserInteraction: () -> Unit = {},
    showBackButton: Boolean = false,
    onBackToMenu: () -> Unit = {},
    nextProgram: Program? = null,
    onPreviousChannel: () -> Unit = {},
    onNextChannel: () -> Unit = {},
    hasLastChannel: Boolean = false,
    onLastChannel: () -> Unit = {},
    onOpenChannelList: () -> Unit = {},
    onOpenGuide: () -> Unit = {},
    isSingleStream: Boolean = false,
    /** Opens "Add to playlist" for a single stream; null when the app supplies no save handler. */
    onAddToPlaylist: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val state = LocalPlayerPhoneState.current ?: return
    val active = state.interactive && !state.locked
    var showMore by remember { mutableStateOf(false) }
    val sheetVisible = showMore && active
    LaunchedEffect(active) { if (!active) showMore = false }
    DisposableEffect(sheetVisible) {
        state.sheetOpen = sheetVisible
        onDispose { state.sheetOpen = false }
    }

    val spacing = LocalAppSpacing.current
    val isCatchUp = isCatchUpPlayback
    val isLive = contentType == "LIVE" && !isCatchUpPlayback
    val pictureInPictureAvailable = rememberSupportsPictureInPicture()

    AnimatedVisibility(
        visible = visible && active,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .restartAutoHideOnTouch(onUserInteraction)
        ) {
            PlayerPhoneEdgeScrims()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .playerPhoneSafeArea()
                    .padding(horizontal = spacing.sm, vertical = spacing.xs)
            ) {
                LiveTopRow(
                    portraitPage = state.portraitPage,
                    isCatchUp = isCatchUp,
                    title = title,
                    currentProgram = currentProgram,
                    currentChannel = currentChannel,
                    currentChannelName = currentChannelName,
                    displayChannelNumber = displayChannelNumber,
                    mediaTitle = mediaTitle,
                    isRecording = currentRecordingStatus == RecordingStatus.RECORDING,
                    isMuted = isMuted,
                    sleepTimerUiState = sleepTimerUiState,
                    pictureInPictureAvailable = pictureInPictureAvailable,
                    onBack = onBackToMenu,
                    onEnterPictureInPicture = onEnterPictureInPicture,
                    onMore = { showMore = true },
                    modifier = Modifier.align(Alignment.TopCenter)
                )

                // The row mirrors in right-to-left layouts, so the arrows swap too and keep pointing outward.
                val transportRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                val backwardIcon = if (isCatchUp) Icons.Default.FastRewind else Icons.Default.SkipPrevious
                val forwardIcon = if (isCatchUp) Icons.Default.FastForward else Icons.Default.SkipNext
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(spacing.lg),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // A single stream has no neighbouring channels to step to.
                    if (!isSingleStream || isCatchUp) PlayerPhoneIconButton(
                        icon = if (transportRtl) forwardIcon else backwardIcon,
                        contentDescription = stringResource(
                            if (isCatchUp) R.string.player_rewind else R.string.player_phone_previous_channel
                        ),
                        onClick = if (isCatchUp) onSeekBackward else onPreviousChannel,
                        size = PlayerPhoneTransportButtonSize,
                        iconSize = PlayerPhoneTransportIconSize
                    )
                    PlayerPhoneIconButton(
                        icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (isPlaying) R.string.player_pause else R.string.player_play),
                        onClick = onTogglePlayPause,
                        size = PlayerPhonePlayButtonSize,
                        iconSize = PlayerPhoneTransportIconSize,
                        primary = true
                    )
                    if (!isSingleStream || isCatchUp) PlayerPhoneIconButton(
                        icon = if (transportRtl) backwardIcon else forwardIcon,
                        contentDescription = stringResource(
                            if (isCatchUp) R.string.player_forward else R.string.player_phone_next_channel
                        ),
                        onClick = if (isCatchUp) onSeekForward else onNextChannel,
                        size = PlayerPhoneTransportButtonSize,
                        iconSize = PlayerPhoneTransportIconSize
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            when {
                                isCatchUp -> CatchUpTimeline(
                                    currentPosition = currentPosition,
                                    duration = duration,
                                    onSeekToPosition = onSeekToPosition,
                                    onSetScrubbingMode = onSetScrubbingMode,
                                    onSeekPreviewPositionChanged = onSeekPreviewPositionChanged
                                )
                                isLive && timeshiftUiState.available && !isCastConnected -> TimeshiftTimeline(
                                    timeshiftUiState = timeshiftUiState,
                                    onSeekToLiveEdge = onSeekToLiveEdge,
                                    onSeekToPosition = onSeekToPosition,
                                    onSetScrubbingMode = onSetScrubbingMode
                                )
                                else -> ProgramProgress(currentProgram = currentProgram)
                            }
                        }
                        if (state.portraitPage && state.canRotate) {
                            PlayerPhoneIconButton(
                                icon = Icons.Default.Fullscreen,
                                contentDescription = stringResource(R.string.player_phone_fullscreen),
                                onClick = { state.toggleOrientation() }
                            )
                        }
                    }
                    if (!state.portraitPage) {
                        LiveActionsRow(
                            showAudio = audioTrackCount > 0,
                            showChannelActions = !isSingleStream,
                            onAddToPlaylist = onAddToPlaylist.takeIf { isSingleStream }?.let { open ->
                                { onUserInteraction(); open() }
                            },
                            canRotate = state.canRotate,
                            onOpenChannelList = onOpenChannelList,
                            onOpenGuide = onOpenGuide,
                            onOpenAudioTracks = onOpenAudioTracks,
                            onOpenSubtitleTracks = onOpenSubtitleTracks,
                            onLock = { state.locked = true },
                            onRotate = { state.toggleOrientation() }
                        )
                    }
                }
            }
        }
    }

    if (sheetVisible) {
        LivePlayerMoreSheetPhone(
            contentType = contentType,
            isCatchUpPlayback = isCatchUpPlayback,
            currentProgram = currentProgram,
            currentChannel = currentChannel,
            currentRecordingStatus = currentRecordingStatus,
            isMuted = isMuted,
            playbackSpeed = playbackSpeed,
            aspectRatioLabel = aspectRatioLabel,
            subtitleTrackCount = subtitleTrackCount,
            liveTranslationAvailable = liveTranslationAvailable,
            audioTrackCount = audioTrackCount,
            videoQualityCount = videoQualityCount,
            sleepTimerUiState = sleepTimerUiState,
            audioVideoSyncEnabled = audioVideoSyncEnabled,
            showEpisodesAction = showEpisodesAction,
            isCastConnected = isCastConnected,
            showExternalPlayerAction = showExternalPlayerAction,
            hasLastChannel = hasLastChannel,
            isSingleStream = isSingleStream,
            onAddToPlaylist = onAddToPlaylist,
            onRestartProgram = onRestartProgram,
            onOpenArchive = onOpenArchive,
            onStartRecording = onStartRecording,
            onStopRecording = onStopRecording,
            onScheduleRecording = onScheduleRecording,
            onScheduleDailyRecording = onScheduleDailyRecording,
            onScheduleWeeklyRecording = onScheduleWeeklyRecording,
            onScheduleByTime = onScheduleByTime,
            onToggleAspectRatio = onToggleAspectRatio,
            onOpenSubtitleTracks = onOpenSubtitleTracks,
            onOpenAudioTracks = onOpenAudioTracks,
            onOpenVideoTracks = onOpenVideoTracks,
            onOpenPlaybackSpeed = onOpenPlaybackSpeed,
            onOpenStopPlaybackTimer = onOpenStopPlaybackTimer,
            onOpenIdleStandbyTimer = onOpenIdleStandbyTimer,
            onOpenAudioVideoSync = onOpenAudioVideoSync,
            onOpenEpisodes = onOpenEpisodes,
            onOpenSplitScreen = onOpenSplitScreen,
            onEnterPictureInPicture = onEnterPictureInPicture,
            onToggleMute = onToggleMute,
            onCast = onCast,
            onStopCasting = onStopCasting,
            onOpenExternalPlayer = onOpenExternalPlayer,
            onLastChannel = onLastChannel,
            onDismiss = { showMore = false }
        )
    }
}

@Composable
private fun LiveTopRow(
    portraitPage: Boolean,
    isCatchUp: Boolean,
    title: String,
    currentProgram: Program?,
    currentChannel: Channel?,
    currentChannelName: String?,
    displayChannelNumber: Int,
    mediaTitle: String?,
    isRecording: Boolean,
    isMuted: Boolean,
    sleepTimerUiState: SleepTimerUiState,
    pictureInPictureAvailable: Boolean,
    onBack: () -> Unit,
    onEnterPictureInPicture: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    val stopTimerLabel = if (sleepTimerUiState.stopTimerActive) {
        stringResource(R.string.player_stop_timer_status, formatSheetTimerRemaining(sleepTimerUiState.stopRemainingMs))
    } else {
        null
    }
    val idleTimerLabel = if (sleepTimerUiState.idleTimerActive) {
        stringResource(R.string.player_idle_timer_status, formatSheetTimerRemaining(sleepTimerUiState.idleRemainingMs))
    } else {
        null
    }
    val hasStatus = isRecording || isMuted || stopTimerLabel != null || idleTimerLabel != null

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = PlayerPhoneTouchTarget),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        PlayerPhoneIconButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringResource(R.string.player_back_to_menu),
            onClick = onBack
        )
        if (portraitPage) {
            // The page under the video names the channel and programme; the band only says what kind of stream it is.
            FocusSafeLazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                fadeWidth = 0.dp
            ) {
                statusItems(
                    includeBadge = true,
                    isCatchUp = isCatchUp,
                    isRecording = isRecording,
                    isMuted = isMuted,
                    stopTimerLabel = stopTimerLabel,
                    idleTimerLabel = idleTimerLabel
                )
            }
        } else {
            val channelName = currentChannelName ?: currentChannel?.name ?: title
            val channelLine = if (displayChannelNumber > 0) {
                stringResource(R.string.channel_number_name_format, displayChannelNumber, channelName)
            } else {
                channelName
            }
            val programTitle = currentProgram?.title
                ?: mediaTitle?.takeIf { it.isNotBlank() }
                ?: if (isCatchUp) title else stringResource(R.string.player_no_guide_data)
            if (currentChannel != null) {
                ChannelLogoBadge(
                    channelName = currentChannel.name,
                    logoUrl = currentChannel.logoUrl,
                    modifier = Modifier.size(ChannelLogoSize),
                    shape = RoundedCornerShape(ChannelLogoCorner),
                    backgroundColor = AppColors.GlassOverVideo,
                    contentPadding = PaddingValues(spacing.xxs),
                    textStyle = MaterialTheme.typography.labelMedium,
                    textColor = Color.White
                )
            }
            Box(modifier = Modifier.weight(1f)) {
            Column(modifier = Modifier.playerPhoneTextScrim()) {
                Text(
                    text = channelLine,
                    // "3. Channel name" keeps its own reading order inside a right-to-left layout.
                    style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Content),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                ) {
                    KindBadge(isCatchUp = isCatchUp)
                    Text(
                        text = programTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                if (hasStatus) {
                    FocusSafeLazyRow(
                        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        fadeWidth = 0.dp
                    ) {
                        statusItems(
                            includeBadge = false,
                            isCatchUp = isCatchUp,
                            isRecording = isRecording,
                            isMuted = isMuted,
                            stopTimerLabel = stopTimerLabel,
                            idleTimerLabel = idleTimerLabel
                        )
                    }
                }
            }
            }
        }
        if (pictureInPictureAvailable) {
            PlayerPhoneIconButton(
                icon = Icons.Default.PictureInPictureAlt,
                contentDescription = stringResource(R.string.player_picture_in_picture),
                onClick = onEnterPictureInPicture
            )
        }
        PlayerPhoneIconButton(
            icon = Icons.Default.MoreVert,
            contentDescription = stringResource(R.string.player_more),
            onClick = onMore
        )
    }
}

/** LIVE (red dot and word) or Catch-up (icon and word): the kind of stream is always said in words. */
@Composable
private fun KindBadge(isCatchUp: Boolean) {
    val spacing = LocalAppSpacing.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xxs)
    ) {
        if (isCatchUp) {
            Icon(
                imageVector = Icons.Default.History,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(StatusIconSize)
            )
        } else {
            // The white ring keeps the dot visible in themes whose "live" red is dark (3:1 on the dark fill).
            Box(
                modifier = Modifier
                    .size(LiveDotSize + LiveDotRing * 2)
                    .background(Color.White, CircleShape)
                    .padding(LiveDotRing)
                    .background(AppColors.Live, CircleShape)
            )
        }
        Text(
            text = stringResource(if (isCatchUp) R.string.player_catchup_badge else R.string.player_live_ready),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1
        )
    }
}

@Composable
private fun StatusChip(icon: ImageVector, label: String, backed: Boolean, iconTint: Color = Color.White) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = if (backed) Modifier.playerPhoneTextScrim() else Modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xxs)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(StatusIconSize)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            maxLines = 1
        )
    }
}

/** Recording, muted and sleep-timer states, each as icon plus words (never colour alone). */
private fun LazyListScope.statusItems(
    includeBadge: Boolean,
    isCatchUp: Boolean,
    isRecording: Boolean,
    isMuted: Boolean,
    stopTimerLabel: String?,
    idleTimerLabel: String?
) {
    // Alone on the upright band each item carries its own black; on its side the title block already has one.
    if (includeBadge) item { Box(Modifier.playerPhoneTextScrim()) { KindBadge(isCatchUp = isCatchUp) } }
    if (isRecording) {
        item {
            StatusChip(
                backed = includeBadge,
                icon = Icons.Default.FiberManualRecord,
                label = stringResource(R.string.player_recording_badge),
                // White, not the theme's "live" red: that red is too dark on this fill in the light theme.
                iconTint = Color.White
            )
        }
    }
    if (isMuted) {
        item {
            StatusChip(
                icon = Icons.Default.VolumeOff,
                label = stringResource(R.string.player_muted_badge),
                backed = includeBadge
            )
        }
    }
    if (stopTimerLabel != null) {
        item { StatusChip(icon = Icons.Default.Timer, label = stopTimerLabel, backed = includeBadge) }
    }
    if (idleTimerLabel != null) {
        item { StatusChip(icon = Icons.Default.Timer, label = idleTimerLabel, backed = includeBadge) }
    }
}

@Composable
private fun TimeLabel(text: String, bold: Boolean = false) {
    Text(
        text = text,
        modifier = Modifier.playerPhoneTextScrim(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/** Catch-up: elapsed time, the touch timeline, total time. Wired as the television scrubber is. */
@Composable
private fun CatchUpTimeline(
    currentPosition: Long,
    duration: Long,
    onSeekToPosition: (Long) -> Unit,
    onSetScrubbingMode: (Boolean) -> Unit,
    onSeekPreviewPositionChanged: (Long?) -> Unit
) {
    val spacing = LocalAppSpacing.current
    var scrubPosition by remember { mutableStateOf<Long?>(null) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        TimeLabel(formatVodDuration(scrubPosition ?: currentPosition))
        PlayerPhoneTimeline(
            positionMs = currentPosition,
            durationMs = duration,
            onScrubStart = { onSetScrubbingMode(true) },
            onScrub = { position ->
                scrubPosition = position
                onSeekPreviewPositionChanged(position)
            },
            onScrubEnd = { position ->
                onSeekToPosition(position)
                onSeekPreviewPositionChanged(null)
                onSetScrubbingMode(false)
                scrubPosition = null
            },
            onScrubCancel = {
                onSeekPreviewPositionChanged(null)
                onSetScrubbingMode(false)
                scrubPosition = null
            },
            modifier = Modifier.weight(1f),
            enabled = duration > 0L
        )
        TimeLabel(formatVodDuration(duration))
    }
}

/**
 * Live with a local rewind buffer: the timeline spans the buffer, its right end is the live edge. Position is the
 * time into the buffer, so letting go near the right end jumps to live (as the television scrubber does).
 */
@Composable
private fun TimeshiftTimeline(
    timeshiftUiState: PlayerTimeshiftUiState,
    onSeekToLiveEdge: () -> Unit,
    onSeekToPosition: (Long) -> Unit,
    onSetScrubbingMode: (Boolean) -> Unit
) {
    val spacing = LocalAppSpacing.current
    val bufferDepthMs = timeshiftUiState.bufferDepthMs.coerceAtLeast(1L)
    val positionMs = (bufferDepthMs - timeshiftUiState.bufferedBehindLiveMs).coerceIn(0L, bufferDepthMs)
    var scrubPosition by remember { mutableStateOf<Long?>(null) }
    val offsetMs = bufferDepthMs - (scrubPosition ?: positionMs)
    val atLiveEdge = offsetMs < LiveEdgeOffsetMs
    val jumpToLiveLabel = stringResource(R.string.player_jump_to_live)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        TimeLabel(
            text = if (atLiveEdge) {
                stringResource(R.string.player_live_ready)
            } else {
                stringResource(R.string.player_live_offset, formatVodDuration(offsetMs))
            },
            bold = atLiveEdge
        )
        PlayerPhoneTimeline(
            positionMs = positionMs,
            durationMs = bufferDepthMs,
            onScrubStart = { onSetScrubbingMode(true) },
            onScrub = { position -> scrubPosition = position },
            onScrubEnd = { position ->
                if (position.toFloat() / bufferDepthMs.toFloat() >= LiveEdgeFraction) {
                    onSeekToLiveEdge()
                } else {
                    onSeekToPosition(position)
                }
                onSetScrubbingMode(false)
                scrubPosition = null
            },
            onScrubCancel = {
                onSetScrubbingMode(false)
                scrubPosition = null
            },
            modifier = Modifier.weight(1f),
            enabled = timeshiftUiState.bufferDepthMs > MinScrubbableBufferMs
        )
        if (timeshiftUiState.canSeekToLive) {
            PlayerPhoneLabeledAction(
                icon = Icons.Default.SkipNext,
                label = stringResource(R.string.player_jump_to_live_short),
                onClick = onSeekToLiveEdge,
                modifier = Modifier.semantics { contentDescription = jumpToLiveLabel }
            )
        }
    }
}

/** Live without a rewind buffer: how far through the current programme it is, read-only. */
@Composable
private fun ProgramProgress(currentProgram: Program?) {
    val start = currentProgram?.startTime ?: 0L
    val end = currentProgram?.endTime ?: 0L
    if (start <= 0L || end <= start) return
    val spacing = LocalAppSpacing.current
    val appTimeFormat = LocalUiTimeFormat.current
    val timeFormat = remember(appTimeFormat) { appTimeFormat.createTimeFormat() }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(ProgressRefreshMs)
            now = System.currentTimeMillis()
        }
    }
    val progress = ((now - start).toFloat() / (end - start).toFloat()).coerceIn(0f, 1f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ProgressRowHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        TimeLabel(timeFormat.format(Date(start)))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(ProgressBarThickness)
                .clip(CircleShape)
                .background(AppColors.GlassOverVideo)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(progress)
                    .background(Color.White)
            )
        }
        TimeLabel(timeFormat.format(Date(end)))
    }
}

/** Landscape bottom row: channel list, guide, audio and subtitles as labelled actions, then lock and rotate. */
@Composable
private fun LiveActionsRow(
    showAudio: Boolean,
    showChannelActions: Boolean,
    onAddToPlaylist: (() -> Unit)?,
    canRotate: Boolean,
    onOpenChannelList: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenAudioTracks: () -> Unit,
    onOpenSubtitleTracks: () -> Unit,
    onLock: () -> Unit,
    onRotate: () -> Unit
) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        FocusSafeLazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            fadeWidth = 0.dp
        ) {
            if (showChannelActions) {
                item {
                    PlayerPhoneLabeledAction(
                        icon = Icons.AutoMirrored.Filled.ChannelListIcon,
                        label = stringResource(R.string.player_phone_channels),
                        onClick = onOpenChannelList
                    )
                }
                item {
                    PlayerPhoneLabeledAction(
                        icon = Icons.Default.Event,
                        label = stringResource(R.string.player_action_guide),
                        onClick = onOpenGuide
                    )
                }
            }
            if (onAddToPlaylist != null) {
                item {
                    PlayerPhoneLabeledAction(
                        icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                        label = stringResource(R.string.player_action_add_to_playlist),
                        onClick = onAddToPlaylist
                    )
                }
            }
            if (showAudio) {
                item {
                    PlayerPhoneLabeledAction(
                        icon = Icons.Default.Audiotrack,
                        label = stringResource(R.string.player_audio),
                        onClick = onOpenAudioTracks
                    )
                }
            }
            item {
                PlayerPhoneLabeledAction(
                    icon = Icons.Default.ClosedCaption,
                    label = stringResource(R.string.player_subs),
                    onClick = onOpenSubtitleTracks
                )
            }
        }
        PlayerPhoneIconButton(
            icon = Icons.Default.Lock,
            contentDescription = stringResource(R.string.player_phone_lock),
            onClick = onLock
        )
        if (canRotate) {
            PlayerPhoneIconButton(
                icon = Icons.Default.ScreenRotation,
                contentDescription = stringResource(R.string.player_phone_rotate),
                onClick = onRotate
            )
        }
    }
}
