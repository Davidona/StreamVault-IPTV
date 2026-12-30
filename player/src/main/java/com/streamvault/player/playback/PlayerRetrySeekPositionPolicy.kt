package com.streamvault.player.playback

import androidx.media3.common.C
import com.streamvault.domain.model.PlaybackContentKind

internal fun resolveRetrySeekPositionMs(
    category: PlaybackErrorCategory,
    resolvedStreamType: ResolvedStreamType,
    currentPositionMs: Long?,
    durationMs: Long?,
    isCurrentMediaItemLive: Boolean,
    playbackStarted: Boolean,
    playbackContentKind: PlaybackContentKind = PlaybackContentKind.UNKNOWN
): Long? {
    val positionMs = currentPositionMs?.takeIf { it > 0L } ?: return null
    if (category == PlaybackErrorCategory.LIVE_WINDOW) return null
    if (isCurrentMediaItemLive) return null
    if (isOnDemandMpegTs(resolvedStreamType, playbackContentKind)) return positionMs.takeIf { playbackStarted }

    return when (resolvedStreamType) {
        ResolvedStreamType.PROGRESSIVE -> positionMs.takeIf { playbackStarted }
        ResolvedStreamType.HLS,
        ResolvedStreamType.DASH,
        ResolvedStreamType.SMOOTH_STREAMING,
        ResolvedStreamType.UNKNOWN -> positionMs.takeIf { durationMs.isFiniteMediaDuration() }
        ResolvedStreamType.MPEG_TS_LIVE,
        ResolvedStreamType.RTSP -> null
    }
}

/**
 * A setting change keeps the position of anything that is not live. A live position is not restored: the new
 * window may not contain it, and playback would restart well behind the live edge.
 */
internal fun resolveSettingChangeSeekPositionMs(
    positionMs: Long?,
    resolvedStreamType: ResolvedStreamType,
    playbackContentKind: PlaybackContentKind
): Long? = positionMs?.takeIf { it > 0L && !isLivePlayback(playbackContentKind, resolvedStreamType) }

/**
 * True when a re-prepare of the current source should restore the playback position. A movie or episode is
 * finite and seekable also when it is an HLS or DASH stream, or a `.ts` file that resolves to
 * [ResolvedStreamType.MPEG_TS_LIVE].
 */
internal fun preservesPositionOnReprepare(
    resolvedStreamType: ResolvedStreamType,
    playbackContentKind: PlaybackContentKind
): Boolean = resolvedStreamType == ResolvedStreamType.PROGRESSIVE ||
    (playbackContentKind == PlaybackContentKind.ON_DEMAND && resolvedStreamType != ResolvedStreamType.RTSP)

private fun isOnDemandMpegTs(
    resolvedStreamType: ResolvedStreamType,
    playbackContentKind: PlaybackContentKind
): Boolean = resolvedStreamType == ResolvedStreamType.MPEG_TS_LIVE &&
    playbackContentKind == PlaybackContentKind.ON_DEMAND

internal fun resolveRetryAttemptAfterReady(
    currentAttempt: Int,
    playbackStarted: Boolean
): Int {
    if (currentAttempt <= 0) return currentAttempt
    if (!playbackStarted) return currentAttempt
    return 0
}

internal fun resolveRetryAttemptAfterPlaybackStarted(currentAttempt: Int): Int {
    if (currentAttempt <= 0) return currentAttempt
    return 0
}

internal fun resolveNextAppSourceRetryAttempt(currentAttempt: Int): Int =
    (currentAttempt + 1).coerceAtLeast(1)

internal fun isScheduledAppSourceRetryCurrent(
    scheduledGeneration: Long,
    currentGeneration: Long,
    scheduledMediaId: String,
    currentMediaId: String?,
    scheduledAttempt: Int,
    currentAttempt: Int
): Boolean = scheduledGeneration == currentGeneration &&
    scheduledMediaId == currentMediaId &&
    scheduledAttempt == currentAttempt

internal fun resolveScheduledRetrySeekPositionMs(
    category: PlaybackErrorCategory,
    plannedPositionMs: Long?,
    userSeekOverrideMs: Long?
): Long? = if (category == PlaybackErrorCategory.LIVE_WINDOW) {
    null
} else {
    userSeekOverrideMs ?: plannedPositionMs
}

private fun Long?.isFiniteMediaDuration(): Boolean {
    return this != null && this != C.TIME_UNSET && this > 0L
}

/** Healthy playback required before the whole-source retry counter is cleared. */
internal const val RETRY_STABILITY_WINDOW_MS = 30_000L

/**
 * Clears the retry counter only after [windowMs] of continuous healthy playback; a READY that is
 * followed by another failure within the window keeps counting toward the retry limit.
 */
internal fun resolveRetryAttemptAfterStablePlayback(
    currentAttempt: Int,
    healthyForMs: Long,
    windowMs: Long = RETRY_STABILITY_WINDOW_MS
): Int = if (currentAttempt > 0 && healthyForMs >= windowMs) 0 else currentAttempt
