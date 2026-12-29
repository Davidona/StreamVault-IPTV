package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlaybackTimerExpiryTest {

    @Test
    fun `a timer that runs out in the background pauses without closing the player on return`() {
        assertThat(playbackTimerExpiry(playerScreenActive = true, appInForeground = false))
            .isEqualTo(PlaybackTimerExpiry.PAUSE_IN_BACKGROUND)
    }

    @Test
    fun `a timer that runs out on screen pauses and closes the player`() {
        assertThat(playbackTimerExpiry(playerScreenActive = true, appInForeground = true))
            .isEqualTo(PlaybackTimerExpiry.PAUSE_AND_CLOSE)
    }

    @Test
    fun `a timer that runs out after the player screen was left does nothing`() {
        assertThat(playbackTimerExpiry(playerScreenActive = false, appInForeground = false))
            .isEqualTo(PlaybackTimerExpiry.SCREEN_AWAY)
    }
}
