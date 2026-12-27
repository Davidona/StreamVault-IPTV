package com.streamvault.core.ui.time

import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.Composable
import android.content.Context
import android.text.format.DateFormat as AndroidDateFormat
import androidx.compose.runtime.compositionLocalOf
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.FormatStyle
import java.util.Locale

enum class UiTimeFormat {
    SYSTEM,
    TWELVE_HOUR,
    TWENTY_FOUR_HOUR
}

val LocalUiTimeFormat = compositionLocalOf { UiTimeFormat.SYSTEM }

/**
 * Process-wide access to the device "Use 24-hour format" setting. Install the application
 * context once (see StreamVaultApp); the setting is re-read on every format creation, so a
 * change made in system settings is picked up without a restart or a receiver.
 */
object UiTimeFormatEnvironment {
    @Volatile
    private var appContext: Context? = null

    fun install(context: Context) {
        appContext = context.applicationContext ?: context
    }

    /** Device 24-hour setting, or null when no context was installed (legacy locale pattern is used). */
    fun is24Hour(): Boolean? = appContext?.let { AndroidDateFormat.is24HourFormat(it) }
}

/** Device-setting aware time pattern for the SYSTEM mode, locale-ordered with correct AM/PM markers. */
fun systemTimePattern(locale: Locale, is24Hour: Boolean): String =
    AndroidDateFormat.getBestDateTimePattern(locale, if (is24Hour) "Hm" else "hma")

/** Device-setting aware date + time pattern for the SYSTEM mode. */
fun systemDateTimePattern(locale: Locale, is24Hour: Boolean): String =
    AndroidDateFormat.getBestDateTimePattern(locale, if (is24Hour) "yMMMdHm" else "yMMMdhma")

fun UiTimeFormat.createTimeFormat(
    locale: Locale = Locale.getDefault(),
    is24Hour: Boolean? = UiTimeFormatEnvironment.is24Hour()
): DateFormat = when (this) {
    UiTimeFormat.SYSTEM ->
        if (is24Hour == null) DateFormat.getTimeInstance(DateFormat.SHORT, locale)
        else SimpleDateFormat(systemTimePattern(locale, is24Hour), locale)
    UiTimeFormat.TWELVE_HOUR -> SimpleDateFormat("h:mm a", locale)
    UiTimeFormat.TWENTY_FOUR_HOUR -> SimpleDateFormat("HH:mm", locale)
}

fun UiTimeFormat.createDateTimeFormat(
    locale: Locale = Locale.getDefault(),
    is24Hour: Boolean? = UiTimeFormatEnvironment.is24Hour()
): DateFormat = when (this) {
    UiTimeFormat.SYSTEM ->
        if (is24Hour == null) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)
        else SimpleDateFormat(systemDateTimePattern(locale, is24Hour), locale)
    UiTimeFormat.TWELVE_HOUR -> SimpleDateFormat("MMM d, h:mm a", locale)
    UiTimeFormat.TWENTY_FOUR_HOUR -> SimpleDateFormat("MMM d, HH:mm", locale)
}

fun UiTimeFormat.createTimeFormatter(
    locale: Locale = Locale.getDefault(),
    is24Hour: Boolean? = UiTimeFormatEnvironment.is24Hour()
): DateTimeFormatter = when (this) {
    UiTimeFormat.SYSTEM ->
        if (is24Hour == null) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
        else DateTimeFormatter.ofPattern(systemTimePattern(locale, is24Hour), locale)
    UiTimeFormat.TWELVE_HOUR -> DateTimeFormatter.ofPattern("h:mm a", locale)
    UiTimeFormat.TWENTY_FOUR_HOUR -> DateTimeFormatter.ofPattern("HH:mm", locale)
}.withDecimalStyle(DecimalStyle.of(locale))

/** The device clock setting, or the app's own choice when the user made one. */
private fun UiTimeFormat.uses24Hour(is24Hour: Boolean?): Boolean? = when (this) {
    UiTimeFormat.SYSTEM -> is24Hour
    UiTimeFormat.TWELVE_HOUR -> false
    UiTimeFormat.TWENTY_FOUR_HOUR -> true
}

/** Date with its year and time, in the locale's own order, on the chosen clock. */
fun UiTimeFormat.createFullDateTimeFormat(
    locale: Locale = Locale.getDefault(),
    is24Hour: Boolean? = UiTimeFormatEnvironment.is24Hour()
): DateFormat = uses24Hour(is24Hour)
    ?.let { SimpleDateFormat(systemDateTimePattern(locale, it), locale) }
    ?: DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)

fun UiTimeFormat.createFullDateTimeFormatter(
    locale: Locale = Locale.getDefault(),
    is24Hour: Boolean? = UiTimeFormatEnvironment.is24Hour()
): DateTimeFormatter = (
    uses24Hour(is24Hour)
        ?.let { DateTimeFormatter.ofPattern(systemDateTimePattern(locale, it), locale) }
        ?: DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale)
    ).withDecimalStyle(DecimalStyle.of(locale))

@Composable
fun currentFullDateTimeFormat(): DateFormat =
    LocalUiTimeFormat.current.createFullDateTimeFormat(LocalConfiguration.current.locales[0])

@Composable
fun currentFullDateTimeFormatter(): DateTimeFormatter =
    LocalUiTimeFormat.current.createFullDateTimeFormatter(LocalConfiguration.current.locales[0])

/** Convenience for non-Compose callers (workers, notifications) holding a Context. */
fun UiTimeFormat.createTimeFormat(context: Context, locale: Locale = Locale.getDefault()): DateFormat =
    createTimeFormat(locale, AndroidDateFormat.is24HourFormat(context))
