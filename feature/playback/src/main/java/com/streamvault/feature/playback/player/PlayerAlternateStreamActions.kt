package com.streamvault.feature.playback.player

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

fun PlayerViewModel.hasAlternateStream(): Boolean {
    if (isCatchUpPlayback()) {
        return nextCatchUpVariant() != null
    }
    if (currentContentType != ContentType.LIVE) return false
    val channel = currentChannelFlow.value?.sanitizedForPlayer() ?: return false
    return selectNextLiveRecoveryCandidate(
        channel = channel,
        currentVariantId = channel.selectedVariantId.takeIf { it > 0 } ?: channel.id,
        currentStreamUrl = currentStreamUrl,
        currentResolvedPlaybackUrl = currentResolvedPlaybackUrl,
        triedAlternativeStreams = playerRecoveryCoordinator.streamAttemptSnapshot(),
        failedStreamsThisSession = playerRecoveryCoordinator.failedStreamSnapshot(),
        preferXtreamTsFallback = false
    ) != null
}

fun PlayerViewModel.tryAlternateStream(): Boolean {
    if (isCatchUpPlayback()) {
        return tryNextCatchUpVariantInternal()
    }
    if (currentContentType != ContentType.LIVE) return false
    val channel = currentChannelFlow.value?.sanitizedForPlayer() ?: return false
    return tryAlternateStreamInternal(channel)
}

internal fun PlayerViewModel.tryAlternateStreamInternal(
    channel: Channel,
    preferXtreamTsFallback: Boolean = false,
    allowXtreamTsFallback: Boolean = true
): Boolean {
    val candidate = selectNextLiveRecoveryCandidate(
        channel = channel,
        currentVariantId = channel.selectedVariantId.takeIf { it > 0 } ?: channel.id,
        currentStreamUrl = currentStreamUrl,
        currentResolvedPlaybackUrl = currentResolvedPlaybackUrl,
        triedAlternativeStreams = playerRecoveryCoordinator.streamAttemptSnapshot(),
        failedStreamsThisSession = playerRecoveryCoordinator.failedStreamSnapshot(),
        preferXtreamTsFallback = preferXtreamTsFallback,
        allowXtreamTsFallback = allowXtreamTsFallback
    ) ?: run {
        android.util.Log.w(
            "PlayerVM",
            "live-recovery no-candidate preferTsFallback=$preferXtreamTsFallback " +
                "allowTsFallback=$allowXtreamTsFallback " +
                "hasResolvedUrl=${currentResolvedPlaybackUrl.isNotBlank()} " +
                "alternates=${channel.alternativeStreams.size} variants=${channel.variants.size}"
        )
        return false
    }
    android.util.Log.i(
        "PlayerVM",
        "live-recovery selected=${candidate.kind} preferTsFallback=$preferXtreamTsFallback " +
            "allowTsFallback=$allowXtreamTsFallback"
    )

    if (candidate.kind == LiveRecoveryCandidateKind.VARIANT) {
        val nextVariant = candidate.variant ?: return false
        val updatedChannel = channel.withSelectedVariant(nextVariant.rawChannelId)?.sanitizedForPlayer()
            ?: return false
        val requestVersion = beginPlaybackSession()
        playerRecoveryCoordinator.markStreamAttempt(nextVariant.streamUrl)
        currentContentId = updatedChannel.id
        currentStreamUrl = updatedChannel.streamUrl
        currentTitle = nextVariant.originalName.ifBlank { updatedChannel.name }
        playbackTitleFlow.value = currentTitle
        currentChannelFlow.value = updatedChannel
        if (currentChannelIndex in channelList.indices) {
            channelList = channelList.mapIndexed { index, existing ->
                if (index == currentChannelIndex || existing.logicalGroupId == updatedChannel.logicalGroupId) {
                    updatedChannel
                } else {
                    existing
                }
            }
            currentChannelFlowList.value = channelList
        }
        if (currentChannelIndex >= 0) {
            displayChannelNumberFlow.value = resolveChannelNumber(updatedChannel, currentChannelIndex)
        }
        refreshCurrentChannelRecording()
        updateChannelDiagnostics(updatedChannel)
        updateStreamClass("Variant")
        // Saved as preferred only once it plays; see saveVariantThatPlayed.
        variantAwaitingPlayback = VariantAwaitingPlayback(
            requestVersion = requestVersion,
            providerId = updatedChannel.providerId,
            logicalGroupId = updatedChannel.logicalGroupId,
            rawChannelId = nextVariant.rawChannelId
        )
        playbackSessionScope(requestVersion)?.launch {
            val streamInfo = resolvePlaybackStreamInfo(
                logicalUrl = nextVariant.streamUrl,
                internalContentId = updatedChannel.id,
                providerId = updatedChannel.providerId,
                contentType = ContentType.LIVE
            )
            if (!isActivePlaybackSession(requestVersion, nextVariant.streamUrl)) return@launch
            if (streamInfo == null) {
                reportLiveZapResolutionFailure(updatedChannel)
                return@launch
            }
            requestEpg(
                providerId = updatedChannel.providerId,
                epgChannelId = updatedChannel.epgChannelId,
                streamId = updatedChannel.streamId,
                internalChannelId = updatedChannel.id
            )
            val playsHere = prepareOrCast(streamInfo.copy(title = streamInfo.title ?: currentTitle), requestVersion)
            // A receiver or another app plays it: no READY will come from this engine.
            if (receiverHasPlayback || externalLaunchRequest.value != null) saveVariantThatPlayed()
            if (!playsHere) return@launch
            playIfForeground()
        }
        return true
    }

    val requestVersion = beginPlaybackSession()
    val nextStream = candidate.url
    playerRecoveryCoordinator.markStreamAttempt(nextStream)
    currentStreamUrl = nextStream
    updateStreamClass(
        when (candidate.kind) {
            LiveRecoveryCandidateKind.XTREAM_TS_FALLBACK -> "MPEG-TS fallback"
            LiveRecoveryCandidateKind.ALTERNATE -> "Alternate"
            LiveRecoveryCandidateKind.VARIANT -> "Variant"
        }
    )
    playbackSessionScope(requestVersion)?.launch {
        val streamInfo = resolvePlaybackStreamInfo(nextStream, channel.id, channel.providerId, ContentType.LIVE)
        if (!isActivePlaybackSession(requestVersion, nextStream)) return@launch
        if (streamInfo == null) {
            reportLiveZapResolutionFailure(channel.copy(streamUrl = nextStream))
            return@launch
        }
        if (!prepareOrCast(streamInfo.copy(title = streamInfo.title ?: currentTitle), requestVersion)) return@launch
        playIfForeground()
    }
    return true
}

