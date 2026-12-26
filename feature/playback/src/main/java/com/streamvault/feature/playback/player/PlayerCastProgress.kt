package com.streamvault.feature.playback.player

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory

/**
 * The item about to be cast, kept with the cast so the receiver's position is saved for it, whatever
 * the player has open by then. Null for live and Stremio, which get no progress from a cast.
 * [durationMs] is null when the phone does not know it yet.
 */
internal fun PlayerViewModel.castProgressItem(durationMs: Long?): PlaybackHistory? {
    if (currentContentType == ContentType.LIVE || currentStremioPlaybackReference != null) return null
    return buildPlaybackHistorySnapshot(0L, durationMs ?: 1L)?.copy(totalDurationMs = durationMs ?: 0L)
}

internal fun PlayerViewModel.isCurrentCastItem(item: PlaybackHistory?): Boolean =
    item != null && item.contentId == currentContentId && item.contentType == currentContentType &&
        item.providerId == currentProviderId
