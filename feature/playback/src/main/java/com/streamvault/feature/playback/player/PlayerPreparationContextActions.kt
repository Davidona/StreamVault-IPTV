package com.streamvault.feature.playback.player

import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.Result
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

internal fun PlayerViewModel.finalizePreparedPlaybackContext(
    requestVersion: Long,
    streamUrl: String,
    providerId: Long,
    categoryId: Long,
    isVirtual: Boolean,
    internalChannelId: Long,
    epgChannelId: String?,
    shouldReloadPlaylist: Boolean,
    hasArchiveRequest: Boolean,
    archiveStartMs: Long?,
    archiveEndMs: Long?,
    archiveTitle: String?,
    contentSwitchFlush: Job?
) {
    if (shouldReloadPlaylist) {
        currentCategoryId = categoryId
        activeCategoryIdFlow.value = categoryId
        isVirtualCategory = isVirtual
        loadPlaylist(categoryId, providerId, isVirtual, internalChannelId)
    } else {
        if (channelList.isNotEmpty() && internalChannelId != -1L) {
            currentChannelIndex = channelList.indexOfFirst { it.id == internalChannelId }
            if (currentChannelIndex == -1) {
                currentChannelIndex = channelList.indexOfFirst { it.streamUrl == streamUrl }
            }
        }
    }

    if (currentContentType == ContentType.LIVE && hasArchiveRequest) {
        val selectedArchiveProgram = Program(
            channelId = currentProgram.value?.channelId
                ?: currentChannelFlow.value?.epgChannelId
                ?: currentContentId.toString(),
            title = archiveTitle?.takeIf { it.isNotBlank() } ?: currentTitle,
            startTime = archiveStartMs ?: 0L,
            endTime = archiveEndMs ?: 0L,
            hasArchive = true,
            providerId = currentProviderId
        )
        playerPlaybackContextCoordinator.storeSelectedCatchUpProgram(selectedArchiveProgram)
        playerEngine.stopLiveTimeshift()
        playbackSessionScope(requestVersion)?.launch {
            contentSwitchFlush?.join()
            if (!isActivePlaybackSession(requestVersion, streamUrl)) return@launch
            // Already on the TV: loading it again would start the programme over.
            if (takenOverCast?.requestVersion == requestVersion) return@launch
            val catchUpUrls = when (val catchUpResult = playerProviderCoordinator.buildCatchUpUrls(
                    providerId = currentProviderId,
                    streamId = currentContentId,
                    start = (archiveStartMs ?: 0L) / 1000L,
                    end = (archiveEndMs ?: 0L) / 1000L
                )) {
                is Result.Success -> catchUpResult.data
                is Result.Error -> {
                    if (!isActivePlaybackSession(requestVersion, streamUrl)) return@launch
                    setLastFailureReason(catchUpResult.message)
                    showPlayerNotice(
                        message = catchUpResult.message,
                        recoveryType = PlayerRecoveryType.SOURCE
                    )
                    return@launch
                }
                is Result.Loading -> return@launch
            }
            if (!isActivePlaybackSession(requestVersion, streamUrl)) return@launch
            if (catchUpUrls.isNotEmpty()) {
                startCatchUpPlayback(
                    urls = catchUpUrls,
                    title = archiveTitle?.takeIf { it.isNotBlank() } ?: currentTitle,
                    recoveryAction = "Opened catch-up stream",
                    requestVersionOverride = requestVersion
                )
            } else {
                val reason = resolveCatchUpFailureMessage(
                    currentChannelFlow.value,
                    archiveRequested = true,
                    programHasArchive = true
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

    if (currentContentType == ContentType.LIVE) {
        requestEpg(
            providerId = currentProviderId,
            epgChannelId = epgChannelId,
            internalChannelId = internalChannelId
        )
    } else {
        requestEpg(providerId = -1L, epgChannelId = null)
        currentChannelFlow.value = null
    }
    observeRecentChannels()
    observeLastVisitedCategory()

    val resolvesChannelContext = shouldResolveChannelPlaybackContext(currentContentType.name, internalChannelId)
    observeChannelAspectRatio(internalChannelId.takeIf { resolvesChannelContext })
    if (resolvesChannelContext) {
        playbackSessionScope(requestVersion)?.launch {
            val channel = playerChannelCoordinator.getChannel(internalChannelId)
            if (!isActivePlaybackSession(requestVersion, streamUrl)) return@launch
            currentChannelFlow.value = channel
            refreshCurrentChannelRecording()
            if (channel != null) {
                currentTitle = channel.name.ifBlank { currentTitle }
                playbackTitleFlow.value = currentTitle
                currentStreamUrl = if (isCatchUpPlayback()) currentStreamUrl else channel.streamUrl
                updateStreamClass(
                    when {
                        isCatchUpPlayback() -> "Catch-up"
                        streamUrl == channel.streamUrl -> "Primary"
                        channel.alternativeStreams.contains(streamUrl) -> "Alternate"
                        else -> "Direct"
                    }
                )
                if (currentContentType == ContentType.LIVE) {
                    requestEpg(
                        providerId = currentProviderId,
                        epgChannelId = channel.epgChannelId,
                        streamId = channel.streamId,
                        internalChannelId = channel.id
                    )
                }
                updateChannelDiagnostics(channel)
                if (isCatchUpPlayback() && currentResolvedStreamInfo != null) {
                    refreshPreloadWindow(requestVersion)
                }
            }
        }
    }

    startProgressTracking()
}

/**
 * Applies the saved aspect ratio of the live channel on screen, FIT when none is saved. Called on
 * every channel change (prepare and zap), so a ratio never carries over from the previous channel.
 * It lives in [viewModelScope] because recovery restarts the playback session on the same channel.
 */
internal fun PlayerViewModel.observeChannelAspectRatio(channelId: Long?) {
    aspectRatioJob?.cancel()
    aspectRatioJob = null
    _aspectRatio.value = AspectRatio.FIT
    val id = channelId?.takeIf { it > 0L } ?: return
    aspectRatioJob = viewModelScope.launch {
        playerPreferencesCoordinator.getAspectRatioForChannel(id).collect { savedRatio ->
            _aspectRatio.value = parseSavedAspectRatio(savedRatio)
        }
    }
}

internal fun parseSavedAspectRatio(savedRatio: String?): AspectRatio =
    savedRatio?.let { name -> AspectRatio.entries.firstOrNull { it.name == name } } ?: AspectRatio.FIT
