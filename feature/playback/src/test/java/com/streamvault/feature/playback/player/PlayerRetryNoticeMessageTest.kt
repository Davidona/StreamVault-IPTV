package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.playback.R
import com.streamvault.player.PlayerRetryStatus
import org.junit.Test

class PlayerRetryNoticeMessageTest {

    @Test
    fun `sub second retry notice omits delay text`() {
        val message = buildRetryNoticeMessage(
            formatLabel = "HLS",
            status = PlayerRetryStatus(attempt = 1, maxAttempts = 10, delayMs = 500L)
        )

        assertThat(message).isEqualTo(UiMessage.of(R.string.player_retry_notice, "HLS", 1, 10))
    }

    @Test
    fun `one second retry notice includes seconds text`() {
        val message = buildRetryNoticeMessage(
            formatLabel = "HLS",
            status = PlayerRetryStatus(attempt = 2, maxAttempts = 10, delayMs = 1_000L)
        )

        assertThat(message).isEqualTo(UiMessage.of(R.string.player_retry_notice_delay, "HLS", 2, 10, 1L))
    }

    @Test
    fun `unknown stream format uses the localized generic label`() {
        val message = buildRetryNoticeMessage(
            formatLabel = null,
            status = PlayerRetryStatus(attempt = 1, maxAttempts = 3, delayMs = 0L)
        )

        assertThat(message).isEqualTo(
            UiMessage.of(R.string.player_retry_notice, UiMessage.of(R.string.player_retry_format_stream), 1, 3)
        )
    }
}
