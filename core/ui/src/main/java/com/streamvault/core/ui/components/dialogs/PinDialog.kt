package com.streamvault.core.ui.components.dialogs

import androidx.compose.runtime.Composable
import com.streamvault.core.ui.components.dialogs.PinEntryDialog

@Composable
fun PinDialog(
    onDismissRequest: () -> Unit,
    onPinEntered: (String) -> Unit,
    title: String,
    cancelLabel: String,
    error: String? = null,
    digitCount: Int = PIN_LENGTH,
    secondaryLabel: String? = null,
    onSecondaryAction: () -> Unit = {}
) {
    PinEntryDialog(
        title = title,
        cancelLabel = cancelLabel,
        onDismissRequest = onDismissRequest,
        onPinEntered = onPinEntered,
        error = error,
        digitCount = digitCount,
        secondaryLabel = secondaryLabel,
        onSecondaryAction = onSecondaryAction
    )
}
