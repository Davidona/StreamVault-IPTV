package com.streamvault.feature.playback.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.playback.isArchivePlayable
import com.streamvault.domain.model.ContentType
import com.streamvault.feature.playback.R
import com.streamvault.player.PlaybackState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens the system "Alarms & reminders" page for this app. TV builds often lack that page, so
 * it falls back to the app details screen, and a missing settings UI is never fatal.
 */
internal fun openExactAlarmSettings(context: Context) {
    val packageUri = Uri.fromParts("package", context.packageName, null)
    val candidates = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri))
        }
        add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
    }
    val intent = candidates.firstOrNull { it.resolveActivity(context.packageManager) != null } ?: return
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

fun PlayerViewModel.dismissPlayerNotice() {
    playerNoticeHideJob?.cancel()
    _playerNotice.value = null
}

internal fun PlayerViewModel.dismissRecoveredNoticeIfPresent() {
    val notice = _playerNotice.value ?: return
    if (notice.isRetryNotice || notice.recoveryType != PlayerRecoveryType.UNKNOWN) {
        dismissPlayerNotice()
    }
}

fun PlayerViewModel.runPlayerNoticeAction(action: PlayerNoticeAction) {
    when (action) {
        PlayerNoticeAction.RETRY -> {
            appendRecoveryAction("Manual retry")
            retryStream(currentStreamUrl, currentChannelFlow.value?.epgChannelId)
        }
        PlayerNoticeAction.LAST_CHANNEL -> {
            appendRecoveryAction("Returned to last channel")
            zapToLastChannel()
        }
        PlayerNoticeAction.ALTERNATE_STREAM -> {
            appendRecoveryAction("Manual alternate stream")
            tryAlternateStream()
        }
        PlayerNoticeAction.OPEN_GUIDE -> {
            appendRecoveryAction("Opened guide from recovery")
            openEpgOverlay()
        }
        PlayerNoticeAction.ALLOW_EXACT_ALARMS -> {
            appendRecoveryAction("Opened exact alarm settings")
            openExactAlarmSettings(appContext)
        }
        PlayerNoticeAction.REMOVE_QUALITY_LIMIT -> removeNoticedQualityLimit()
        PlayerNoticeAction.PLAY_QUALITY_VERSION ->
            playerNotice.value?.qualityVersion?.let { selectLiveVariant(it.rawChannelId) }
    }
    dismissPlayerNotice()
}

internal fun PlayerViewModel.showPlayerNotice(
    message: String,
    recoveryType: PlayerRecoveryType = PlayerRecoveryType.UNKNOWN,
    actions: List<PlayerNoticeAction> = emptyList(),
    durationMs: Long = playerNoticeTimeoutMs,
    isRetryNotice: Boolean = false,
    qualityVersion: PlayerQualityVersion? = null
) {
    playerNoticeHideJob?.cancel()
    _playerNotice.value = PlayerNoticeState(
        message = message,
        recoveryType = recoveryType,
        actions = actions.distinct(),
        isRetryNotice = isRetryNotice,
        qualityVersion = qualityVersion
    )
    playerNoticeHideJob = viewModelScope.launch {
        delay(durationMs)
        if (_playerNotice.value?.message == message) {
            _playerNotice.value = null
        }
    }
}

internal fun PlayerViewModel.showRetryNotice(status: com.streamvault.player.PlayerRetryStatus) {
    val formatLabel = resolvePlaybackFormatLabel(
        currentResolvedPlaybackUrl = currentResolvedPlaybackUrl,
        currentStreamUrl = currentStreamUrl
    )
    val message = buildRetryNoticeMessage(formatLabel, status).resolve(appContext)
    showPlayerNotice(
        message = message,
        recoveryType = PlayerRecoveryType.NETWORK,
        durationMs = maxOf(playerNoticeTimeoutMs, status.delayMs + 1500L),
        isRetryNotice = true
    )
}

/** [formatLabel] is the stream format ("HLS", "TS") or null when it is unknown. */
internal fun buildRetryNoticeMessage(
    formatLabel: String?,
    status: com.streamvault.player.PlayerRetryStatus
): UiMessage {
    val format: Any = formatLabel ?: UiMessage.of(R.string.player_retry_format_stream)
    val delaySeconds = status.delayMs / 1_000L
    return if (delaySeconds >= 1L) {
        UiMessage.of(R.string.player_retry_notice_delay, format, status.attempt, status.maxAttempts, delaySeconds)
    } else {
        UiMessage.of(R.string.player_retry_notice, format, status.attempt, status.maxAttempts)
    }
}

/** Plays the programme on screen from its start: the replayed one during a replay, else the one on air. */
fun PlayerViewModel.restartCurrentProgram() {
    val replayed = playerPlaybackContextCoordinator.selectedCatchUpProgram?.takeIf { isCatchUpPlayback.value }
    val program = replayed ?: currentProgram.value ?: return
    val channel = currentChannelFlow.value ?: return
    if (channel.isArchivePlayable(program)) {
        playCatchUp(program)
    }
}

