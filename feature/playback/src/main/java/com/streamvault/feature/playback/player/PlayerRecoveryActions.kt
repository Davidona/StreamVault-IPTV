package com.streamvault.feature.playback.player

import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.provider.PlaybackPlaylistRefreshOutcome
import com.streamvault.feature.playback.R
import com.streamvault.player.PlaybackState
import com.streamvault.player.PlayerError
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val PROVIDER_AUTH_RETRY_GRACE_MS = 1_200L

internal fun PlayerViewModel.buildRecoveryActions(recoveryType: PlayerRecoveryType): List<PlayerNoticeAction> {
    return PlayerRecoveryPolicy.buildActions(
        hasAlternateStream = hasAlternateStream(),
        hasLastChannel = hasLastChannel(),
        shouldOfferGuide = recoveryType == PlayerRecoveryType.CATCH_UP && currentContentType == ContentType.LIVE
    )
}

internal fun shouldAttemptProviderAuthRetry(
    providerType: ProviderType,
    contentType: ContentType
): Boolean = PlayerRecoveryPolicy.shouldAttemptProviderAuthRetry(providerType, contentType)

internal fun shouldCooldownLivePreloadAfterError(message: String?): Boolean {
    return PlayerRecoveryPolicy.shouldCooldownLivePreloadAfterError(message)
}

internal fun PlayerViewModel.cooldownLivePreloadForCurrentProvider(reason: String) {
    val providerId = currentProviderId.takeIf { it > 0L } ?: return
    if (playerRecoveryCoordinator.markLivePreloadCoolingDown(providerId)) {
        appendRecoveryAction("Disabled live preload for provider: $reason")
        clearPreloadWindow()
    }
}

internal suspend fun PlayerViewModel.tryRefreshPlaybackAfterAuthError(
    error: PlayerError,
    requestVersion: Long,
    playbackUrl: String
): PlaybackAuthRefreshResult {
    if (!isActivePlaybackSession(requestVersion, playbackUrl)) return PlaybackAuthRefreshResult.NOT_HANDLED
    val providerId = currentProviderId.takeIf { it > 0L } ?: return PlaybackAuthRefreshResult.NOT_HANDLED
    val provider = playerProviderCoordinator.getProvider(providerId) ?: return PlaybackAuthRefreshResult.NOT_HANDLED
    return when {
        PlayerRecoveryPolicy.shouldRefreshM3uPlaylistForError(provider.type, error) ->
            tryRefreshM3uPlaybackAfterAuthError(error, requestVersion, playbackUrl, providerId)
        else -> if (tryRefreshXtreamPlaybackAfterAuthError(error, requestVersion, playbackUrl)) {
            PlaybackAuthRefreshResult.RETRIED
        } else {
            PlaybackAuthRefreshResult.NOT_HANDLED
        }
    }
}

internal suspend fun PlayerViewModel.tryRefreshXtreamPlaybackAfterAuthError(
    error: PlayerError,
    requestVersion: Long,
    playbackUrl: String
): Boolean {
    if (!playerRecoveryCoordinator.canRetryXtreamAuthRefresh()) return false
    if (error !is PlayerError.NetworkError) return false
    if (!isAuthExpiryPlaybackError(error.message)) return false
    if (!isXtreamPlaybackSession()) return false

    val refreshedStreamInfo = resolvePlaybackStreamInfo(
        logicalUrl = currentStreamUrl,
        internalContentId = currentContentId,
        providerId = currentProviderId,
        contentType = currentContentType
    ) ?: return false

    if (!isActivePlaybackSession(requestVersion, playbackUrl)) return false

    playerRecoveryCoordinator.markXtreamAuthRefreshRetried()
    probePassedPlaybackKeys.remove(
        resolvePlaybackProbeCacheKey(
            currentStreamUrl = currentStreamUrl,
            url = playbackUrl
        )
    )
    setLastFailureReason(error.message)
    cooldownLivePreloadForCurrentProvider("auth or provider-limit response")
    appendRecoveryAction("Retrying provider playback from a fresh live URL")
    delay(PROVIDER_AUTH_RETRY_GRACE_MS)
    if (!isActivePlaybackSession(requestVersion, playbackUrl)) return true
    clearResolvedStream()
    clearPreloadWindow()
    if (!preparePlayer(refreshedStreamInfo, requestVersion, probeBeforePlayback = false)) return true
    playIfForeground()
    return true
}

