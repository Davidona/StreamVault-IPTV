package com.streamvault.core.ui.interaction

import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.design.FocusSpec
import org.junit.Test

class TouchSupportTest {

    @Test
    fun `a press already on screen is released when the finger lifts`() {
        assertThat(pressOutcome(shown = true, released = true)).isEqualTo(PressOutcome.ReleaseShown)
    }

    @Test
    fun `a press already on screen is cancelled when a scroll takes the gesture`() {
        assertThat(pressOutcome(shown = true, released = false)).isEqualTo(PressOutcome.CancelShown)
    }

    @Test
    fun `a tap quicker than the show delay still flashes the pressed state`() {
        assertThat(pressOutcome(shown = false, released = true)).isEqualTo(PressOutcome.FlashThenRelease)
    }

    @Test
    fun `a flick that never rested shows nothing`() {
        assertThat(pressOutcome(shown = false, released = false)).isEqualTo(PressOutcome.Nothing)
    }

    @Test
    fun `a press pushes the item in, never out`() {
        assertThat(TouchPressSpec.PressedScale).isLessThan(1f)
        // Stays a hint: an item must not look like it moved away from the finger.
        assertThat(TouchPressSpec.PressedScale).isAtLeast(0.95f)
        // And must not be confused with the TV focus scale, which grows the item.
        assertThat(TouchPressSpec.PressedScale).isLessThan(FocusSpec.FocusedScale)
    }

    @Test
    fun `a quick tap is visible for longer than one frame at 60Hz`() {
        assertThat(TouchPressSpec.MinVisibleMs).isAtLeast(3 * 17L)
        assertThat(TouchPressSpec.ShowDelayMs).isLessThan(TouchPressSpec.MinVisibleMs)
    }
}