fun PlayerViewModel.retryStream(streamUrl: String, epgChannelId: String?) {
    if (currentContentType == ContentType.SERIES_EPISODE &&
        episodeSourceState.source(episodeSourceState.token) != null && streamUrl == currentStreamUrl) {
        retryPhysicalEpisode()
        return
    }
    // A retry carries on where the viewer was. An item that never played has no position here,
    // so it opens as usual and still offers its saved one.
    val resumeAt = rememberRetryPosition()
    if (isCatchUpPlayback.value) {
        clearPlaybackResolutionFailure()
        val requestVersion = beginPlaybackSession()
        playbackSessionScope(requestVersion)?.launch {
            val streamInfo = resolveCurrentItemStreamInfo(streamUrl) ?: return@launch
            if (!isActivePlaybackSession(requestVersion, streamUrl)) return@launch
            if (!prepareOrCast(streamInfo.copy(title = streamInfo.title ?: currentTitle), requestVersion)) return@launch
            resumeAt?.let(playerEngine::seekTo)
            playIfForeground()
        }
        return
    }
    if (resumeAt == null) {
        prepareCurrentItem(streamUrl = streamUrl, epgChannelId = epgChannelId)
        return
    }
    // Carried the same way as after a process restore, so it also works without watch history.
    pendingProcessRestorePosition = currentContentId to resumeAt
    prepareCurrentItem(
        streamUrl = streamUrl,
        epgChannelId = epgChannelId,
        startMode = com.streamvault.core.navigation.PlaybackStartMode.RESUME
    )
}

/**
 * The position a retry of the item on screen continues at, or null for live TV and for an item
 * that did not play yet. Kept until playback is ready, so a second failed try does not lose it.
 */
private fun PlayerViewModel.rememberRetryPosition(): Long? {
    if (currentContentType == ContentType.LIVE && !isCatchUpPlayback.value) return null
    val programStartMs = playerPlaybackContextCoordinator.selectedCatchUpProgram
        ?.takeIf { isCatchUpPlayback.value }?.startTime
    val playedPositionMs = playerEngine.currentPosition.value.takeIf {
        it > 0L && !isResumeChoiceOpen &&
            isEngineMediaForCurrentContent(readySideEffectsRequestVersion, prepareRequestVersion)
    }
    val position = playedPositionMs ?: retryPosition
        ?.takeIf { it.contentId == currentContentId && it.programStartMs == programStartMs }
        ?.positionMs
    retryPosition = position?.let { RetryPosition(currentContentId, programStartMs, it) }
    return position
}

internal data class RetryPosition(val contentId: Long, val programStartMs: Long?, val positionMs: Long)

/**
 * Re-prepares the item on screen from the ViewModel's current state, which follows zaps,
 * auto-advanced episodes and Stremio addon context (reference, request headers, subtitles).
 */
internal fun PlayerViewModel.prepareCurrentItem(
    streamUrl: String,
    epgChannelId: String?,
    startMode: com.streamvault.core.navigation.PlaybackStartMode =
        com.streamvault.core.navigation.PlaybackStartMode.PROMPT,
    archiveProgram: com.streamvault.domain.model.Program? = null
) {
    val currentId = if (currentContentType == ContentType.LIVE) {
        if (currentChannelIndex != -1 && channelList.isNotEmpty()) channelList[currentChannelIndex].id else currentContentId
    } else {
        currentContentId
    }
    prepare(
        streamUrl = streamUrl,
        epgChannelId = epgChannelId,
        internalChannelId = currentId,
        categoryId = currentCategoryId,
        providerId = currentProviderId,
        isVirtual = isVirtualCategory,
        combinedProfileId = currentCombinedProfileId,
        combinedSourceFilterProviderId = currentCombinedSourceFilterProviderId,
        contentType = currentContentType.name,
        title = currentTitle,
        artworkUrl = currentArtworkUrl,
        archiveStartMs = archiveProgram?.startTime,
        archiveEndMs = archiveProgram?.endTime,
        archiveTitle = archiveProgram?.title,
        seriesId = currentSeriesId,
        seasonNumber = currentSeasonNumber,
        episodeNumber = currentEpisodeNumber,
        episodeId = currentStableEpisodeId,
        remoteContentId = currentRemoteContentId,
        remoteSeriesId = currentRemoteSeriesId,
        startMode = startMode,
        stremioPlaybackReference = currentStremioPlaybackReference,
        stremioMediaRequestHeaders = currentStremioMediaRequestHeaders,
        isSingleStream = isSingleStreamFlow.value,
        requestHeaders = currentRequestHeaders,
        singleStreamDrm = currentSingleStreamDrm,
        stremioInlineSubtitles = currentStremioInlineSubtitles
    )
}

private const val CATCH_UP_REENTRY_SEEK_TIMEOUT_MS = 20_000L

/**
 * The player screen re-entered composition for a route this ViewModel already prepared. Its
 * disposal stopped the session, so restart the item on screen (not the route's original one)
 * and resume VOD at its saved position.
 */
internal fun PlayerViewModel.resumeCurrentItemAfterReentry() {
    val channel = currentChannelFlow.value
    if (currentContentType == ContentType.LIVE && channel != null) {
        val archiveProgram = playerPlaybackContextCoordinator.selectedCatchUpProgram
            ?.takeIf { isCatchUpPlayback.value }
        val resumePositionMs = playerPlaybackContextCoordinator.consumeCatchUpResumePosition()
        prepareCurrentItem(
            streamUrl = channel.streamUrl.ifBlank { currentStreamUrl },
            epgChannelId = channel.epgChannelId,
            archiveProgram = archiveProgram
        )
        if (archiveProgram != null && resumePositionMs > 0L) {
            playbackSessionScope()?.launch {
                // A paused (not stopped) engine can still report READY for the old media: wait for
                // the re-prepare to leave READY, then for the archive stream to become READY.
                val ready = withTimeoutOrNull(CATCH_UP_REENTRY_SEEK_TIMEOUT_MS) {
                    playerEngine.playbackState
                        .dropWhile { it == PlaybackState.READY }
                        .first { it == PlaybackState.READY }
                }
                if (ready != null) playerEngine.seekTo(resumePositionMs)
            }
        }
        return
    }
    prepareCurrentItem(
        streamUrl = currentStreamUrl,
        epgChannelId = null,
        startMode = com.streamvault.core.navigation.PlaybackStartMode.RESUME
    )
}
