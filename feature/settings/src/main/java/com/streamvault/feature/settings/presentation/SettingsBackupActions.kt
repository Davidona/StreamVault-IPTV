package com.streamvault.feature.settings.presentation

import android.content.Context
import com.streamvault.feature.settings.R
import com.streamvault.domain.manager.BackupConflictStrategy
import com.streamvault.domain.manager.BackupImportPlan
import com.streamvault.domain.manager.BackupExportPlan
import com.streamvault.domain.manager.BackupRestoreOutcome
import com.streamvault.domain.manager.BackupProviderReference
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.manager.BACKUP_SECTION_STREMIO_ADDONS
import com.streamvault.domain.usecase.ExportBackup
import com.streamvault.domain.usecase.ExportBackupCommand
import com.streamvault.domain.usecase.ExportBackupResult
import com.streamvault.domain.usecase.ImportBackup
import com.streamvault.domain.usecase.ImportBackupCommand
import com.streamvault.domain.usecase.ImportBackupResult
import com.streamvault.domain.usecase.InspectBackupCommand
import com.streamvault.domain.usecase.InspectBackupResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SettingsBackupActions(
    private val exportBackup: ExportBackup,
    private val importBackup: ImportBackup,
    private val uiState: MutableStateFlow<SettingsUiState>,
    private val appContext: Context,
    private val stremioAddonSectionLabel: (() -> String)? = null,
    private val loadRestoreProviders: suspend () -> List<LegacyProvider> = { uiState.value.providers },
    private val hasParentalPin: suspend () -> Boolean = { uiState.value.hasParentalPin },
    private val verifyParentalPin: suspend (String) -> Boolean = { false }
) {
    /** True when confirming the current import plan must first be authorised with the PIN. */
    fun importRequiresPin(): Boolean {
        val state = uiState.value
        return state.backupImportPlan.canLoosenParentalControls && state.hasParentalPin
    }

    fun exportConfig(
        scope: CoroutineScope,
        uriString: String,
        onSuccess: (() -> Unit)? = null,
        successMessage: String? = null,
        onFinished: ((Boolean) -> Unit)? = null,
        plan: BackupExportPlan = BackupExportPlan(),
    ) {
        scope.launch {
            uiState.update {
                it.copy(
                    isSyncing = true,
                    syncStartedAt = 0L,
                    syncSectionLabel = null,
                    syncCanCancel = false,
                    pendingDriveCredentials = null
                )
            }
            val result = exportBackup(ExportBackupCommand(uriString, plan))
            if (result is ExportBackupResult.Success) {
                onSuccess?.invoke()
            }
            uiState.update { state ->
                state.copy(
                    isSyncing = false,
                    syncStartedAt = 0L,
                    syncSectionLabel = null,
                    syncCanCancel = false,
                    userMessage = if (result is ExportBackupResult.Error) {
                        appContext.getString(R.string.settings_msg_export_failed, result.message)
                    } else {
                        successMessage ?: appContext.getString(R.string.settings_msg_export_success)
                    }
                )
            }
            onFinished?.invoke(result is ExportBackupResult.Success)
        }
    }

    fun inspectBackup(scope: CoroutineScope, uriString: String) {
        scope.launch {
            uiState.update {
                it.copy(
                    isSyncing = true,
                    syncStartedAt = 0L,
                    syncSectionLabel = null,
                    syncCanCancel = false,
                    pendingDriveCredentials = null
                )
            }
            val result = importBackup.inspect(InspectBackupCommand(uriString))
            uiState.update { state ->
                when (result) {
                    is InspectBackupResult.Error -> state.copy(
                        isSyncing = false,
                        syncStartedAt = 0L,
                        syncSectionLabel = null,
                        syncCanCancel = false,
                        userMessage = appContext.getString(R.string.settings_msg_import_failed, BackupImportMessages.issue(appContext, result.issue))
                    )
                    is InspectBackupResult.Success -> state.copy(
                        isSyncing = false,
                        syncStartedAt = 0L,
                        syncSectionLabel = null,
                        syncCanCancel = false,
                        pendingBackupUri = result.uriString,
                        backupPreview = result.preview,
                        backupImportPlan = result.defaultPlan
                    )
                }
            }
        }
    }

    fun dismissBackupPreview() {
        uiState.update {
            it.copy(
                backupPreview = null,
                pendingBackupUri = null,
                backupImportPlan = BackupImportPlan(),
                pendingDriveCredentials = null
            )
        }
    }

    fun setBackupConflictStrategy(strategy: BackupConflictStrategy) {
        uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(conflictStrategy = strategy)) }
    }

    fun setImportPreferences(enabled: Boolean) {
        uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importPreferences = enabled)) }
    }

    fun setImportProviders(enabled: Boolean) {
        uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importProviders = enabled)) }
    }

    fun setImportSavedLibrary(enabled: Boolean) {
        uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importSavedLibrary = enabled)) }
    }

    fun setImportPlaybackHistory(enabled: Boolean) {
        uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importPlaybackHistory = enabled)) }
    }

    fun setImportMultiViewPresets(enabled: Boolean) {
        uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importMultiViewPresets = enabled)) }
    }

    fun setImportRecordingSchedules(enabled: Boolean) {
        uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importRecordingSchedules = enabled)) }
    }

    fun setImportStremioAddons(enabled: Boolean) {
        uiState.update { it.copy(backupImportPlan = it.backupImportPlan.copy(importStremioAddons = enabled)) }
    }

    /**
     * Confirms the pending import. When the device has a parental PIN and the plan could loosen
     * parental controls, [pin] must verify first (this honours the PIN lockout); otherwise
     * [onPinRejected] is invoked and nothing is imported.
     */
    fun confirmBackupImport(
        scope: CoroutineScope,
        pin: String? = null,
        onPinRejected: (() -> Unit)? = null,
        onSuccess: (suspend () -> Unit)? = null,
    ) {
        if (!uiState.value.backupImportPlan.canLoosenParentalControls) {
            startBackupImport(scope, parentalVerified = false, onSuccess = onSuccess)
            return
        }
        scope.launch {
            if (!hasParentalPin()) {
                startBackupImport(this, parentalVerified = false, onSuccess = onSuccess)
                return@launch
            }
            if (pin == null || !verifyParentalPin(pin)) {
                onPinRejected?.invoke()
                return@launch
            }
            startBackupImport(this, parentalVerified = true, onSuccess = onSuccess)
        }
    }

    private fun startBackupImport(
        scope: CoroutineScope,
        parentalVerified: Boolean,
        onSuccess: (suspend () -> Unit)?,
    ) {
        // Atomically capture uri+plan and mark in-flight so rapid double-taps cannot both
        // pass the guard before the flag is written. MutableStateFlow.update {} is a CAS
        // loop, so only one call wins the transition isImportingBackup=false→true.
        var capturedUri: String? = null
        var capturedPlan: BackupImportPlan? = null
        var offerProviderSync = false
        uiState.update { state ->
            if (state.isImportingBackup || state.pendingBackupUri == null) return@update state
            val plan = state.backupImportPlan
            if (!plan.importPreferences && !plan.importProviders && !plan.importSavedLibrary &&
                !plan.importPlaybackHistory && !plan.importMultiViewPresets && !plan.importRecordingSchedules &&
                !plan.importStremioAddons
            ) {
                return@update state.copy(userMessage = appContext.getString(R.string.settings_msg_import_select_section))
            }
            capturedUri = state.pendingBackupUri
            // Drive credentials travel with the plan and are applied inside the import whenever the
            // providers were committed, even when the overall outcome is PARTIAL.
            capturedPlan = plan.copy(
                parentalVerified = parentalVerified,
                providerCredentials = state.pendingDriveCredentials.orEmpty()
            )
            offerProviderSync = plan.importProviders && (state.backupPreview?.providerCount ?: 0) > 0
            state.copy(isImportingBackup = true)
        }
        val uriString = capturedUri ?: return
        val plan = capturedPlan ?: return
        scope.launch {
            val result = importBackup.confirm(ImportBackupCommand(uriString, plan))
            val affectedProviders = if (offerProviderSync) {
                (result as? ImportBackupResult.Success)?.result?.affectedProviders.orEmpty()
            } else emptyList()
            // Read after import commits: the UI observer may not yet include newly imported providers.
            val configuredProviders = if (affectedProviders.isEmpty()) emptyList() else loadRestoreProviders()
            val syncableProviders = affectedProviders.distinct().filter { reference ->
                configuredProviders.findRestoreSyncProvider(reference) != null
            }
            uiState.update { state ->
                val importResult = (result as? ImportBackupResult.Success)?.result
                val completed = importResult?.outcome == BackupRestoreOutcome.COMPLETE ||
                    importResult?.outcome == BackupRestoreOutcome.WAITING_FOR_SYNC
                state.copy(
                    isImportingBackup = false,
                    isSyncing = false,
                    userMessage = if (result is ImportBackupResult.Error) {
                        appContext.getString(R.string.settings_msg_import_failed, BackupImportMessages.issue(appContext, result.issue))
                    } else {
                        val success = result as ImportBackupResult.Success
                        val formatted = BackupImportSummaryFormatter.format(appContext, success.result)
                        val summary = stremioAddonSectionLabel?.let { label ->
                            formatted.replace(BACKUP_SECTION_STREMIO_ADDONS, label())
                        } ?: formatted
                        appContext.getString(R.string.settings_msg_import_success, summary)
                    },
                    // Preserve the source and plan after partial/failed-before-commit outcomes so
                    // the user can retry the same durable checkpoint instead of starting over.
                    backupPreview = if (completed) null else state.backupPreview,
                    pendingBackupUri = if (completed) null else state.pendingBackupUri,
                    backupImportPlan = if (completed) BackupImportPlan() else state.backupImportPlan,
                    // Cleartext passwords are dropped as soon as the restore finished; they are kept
                    // after a partial/failed outcome only so a retry can apply them again.
                    pendingDriveCredentials = if (completed) null else state.pendingDriveCredentials,
                    pendingRestoreJobId = importResult?.restoreJobId,
                    pendingRestoreProviders = syncableProviders,
                    selectedRestoreProviderIndices = emptySet()
                )
            }
            if (result is ImportBackupResult.Success &&
                (result.result.outcome == BackupRestoreOutcome.COMPLETE ||
                    result.result.outcome == BackupRestoreOutcome.WAITING_FOR_SYNC)
            ) {
                onSuccess?.invoke()
            }
        }
    }

    fun toggleRestoreProvider(index: Int) {
        uiState.update { state ->
            val selected = state.selectedRestoreProviderIndices
            state.copy(
                selectedRestoreProviderIndices = if (index in selected) selected - index else selected + index
            )
        }
    }

    fun selectAllRestoreProviders() {
        uiState.update { state ->
            state.copy(selectedRestoreProviderIndices = state.pendingRestoreProviders.indices.toSet())
        }
    }

    fun dismissRestoreSyncChooser() {
        uiState.update { state ->
            state.copy(pendingRestoreProviders = emptyList(), selectedRestoreProviderIndices = emptySet())
        }
    }
}

/** Only offer sync when a backup reference identifies exactly one configured provider. */
internal fun List<LegacyProvider>.findRestoreSyncProvider(reference: BackupProviderReference): LegacyProvider? =
    singleOrNull { candidate ->
        candidate.serverUrl.trim().trimEnd('/').equals(reference.serverUrl.trim().trimEnd('/'), true) &&
            candidate.username.trim() == reference.username.trim() &&
            (reference.providerType == null || candidate.type == reference.providerType) &&
            candidate.stalkerMacAddress.trim().equals(reference.stalkerMacAddress.orEmpty().trim(), true)
    }
