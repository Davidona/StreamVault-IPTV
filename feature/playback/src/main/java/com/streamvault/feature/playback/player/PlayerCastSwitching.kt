package com.streamvault.feature.playback.player

import com.streamvault.core.navigation.PlaybackStartMode
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.stremio.stremioPlaybackContentKey
import com.streamvault.domain.usecase.isPlaybackFinished

/** Where the transport controls count from: the receiver while casting, otherwise the phone. */
internal val PlayerViewModel.transportPositionMs: Long
    get() = castPlayback.value?.positionMs ?: playerEngine.currentPosition.value

internal val PlayerViewModel.transportDurationMs: Long
    get() = castPlayback.value?.durationMs ?: playerEngine.duration.value

/** An item chosen while casting, resolved but never loaded on the phone. */
internal class CastSwitchedContent(
    val streamInfo: StreamInfo,
    val startPositionMs: Long,
    /** VOD duration when history or the catalog knows it; converting audio needs it. */
    val durationMs: Long?
)

/**
 * Whether the phone must play what it stopped for a cast that failed. While the receiver still has
 * an earlier item of this player, only a failed switch to another item brings playback back.
 */
internal fun shouldResumeAfterFailedCast(
    releasedLocalPlayback: Boolean,
    castingFromThisPlayer: Boolean,
    switchPending: Boolean
): Boolean = releasedLocalPlayback && (!castingFromThisPlayer || switchPending)

/** Sends a stream the user chose to the receiver when it has playback, else prepares it here. */
internal suspend fun PlayerViewModel.prepareOrCast(streamInfo: StreamInfo, requestVersion: Long): Boolean {
    if (!receiverHasPlayback) return preparePlayer(streamInfo, requestVersion)
    castInsteadOfPlaying(streamInfo, PlaybackStartMode.START_OVER, requestVersion)
    return false
}

/** A programme from the archive is a recording, although its channel's content type is live. */
internal fun isCastSwitchLive(contentType: ContentType, kind: PlaybackContentKind?): Boolean =
    contentType == ContentType.LIVE && kind != PlaybackContentKind.CATCH_UP

/**
 * [PlayerViewModel.prepare] resolved another item (or the same one again) while the receiver plays
 * this player's cast: send it there, so the phone neither plays it too nor opens a second connection.
 */
internal suspend fun PlayerViewModel.castInsteadOfPlaying(
    streamInfo: StreamInfo,
    startMode: PlaybackStartMode,
    requestVersion: Long
) {
    // How far the TV got, in case this is the same item again.
    val remote = playerCastCoordinator.peekRemoteProgress()
    playerEngine.stopLiveTimeshift()
    playerEngine.stop()
    // If the cast fails, this item starts here.
    castReleasedLocalPlayback = true
    castSwitchPending = true

    val isLive = currentContentType == ContentType.LIVE
    var startPositionMs = 0L
    var durationMs: Long? = null
    if (!isLive) {
        val reference = currentStremioPlaybackReference
        val stremioHistory = reference?.let {
            stremioPlaybackContentKey(
                mediaType = it.mediaType,
                exactVideoId = it.exactVideoId,
                parentSeriesId = it.parentSeriesId,
                catalogOriginKey = it.catalogOriginKey
            )
        }?.let { playbackHistoryCoordinator.getStremioPlaybackHistory(it) }
        val history = if (reference == null && currentContentId > 0L && currentProviderId > 0L) {
            playbackHistoryCoordinator.getPlaybackHistory(
                contentId = currentContentId,
                contentType = currentContentType,
                providerId = currentProviderId,
                seriesId = currentSeriesId,
                seasonNumber = currentSeasonNumber,
                episodeNumber = currentEpisodeNumber
            )
        } else null
        val savedDurationMs = (stremioHistory?.totalDurationMs ?: history?.totalDurationMs)?.takeIf { it > 0L }
        // The same item again: the receiver's position is newer than anything stored.
        val resumeMs = remote?.takeIf { isCurrentCastItem(it.item) }?.positionMs
            ?: stremioHistory?.takeUnless { it.watched }?.resumePositionMs
            ?: history?.takeUnless { it.isPlaybackFinished() }?.resumePositionMs
        startPositionMs = castSwitchStartPositionMs(playbackResumeAction(startMode, resumeMs, savedDurationMs))
        durationMs = savedDurationMs ?: catalogDurationMs()
    }
    if (!isActivePlaybackSession(requestVersion)) return
    launchCast(
        onRouteSelectionRequired = {},
        switched = CastSwitchedContent(streamInfo, startPositionMs, durationMs)
    )
}

/** The receiver cannot be asked "resume?", so an offered position is taken. */
internal fun castSwitchStartPositionMs(action: PlaybackResumeAction): Long = when (action) {
    PlaybackResumeAction.None -> 0L
    is PlaybackResumeAction.Seek -> action.positionMs
    is PlaybackResumeAction.Prompt -> action.positionMs
}

private suspend fun PlayerViewModel.catalogDurationMs(): Long? {
    val seconds = when (currentContentType) {
        ContentType.MOVIE, ContentType.VOD -> playerContentResolver.getMovie(currentContentId)?.durationSeconds
        else -> currentEpisode.value?.takeIf { it.id == currentContentId }?.durationSeconds
    }
    return seconds?.takeIf { it > 0 }?.let { it * 1_000L }
}
