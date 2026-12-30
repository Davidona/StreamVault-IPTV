package com.streamvault.feature.playback.player

internal fun computeSleepTimerUiState(
    current: SleepTimerUiState,
    nowElapsedMs: Long,
    stopPlaybackTimerEndsAtMs: Long,
    idleStandbyTimerEndsAtMs: Long,
    stopMinutes: Int = current.stopTimerMinutes,
    idleMinutes: Int = current.idleTimerMinutes
): SleepTimerUiState {
    return current.copy(
        stopTimerMinutes = stopMinutes,
        stopRemainingMs = if (stopPlaybackTimerEndsAtMs > 0L) {
            (stopPlaybackTimerEndsAtMs - nowElapsedMs).coerceAtLeast(0L)
        } else {
            0L
        },
        idleTimerMinutes = idleMinutes,
        idleRemainingMs = if (idleStandbyTimerEndsAtMs > 0L) {
            (idleStandbyTimerEndsAtMs - nowElapsedMs).coerceAtLeast(0L)
        } else {
            0L
        }
    )
}

internal fun sanitizePlaybackTimerMinutes(minutes: Int, allowedPresets: Set<Int>): Int =
    minutes.takeIf { it in allowedPresets } ?: 0

/** What a sleep or idle timer running out has to do. */
internal enum class PlaybackTimerExpiry { SCREEN_AWAY, PAUSE_IN_BACKGROUND, PAUSE_AND_CLOSE }

/** A picture-in-picture window counts as foreground: the player is still collecting its exit event. */
internal fun playbackTimerExpiry(playerScreenActive: Boolean, appInForeground: Boolean): PlaybackTimerExpiry = when {
    !playerScreenActive -> PlaybackTimerExpiry.SCREEN_AWAY
    !appInForeground -> PlaybackTimerExpiry.PAUSE_IN_BACKGROUND
    else -> PlaybackTimerExpiry.PAUSE_AND_CLOSE
}
