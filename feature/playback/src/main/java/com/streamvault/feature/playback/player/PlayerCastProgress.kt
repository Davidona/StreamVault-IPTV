package com.streamvault.feature.playback.player

import androidx.lifecycle.viewModelScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.feature.playback.cast.CastRemoteProgress
import kotlinx.coroutines.launch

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

internal fun PlayerViewModel.saveCastProgress(progress: CastRemoteProgress?) {
    val history = castProgressToSave(
        progress = progress,
        currentItemDurationMs = playerEngine.duration.value.takeIf { isCurrentCastItem(progress?.item) },
        nowMs = System.currentTimeMillis()
    ) ?: return
    viewModelScope.launch {
        val result = playbackHistoryCoordinator.updateResumePosition(history)
        if (result.isSuccess) playbackHistoryCoordinator.updateWatchNextProgress(history)
        playbackHistoryCoordinator.flushPendingProgress()
    }
}

/**
 * The history entry for a receiver position, or null when nothing should be written. The duration
 * kept with the cast counts; [currentItemDurationMs] only fills in one that was unknown then.
 */
internal fun castProgressToSave(
    progress: CastRemoteProgress?,
    currentItemDurationMs: Long?,
    nowMs: Long
): PlaybackHistory? {
    val item = progress?.item ?: return null
    if (item.contentType == ContentType.LIVE || progress.positionMs <= 0L) return null
    val durationMs = item.totalDurationMs.takeIf { it > 0L }
        ?: currentItemDurationMs?.takeIf { it > 0L }
        ?: return null
    return item.copy(resumePositionMs = progress.positionMs, totalDurationMs = durationMs, lastWatchedAt = nowMs)
}
