package com.streamvault.domain.sync.progress

import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import kotlin.math.abs

/**
 * How progress from another device is merged into this device's history. Pure, so every rule is unit-tested.
 *
 * - The most recent viewing wins; the watch count is the larger of the two.
 * - On equal times, completed beats in progress, then the larger position.
 * - A title that this device played in the last [ACTIVE_PLAYBACK_WINDOW_MS] is left alone: it is probably playing
 *   here right now, and the player's own saves (every 30 s and on exit) stay the newest record.
 * - A removal deletes the local row only if the row was not watched after the removal.
 */
object WatchProgressMergePolicy {
    const val ACTIVE_PLAYBACK_WINDOW_MS: Long = 90_000L

    /** The row to write, or null to keep [local] as it is. */
    fun merge(local: PlaybackHistory?, remote: PlaybackHistory, nowMs: Long): PlaybackHistory? {
        if (remote.contentType !in SYNCABLE_PROGRESS_TYPES) return null
        if (local == null) return remote
        if (isActiveHere(local, nowMs)) return null
        val remoteWins = when {
            remote.lastWatchedAt != local.lastWatchedAt -> remote.lastWatchedAt > local.lastWatchedAt
            remote.isCompleted() != local.isCompleted() -> remote.isCompleted()
            else -> remote.resumePositionMs > local.resumePositionMs
        }
        if (!remoteWins) {
            // Keep local progress, but never lose a higher watch count from the other device.
            return if (remote.watchCount > local.watchCount) local.copy(watchCount = remote.watchCount) else null
        }
        val merged = local.copy(
            resumePositionMs = remote.resumePositionMs,
            totalDurationMs = if (remote.totalDurationMs > 0) remote.totalDurationMs else local.totalDurationMs,
            lastWatchedAt = remote.lastWatchedAt,
            watchedStatus = remote.watchedStatus,
            watchCount = maxOf(local.watchCount, remote.watchCount),
            posterUrl = local.posterUrl ?: remote.posterUrl,
        )
        return merged.takeIf { it != local }
    }

    /** True when the removal should delete [local]. */
    fun shouldRemove(local: PlaybackHistory?, removedAt: Long, nowMs: Long): Boolean =
        local != null &&
            local.contentType in SYNCABLE_PROGRESS_TYPES &&
            local.lastWatchedAt < removedAt &&
            !isActiveHere(local, nowMs)

    /**
     * True when a change dated [changedAt] would replace or remove [local] but is held back only because the title
     * is playing here. The caller must offer it again later, or it is lost.
     */
    fun isDeferred(local: PlaybackHistory?, changedAt: Long, nowMs: Long): Boolean =
        local != null &&
            local.contentType in SYNCABLE_PROGRESS_TYPES &&
            changedAt > local.lastWatchedAt &&
            isActiveHere(local, nowMs)

    /**
     * A time read from another device's file, corrected for that device's clock.
     *
     * Drive stamps a file's upload time ([uploadedAtMs]) with Google's clock, and nothing in a file can really be
     * later than its upload. A later time therefore means the writing device's clock runs ahead: the time is
     * moved back by how far the file's own write time ([fileWrittenAtMs], that device's clock) is ahead of the
     * upload time, and never ends up after the upload. Times at or before the upload are left alone, because a
     * file also carries times that came from other devices' clocks.
     */
    fun correctedRemoteTime(timeMs: Long, fileWrittenAtMs: Long, uploadedAtMs: Long?): Long {
        if (uploadedAtMs == null || timeMs <= uploadedAtMs) return timeMs
        val ahead = (fileWrittenAtMs - uploadedAtMs).coerceAtLeast(0L)
        return (timeMs - ahead).coerceAtMost(uploadedAtMs)
    }

    /** A clock this close to Google's counts as right, so network delay never shifts any time. */
    const val CLOCK_TOLERANCE_MS: Long = 120_000L

    /**
     * How far Google's clock is ahead of this device's (negative when this device runs ahead), measured from
     * the upload time Drive gave a file that was just written. Keeps [previousMs] unless it really changed.
     */
    fun clockOffsetMs(uploadedAtMs: Long, localNowMs: Long, previousMs: Long): Long {
        val measured = (uploadedAtMs - localNowMs).takeIf { abs(it) > CLOCK_TOLERANCE_MS } ?: 0L
        return if (abs(measured - previousMs) > CLOCK_TOLERANCE_MS) measured else previousMs
    }

    /**
     * A time of this device's history as it is written to the shared file. A time still in the future of a
     * slow clock was not stamped by that clock (it came from another device), so it is not moved.
     */
    fun toSharedTime(localMs: Long, offsetMs: Long, localNowMs: Long): Long =
        if (offsetMs > 0 && localMs > localNowMs) localMs else (localMs + offsetMs).coerceAtLeast(0L)

    /** A time from a shared file as this device's clock would have stamped it. */
    fun toLocalTime(sharedMs: Long, offsetMs: Long): Long = (sharedMs - offsetMs).coerceAtLeast(0L)

    private fun isActiveHere(local: PlaybackHistory, nowMs: Long): Boolean =
        nowMs - local.lastWatchedAt in 0 until ACTIVE_PLAYBACK_WINDOW_MS

    private fun PlaybackHistory.isCompleted(): Boolean = watchedStatus != PlaybackWatchedStatus.IN_PROGRESS
}
