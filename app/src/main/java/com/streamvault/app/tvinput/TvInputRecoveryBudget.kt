@file:androidx.media3.common.util.UnstableApi

package com.streamvault.app.tvinput

import androidx.media3.common.PlaybackException
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.player.playback.LiveMpegTsEndRecovery
import com.streamvault.player.playback.LiveRecoveryBudgetRefill

/**
 * What one TV input tune may spend on getting a live stream back. Everything is given out again
 * after sustained healthy playback, so a later, separate interruption is recovered too.
 */
internal class TvInputRecoveryBudget(
    private val endRecovery: LiveMpegTsEndRecovery,
    private val surfaceRecovery: LiveMpegTsEndRecovery
) {
    private val refill = LiveRecoveryBudgetRefill()
    private var networkRetries = 0

    /** How long to wait before the next attempt after [errorCode], or null to give up. */
    fun networkRetryDelayMs(info: StreamInfo, errorCode: Int): Long? {
        val live = info.playbackContentKind !in
            setOf(PlaybackContentKind.ON_DEMAND, PlaybackContentKind.CATCH_UP)
        if (!live || errorCode !in RETRYABLE_ERRORS || networkRetries >= RETRY_DELAYS_MS.size) return null
        return RETRY_DELAYS_MS[networkRetries++]
    }

    /** Called about once a second. */
    fun onTick(nowMs: Long, healthy: Boolean) {
        val spent = endRecovery.hasAttempted || surfaceRecovery.hasAttempted || networkRetries > 0
        if (!refill.onTick(nowMs, budgetSpent = spent, healthy = healthy)) return
        endRecovery.rearm()
        surfaceRecovery.rearm()
        networkRetries = 0
    }

    /** A new tune starts with everything unspent. */
    fun reset() {
        refill.reset()
        networkRetries = 0
    }

    private companion object {
        val RETRY_DELAYS_MS = longArrayOf(2_000L, 5_000L, 10_000L)
        val RETRYABLE_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            // An expired or one-time link answers like this; the retry asks for a new one.
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        )
    }
}
