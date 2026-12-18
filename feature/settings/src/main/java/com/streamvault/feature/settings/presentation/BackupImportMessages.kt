package com.streamvault.feature.settings.presentation

import android.content.Context
import com.streamvault.domain.manager.BackupImportIssue
import com.streamvault.domain.manager.BackupFailureReason
import com.streamvault.domain.manager.BackupSections
import com.streamvault.domain.manager.BackupSection
import com.streamvault.feature.settings.R

/** Maps typed backup section names, failures and import issues to localized text. */
internal object BackupImportMessages {
    fun section(context: Context, name: String): String {
        val section = BackupSections.sectionOf(name) ?: return name
        return context.getString(sectionRes(section))
    }

    fun failure(context: Context, raw: String): String {
        val failure = BackupSections.decodeFailure(raw) ?: return BackupSections.english(raw)
        val name = context.getString(sectionRes(failure.section))
        return when (failure.reason) {
            BackupFailureReason.UNRESOLVED -> context.getString(R.string.settings_backup_failure_unresolved, name, failure.count)
            BackupFailureReason.FAILED_COUNT -> context.getString(R.string.settings_backup_failure_count, name, failure.count)
            BackupFailureReason.RESTORE_FAILED -> context.getString(R.string.settings_backup_failure_restore, name)
            BackupFailureReason.NOT_COMPLETED -> context.getString(R.string.settings_backup_failure_incomplete, name)
            null -> name
        }
    }

    fun issue(context: Context, issue: BackupImportIssue?): String = context.getString(
        when (issue) {
            BackupImportIssue.SOURCE_UNAVAILABLE -> R.string.settings_backup_issue_source_unavailable
            BackupImportIssue.CANNOT_OPEN -> R.string.settings_backup_issue_cannot_open
            BackupImportIssue.UNSUPPORTED_VERSION -> R.string.settings_backup_issue_unsupported_version
            BackupImportIssue.NO_IMPORTABLE_DATA -> R.string.settings_backup_issue_no_data
            BackupImportIssue.CHECKSUM_MISMATCH -> R.string.settings_backup_issue_checksum
            BackupImportIssue.FAILED, null -> R.string.settings_backup_issue_failed
        }
    )

    private fun sectionRes(section: BackupSection): Int = when (section) {
            BackupSection.PROVIDERS -> R.string.settings_backup_section_providers
            BackupSection.COMBINED_M3U_PROFILES -> R.string.settings_backup_section_combined_m3u
            BackupSection.EPG_SOURCES -> R.string.settings_backup_section_epg_sources
            BackupSection.SAVED_LIBRARY -> R.string.settings_backup_section_saved
            BackupSection.PLAYBACK_HISTORY -> R.string.settings_backup_section_history
            BackupSection.STREMIO_ADDONS -> R.string.settings_backup_section_stremio_addons
            BackupSection.PROVIDER_EPG_ASSIGNMENTS -> R.string.settings_backup_section_provider_epg_assignments
            BackupSection.MANUAL_EPG_MAPPINGS -> R.string.settings_backup_section_manual_epg_mappings
            BackupSection.M3U_CLASSIFICATION -> R.string.settings_backup_section_m3u_classification
            BackupSection.PROGRAM_REMINDERS -> R.string.settings_backup_section_program_reminders
            BackupSection.PREFERENCES -> R.string.settings_backup_section_preferences
            BackupSection.SPLIT_SCREEN_PRESETS -> R.string.settings_backup_section_multiview
            BackupSection.RECORDING_SCHEDULES -> R.string.settings_backup_section_recordings
            BackupSection.RECORDING_STORAGE_SETTINGS -> R.string.settings_backup_section_recording_storage
            BackupSection.SAVED_LIBRARY_HISTORY -> R.string.settings_backup_section_saved_library_history
            BackupSection.PROVIDER_SCOPED_PREFERENCES -> R.string.settings_backup_section_provider_scoped_preferences
            BackupSection.DATABASE -> R.string.settings_backup_section_database
    }
}
