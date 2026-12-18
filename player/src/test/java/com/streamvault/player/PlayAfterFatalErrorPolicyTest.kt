package com.streamvault.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlayAfterFatalErrorPolicyTest {

    @Test
    fun `restarts when the player kept its error even though the engine state was overwritten to idle`() {
        // Real order on a device: onPlayerError sets ERROR, then onPlaybackStateChanged(IDLE) overwrites it.
        assertThat(
            shouldRestartAfterFatalError(
                playerHasError = true,
                engineStateIsError = false,
                playerIdle = true,
                retryPending = false
            )
        ).isTrue()
    }

    @Test
    fun `restarts when only the engine reports an error`() {
        assertThat(
            shouldRestartAfterFatalError(
                playerHasError = false,
                engineStateIsError = true,
                playerIdle = true,
                retryPending = false
            )
        ).isTrue()
    }

    @Test
    fun `does not restart while a source retry is pending`() {
        assertThat(
            shouldRestartAfterFatalError(
                playerHasError = true,
                engineStateIsError = true,
                playerIdle = true,
                retryPending = true
            )
        ).isFalse()
    }

    @Test
    fun `does not restart a player that is not idle or has no error`() {
        assertThat(
            shouldRestartAfterFatalError(
                playerHasError = true,
                engineStateIsError = true,
                playerIdle = false,
                retryPending = false
            )
        ).isFalse()
        assertThat(
            shouldRestartAfterFatalError(
                playerHasError = false,
                engineStateIsError = false,
                playerIdle = true,
                retryPending = false
            )
        ).isFalse()
    }
}
