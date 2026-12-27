package com.streamvault.feature.playback.player.phone

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.playback.player.SeekDirection
import org.junit.Test

class PlayerGestureSeekDirectionTest {
    @Test
    fun `double tap sides follow the layout direction`() {
        assertThat(doubleTapSeekDirection(0.1f, rtl = false)).isEqualTo(SeekDirection.BACKWARD)
        assertThat(doubleTapSeekDirection(0.9f, rtl = false)).isEqualTo(SeekDirection.FORWARD)
        assertThat(doubleTapSeekDirection(0.1f, rtl = true)).isEqualTo(SeekDirection.FORWARD)
        assertThat(doubleTapSeekDirection(0.9f, rtl = true)).isEqualTo(SeekDirection.BACKWARD)
        assertThat(doubleTapSeekDirection(0.5f, rtl = true)).isNull()
    }

    @Test
    fun `a drag seeks the way the bar is drawn`() {
        assertThat(scrubTargetMs(60_000L, 0.5f, 90_000L, 600_000L, rtl = false)).isEqualTo(105_000L)
        assertThat(scrubTargetMs(60_000L, -0.5f, 90_000L, 600_000L, rtl = true)).isEqualTo(105_000L)
        assertThat(scrubTargetMs(60_000L, 0.5f, 90_000L, 600_000L, rtl = true)).isEqualTo(15_000L)
    }

    @Test
    fun `a drag stays inside the item`() {
        assertThat(scrubTargetMs(10_000L, -1f, 90_000L, 600_000L, rtl = false)).isEqualTo(0L)
        assertThat(scrubTargetMs(590_000L, -1f, 90_000L, 600_000L, rtl = true)).isEqualTo(600_000L)
    }
}
