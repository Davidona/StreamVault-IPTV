package com.streamvault.feature.playback.player

import com.streamvault.core.ui.time.UiTimeFormat
import com.streamvault.core.ui.time.createTimeFormat
import com.streamvault.domain.model.AppTimeFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal fun formatLiveClock(
    timestampMs: Long,
    timeFormat: AppTimeFormat,
    locale: Locale = Locale.getDefault(),
    timeZone: TimeZone = TimeZone.getDefault()
): String {
    val ui = when (timeFormat) {
        AppTimeFormat.SYSTEM -> UiTimeFormat.SYSTEM
        AppTimeFormat.TWELVE_HOUR -> UiTimeFormat.TWELVE_HOUR
        AppTimeFormat.TWENTY_FOUR_HOUR -> UiTimeFormat.TWENTY_FOUR_HOUR
    }
    val formatter = ui.createTimeFormat(locale)
    formatter.timeZone = timeZone
    return formatter.format(Date(timestampMs))
}
