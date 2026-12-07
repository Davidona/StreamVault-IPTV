package com.streamvault.feature.playback.player

import com.streamvault.domain.util.runSuspendCatching
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.manager.ScheduledRecordingConflict
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.feature.playback.R
import com.streamvault.player.PlaybackState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val RECORD_AFTER_SWITCH_READY_TIMEOUT_MS = 15_000L

/**
 * Connection-limit gate for committing a live channel switch.
 *
 * A zap away from the playing channel can end a recording that holds the account's only connection.
 * When a running recording of the target's provider is not of the target channel, the switch waits
 * for [PlayerRecordingCoordinator.checkConnections]; if it would stop a recording, the viewer is asked
 * first and [commit] only runs after they agree. Returns true when the switch was taken over (the
 * caller must stop); false when it should proceed right now (the common case stays synchronous).
 */
internal fun PlayerViewModel.deferZapForConnectionCheck(target: Channel, commit: () -> Unit): Boolean {
    if (zapGateBypass) return false
    if (currentContentType != ContentType.LIVE || isCatchUpPlayback()) return false
    val playing = currentChannelFlow.value ?: return false
    if (playing.id == target.id) return false
    val targetProviderId = zappedChannelProviderId(currentProviderId, target)
    val recordingMayConflict = recordingItems.value.any {
        it.status == RecordingStatus.RECORDING && it.providerId == targetProviderId && it.channelId != target.id
    }
    if (!recordingMayConflict) return false

    val playingProviderId = currentProviderId
    zapConnectionCheckJob?.cancel()
    zapConnectionCheckJob = viewModelScope.launch {
        val prompt = connectionPromptController.evaluateZap(
            playingProviderId = playingProviderId,
            playingChannelId = playing.id,
            playingChannelName = playing.name,
            target = target,
            targetProviderId = targetProviderId
        )
        if (prompt == null) {
            commitSwitchBypassingGate(commit)
        } else {
            connectionPromptController.showZapConflict(
                prompt = prompt,
                onStopFailed = {
                    showPlayerNotice(message = appContext.getString(R.string.player_recording_failed_notice))
                },
                commit = { commitSwitchBypassingGate(commit) }
            )
        }
    }
    return true
}

private fun PlayerViewModel.commitSwitchBypassingGate(commit: () -> Unit) {
    zapGateBypass = true
    try {
        commit()
    } finally {
        zapGateBypass = false
    }
}

/** Tunes to [channel] regardless of the connection gate (the viewer already decided). */
internal fun PlayerViewModel.switchToLiveChannelNow(channel: Channel) {
    commitSwitchBypassingGate {
        val index = channelList.indexOfFirst { it.id == channel.id }
        if (index != -1) changeChannel(index) else playChannelOutsideZappingList(channel)
    }
}

private suspend fun PlayerViewModel.channelNameFor(channelId: Long): String {
    channelList.firstOrNull { it.id == channelId }?.let { return it.name }
    currentChannelFlow.value?.takeIf { it.id == channelId }?.let { return it.name }
    return runSuspendCatching { playerChannelCoordinator.getChannel(channelId)?.name }.getOrNull()
        ?: appContext.getString(R.string.player_conn_other_channel)
}

/** Resolves a channel by id from the zapping list, falling back to the repository. */
private suspend fun PlayerViewModel.channelById(channelId: Long): Channel? =
    channelList.firstOrNull { it.id == channelId }
        ?: runSuspendCatching { playerChannelCoordinator.getChannel(channelId) }.getOrNull()

/**
 * A manual recording failed because another channel's playback holds the only connection: ask
 * whether to tune to [target] and record there. Returns true when the prompt was shown.
 */
internal suspend fun PlayerViewModel.promptSwitchAndRecordIfBlocked(
    result: com.streamvault.domain.model.Result<com.streamvault.domain.model.RecordingItem>,
    target: Channel
): Boolean {
    val failure = (result as? com.streamvault.domain.model.Result.Error)?.exception
        as? com.streamvault.domain.model.ProviderConnectionInUseException ?: return false
    val prompt = connectionInUsePromptFor(
        result = result,
        targetChannelName = target.name,
        playingChannelName = channelNameFor(failure.playingChannelId)
    ) ?: return false
    connectionPromptController.showRecordNeedsSwitch(prompt) { switchToChannelAndRecord(target) }
    return true
}

/** Tunes the player to [target] (when it is not already there), waits for it to play, then records it. */
internal fun PlayerViewModel.switchToChannelAndRecord(target: Channel) {
    viewModelScope.launch {
        if (!isPlayingLiveChannel(target.id)) {
            switchToLiveChannelNow(target)
            withTimeoutOrNull(RECORD_AFTER_SWITCH_READY_TIMEOUT_MS) {
                playerEngine.playbackState.first { it == PlaybackState.READY }
            }
        }
        startManualRecording()
    }
}

/**
 * A scheduled recording is due while this player shows another channel of the same provider. Only a
 * live player takes part; anything else answers at once that the recording may go ahead.
 */
internal fun PlayerViewModel.onScheduledRecordingConflict(conflict: ScheduledRecordingConflict) {
    if (currentContentType != ContentType.LIVE || isCatchUpPlayback()) {
        playerRecordingCoordinator.resolveScheduledConflict(conflict.recordingId, switchToRecording = true)
        return
    }
    viewModelScope.launch {
        val playingName = currentChannelFlow.value?.name ?: channelNameFor(conflict.playingChannelId)
        connectionPromptController.showScheduledConflict(
            conflict = conflict,
            playingChannelName = playingName,
            switchToChannel = { channelId -> channelById(channelId)?.let { switchToLiveChannelNow(it) } }
        )
    }
}