internal fun PlayerViewModel.isCatchUpPlayback(): Boolean = isCatchUpPlayback.value

private fun PlayerViewModel.nextCatchUpVariant(): String? {
    return selectNextAlternateUrl(
        candidateUrls = pendingCatchUpUrls,
        currentStreamUrl = currentStreamUrl,
        triedAlternativeStreams = playerRecoveryCoordinator.streamAttemptSnapshot(),
        failedStreamsThisSession = playerRecoveryCoordinator.failedStreamSnapshot()
    )
}

internal fun PlayerViewModel.tryNextCatchUpVariantInternal(): Boolean {
    val nextStream = nextCatchUpVariant() ?: return false
    val requestVersion = beginPlaybackSession()
    playerRecoveryCoordinator.markStreamAttempt(nextStream)
    currentStreamUrl = nextStream
    updateStreamClass("Catch-up")
    playbackSessionScope(requestVersion)?.launch {
        val streamInfo = resolveCatchUpStreamInfo(
            candidateUrl = nextStream,
            title = currentTitle,
            currentContentId = currentContentId,
            currentProviderId = currentProviderId,
            resolveStreamInfo = this@tryNextCatchUpVariantInternal::resolveArchiveStreamInfo
        )
            ?: return@launch
        if (!isActivePlaybackSession(requestVersion, nextStream)) return@launch
        if (!prepareOrCast(streamInfo, requestVersion)) return@launch
        playIfForeground()
    }
    return true
}

/** A version the player switched to by itself, not yet known to play. */
internal data class VariantAwaitingPlayback(
    val requestVersion: Long,
    val providerId: Long,
    val logicalGroupId: String,
    val rawChannelId: Long
)

/** Remembers that version as preferred, so the channel opens with it next time. */
internal fun PlayerViewModel.saveVariantThatPlayed() {
    val variant = variantAwaitingPlayback?.takeIf { it.requestVersion == prepareRequestVersion } ?: return
    variantAwaitingPlayback = null
    viewModelScope.launch {
        playerPreferencesCoordinator.setPreferredLiveVariant(
            providerId = variant.providerId,
            logicalGroupId = variant.logicalGroupId,
            rawChannelId = variant.rawChannelId
        )
    }
}
