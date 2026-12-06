package com.streamvault.app.tvinput

import androidx.media3.common.C

/** Shorter live windows are not worth advertising as a time-shift buffer. */
internal const val MIN_TV_TIME_SHIFT_WINDOW_MS = 15_000L
private const val MAX_TV_PLAYBACK_SPEED = 4f

/** The seekable live window of the current stream in the UTC time base TIF time-shift uses. */
internal data class TvTimeShiftWindow(val startUtcMs: Long, val durationMs: Long, val positionMs: Long) {
    val currentUtcMs: Long get() = startUtcMs + positionMs

    /** Window-relative player position for a UTC time, clamped into the window. */
    fun positionForUtc(utcMs: Long): Long = (utcMs - startUtcMs).coerceIn(0L, durationMs)
}

/**
 * Maps a Media3 live window onto TIF time-shift. Null (time-shift unavailable) unless the stream
 * is a dynamic, seekable window of at least [MIN_TV_TIME_SHIFT_WINDOW_MS]. When the stream does not
 * report a wall-clock window start, the window is assumed to end at [nowMs] (the live edge).
 */
internal fun tvTimeShiftWindow(
    isDynamic: Boolean,
    isSeekable: Boolean,
    windowStartTimeMs: Long,
    windowDurationMs: Long,
    positionInWindowMs: Long,
    nowMs: Long
): TvTimeShiftWindow? {
    if (!isDynamic || !isSeekable) return null
    if (windowDurationMs == C.TIME_UNSET || windowDurationMs < MIN_TV_TIME_SHIFT_WINDOW_MS) return null
    val start = if (windowStartTimeMs != C.TIME_UNSET) windowStartTimeMs else nowMs - windowDurationMs
    return TvTimeShiftWindow(
        startUtcMs = start,
        durationMs = windowDurationMs,
        positionMs = positionInWindowMs.coerceIn(0L, windowDurationMs)
    )
}

/** Forward playback speed for a TIF request; null for rewind, zero or invalid speeds (unsupported). */
internal fun tvPlaybackSpeed(speed: Float): Float? =
    speed.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(MAX_TV_PLAYBACK_SPEED)