private suspend fun PlayerViewModel.tryRefreshM3uPlaybackAfterAuthError(
    error: PlayerError,
    requestVersion: Long,
    playbackUrl: String,
    providerId: Long
): PlaybackAuthRefreshResult {
    if (isCatchUpPlayback()) return PlaybackAuthRefreshResult.NOT_HANDLED
    if (!playerRecoveryCoordinator.canRetryM3uAuthRefresh()) {
        return PlaybackAuthRefreshResult.PLAYLIST_EXPIRED
    }
    if (!isActivePlaybackSession(requestVersion, playbackUrl)) return PlaybackAuthRefreshResult.NOT_HANDLED

    playerRecoveryCoordinator.markM3uAuthRefreshRetried()
    setLastFailureReason(error.message)
    cooldownLivePreloadForCurrentProvider("M3U stream token or path rejected")
    probePassedPlaybackKeys.remove(
        resolvePlaybackProbeCacheKey(
            currentStreamUrl = currentStreamUrl,
            url = playbackUrl
        )
    )
    appendRecoveryAction("Refreshing M3U playlist after playback failure")
    val outcome = playerProviderCoordinator.refreshM3uPlaylistOnPlaybackFailure(providerId)
    if (outcome == PlaybackPlaylistRefreshOutcome.FAILED) {
        appendRecoveryAction("M3U playlist refresh failed")
        return PlaybackAuthRefreshResult.PLAYLIST_EXPIRED
    }
    if (!isActivePlaybackSession(requestVersion, playbackUrl)) return PlaybackAuthRefreshResult.RETRIED

    val refreshedStreamInfo = resolveRefreshedM3uStreamInfo()
    if (refreshedStreamInfo == null) {
        appendRecoveryAction("M3U playlist refresh produced no playable stream")
        return PlaybackAuthRefreshResult.PLAYLIST_EXPIRED
    }
    delay(PROVIDER_AUTH_RETRY_GRACE_MS)
    // The refreshed M3U URL replaces currentStreamUrl, so only the session version is still comparable.
    if (!isActivePlaybackSession(requestVersion)) return PlaybackAuthRefreshResult.RETRIED
    clearResolvedStream()
    clearPreloadWindow()
    if (!preparePlayer(refreshedStreamInfo, requestVersion, probeBeforePlayback = false)) {
        return PlaybackAuthRefreshResult.RETRIED
    }
    playIfForeground()
    return PlaybackAuthRefreshResult.RETRIED
}

/** Re-resolves the current playback item from the freshly imported M3U catalog rows. */
internal suspend fun PlayerViewModel.resolveRefreshedM3uStreamInfo(): StreamInfo? {
    val streamInfo = when (currentContentType) {
        ContentType.LIVE -> {
            val channel = playerChannelCoordinator.getChannel(currentContentId) ?: return null
            currentChannelFlow.value = channel
            if (channel.streamUrl.isNotBlank()) currentStreamUrl = channel.streamUrl
            playerChannelCoordinator.getStreamInfo(channel).getOrNull()
        }
        ContentType.MOVIE, ContentType.VOD -> {
            val movie = playerContentResolver.getMovie(currentContentId) ?: return null
            if (movie.streamUrl.isNotBlank()) currentStreamUrl = movie.streamUrl
            playerContentResolver.getMovieStreamInfo(movie).getOrNull()
        }
        ContentType.SERIES, ContentType.SERIES_EPISODE -> {
            val episode = playerContentResolver.getEpisodeById(currentContentId) ?: return null
            if (episode.streamUrl.isNotBlank()) currentStreamUrl = episode.streamUrl
            updateCurrentEpisodeForRecovery(episode)
            playerContentResolver.getEpisodeStreamInfo(episode).getOrNull()
        }
    } ?: return null
    return streamInfo.copy(
        title = streamInfo.title ?: currentTitle,
        playbackContentKind = if (currentContentType == ContentType.LIVE) {
            PlaybackContentKind.LIVE
        } else {
            PlaybackContentKind.ON_DEMAND
        }
    )
}

