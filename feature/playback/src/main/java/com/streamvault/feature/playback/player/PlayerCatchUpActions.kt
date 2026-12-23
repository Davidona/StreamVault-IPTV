package com.streamvault.feature.playback.player

import androidx.lifecycle.viewModelScope
import com.streamvault.domain.playback.isArchivePlayable
import com.streamvault.core.navigation.PlaybackStartMode
import com.streamvault.domain.model.ContentType
import com.streamvault.feature.playback.R
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import kotlinx.coroutines.launch

internal suspend fun resolveCatchUpStreamInfo(
    candidateUrl: String,
    title: String,
    currentContentId: Long,
    currentProviderId: Long,
    resolveStreamInfo: suspend (String, Long, Long, ContentType) -> StreamInfo?
): StreamInfo? = resolveStreamInfo(candidateUrl, currentContentId, currentProviderId, ContentType.LIVE)
    ?.copy(title = title, playbackContentKind = PlaybackContentKind.CATCH_UP)

/** Resolves the item on screen again: a replay stays a replay, anything else keeps its content type. */
internal suspend fun resolveSameItemStreamInfo(
    isCatchUp: Boolean,
    logicalUrl: String,
    title: String,
    currentContentId: Long,
    currentProviderId: Long,
    currentContentType: ContentType,
    resolveStreamInfo: suspend (String, Long, Long, ContentType) -> StreamInfo?
): StreamInfo? = if (isCatchUp) {
    resolveCatchUpStreamInfo(logicalUrl, title, currentContentId, currentProviderId, resolveStreamInfo)
} else {
    resolveStreamInfo(logicalUrl, currentContentId, currentProviderId, currentContentType)
}

internal suspend fun PlayerViewModel.resolveCurrentItemStreamInfo(logicalUrl: String): StreamInfo? =
    resolveSameItemStreamInfo(
        isCatchUp = isCatchUpPlayback(),
        logicalUrl = logicalUrl,
        title = currentTitle,
        currentContentId = currentContentId,
        currentProviderId = currentProviderId,
        currentContentType = currentContentType,
        resolveStreamInfo = if (isCatchUpPlayback()) this::resolveArchiveStreamInfo else ::resolvePlaybackStreamInfo
    )

/** Resolves a replay address, with what the playlist declares for its channel. */
internal suspend fun PlayerViewModel.resolveArchiveStreamInfo(
    logicalUrl: String,
    channelId: Long,
    providerId: Long,
    contentType: ContentType
): StreamInfo? = resolvePlaybackStreamInfo(logicalUrl, channelId, providerId, contentType)
    ?.let { playerContentResolver.withReplayMetadata(channelId, it) }

