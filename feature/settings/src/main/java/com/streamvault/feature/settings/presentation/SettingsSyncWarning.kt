package com.streamvault.feature.settings.presentation

import android.content.Context
import com.streamvault.domain.settings.SettingsSyncSection
import com.streamvault.feature.settings.R

enum class SettingsSyncWarningKind { INCOMPLETE, FAILED }

/**
 * A provider sync warning shown in Settings. It carries the section and the kind, so the UI decides
 * which retry actions to offer from the typed section instead of matching localized text.
 */
data class SettingsSyncWarning(
    val section: SettingsSyncSection,
    val kind: SettingsSyncWarningKind,
) {
    fun format(context: Context): String {
        val label = context.getString(
            when (section) {
                SettingsSyncSection.LIVE -> R.string.settings_sync_option_tv
                SettingsSyncSection.MOVIES -> R.string.settings_sync_option_movies
                SettingsSyncSection.SERIES -> R.string.settings_sync_option_series
                SettingsSyncSection.EPG -> R.string.settings_sync_option_epg
            }
        )
        val message = context.getString(
            when (kind) {
                SettingsSyncWarningKind.INCOMPLETE -> R.string.settings_sync_incomplete
                SettingsSyncWarningKind.FAILED -> R.string.settings_auto_sync_status_failed
            }
        )
        return context.getString(R.string.settings_sync_index_progress, label, message)
    }
}
