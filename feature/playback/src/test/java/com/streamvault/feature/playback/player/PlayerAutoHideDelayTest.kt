package com.streamvault.feature.playback.player

import android.view.accessibility.AccessibilityManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class PlayerAutoHideDelayTest {
    private val manager: AccessibilityManager = mock()

    @Test
    fun `controls stay up while a screen reader explores by touch`() {
        whenever(manager.isTouchExplorationEnabled).thenReturn(true)

        assertThat(autoHideDelayMs(manager, 5_000L)).isNull()
    }

    @Test
    fun `controls hide after the chosen time otherwise`() {
        assertThat(autoHideDelayMs(manager, 5_000L)).isEqualTo(5_000L)
        assertThat(autoHideDelayMs(null, 5_000L)).isEqualTo(5_000L)
    }
}