internal suspend fun PlayerViewModel.startCatchUpPlayback(
    urls: List<String>,
    title: String,
    recoveryAction: String,
    requestVersionOverride: Long? = null
) {
    val requestVersion = requestVersionOverride ?: beginPlaybackSession()
    val candidates = urls
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .toList()
    if (candidates.isEmpty()) return

    clearPlaybackResolutionFailure()
    currentTitle = title
    playbackTitleFlow.value = title
    pendingCatchUpUrls = candidates
    playerRecoveryCoordinator.clearStreamAttempts()
    updateStreamClass("Catch-up")
    appendRecoveryAction(recoveryAction)
    // The new session cancelled the guide refresh; keep Now/Next (and Restart) current.
    currentChannelFlow.value?.let { channel ->
        requestEpg(
            providerId = currentProviderId,
            epgChannelId = channel.epgChannelId,
            streamId = channel.streamId,
            internalChannelId = channel.id
        )
    }

    var attemptedPreparation = false
    var showedPreparationFailure = false
    candidates.forEachIndexed { index, candidateUrl ->
        if (!isActivePlaybackSession(requestVersion)) return
        currentStreamUrl = candidateUrl
        playerRecoveryCoordinator.markStreamAttempt(candidateUrl)
        appendRecoveryAction("Trying catch-up candidate ${index + 1}/${candidates.size}")
        android.util.Log.i(
            "PlayerVM",
            "catch-up candidate selected index=${index + 1}/${candidates.size}"
        )

        val catchupStream = resolveCatchUpStreamInfo(
            candidateUrl = candidateUrl,
            title = currentTitle,
            currentContentId = currentContentId,
            currentProviderId = currentProviderId,
            resolveStreamInfo = this::resolveArchiveStreamInfo
        ) ?: run {
            android.util.Log.w(
                "PlayerVM",
                "catch-up candidate unresolved index=${index + 1}/${candidates.size}"
            )
            return@forEachIndexed
        }

        if (receiverHasPlayback) {
            castInsteadOfPlaying(catchupStream, PlaybackStartMode.START_OVER, requestVersion)
            return
        }

        attemptedPreparation = true
        val shouldShowFailureNotice = index == candidates.lastIndex
        if (preparePlayer(
                streamInfo = catchupStream,
                requestVersion = requestVersion,
                showFailureNotice = shouldShowFailureNotice
            )
        ) {
            appendRecoveryAction("Started catch-up candidate ${index + 1}/${candidates.size}")
            android.util.Log.i(
                "PlayerVM",
                "catch-up candidate prepared index=${index + 1}/${candidates.size}"
            )
            playerEngine.play()
            return
        }
        if (shouldShowFailureNotice) {
            showedPreparationFailure = true
        }
        android.util.Log.w(
            "PlayerVM",
            "catch-up candidate failed index=${index + 1}/${candidates.size}"
        )
    }

    if (isActivePlaybackSession(requestVersion) && !showedPreparationFailure) {
        val fallbackReason = UiMessage.of(R.string.player_catchup_unavailable_now).resolve(appContext)
        val reason = if (attemptedPreparation) {
            playerDiagnostics.value.lastFailureReason ?: fallbackReason
        } else {
            fallbackReason
        }
        setLastFailureReason(reason)
        showPlayerNotice(
            message = reason,
            recoveryType = PlayerRecoveryType.CATCH_UP,
            actions = buildRecoveryActions(PlayerRecoveryType.CATCH_UP)
        )
    }
}

fun PlayerViewModel.playCatchUp(program: Program) {
    viewModelScope.launch {
        val requestVersion = prepareRequestVersion
        val channel = currentChannelFlow.value
        if (channel == null || !channel.isArchivePlayable(program)) {
            return@launch
        }
        val start = program.startTime / 1000L
        val end = program.endTime / 1000L
        val streamId = channel.id
        val providerId = currentProviderId

        if (providerId == -1L || streamId == 0L) {
            val needsChannelMessage = UiMessage.of(R.string.player_catchup_needs_channel).resolve(appContext)
            setLastFailureReason(needsChannelMessage)
            showPlayerNotice(
                message = needsChannelMessage,
                recoveryType = PlayerRecoveryType.CATCH_UP,
                actions = buildRecoveryActions(PlayerRecoveryType.CATCH_UP)
            )
            return@launch
        }

        val catchUpUrls = when (val catchUpResult = playerProviderCoordinator.buildCatchUpUrls(providerId, streamId, start, end)) {
            is Result.Success -> catchUpResult.data
            is Result.Error -> {
            if (!isActivePlaybackSession(requestVersion)) return@launch
            setLastFailureReason(catchUpResult.message)
            showPlayerNotice(
                message = catchUpResult.message,
                recoveryType = PlayerRecoveryType.SOURCE,
                actions = buildRecoveryActions(PlayerRecoveryType.SOURCE)
            )
            return@launch
            }
            is Result.Loading -> return@launch
        }
        if (!isActivePlaybackSession(requestVersion)) return@launch
        if (catchUpUrls.isNotEmpty()) {
            playerPlaybackContextCoordinator.storeSelectedCatchUpProgram(program)
            startCatchUpPlayback(
                urls = catchUpUrls,
                title = "${channel.name}: ${program.title}",
                recoveryAction = "Started program replay"
            )
        } else {
            val reason = resolveCatchUpFailureMessage(
                channel,
                archiveRequested = true,
                programHasArchive = program.hasArchive
            ).resolve(appContext)
            setLastFailureReason(reason)
            showPlayerNotice(
                message = reason,
                recoveryType = PlayerRecoveryType.CATCH_UP,
                actions = buildRecoveryActions(PlayerRecoveryType.CATCH_UP)
            )
        }
    }
}
