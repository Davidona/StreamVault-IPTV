package com.streamvault.feature.playback.player.phone

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.platform.LocalCastAvailable
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.playback.isArchivePlayable
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.player.SleepTimerUiState
import com.streamvault.feature.playback.player.overlay.formatPlaybackSpeedLabel
import com.streamvault.feature.playback.player.rememberSupportsPictureInPicture

/**
 * The "More" sheet of the phone live and catch-up controls: every action of the television overlay that has no
 * place in the over-video rows, each under the condition the television overlay shows it. Each row closes the
 * sheet, then runs (that is [AppActionSheet]'s contract).
 */
@Composable
internal fun LivePlayerMoreSheetPhone(
    contentType: String,
    isCatchUpPlayback: Boolean,
    currentProgram: Program?,
    currentChannel: Channel?,
    currentRecordingStatus: RecordingStatus?,
    isMuted: Boolean,
    playbackSpeed: Float,
    aspectRatioLabel: String,
    subtitleTrackCount: Int,
    liveTranslationAvailable: Boolean,
    audioTrackCount: Int,
    videoQualityCount: Int,
    sleepTimerUiState: SleepTimerUiState,
    audioVideoSyncEnabled: Boolean,
    showEpisodesAction: Boolean,
    isCastConnected: Boolean,
    showExternalPlayerAction: Boolean,
    hasLastChannel: Boolean,
    isSingleStream: Boolean = false,
    onAddToPlaylist: (() -> Unit)? = null,
    onRestartProgram: () -> Unit,
    onOpenArchive: () -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onScheduleRecording: () -> Unit,
    onScheduleDailyRecording: () -> Unit,
    onScheduleWeeklyRecording: () -> Unit,
    onScheduleByTime: () -> Unit,
    onToggleAspectRatio: () -> Unit,
    onOpenSubtitleTracks: () -> Unit,
    onOpenAudioTracks: () -> Unit,
    onOpenVideoTracks: () -> Unit,
    onOpenPlaybackSpeed: () -> Unit,
    onOpenStopPlaybackTimer: () -> Unit,
    onOpenIdleStandbyTimer: () -> Unit,
    onOpenAudioVideoSync: () -> Unit,
    onOpenEpisodes: () -> Unit,
    onOpenSplitScreen: () -> Unit,
    onEnterPictureInPicture: () -> Unit,
    onToggleMute: () -> Unit,
    onCast: () -> Unit,
    onStopCasting: () -> Unit,
    onOpenExternalPlayer: () -> Unit,
    onLastChannel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val pictureInPictureAvailable = rememberSupportsPictureInPicture()
    val castAvailable = LocalCastAvailable.current
    val isLive = contentType == "LIVE"
    val canRestartProgram = isLive &&
        currentChannel != null &&
        currentProgram != null &&
        currentChannel.isArchivePlayable(currentProgram)

    val stopTimerLabel = if (sleepTimerUiState.stopTimerActive) {
        stringResource(R.string.player_stop_timer_status, formatSheetTimerRemaining(sleepTimerUiState.stopRemainingMs))
    } else {
        stringResource(R.string.player_stop_playback_after)
    }
    val idleTimerLabel = if (sleepTimerUiState.idleTimerActive) {
        stringResource(R.string.player_idle_timer_status, formatSheetTimerRemaining(sleepTimerUiState.idleRemainingMs))
    } else {
        stringResource(R.string.player_idle_standby_after)
    }

    val actions = buildList {
        if (isSingleStream && onAddToPlaylist != null) {
            add(
                AppSheetAction(
                    stringResource(R.string.player_action_add_to_playlist),
                    Icons.AutoMirrored.Filled.PlaylistAdd,
                    onClick = onAddToPlaylist
                )
            )
        }
        if (hasLastChannel) {
            add(AppSheetAction(stringResource(R.string.player_last_channel_action), Icons.Default.SwapHoriz, onClick = onLastChannel))
        }
        if (canRestartProgram) {
            add(AppSheetAction(stringResource(R.string.player_restart), Icons.Default.Replay, onClick = onRestartProgram))
            add(AppSheetAction(stringResource(R.string.player_archive), Icons.Default.History, onClick = onOpenArchive))
        }
        if (isLive && !isSingleStream) {
            if (currentRecordingStatus == RecordingStatus.RECORDING) {
                add(AppSheetAction(stringResource(R.string.player_stop_recording), Icons.Default.Stop, onClick = onStopRecording))
            } else {
                add(AppSheetAction(stringResource(R.string.player_record), Icons.Default.FiberManualRecord, onClick = onStartRecording))
                add(AppSheetAction(stringResource(R.string.player_schedule_recording), Icons.Default.Schedule, onClick = onScheduleRecording))
                add(AppSheetAction(stringResource(R.string.player_schedule_daily_recording), Icons.Default.Event, onClick = onScheduleDailyRecording))
                add(AppSheetAction(stringResource(R.string.player_schedule_weekly_recording), Icons.Default.Event, onClick = onScheduleWeeklyRecording))
                add(AppSheetAction(stringResource(R.string.player_schedule_by_time), Icons.Default.Schedule, onClick = onScheduleByTime))
            }
        }
        add(AppSheetAction(stringResource(R.string.player_aspect_ratio_label, aspectRatioLabel), Icons.Default.AspectRatio, onClick = onToggleAspectRatio))
        if (subtitleTrackCount > 0 || liveTranslationAvailable || LocalSubtitleLoadingAvailable) {
            add(AppSheetAction(stringResource(R.string.player_subs), Icons.Default.ClosedCaption, onClick = onOpenSubtitleTracks))
        }
        if (audioTrackCount > 0) {
            add(AppSheetAction(stringResource(R.string.player_audio), Icons.Default.Audiotrack, onClick = onOpenAudioTracks))
        }
        if (videoQualityCount > 0) {
            add(AppSheetAction(stringResource(R.string.player_video_quality), Icons.Default.HighQuality, onClick = onOpenVideoTracks))
        }
        if (!isLive || isCatchUpPlayback) {
            add(
                AppSheetAction(
                    stringResource(R.string.player_playback_speed_value, formatPlaybackSpeedLabel(playbackSpeed)),
                    Icons.Default.Speed,
                    onClick = onOpenPlaybackSpeed
                )
            )
        }
        add(AppSheetAction(stopTimerLabel, Icons.Default.Timer, onClick = onOpenStopPlaybackTimer))
        add(AppSheetAction(idleTimerLabel, Icons.Default.Timer, onClick = onOpenIdleStandbyTimer))
        if (audioVideoSyncEnabled && !isCastConnected) {
            add(AppSheetAction(stringResource(R.string.player_av_sync_short), Icons.Default.Sync, onClick = onOpenAudioVideoSync))
        }
        if (!isSingleStream) {
            add(AppSheetAction(stringResource(R.string.multiview_nav), Icons.Default.GridView, onClick = onOpenSplitScreen))
        }
        if (pictureInPictureAvailable) {
            add(AppSheetAction(stringResource(R.string.player_picture_in_picture), Icons.Default.PictureInPictureAlt, onClick = onEnterPictureInPicture))
        }
        if (showExternalPlayerAction) {
            add(AppSheetAction(stringResource(R.string.player_open_in_external_player), Icons.AutoMirrored.Filled.OpenInNew, onClick = onOpenExternalPlayer))
        }
        add(
            AppSheetAction(
                stringResource(if (isMuted) R.string.player_unmute else R.string.player_mute),
                if (isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                onClick = onToggleMute
            )
        )
        if (castAvailable) {
            add(
                AppSheetAction(
                    stringResource(if (isCastConnected) R.string.player_stop_casting else R.string.player_cast),
                    if (isCastConnected) Icons.Default.CastConnected else Icons.Default.Cast,
                    onClick = if (isCastConnected) onStopCasting else onCast
                )
            )
        }
        if (showEpisodesAction) {
            add(AppSheetAction(stringResource(R.string.player_episodes), Icons.Default.VideoLibrary, onClick = onOpenEpisodes))
        }
    }

    AppActionSheet(
        title = stringResource(R.string.player_more),
        actions = actions,
        onDismissRequest = onDismiss,
    )
}

/** The television overlay always offers subtitles on live (its `localSubtitleLoadingAvailable` defaults to true). */
private const val LocalSubtitleLoadingAvailable = true

/** Same rounding and units as the television overlay's timer label. */
internal fun formatSheetTimerRemaining(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) + 999L) / 1000L
    if (totalSeconds < 60L) return "${totalSeconds}s"
    val totalMinutes = (totalSeconds + 59L) / 60L
    return if (totalMinutes < 60L) {
        "${totalMinutes}m"
    } else {
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        if (minutes == 0L) "${hours}h" else "${hours}h ${minutes}m"
    }
}
