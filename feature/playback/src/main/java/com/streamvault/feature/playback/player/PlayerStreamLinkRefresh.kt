package com.streamvault.feature.playback.player

import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.util.FailedPlaybackLinks
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Stalker hands out short-lived, often one-time links. Other links are reused as they are, so their
 * retries cost the provider no extra request.
 */
internal fun hasTemporaryPlaybackLink(logicalUrl: String): Boolean =
    logicalUrl.startsWith("stalker://", ignoreCase = true)

/**
 * A new link for the item on screen, asked for by the engine before it retries [failed] by itself.
 * Null keeps the old link.
 */
internal suspend fun PlayerViewModel.refreshStreamLink(failed: StreamInfo): StreamInfo? {
    val logicalUrl = currentStreamUrl
    if (!hasTemporaryPlaybackLink(logicalUrl) || receiverHasPlayback) return null
    val requestVersion = prepareRequestVersion
    val episodeToken = episodeSourceState.token
    // While another item is still being opened, the address above is not the failed stream's.
    fun isStillOnScreen() = isActivePlaybackSession(requestVersion) &&
        readySideEffectsRequestVersion == requestVersion &&
        episodeSourceState.isCurrent(episodeToken) &&
        currentStreamUrl == logicalUrl &&
        currentResolvedStreamInfo?.url == failed.url
    if (!isStillOnScreen()) return null

    // The resolver must not answer with the used link again.
    FailedPlaybackLinks.report(failed.url)
    val resolved = resolveCurrentItemStreamInfo(logicalUrl) ?: return null
    val fresh = playerPreparationCoordinator.prepareStreamForPreload(resolved) ?: return null
    currentCoroutineContext().ensureActive()
    if (!isStillOnScreen()) return null

    currentResolvedPlaybackUrl = fresh.url
    currentResolvedStreamInfo = fresh
    startTokenRenewalMonitoring(fresh.expirationTime)
    return fresh
}
