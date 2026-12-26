package com.streamvault.feature.playback.player

import android.content.Context
import com.streamvault.domain.playback.ArchiveReplayMechanism
import com.streamvault.domain.playback.archivePlaybackCapability
import com.streamvault.domain.model.Channel
import com.streamvault.feature.playback.R

internal fun updateChannelDiagnosticsState(
    currentState: PlayerDiagnosticsUiState,
    channel: Channel,
    context: Context
): PlayerDiagnosticsUiState {
    val archiveCapability = channel.archivePlaybackCapability()
    val windowLabel = archiveCapability.windowDays
        ?.let { days -> context.resources.getQuantityString(R.plurals.player_diag_archive_window_days, days, days) }
        ?: context.getString(R.string.player_diag_archive_window_unknown)
    val archiveLabel = when {
        archiveCapability.mechanism == ArchiveReplayMechanism.XTREAM_STREAM_ID ->
            context.getString(R.string.player_diag_archive_xtream, windowLabel)
        archiveCapability.mechanism == ArchiveReplayMechanism.STALKER_ARCHIVE_TOKEN ->
            context.getString(R.string.player_diag_archive_portal, windowLabel)
        archiveCapability.mechanism == ArchiveReplayMechanism.M3U_TEMPLATE ->
            context.getString(R.string.player_diag_archive_m3u)
        archiveCapability.advertisedByProvider ->
            context.getString(R.string.player_diag_archive_incomplete)
        else -> context.getString(R.string.player_diag_archive_none)
    }
    val hints = buildList {
        if (channel.errorCount > 0) {
            add(context.resources.getQuantityString(R.plurals.player_diag_hint_errors, channel.errorCount, channel.errorCount))
        }
        if (channel.alternativeStreams.isNotEmpty()) {
            add(context.getString(R.string.player_diag_hint_alternates, channel.alternativeStreams.size))
        }
        if (archiveCapability.advertisedByProvider && !archiveCapability.canBuildReplayCandidate) {
            add(context.getString(R.string.player_diag_hint_replay_metadata))
        }
        if (archiveCapability.canBuildReplayCandidate && !archiveCapability.hasKnownWindow) {
            add(context.getString(R.string.player_diag_hint_window_unknown))
        }
    }
    return currentState.copy(
        alternativeStreamCount = channel.alternativeStreams.size,
        channelErrorCount = channel.errorCount,
        archiveSupportLabel = archiveLabel,
        troubleshootingHints = hints.take(4)
    )
}
