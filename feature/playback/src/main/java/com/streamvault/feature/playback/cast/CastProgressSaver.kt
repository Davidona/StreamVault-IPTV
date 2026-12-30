package com.streamvault.feature.playback.cast

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.feature.playback.api.PlaybackSurfaceRefreshPort
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Writes how far the receiver got. The cast manager owns this, not a player screen, so progress is
 * saved for the item on the TV also when that screen is closed or shows something else.
 */
@Singleton
class CastProgressSaver @Inject constructor(
    private val repository: PlaybackHistoryRepository,
    private val surfaces: PlaybackSurfaceRefreshPort
) {
    /** The last history entry written, without its time. Main thread only. */
    private var lastSaved: PlaybackHistory? = null

    suspend fun save(history: PlaybackHistory) {
        val written = history.copy(lastWatchedAt = 0L)
        // Several events report the same position, at the end of a session for example.
        if (written == lastSaved) return
        lastSaved = written
        if (repository.updateResumePosition(history).isSuccess) surfaces.updateWatchNextProgress(history)
        repository.flushPendingProgress()
    }
}

/** The history entry for a receiver position, or null when nothing should be written. */
internal fun castProgressToSave(progress: CastRemoteProgress?, nowMs: Long): PlaybackHistory? {
    val item = progress?.item ?: return null
    if (item.contentType == ContentType.LIVE || progress.positionMs <= 0L) return null
    if (item.totalDurationMs <= 0L) return null
    return item.copy(resumePositionMs = progress.positionMs, lastWatchedAt = nowMs)
}
