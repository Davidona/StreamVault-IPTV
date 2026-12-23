package com.streamvault.core.ui.platform

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.Text
import com.streamvault.core.ui.R
import com.streamvault.core.ui.components.dialogs.AppAlertDialog
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.core.ui.theme.SurfaceElevated
import com.streamvault.core.ui.theme.TextSecondary

/** A press that ends or removes a recording and cannot be taken back. */
enum class RecordingAction {
    STOP, CANCEL_SCHEDULE, DELETE,

    /** Asked when a file could not be deleted: forget the entry and leave the file. */
    REMOVE_FROM_LIST
}

data class RecordingConfirmation(
    val action: RecordingAction,
    val name: String,
    val onConfirm: () -> Unit,
    /** Set when a repeating recording is cancelled: [onConfirm] then ends the whole series. */
    val onThisTimeOnly: (() -> Unit)? = null
)

/** Holds back stopping, cancelling a series and deleting until the user has said so in a dialog. */
class RecordingConfirmGate {
    var pending by mutableStateOf<RecordingConfirmation?>(null)
        private set

    /** Cancelling a recording that does not repeat loses nothing, so it runs at once. */
    fun request(
        action: RecordingAction,
        name: String,
        repeats: Boolean,
        onConfirm: () -> Unit,
        onThisTimeOnly: () -> Unit = {}
    ) {
        val series = action == RecordingAction.CANCEL_SCHEDULE && repeats
        if (action == RecordingAction.CANCEL_SCHEDULE && !series) {
            onConfirm()
            return
        }
        pending = RecordingConfirmation(action, name, onConfirm, onThisTimeOnly.takeIf { series })
    }

    fun confirm() = close { it.onConfirm() }

    fun confirmThisTimeOnly() = close { it.onThisTimeOnly?.invoke() }

    fun dismiss() {
        pending = null
    }

    private fun close(run: (RecordingConfirmation) -> Unit) {
        val confirmation = pending ?: return
        pending = null
        run(confirmation)
    }
}

@Composable
fun rememberRecordingConfirmGate(): RecordingConfirmGate = remember { RecordingConfirmGate() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecordingConfirmDialog(gate: RecordingConfirmGate) {
    val confirmation = gate.pending ?: return

    // The button that changes nothing is the primary one and has the focus.
    val keepFocusRequester = remember { FocusRequester() }
    LaunchedEffect(confirmation) { keepFocusRequester.requestFocusSafely() }
    val spacing = LocalAppSpacing.current
    val title = when (confirmation.action) {
        RecordingAction.STOP -> R.string.recording_confirm_stop_title
        RecordingAction.CANCEL_SCHEDULE -> R.string.recording_confirm_series_title
        RecordingAction.DELETE -> R.string.recording_confirm_delete_title
        RecordingAction.REMOVE_FROM_LIST -> R.string.recording_confirm_unreachable_title
    }
    val body = when (confirmation.action) {
        RecordingAction.STOP -> R.string.recording_confirm_stop_body
        RecordingAction.CANCEL_SCHEDULE -> R.string.recording_confirm_series_body
        RecordingAction.DELETE -> R.string.recording_confirm_delete_body
        RecordingAction.REMOVE_FROM_LIST -> R.string.recording_confirm_unreachable_body
    }
    AppAlertDialog(
        onDismissRequest = gate::dismiss,
        title = { androidx.compose.material3.Text(stringResource(title), color = OnSurface) },
        text = {
            androidx.compose.material3.Text(stringResource(body, confirmation.name), color = TextSecondary)
        },
        confirmButton = {
            // One wrapping row: long translations do not fit side by side.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(spacing.xs)
            ) {
                if (confirmation.onThisTimeOnly != null) {
                    TvSecondaryButton(onClick = gate::confirmThisTimeOnly) {
                        Text(stringResource(R.string.recording_confirm_series_this_time))
                    }
                }
                TvSecondaryButton(onClick = gate::confirm) {
                    Text(
                        stringResource(
                            when (confirmation.action) {
                                RecordingAction.STOP -> R.string.recording_confirm_stop_action
                                RecordingAction.CANCEL_SCHEDULE -> R.string.recording_confirm_series_all
                                RecordingAction.DELETE -> R.string.recording_confirm_delete_action
                                RecordingAction.REMOVE_FROM_LIST -> R.string.recording_confirm_unreachable_action
                            }
                        )
                    )
                }
                TvPrimaryButton(
                    onClick = gate::dismiss,
                    modifier = Modifier.focusRequester(keepFocusRequester)
                ) {
                    Text(
                        stringResource(
                            if (confirmation.action == RecordingAction.STOP) {
                                R.string.recording_confirm_keep_recording
                            } else {
                                R.string.recording_confirm_keep
                            }
                        )
                    )
                }
            }
        },
        containerColor = SurfaceElevated,
        titleContentColor = OnSurface,
        textContentColor = TextSecondary
    )
}
