package com.streamvault.feature.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LiveClockPosition
import com.streamvault.feature.settings.R
import org.junit.Test

class ClockPositionLabelTest {
    @Test
    fun `each corner is named by the side the clock is drawn on`() {
        assertThat(LiveClockPosition.entries.map { clockPositionLabelRes(it, isRtl = false) }).containsExactly(
            R.string.settings_live_clock_position_top_left,
            R.string.settings_live_clock_position_top_right,
            R.string.settings_live_clock_position_bottom_left,
            R.string.settings_live_clock_position_bottom_right,
        ).inOrder()
        assertThat(LiveClockPosition.entries.map { clockPositionLabelRes(it, isRtl = true) }).containsExactly(
            R.string.settings_live_clock_position_top_right,
            R.string.settings_live_clock_position_top_left,
            R.string.settings_live_clock_position_bottom_right,
            R.string.settings_live_clock_position_bottom_left,
        ).inOrder()
    }
}
