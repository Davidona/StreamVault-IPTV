package com.streamvault.player

import androidx.media3.common.Player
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
    fun `the idle that follows a fatal error keeps the error state`() {
        assertThat(isIdleAfterFatalError(Player.STATE_IDLE, PlaybackState.ERROR, playerHasError = true)).isTrue()
    }

    @Test
    fun `a new prepare, a pending retry and a stop all leave error`() {
        // prepare() cleared the player's error.
        assertThat(isIdleAfterFatalError(Player.STATE_IDLE, PlaybackState.ERROR, playerHasError = false)).isFalse()
        assertThat(isIdleAfterFatalError(Player.STATE_BUFFERING, PlaybackState.ERROR, playerHasError = false)).isFalse()
        // A pending source retry never published ERROR.
        assertThat(isIdleAfterFatalError(Player.STATE_IDLE, PlaybackState.BUFFERING, playerHasError = true)).isFalse()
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
