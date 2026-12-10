package com.streamvault.feature.settings.presentation

import com.streamvault.core.ui.time.UiTimeFormat
import com.streamvault.core.ui.time.createDateTimeFormat
import com.streamvault.core.ui.time.createTimeFormat
import com.streamvault.core.ui.time.createTimeFormatter
import com.streamvault.domain.model.AppTimeFormat
import java.text.DateFormat
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.util.Locale

private fun AppTimeFormat.toUi(): UiTimeFormat = when (this) {
    AppTimeFormat.SYSTEM -> UiTimeFormat.SYSTEM
    AppTimeFormat.TWELVE_HOUR -> UiTimeFormat.TWELVE_HOUR
    AppTimeFormat.TWENTY_FOUR_HOUR -> UiTimeFormat.TWENTY_FOUR_HOUR
}

// Single implementation lives in :core:ui (UiTimeFormat); these delegate to it.
internal fun AppTimeFormat.createSettingsTimeFormat(locale: Locale = Locale.getDefault()): DateFormat =
    toUi().createTimeFormat(locale)

internal fun AppTimeFormat.createSettingsDateTimeFormat(locale: Locale = Locale.getDefault()): DateFormat =
    toUi().createDateTimeFormat(locale)

internal fun AppTimeFormat.createSettingsTimeFormatter(locale: Locale = Locale.getDefault()): DateTimeFormatter =
    toUi().createTimeFormatter(locale).withDecimalStyle(DecimalStyle.of(locale))
