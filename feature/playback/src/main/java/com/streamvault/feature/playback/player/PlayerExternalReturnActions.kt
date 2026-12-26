package com.streamvault.feature.playback.player

import com.streamvault.core.navigation.PlaybackStartMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.stremio.stremioPlaybackContentKey
import com.streamvault.domain.usecase.isPlaybackFinished
import com.streamvault.feature.playback.api.ExternalPlaybackReturn
import com.streamvault.feature.playback.api.ExternalPlaybackSubject
import kotlin.coroutines.cancellation.CancellationException

/**
 * What the other app is about to play and where it should start, or null when no position is kept:
 * live TV and replays, items without a history identity, and private mode. Call it before the
 * engine is stopped; what is playing is read before the first suspension.
 *
 * [automaticHandoff] means the internal engine never played this item.
 */
internal suspend fun PlayerViewModel.externalPlaybackSubject(automaticHandoff: Boolean): ExternalPlaybackSubject? {
    if (currentContentType == ContentType.LIVE) return null
    val stremioKey = currentStremioContentKey()
    if (currentStremioPlaybackReference != null && stremioKey == null) return null
    if (stremioKey == null && (currentContentId <= 0L || currentProviderId <= 0L)) return null
    val subject = ExternalPlaybackSubject(
        contentId = currentContentId,
        contentType = currentContentType,
        providerId = currentProviderId,
        seriesId = currentSeriesId,
        seasonNumber = currentSeasonNumber,
        episodeNumber = currentEpisodeNumber,
        stremioContentKey = stremioKey
    )
    val playingMs = playerEngine.currentPosition.value.takeIf {
        !automaticHandoff && it > 0L && !isResumeChoiceOpen &&
            isEngineMediaForCurrentContent(readySideEffectsRequestVersion, prepareRequestVersion)
    }
    val startOver = currentStartMode == PlaybackStartMode.START_OVER
    return try {
        when {
            playbackHistoryCoordinator.isIncognito() -> null
            playingMs != null -> subject.copy(startPositionMs = playingMs)
            startOver -> subject.copy(startPositionMs = 0L)
            else -> subject.copy(startPositionMs = storedStartPositionMs(subject))
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        // Without history the other app still opens; it just reports nothing.
        null
    }
}

private suspend fun PlayerViewModel.storedStartPositionMs(subject: ExternalPlaybackSubject): Long? {
    val key = subject.stremioContentKey
    if (key != null) {
        val stored = playbackHistoryCoordinator.getStremioPlaybackHistory(key) ?: return null
        return if (stored.watched) 0L else stored.resumePositionMs.takeIf { it > 0L }
    }
    val stored = playbackHistoryCoordinator.getPlaybackHistory(
        contentId = subject.contentId,
        contentType = subject.contentType,
        providerId = subject.providerId,
        seriesId = subject.seriesId,
        seasonNumber = subject.seasonNumber,
        episodeNumber = subject.episodeNumber
    ) ?: return null
    return if (stored.isPlaybackFinished()) 0L else stored.resumePositionMs.takeIf { it > 0L }
}

internal fun PlayerViewModel.currentStremioContentKey(): String? = currentStremioPlaybackReference?.let {
    stremioPlaybackContentKey(
        mediaType = it.mediaType,
        exactVideoId = it.exactVideoId,
        parentSeriesId = it.parentSeriesId,
        catalogOriginKey = it.catalogOriginKey
    )
}

/** Whether [returned] belongs to the item this player still has open. */
internal fun PlayerViewModel.isForCurrentItem(returned: ExternalPlaybackReturn): Boolean =
    returned.subject.stremioContentKey == currentStremioContentKey() &&
        returned.subject.contentId == currentContentId &&
        returned.subject.contentType == currentContentType &&
        returned.subject.providerId == currentProviderId

/** The item handed off was watched to its end in the other app: do not start it over here. */
internal fun PlayerViewModel.wasFinishedInExternalPlayer(returned: ExternalPlaybackReturn?): Boolean =
    awaitingReturnFromExternalPlayer && returned != null && returned.finished && isForCurrentItem(returned)

/** A position reported later is saved onto a history entry, so there has to be one. */
internal suspend fun PlayerViewModel.recordExternalStartIfMissing() {
    if (currentContentType == ContentType.LIVE || playbackHistoryCoordinator.isIncognito()) return
    val stremioKey = currentStremioContentKey()
    val recorded = if (stremioKey != null) {
        playbackHistoryCoordinator.getStremioPlaybackHistory(stremioKey) != null
    } else {
        playbackHistoryCoordinator.getPlaybackHistory(
            contentId = currentContentId,
            contentType = currentContentType,
            providerId = currentProviderId,
            seriesId = currentSeriesId,
            seasonNumber = currentSeasonNumber,
            episodeNumber = currentEpisodeNumber
        )?.contentId == currentContentId
    }
    if (!recorded) recordExternalPlaybackStart()
}
