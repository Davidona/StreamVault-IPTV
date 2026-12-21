package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class KnownBadRefreshDebounceTest {
    @Test
    fun `same key inside the window is skipped and refreshes again after it`() {
        val debounce = KnownBadRefreshDebounce(windowMs = 1_000L)
        assertThat(debounce.shouldRefresh("media-1", 0L)).isTrue()
        assertThat(debounce.shouldRefresh("media-1", 500L)).isFalse()
        assertThat(debounce.shouldRefresh("media-1", 1_000L)).isTrue()
    }

    @Test
    fun `a different key or a reset refreshes immediately`() {
        val debounce = KnownBadRefreshDebounce(windowMs = 1_000L)
        assertThat(debounce.shouldRefresh("media-1", 0L)).isTrue()
        assertThat(debounce.shouldRefresh("media-2", 10L)).isTrue()
        debounce.reset()
        assertThat(debounce.shouldRefresh("media-2", 20L)).isTrue()
    }
}
