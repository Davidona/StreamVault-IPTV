package com.streamvault.app.ui.time

import androidx.compose.runtime.compositionLocalOf
import com.streamvault.core.ui.time.createDateTimeFormat
import com.streamvault.core.ui.time.createTimeFormat
import com.streamvault.core.ui.time.createTimeFormatter
import com.streamvault.domain.model.AppTimeFormat
import java.text.DateFormat
import java.time.format.DateTimeFormatter
import java.util.Locale

val LocalAppTimeFormat = compositionLocalOf { AppTimeFormat.SYSTEM }

// Single implementation lives in :core:ui (UiTimeFormat); these delegate to it.
fun AppTimeFormat.createTimeFormat(locale: Locale = Locale.getDefault()): DateFormat =
    toUiTimeFormat().createTimeFormat(locale)

fun AppTimeFormat.createDateTimeFormat(locale: Locale = Locale.getDefault()): DateFormat =
    toUiTimeFormat().createDateTimeFormat(locale)

fun AppTimeFormat.createTimeFormatter(locale: Locale = Locale.getDefault()): DateTimeFormatter =
    toUiTimeFormat().createTimeFormatter(locale)
