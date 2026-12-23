package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FailedPlaybackLinksTest {
    @Test
    fun `a report is consumed once and only for that link`() {
        FailedPlaybackLinks.report("http://example.com/a")

        assertThat(FailedPlaybackLinks.consume("http://example.com/b")).isFalse()
        assertThat(FailedPlaybackLinks.consume("http://example.com/a")).isTrue()
        assertThat(FailedPlaybackLinks.consume("http://example.com/a")).isFalse()
    }

    @Test
    fun `only the latest reports are kept`() {
        repeat(65) { FailedPlaybackLinks.report("http://example.com/bounded/$it") }

        assertThat(FailedPlaybackLinks.consume("http://example.com/bounded/0")).isFalse()
        assertThat(FailedPlaybackLinks.consume("http://example.com/bounded/64")).isTrue()
    }
}
