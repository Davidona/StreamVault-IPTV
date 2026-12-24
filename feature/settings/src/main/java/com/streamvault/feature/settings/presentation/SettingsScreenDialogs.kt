package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.focusable
import android.content.Context
import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.streamvault.core.ui.components.dialogs.AppAlertDialog as AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamvault.core.ui.components.dialogs.PinDialog
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.feature.settings.parental.ParentalPinLockoutViewModel
import com.streamvault.feature.settings.parental.ParentalPinRecoveryViewModel
import com.streamvault.feature.settings.parental.parentalPinRejectedMessage
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.feature.settings.R
import com.streamvault.feature.settings.presentation.BackupImportPreviewDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.theme.OnBackground
import com.streamvault.core.ui.theme.OnPrimary
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.core.ui.theme.Primary
import com.streamvault.core.ui.theme.SurfaceElevated
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.core.ui.design.MoreContentFadeHeight
import com.streamvault.core.ui.design.fadeWhenMoreContentVertically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
public fun SettingsScreenDialogs(
    uiState: SettingsUiState,
    viewModel: SettingsViewModel,
    context: Context,
    scope: CoroutineScope,
    dialogState: SettingsScreenDialogState,
    onCancelSync: () -> Unit
) {
    val providerState = rememberSettingsProviderSectionState(dialogState)
    val importPinLockout: ParentalPinLockoutViewModel = hiltViewModel()
    val recovery: ParentalPinRecoveryViewModel = hiltViewModel()
    val hasRecoveryCode by recovery.hasRecoveryCode.collectAsStateWithLifecycle()
    var showImportPinDialog by remember { mutableStateOf(false) }
    var importPinError by remember { mutableStateOf<String?>(null) }

    SyncingOverlay(
        isSyncing = uiState.isSyncing,
        providerName = uiState.syncingProviderName,
        progress = uiState.syncProgress,
        sectionLabel = uiState.syncSectionLabel,
        startedAt = uiState.syncStartedAt,
        onCancel = onCancelSync.takeIf { uiState.syncCanCancel }
    )

    if (dialogState.showLiveTvModeDialog) {
        LiveTvChannelModeDialog(
            selectedMode = uiState.liveTvChannelMode,
            onDismiss = { dialogState.showLiveTvModeDialog = false },
            onModeSelected = { mode ->
                viewModel.setLiveTvChannelMode(mode)
                dialogState.showLiveTvModeDialog = false
            }
        )
    }

    if (dialogState.showLiveTvQuickFilterVisibilityDialog) {
        LiveTvQuickFilterVisibilityDialog(
            selectedMode = uiState.liveTvQuickFilterVisibilityMode,
            onDismiss = { dialogState.showLiveTvQuickFilterVisibilityDialog = false },
            onModeSelected = { mode ->
                viewModel.setLiveTvQuickFilterVisibilityMode(mode)
                dialogState.showLiveTvQuickFilterVisibilityDialog = false
            }
        )
    }

    if (dialogState.showLiveChannelNumberingDialog) {
        LiveChannelNumberingModeDialog(
            selectedMode = uiState.liveChannelNumberingMode,
            onDismiss = { dialogState.showLiveChannelNumberingDialog = false },
            onModeSelected = { mode ->
                viewModel.setLiveChannelNumberingMode(mode)
                dialogState.showLiveChannelNumberingDialog = false
            }
        )
    }

    if (dialogState.showLiveChannelGroupingDialog) {
        LiveChannelGroupingModeDialog(
            selectedMode = uiState.liveChannelGroupingMode,
            onDismiss = { dialogState.showLiveChannelGroupingDialog = false },
            onModeSelected = { mode ->
                viewModel.setLiveChannelGroupingMode(mode)
                dialogState.showLiveChannelGroupingDialog = false
            }
        )
    }

    if (dialogState.showGroupedChannelLabelDialog) {
        GroupedChannelLabelModeDialog(
            selectedMode = uiState.groupedChannelLabelMode,
            onDismiss = { dialogState.showGroupedChannelLabelDialog = false },
            onModeSelected = { mode ->
                viewModel.setGroupedChannelLabelMode(mode)
                dialogState.showGroupedChannelLabelDialog = false
            }
        )
    }

    if (dialogState.showLiveVariantPreferenceDialog) {
        LiveVariantPreferenceModeDialog(
            selectedMode = uiState.liveVariantPreferenceMode,
            onDismiss = { dialogState.showLiveVariantPreferenceDialog = false },
            onModeSelected = { mode ->
                viewModel.setLiveVariantPreferenceMode(mode)
                dialogState.showLiveVariantPreferenceDialog = false
            }
        )
    }

    if (dialogState.showExternalPlaybackModeDialog) {
        ExternalPlaybackModeDialog(
            selectedMode = uiState.playerExternalPlaybackMode,
            onDismiss = { dialogState.showExternalPlaybackModeDialog = false },
            onModeSelected = { mode ->
                viewModel.setExternalPlaybackMode(mode)
                dialogState.showExternalPlaybackModeDialog = false
            }
        )
    }

    if (dialogState.showVodViewModeDialog) {
        VodViewModeDialog(
            selectedMode = uiState.vodViewMode,
            onDismiss = { dialogState.showVodViewModeDialog = false },
            onModeSelected = { mode ->
                viewModel.setVodViewMode(mode)
                dialogState.showVodViewModeDialog = false
            }
        )
    }

    if (dialogState.showVodDuplicateHandlingDialog) {
        VodDuplicateHandlingModeDialog(
            selectedMode = uiState.vodDuplicateHandlingMode,
            onDismiss = { dialogState.showVodDuplicateHandlingDialog = false },
            onModeSelected = { mode ->
                viewModel.setVodDuplicateHandlingMode(mode)
                dialogState.showVodDuplicateHandlingDialog = false
            }
        )
    }

    if (dialogState.showVodVariantPreferenceDialog) {
        VodVariantPreferenceModeDialog(
            selectedMode = uiState.vodVariantPreferenceMode,
            onDismiss = { dialogState.showVodVariantPreferenceDialog = false },
            onModeSelected = { mode ->
                viewModel.setVodVariantPreferenceMode(mode)
                dialogState.showVodVariantPreferenceDialog = false
            }
        )
    }

    SettingsPreferenceDialogs(
        uiState = uiState,
        viewModel = viewModel,
        context = context,
        showTopNavigationDialog = dialogState.showTopNavigationDialog,
        onShowTopNavigationDialogChange = { dialogState.showTopNavigationDialog = it },
        showHomeDashboardDialog = dialogState.showHomeDashboardDialog,
        onShowHomeDashboardDialogChange = { dialogState.showHomeDashboardDialog = it },
        showLandingScreenDialog = dialogState.showLandingScreenDialog,
        onShowLandingScreenDialogChange = { dialogState.showLandingScreenDialog = it },
        showGuideDefaultCategoryDialog = dialogState.showGuideDefaultCategoryDialog,
        onShowGuideDefaultCategoryDialogChange = { dialogState.showGuideDefaultCategoryDialog = it },
        showPlaybackSpeedDialog = dialogState.showPlaybackSpeedDialog,
        onShowPlaybackSpeedDialogChange = { dialogState.showPlaybackSpeedDialog = it },
        showTimeFormatDialog = dialogState.showTimeFormatDialog,
        onShowTimeFormatDialogChange = { dialogState.showTimeFormatDialog = it },
        showThemeDialog = dialogState.showThemeDialog,
        onShowThemeDialogChange = { dialogState.showThemeDialog = it },
        showAudioVideoOffsetDialog = dialogState.showAudioVideoOffsetDialog,
        onShowAudioVideoOffsetDialogChange = { dialogState.showAudioVideoOffsetDialog = it },
        showAudioDecoderModeDialog = dialogState.showAudioDecoderModeDialog,
        onShowAudioDecoderModeDialogChange = { dialogState.showAudioDecoderModeDialog = it },
        showVideoDecoderModeDialog = dialogState.showVideoDecoderModeDialog,
        onShowVideoDecoderModeDialogChange = { dialogState.showVideoDecoderModeDialog = it },
        showPlaybackBufferModeDialog = dialogState.showPlaybackBufferModeDialog,
        onShowPlaybackBufferModeDialogChange = { dialogState.showPlaybackBufferModeDialog = it },
        showAudioOutputPreferenceDialog = dialogState.showAudioOutputPreferenceDialog,
        onShowAudioOutputPreferenceDialogChange = { dialogState.showAudioOutputPreferenceDialog = it },
        showCastAudioConversionDialog = dialogState.showCastAudioConversionDialog,
        showCastOpenBehaviorDialog = dialogState.showCastOpenBehaviorDialog,
        onShowCastAudioConversionDialogChange = { dialogState.showCastAudioConversionDialog = it },
        onShowCastOpenBehaviorDialogChange = { dialogState.showCastOpenBehaviorDialog = it },
        showSurfaceModeDialog = dialogState.showSurfaceModeDialog,
        onShowSurfaceModeDialogChange = { dialogState.showSurfaceModeDialog = it },
        showVodHttpProtocolDialog = dialogState.showVodHttpProtocolDialog,
        onShowVodHttpProtocolDialogChange = { dialogState.showVodHttpProtocolDialog = it },
        showTimeshiftDepthDialog = dialogState.showTimeshiftDepthDialog,
        onShowTimeshiftDepthDialogChange = { dialogState.showTimeshiftDepthDialog = it },
        showTimeshiftBackendDialog = dialogState.showTimeshiftBackendDialog,
        onShowTimeshiftBackendDialogChange = { dialogState.showTimeshiftBackendDialog = it },
        showDefaultStopTimerDialog = dialogState.showDefaultStopTimerDialog,
        onShowDefaultStopTimerDialogChange = { dialogState.showDefaultStopTimerDialog = it },
        showDefaultIdleTimerDialog = dialogState.showDefaultIdleTimerDialog,
        onShowDefaultIdleTimerDialogChange = { dialogState.showDefaultIdleTimerDialog = it },
        showControlsTimeoutDialog = dialogState.showControlsTimeoutDialog,
        onShowControlsTimeoutDialogChange = { dialogState.showControlsTimeoutDialog = it },
        showLiveOverlayTimeoutDialog = dialogState.showLiveOverlayTimeoutDialog,
        onShowLiveOverlayTimeoutDialogChange = { dialogState.showLiveOverlayTimeoutDialog = it },
        showNoticeTimeoutDialog = dialogState.showNoticeTimeoutDialog,
        onShowNoticeTimeoutDialogChange = { dialogState.showNoticeTimeoutDialog = it },
        showDiagnosticsTimeoutDialog = dialogState.showDiagnosticsTimeoutDialog,
        onShowDiagnosticsTimeoutDialogChange = { dialogState.showDiagnosticsTimeoutDialog = it },
        showLiveTvFiltersDialog = dialogState.showLiveTvFiltersDialog,
        onShowLiveTvFiltersDialogChange = { dialogState.showLiveTvFiltersDialog = it },
        showAudioLanguageDialog = dialogState.showAudioLanguageDialog,
        onShowAudioLanguageDialogChange = { dialogState.showAudioLanguageDialog = it },
        showSubtitleSizeDialog = dialogState.showSubtitleSizeDialog,
        onShowSubtitleSizeDialogChange = { dialogState.showSubtitleSizeDialog = it },
        showSubtitleTextColorDialog = dialogState.showSubtitleTextColorDialog,
        onShowSubtitleTextColorDialogChange = { dialogState.showSubtitleTextColorDialog = it },
        showSubtitleBackgroundDialog = dialogState.showSubtitleBackgroundDialog,
        onShowSubtitleBackgroundDialogChange = { dialogState.showSubtitleBackgroundDialog = it },
        showPinnedSubtitleLanguagesDialog = dialogState.showPinnedSubtitleLanguagesDialog,
        onShowPinnedSubtitleLanguagesDialogChange = { dialogState.showPinnedSubtitleLanguagesDialog = it },
        showLiveTranslationEndpointDialog = dialogState.showLiveTranslationEndpointDialog,
        onShowLiveTranslationEndpointDialogChange = { dialogState.showLiveTranslationEndpointDialog = it },
        showWifiQualityDialog = dialogState.showWifiQualityDialog,
        onShowWifiQualityDialogChange = { dialogState.showWifiQualityDialog = it },
        showEthernetQualityDialog = dialogState.showEthernetQualityDialog,
        onShowEthernetQualityDialogChange = { dialogState.showEthernetQualityDialog = it },
        showLanguageDialog = dialogState.showLanguageDialog,
        onShowLanguageDialogChange = { dialogState.showLanguageDialog = it },
        categorySortDialogType = dialogState.categorySortDialogType,
        onCategorySortDialogTypeChange = { dialogState.categorySortDialogType = it },
        selectedRemoteShortcutTargetKey = dialogState.selectedRemoteShortcutTargetKey,
        onSelectedRemoteShortcutTargetKeyChange = { dialogState.selectedRemoteShortcutTargetKey = it }
    )

    SettingsProtectionDialogs(
        uiState = uiState,
        viewModel = viewModel,
        context = context,
        scope = scope,
        showPinDialog = dialogState.showPinDialog,
        onShowPinDialogChange = { dialogState.showPinDialog = it },
        showLevelDialog = dialogState.showLevelDialog,
        onShowLevelDialogChange = { dialogState.showLevelDialog = it },
        pinError = dialogState.pinError,
        onPinErrorChange = { dialogState.pinError = it },
        pendingAction = dialogState.pendingAction,
        onPendingActionChange = { dialogState.pendingAction = it },
        pendingProtectionLevel = dialogState.pendingProtectionLevel,
        onPendingProtectionLevelChange = { dialogState.pendingProtectionLevel = it }
    )

    SettingsRecordingDialogs(
        uiState = uiState,
        viewModel = viewModel,
        showRecordingPatternDialog = dialogState.showRecordingPatternDialog,
        onShowRecordingPatternDialogChange = { dialogState.showRecordingPatternDialog = it },
        showRecordingRetentionDialog = dialogState.showRecordingRetentionDialog,
        onShowRecordingRetentionDialogChange = { dialogState.showRecordingRetentionDialog = it },
        showRecordingConcurrencyDialog = dialogState.showRecordingConcurrencyDialog,
        onShowRecordingConcurrencyDialogChange = { dialogState.showRecordingConcurrencyDialog = it },
        showRecordingPaddingDialog = dialogState.showRecordingPaddingDialog,
        onShowRecordingPaddingDialogChange = { dialogState.showRecordingPaddingDialog = it }
    )

    val backupPreview = uiState.backupPreview
    if (backupPreview != null && uiState.pendingBackupUri != null) {
        BackupImportPreviewDialog(
            preview = backupPreview,
            plan = uiState.backupImportPlan,
            onDismiss = { viewModel.dismissBackupPreview() },
            onStrategySelected = { viewModel.setBackupConflictStrategy(it) },
            onImportPreferencesChanged = { viewModel.setImportPreferences(it) },
            onImportProvidersChanged = { viewModel.setImportProviders(it) },
            onImportSavedLibraryChanged = { viewModel.setImportSavedLibrary(it) },
            onImportPlaybackHistoryChanged = { viewModel.setImportPlaybackHistory(it) },
            onImportMultiViewChanged = { viewModel.setImportMultiViewPresets(it) },
            onImportRecordingSchedulesChanged = { viewModel.setImportRecordingSchedules(it) },
            onImportStremioAddonsChanged = { viewModel.setImportStremioAddons(it) },
            isImporting = uiState.isImportingBackup,
            onConfirm = {
                if (viewModel.backupImportRequiresPin()) {
                    importPinError = null
                    showImportPinDialog = true
                } else {
                    viewModel.confirmBackupImport()
                }
            }
        )
    }

    // Importing preferences can replace or remove the parental PIN, so it needs the current PIN.
    if (showImportPinDialog && backupPreview != null) {
        PinDialog(
            cancelLabel = stringResource(R.string.pin_dialog_cancel),
            onDismissRequest = {
                showImportPinDialog = false
                importPinError = null
            },
            onPinEntered = { pin ->
                viewModel.confirmBackupImport(
                    pin = pin,
                    onPinRejected = {
                        importPinError = parentalPinRejectedMessage(
                            context, importPinLockout.lockoutRemainingMs(), hasRecoveryCode
                        )
                    }
                )
            },
            title = stringResource(R.string.settings_enter_pin),
            error = importPinError
        )
    }
    // Close the PIN dialog once the import is running or the preview is gone.
    LaunchedEffect(uiState.isImportingBackup, backupPreview) {
        if (uiState.isImportingBackup || backupPreview == null) {
            showImportPinDialog = false
            importPinError = null
        }
    }

    val syncableRestoreProviders = uiState.pendingRestoreProviders.withIndex().filter { (_, reference) ->
        uiState.providers.findRestoreSyncProvider(reference) != null
    }
    if (syncableRestoreProviders.isNotEmpty()) {
        val hasSelectedRestoreProvider = syncableRestoreProviders.any { it.index in uiState.selectedRestoreProviderIndices }
        AlertDialog(
            onDismissRequest = viewModel::restoreSyncLater,
            title = {
                Text(
                    text = stringResource(R.string.settings_restore_sync_title),
                    color = OnSurface
                )
            },
            text = {
                Column {
                    Text(
                        text = stringResource(R.string.settings_restore_sync_description),
                        color = TextSecondary
                    )
                    syncableRestoreProviders.forEach { (index, provider) ->
                        Row {
                            Checkbox(
                                checked = index in uiState.selectedRestoreProviderIndices,
                                onCheckedChange = { viewModel.toggleRestoreSyncProvider(index) },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = Primary,
                                    uncheckedColor = TextSecondary,
                                    checkmarkColor = OnPrimary
                                )
                            )
                            Text(
                                text = provider.serverUrl + provider.username.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty(),
                                color = OnSurface
                            )
                        }
                    }
                    TextButton(onClick = viewModel::selectAllRestoreSyncProviders) {
                        Text(
                            text = stringResource(R.string.settings_select_all),
                            color = Primary
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = hasSelectedRestoreProvider,
                    onClick = viewModel::syncSelectedRestoreProviders
                ) {
                    Text(
                        text = stringResource(R.string.settings_restore_sync_selected),
                        color = if (hasSelectedRestoreProvider) Primary else TextSecondary
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::restoreSyncLater) {
                    Text(
                        text = stringResource(R.string.settings_restore_later),
                        color = Primary
                    )
                }
            },
            containerColor = SurfaceElevated,
            titleContentColor = OnSurface,
            textContentColor = TextSecondary
        )
    }

    if (dialogState.showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { dialogState.showClearHistoryDialog = false },
            title = { Text(text = stringResource(R.string.settings_clear_history_dialog_title)) },
            text = {
                Text(
                    text = stringResource(R.string.settings_clear_history_dialog_body),
                    color = OnSurface
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearHistory()
                        dialogState.showClearHistoryDialog = false
                    }
                ) {
                    Text(text = stringResource(R.string.settings_clear_history_confirm), color = Primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { dialogState.showClearHistoryDialog = false }) {
                    Text(text = stringResource(R.string.settings_cancel), color = OnSurface)
                }
            },
            containerColor = SurfaceElevated,
            titleContentColor = OnSurface,
            textContentColor = TextSecondary
        )
    }

    uiState.viewedCrashReport?.let { report ->
        val scrollState = rememberScrollState()
        val focusRequester = remember { FocusRequester() }
        val coroutineScope = rememberCoroutineScope()
        val canScrollUp by remember { derivedStateOf { scrollState.value > 0 } }
        val canScrollDown by remember { derivedStateOf { scrollState.value < scrollState.maxValue } }

        LaunchedEffect(report.fileName, report.timestamp) {
            focusRequester.requestFocusSafely()
        }

        AlertDialog(
            onDismissRequest = viewModel::dismissCrashReport,
            title = { Text(text = stringResource(R.string.settings_crash_report_view_title)) },
            text = {
                // The fade sits on the fixed-height viewport, not on the Text that grows with its content.
                Box(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .fillMaxWidth()
                        .fadeWhenMoreContentVertically(scrollState, MoreContentFadeHeight)
                ) {
                    Text(
                        text = report.content,
                        color = OnSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .focusable()
                            .onPreviewKeyEvent { event ->
                                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) {
                                    return@onPreviewKeyEvent false
                                }
                                when (event.nativeKeyEvent.keyCode) {
                                    KeyEvent.KEYCODE_DPAD_UP ->
                                        if (canScrollUp) {
                                            coroutineScope.launch {
                                                scrollState.animateScrollTo(
                                                    (scrollState.value - 120).coerceAtLeast(0)
                                                )
                                            }
                                            true
                                        } else {
                                            false
                                        }
                                    KeyEvent.KEYCODE_DPAD_DOWN ->
                                        if (canScrollDown) {
                                            coroutineScope.launch {
                                                scrollState.animateScrollTo(
                                                    (scrollState.value + 120).coerceAtMost(scrollState.maxValue)
                                                )
                                            }
                                            true
                                        } else {
                                            false
                                        }
                                    else -> false
                                }
                            }
                            .verticalScroll(scrollState)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissCrashReport) {
                    Text(text = stringResource(R.string.player_close), color = Primary)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::deleteCrashReport) {
                    Text(text = stringResource(R.string.settings_crash_report_delete), color = OnSurface)
                }
            },
            containerColor = SurfaceElevated,
            titleContentColor = OnSurface,
            textContentColor = TextSecondary
        )
    }

    SettingsProviderManagementDialogs(
        uiState = uiState,
        viewModel = viewModel,
        providerState = providerState
    )
}
