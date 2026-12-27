package com.streamvault.feature.playback.api

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.playback.isPlaybackComplete
import com.streamvault.feature.playback.player.PlayerHistoryCoordinator
import javax.inject.Inject

/**
 * Saves what another app reported, the way the player saves its own progress. It does not need the
 * player screen, which may be gone by the time the other app closes.
 *
 * Trakt is not scrobbled from here: a finished title reaches it with the normal history sync.
 */
class ExternalPlaybackRecorder @Inject constructor(
    private val history: PlayerHistoryCoordinator
) {
    /**
     * Only updates the entry written at the hand-off. Without one, nothing is saved: it was removed
     * since, or the hand-off happened in private mode.
     */
    suspend fun save(subject: ExternalPlaybackSubject, report: ExternalPlaybackReport) {
        if (subject.contentType == ContentType.LIVE || history.isIncognito()) return
        val key = subject.stremioContentKey
        if (key != null) saveStremio(key, report) else saveProviderItem(subject, report)
    }

    private suspend fun saveStremio(contentKey: String, report: ExternalPlaybackReport) {
        val stored = history.getStremioPlaybackHistory(contentKey) ?: return
        val progress = externalProgress(report, stored.totalDurationMs) ?: return
        history.saveStremioPlaybackHistory(
            stored.copy(
                resumePositionMs = progress.positionMs,
                totalDurationMs = progress.durationMs,
                watched = progress.completed || isPlaybackComplete(progress.positionMs, progress.durationMs),
                lastWatchedAt = System.currentTimeMillis(),
                dismissedAtMs = 0L
            )
        )
    }

    private suspend fun saveProviderItem(subject: ExternalPlaybackSubject, report: ExternalPlaybackReport) {
        val stored = history.getPlaybackHistory(
            contentId = subject.contentId,
            contentType = subject.contentType,
            providerId = subject.providerId,
            seriesId = subject.seriesId,
            seasonNumber = subject.seasonNumber,
            episodeNumber = subject.episodeNumber
        )?.takeIf { it.contentId == subject.contentId } ?: return
        val progress = externalProgress(report, stored.totalDurationMs) ?: return
        val watched = stored.copy(
            resumePositionMs = progress.positionMs,
            totalDurationMs = progress.durationMs,
            lastWatchedAt = System.currentTimeMillis()
        )
        if (progress.completed) {
            if (history.markAsWatched(watched).isSuccess) history.refreshPlaybackSurfaces()
        } else if (history.updateResumePosition(watched).isSuccess) {
            history.updateWatchNextProgress(watched)
        }
        history.flushPendingProgress()
        history.requestImmediateProgressUpload()
    }
}

internal data class ExternalProgress(
    val positionMs: Long,
    val durationMs: Long,
    val completed: Boolean
)

/** The progress worth saving from [report], or null when it says nothing usable. */
internal fun externalProgress(report: ExternalPlaybackReport, storedDurationMs: Long): ExternalProgress? {
    val durationMs = report.durationMs?.takeIf { it > 0L } ?: storedDurationMs.coerceAtLeast(0L)
    if (report.completed) return ExternalProgress(durationMs, durationMs, completed = true)
    // 0 is what a player reports when it never got going; it must not replace a saved position.
    val positionMs = report.positionMs?.takeIf { it > 0L && it <= durationMs } ?: return null
    return ExternalProgress(positionMs, durationMs, completed = false)
}

/** Where the player should continue after [report]; null leaves it where it was. */
fun externalReturnPosition(report: ExternalPlaybackReport): Long? {
    if (report.completed) return 0L
    val positionMs = report.positionMs?.takeIf { it > 0L } ?: return null
    val durationMs = report.durationMs?.takeIf { it > 0L } ?: return positionMs
    return when {
        positionMs > durationMs -> null
        isPlaybackComplete(positionMs, durationMs) -> 0L
        else -> positionMs
    }
}
