package com.streamvault.app

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StartupGateTest {
    @Test
    fun `not ready until both language and theme have loaded`() {
        assertThat(isStartupReady(languageLoaded = false, themeLoaded = false, timedOut = false)).isFalse()
        assertThat(isStartupReady(languageLoaded = true, themeLoaded = false, timedOut = false)).isFalse()
        assertThat(isStartupReady(languageLoaded = false, themeLoaded = true, timedOut = false)).isFalse()
    }

    @Test
    fun `ready when both loaded`() {
        assertThat(isStartupReady(languageLoaded = true, themeLoaded = true, timedOut = false)).isTrue()
    }

    @Test
    fun `timeout releases the gate even if nothing loaded`() {
        assertThat(isStartupReady(languageLoaded = false, themeLoaded = false, timedOut = true)).isTrue()
    }

    @Test
    fun `timeout is bounded to a short wait`() {
        assertThat(STARTUP_PREFERENCES_TIMEOUT_MS).isAtMost(3_000L)
    }
}
