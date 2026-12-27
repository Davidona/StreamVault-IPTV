package com.streamvault.feature.settings.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamvault.core.ui.components.dialogs.PinDialog
import com.streamvault.domain.model.RecordingItem
import com.streamvault.feature.settings.R
import com.streamvault.feature.settings.parental.parentalPinRejectedMessage
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.platform.ExactAlarmPromptDialog
import com.streamvault.core.ui.platform.RecordingAction
import com.streamvault.core.ui.platform.RecordingConfirmDialog
import com.streamvault.core.ui.platform.rememberRecordingConfirmGate
import com.streamvault.core.ui.platform.rememberExactAlarmGate
import com.streamvault.feature.settings.api.SettingsPlatformHost
import com.streamvault.feature.settings.api.SettingsRecordingPlaybackRequest
import kotlinx.coroutines.launch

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

    val parentalAccess = hiltViewModel<RecordingParentalViewModel>().access
    val parentalLevel by parentalAccess.level.collectAsStateWithLifecycle(initialValue = null)
    // Nothing is shown until the list is filtered, so a hidden title never flashes up.
    val listable by produceState<List<RecordingItem>?>(null, uiState.recordingItems, parentalLevel) {
        parentalLevel?.let { value = parentalAccess.listableRecordings(uiState.recordingItems, it) }
    }
    val recordingItems = listable ?: return
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var pinItem by remember { mutableStateOf<RecordingItem?>(null) }
    var pinError by remember { mutableStateOf<String?>(null) }
    fun play(item: RecordingItem) {
        val playbackUrl = item.playbackUrl("${platformHost.buildInfo.applicationId}.recordings")
        if (playbackUrl.isNullOrBlank()) return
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
        recordingItems = recordingItems,
        selectedRecordingId = selectedRecordingId,
        onSelectedRecordingChange = onSelectedRecordingChange,
        onDismiss = { onShowRecordingBrowserDialogChange(false) },
        onPlay = { item ->
            scope.launch {
                if (parentalAccess.requiresPin(item)) {
                    pinError = null
                    pinItem = item
                } else {
                    play(item)
                }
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
    val pinNotSetMessage = stringResource(R.string.settings_pin_not_set)
    pinItem?.let { item ->
        PinDialog(
            title = stringResource(R.string.settings_enter_pin),
            cancelLabel = stringResource(R.string.pin_dialog_cancel),
            onDismissRequest = { pinItem = null },
            onPinEntered = { pin ->
                scope.launch {
                    if (parentalAccess.verifyPin(pin)) {
                        pinItem = null
                        play(item)
                    } else {
                        pinError = if (parentalAccess.hasPin()) {
                            parentalPinRejectedMessage(context, parentalAccess.pinLockoutRemainingMs())
                        } else {
                            pinNotSetMessage
                        }
                    }
                }
            },
            error = pinError
        )
    }
}
