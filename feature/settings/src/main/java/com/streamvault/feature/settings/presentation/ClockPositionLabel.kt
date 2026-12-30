package com.streamvault.feature.settings.presentation

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import com.streamvault.domain.model.LiveClockPosition
import com.streamvault.feature.settings.R

/** The corner the player shows the clock in. The clock mirrors with the language, so its name has to as well. */
@Composable
internal fun clockPositionLabel(position: LiveClockPosition): String =
    stringResource(clockPositionLabelRes(position, LocalLayoutDirection.current == LayoutDirection.Rtl))

@StringRes
internal fun clockPositionLabelRes(position: LiveClockPosition, isRtl: Boolean): Int {
    val left = when (position) {
        LiveClockPosition.TOP_START, LiveClockPosition.BOTTOM_START -> !isRtl
        LiveClockPosition.TOP_END, LiveClockPosition.BOTTOM_END -> isRtl
    }
    return when (position) {
        LiveClockPosition.TOP_START, LiveClockPosition.TOP_END ->
            if (left) R.string.settings_live_clock_position_top_left
            else R.string.settings_live_clock_position_top_right
        LiveClockPosition.BOTTOM_START, LiveClockPosition.BOTTOM_END ->
            if (left) R.string.settings_live_clock_position_bottom_left
            else R.string.settings_live_clock_position_bottom_right
    }
}
