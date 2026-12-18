package com.streamvault.feature.live.presentation.time

import androidx.compose.runtime.compositionLocalOf
import com.streamvault.core.ui.time.UiTimeFormat
import com.streamvault.core.ui.time.createDateTimeFormat
import com.streamvault.core.ui.time.createTimeFormat
import com.streamvault.core.ui.time.createTimeFormatter
import com.streamvault.domain.model.AppTimeFormat
import java.text.DateFormat
import java.time.format.DateTimeFormatter
import java.util.Locale

val LocalLiveTimeFormat = compositionLocalOf { AppTimeFormat.SYSTEM }

private fun AppTimeFormat.toUi(): UiTimeFormat = when (this) {
    AppTimeFormat.SYSTEM -> UiTimeFormat.SYSTEM
    AppTimeFormat.TWELVE_HOUR -> UiTimeFormat.TWELVE_HOUR
    AppTimeFormat.TWENTY_FOUR_HOUR -> UiTimeFormat.TWENTY_FOUR_HOUR
}

// Single implementation lives in :core:ui (UiTimeFormat); these delegate to it.
fun AppTimeFormat.createLiveTimeFormat(locale: Locale = Locale.getDefault()): DateFormat =
    toUi().createTimeFormat(locale)

fun AppTimeFormat.createLiveDateTimeFormat(locale: Locale = Locale.getDefault()): DateFormat =
    toUi().createDateTimeFormat(locale)

fun AppTimeFormat.createLiveTimeFormatter(locale: Locale = Locale.getDefault()): DateTimeFormatter =
    toUi().createTimeFormatter(locale)
