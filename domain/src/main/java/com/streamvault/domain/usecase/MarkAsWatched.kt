package com.streamvault.domain.usecase

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.trakt.HandMarkListener
import com.streamvault.domain.util.isPlaybackComplete
import javax.inject.Inject

class MarkAsWatched @Inject constructor(
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val listener: HandMarkListener = HandMarkListener.None
) {
    /** [playedToEnd] tells a title that was really played from one a person only marked. */
    suspend operator fun invoke(history: PlaybackHistory, playedToEnd: Boolean = false): Result<Unit> {
        val normalizedHistory = if (
            history.contentType != ContentType.LIVE &&
            isPlaybackComplete(history.resumePositionMs, history.totalDurationMs)
        ) {
            history.copy(
                resumePositionMs = history.totalDurationMs.coerceAtLeast(history.resumePositionMs),
                lastWatchedAt = System.currentTimeMillis()
            )
        } else {
            history
        }
        return playbackHistoryRepository.markAsWatched(
            normalizedHistory.copy(
                watchedStatus = if (playedToEnd) {
                    PlaybackWatchedStatus.COMPLETED_AUTO
                } else {
                    PlaybackWatchedStatus.COMPLETED_MANUAL
                }
            )
        ).also { if (it is Result.Success && !playedToEnd) listener.onMarked(listOf(normalizedHistory), watched = true) }
    }
}
