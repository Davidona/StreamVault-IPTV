package com.streamvault.feature.settings.presentation

import android.content.Context
import com.streamvault.domain.manager.BackupImportResult
import com.streamvault.domain.manager.BackupRestoreOutcome
import com.streamvault.feature.settings.R

/**
 * Builds the localized import summary from the typed [BackupImportResult].
 * Section names and failed-section entries are localized by [BackupImportMessages].
 */
internal object BackupImportSummaryFormatter {
    fun format(context: Context, result: BackupImportResult): String {
        val base = when (result.outcome) {
            BackupRestoreOutcome.COMPLETE -> result.importedSections.joinToString { BackupImportMessages.section(context, it) }
                .ifBlank { context.getString(R.string.settings_import_summary_nothing_imported) }
            BackupRestoreOutcome.WAITING_FOR_SYNC ->
                context.getString(R.string.settings_import_summary_waiting, result.pendingCount + result.unresolvedCount)
            BackupRestoreOutcome.PARTIAL -> context.getString(
                R.string.settings_import_summary_partial,
                result.importedSections.joinToString { BackupImportMessages.section(context, it) }
                    .ifBlank { context.getString(R.string.settings_import_summary_partial_nothing) }
            )
            BackupRestoreOutcome.FAILED_BEFORE_COMMIT -> context.getString(R.string.settings_import_summary_nothing_committed)
        }
        val failed = result.failedSections.takeIf { it.isNotEmpty() }
            ?.let { failed ->
                context.getString(
                    R.string.settings_import_summary_failed,
                    failed.joinToString { raw -> BackupImportMessages.failure(context, raw) }
                )
            }
        val unresolved = result.unresolvedReferences.takeIf { it.isNotEmpty() }
            ?.let { context.getString(R.string.settings_import_summary_unresolved, it.joinToString()) }
        val recordings = result.recordingScheduleImport
            ?.takeIf { it.failedCount > 0 || it.skippedCount > 0 }
            ?.let {
                context.getString(
                    R.string.settings_import_summary_recordings, it.importedCount, it.skippedCount, it.failedCount
                )
            }
        return listOfNotNull(base, failed, unresolved, recordings)
            .joinToString(separator = context.getString(R.string.settings_import_summary_separator))
    }
}
