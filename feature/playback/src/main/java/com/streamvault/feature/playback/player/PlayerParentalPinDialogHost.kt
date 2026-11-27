package com.streamvault.feature.playback.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamvault.core.ui.components.dialogs.PinEntryDialog
import com.streamvault.feature.playback.R

/** PIN prompt for a locked channel or category picked inside the player. */
@Composable
internal fun PlayerParentalPinDialogHost(viewModel: PlayerViewModel) {
    val prompt by viewModel.parentalPinPrompt.collectAsStateWithLifecycle()
    val activePrompt = prompt ?: return
    PinEntryDialog(
        title = stringResource(R.string.pin_dialog_title),
        cancelLabel = stringResource(R.string.pin_dialog_cancel),
        onDismissRequest = viewModel::dismissParentalPinPrompt,
        onPinEntered = viewModel::submitParentalPin,
        error = activePrompt.error
    )
}
