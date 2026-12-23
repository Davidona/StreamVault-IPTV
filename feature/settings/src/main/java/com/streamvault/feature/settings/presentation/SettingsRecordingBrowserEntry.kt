package com.streamvault.feature.settings.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.streamvault.domain.model.RecordingItem
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.platform.ExactAlarmPromptDialog
import com.streamvault.core.ui.platform.RecordingAction
import com.streamvault.core.ui.platform.RecordingConfirmDialog
import com.streamvault.core.ui.platform.rememberRecordingConfirmGate
import com.streamvault.core.ui.platform.rememberExactAlarmGate
import com.streamvault.feature.settings.api.SettingsPlatformHost
import com.streamvault.feature.settings.api.SettingsRecordingPlaybackRequest

@Composable
internal fun SettingsRecordingBrowserDialog(
    showRecordingBrowserDialog: Boolean,
    uiState: SettingsUiState,
    selectedRecordingId: String?,
    onSelectedRecordingChange: (String?) -> Unit,
    onShowRecordingBrowserDialogChange: (Boolean) -> Unit,
    platformHost: SettingsPlatformHost,
    viewModel: SettingsViewModel
) {
    if (!showRecordingBrowserDialog) return

    // Retrying and re-enabling schedule a recording too.
    val exactAlarmGate = rememberExactAlarmGate()
    // One press on the remote must not lose a recording or a series.
    val confirmGate = rememberRecordingConfirmGate()
    fun confirmFirst(action: RecordingAction, item: RecordingItem, run: () -> Unit) = confirmGate.request(
        action = action,
        name = item.programTitle ?: item.channelName,
        repeats = item.recurringRuleId != null,
        onConfirm = run,
        onThisTimeOnly = { viewModel.skipOccurrence(item.id) }
    )

    LaunchedEffect(uiState.unreachableRecordingId) {
        val id = uiState.unreachableRecordingId ?: return@LaunchedEffect
        uiState.recordingItems.firstOrNull { it.id == id }?.let { item ->
            confirmFirst(RecordingAction.REMOVE_FROM_LIST, item) { viewModel.removeRecordingFromList(id) }
        }
        viewModel.unreachableRecordingAsked()
    }

    RecordingBrowserDialog(
        recordingItems = uiState.recordingItems,
        selectedRecordingId = selectedRecordingId,
        onSelectedRecordingChange = onSelectedRecordingChange,
        onDismiss = { onShowRecordingBrowserDialogChange(false) },
        onPlay = { item ->
            val playbackUrl = item.playbackUrl("${platformHost.buildInfo.applicationId}.recordings")
            if (!playbackUrl.isNullOrBlank()) {
                platformHost.playRecording(
                    SettingsRecordingPlaybackRequest(
                        streamUrl = playbackUrl,
                        title = item.programTitle ?: item.channelName,
                        // Recording URLs are already playable (including the app-private
                        // content URI used for SMB files). Passing the source provider here
                        // makes the player try to resolve that URI as a provider stream.
                        internalId = null,
                        providerId = null,
                        contentType = "MOVIE",
                    )
                )
            }
        },
        onStop = { item -> confirmFirst(RecordingAction.STOP, item) { viewModel.stopRecording(item.id) } },
        onCancel = { item ->
            confirmFirst(RecordingAction.CANCEL_SCHEDULE, item) { viewModel.cancelRecording(item.id) }
        },
        onSkipOccurrence = { item -> viewModel.skipOccurrence(item.id) },
        onDelete = { item -> confirmFirst(RecordingAction.DELETE, item) { viewModel.deleteRecording(item.id) } },
        onRetry = { item -> exactAlarmGate.runScheduleAction { viewModel.retryRecording(item.id) } },
        onToggleSchedule = { item, enabled ->
            if (enabled) {
                exactAlarmGate.runScheduleAction { viewModel.setRecordingScheduleEnabled(item.id, true) }
            } else {
                viewModel.setRecordingScheduleEnabled(item.id, false)
            }
        },
        appTimeFormat = uiState.appTimeFormat,
        isTelevisionDevice = rememberIsTelevisionDevice()
    )
    // After the browser, so the questions open above it.
    ExactAlarmPromptDialog(exactAlarmGate)
    RecordingConfirmDialog(confirmGate)
}