internal suspend fun PlayerViewModel.isXtreamPlaybackSession(): Boolean {
    val providerId = currentProviderId.takeIf { it > 0L } ?: return false
    val provider = playerProviderCoordinator.getProvider(providerId) ?: return false
    return shouldAttemptProviderAuthRetry(provider.type, currentContentType)
}

internal fun PlayerViewModel.fallbackToPreviousChannel(reason: String): Boolean {
    if (!zapAutoRevertEnabled) return false
    // Never switch channel behind the Home screen.
    if (!isAppInForeground) return false
    if (!hasLastChannel()) return false
    val fallbackIndex = previousChannelIndexInList()
    // Only revert inside the zapping list; an auto-revert never switches category on its own.
    if (fallbackIndex == -1 || fallbackIndex == currentChannelIndex) return false
    val fallbackChannel = channelList[fallbackIndex]
    // Never revert onto a parentally locked channel without the PIN.
    if (isChannelParentalLocked(fallbackChannel)) return false
    android.util.Log.w("PlayerVM", "Falling back to previous channel: $reason")
    val savedPrevious = previousChannel
    val fallbackChannelId = fallbackChannel.id
    val deferred = deferAutoRevertForConnectionCheck(fallbackChannel) {
        val savedBeforeRevert = previousChannel
        channelList.indexOfFirst { it.id == fallbackChannelId }.takeIf { it != -1 }?.let { index ->
            changeChannel(index, isAutoFallback = true)
            previousChannel = savedBeforeRevert
        }
    }
    if (deferred) return true
    changeChannel(fallbackIndex, isAutoFallback = true)
    previousChannel = savedPrevious
    return true
}

/**
 * A zap target is stalled when it is stuck buffering, failed, or never got a stream: the engine
 * was stopped for the zap (IDLE) and URL resolution or preparation did not produce a stream.
 */
internal fun isZapWatchdogStalled(state: PlaybackState, hasResolvedStream: Boolean): Boolean =
    state == PlaybackState.BUFFERING ||
        state == PlaybackState.ERROR ||
        (state == PlaybackState.IDLE && !hasResolvedStream)

internal fun PlayerViewModel.scheduleZapBufferWatchdog(targetIndex: Int) {
    if (!zapAutoRevertEnabled) return
    zapBufferWatchdogJob?.cancel()
    // Track the channel, not its index: the playlist can re-emit in another order meanwhile.
    val targetChannelId = channelList.getOrNull(targetIndex)?.id ?: return
    val requestVersion = prepareRequestVersion
    zapBufferWatchdogJob = playbackSessionScope(requestVersion)?.launch {
        repeat(15) {
            delay(1000)
            if (!isActivePlaybackSession(requestVersion)) return@launch
            if (currentContentId != targetChannelId) return@launch
            val state = playerEngine.playbackState.value
            if (state == PlaybackState.READY || state == PlaybackState.ENDED) return@launch
        }
        if (!isActivePlaybackSession(requestVersion)) return@launch
        // Backgrounded: stay on the target channel; the user returns to the channel they zapped to.
        if (!isAppInForeground) return@launch
        val stillOnTarget = currentContentId == targetChannelId
        val state = playerEngine.playbackState.value
        val stalled = isZapWatchdogStalled(state, hasResolvedStream = currentResolvedPlaybackUrl.isNotBlank())
        if (stillOnTarget && stalled) {
            markStreamFailure(currentStreamUrl)
            setLastFailureReason("Channel timed out in buffering state")
            appendRecoveryAction("Buffer watchdog triggered")
            val recovered = fallbackToPreviousChannel("Channel timed out in buffering state")
            showPlayerNotice(
                message = appContext.getString(
                    if (recovered) R.string.player_zap_stalled_returned else R.string.player_zap_stalled_try_other
                ),
                recoveryType = PlayerRecoveryType.BUFFER_TIMEOUT,
                actions = buildRecoveryActions(PlayerRecoveryType.BUFFER_TIMEOUT)
            )
        }
    }
}
