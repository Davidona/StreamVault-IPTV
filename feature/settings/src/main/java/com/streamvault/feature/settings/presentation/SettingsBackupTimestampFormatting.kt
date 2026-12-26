package com.streamvault.feature.settings.presentation

/** Formats a backup timestamp with the app's date and clock format. */
public fun formatBackupTimestamp(
    lastModifiedMs: Long,
    unknownDate: String,
    dateTimeFormat: java.text.DateFormat,
): String {
    return if (lastModifiedMs > 0L) {
        dateTimeFormat.format(java.util.Date(lastModifiedMs))
    } else {
        unknownDate
    }
}
