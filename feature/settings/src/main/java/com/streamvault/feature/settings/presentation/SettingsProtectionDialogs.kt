package com.streamvault.feature.settings.presentation

import com.streamvault.feature.settings.presentation.*

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.components.dialogs.PinDialog
import com.streamvault.feature.settings.parental.NewPinEntryStep
import com.streamvault.feature.settings.parental.ParentalPinLockoutViewModel
import com.streamvault.feature.settings.parental.ParentalPinRecoveryDialogs
import com.streamvault.feature.settings.parental.ParentalPinRecoveryViewModel
import com.streamvault.feature.settings.parental.nextNewPinEntryStep
import com.streamvault.feature.settings.parental.parentalPinRejectedMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
public fun SettingsProtectionDialogs(
    uiState: SettingsUiState,
    viewModel: SettingsViewModel,
    context: Context,
    scope: CoroutineScope,
    showPinDialog: Boolean,
    onShowPinDialogChange: (Boolean) -> Unit,
    showLevelDialog: Boolean,
    onShowLevelDialogChange: (Boolean) -> Unit,
    pinError: String?,
    onPinErrorChange: (String?) -> Unit,
    pendingAction: ParentalAction?,
    onPendingActionChange: (ParentalAction?) -> Unit,
    pendingProtectionLevel: Int?,
    onPendingProtectionLevelChange: (Int?) -> Unit
) {
    val pinLockout: ParentalPinLockoutViewModel = hiltViewModel()
    val recovery: ParentalPinRecoveryViewModel = hiltViewModel()
    val hasRecoveryCode by recovery.hasRecoveryCode.collectAsStateWithLifecycle()
    ParentalPinRecoveryDialogs(recovery)
    // First entry of a new PIN, held in memory only until it is confirmed by a second entry.
    var newPinAwaitingConfirmation by remember { mutableStateOf<String?>(null) }
    if (showPinDialog) {
        PinDialog(
            cancelLabel = stringResource(R.string.pin_dialog_cancel),
            onDismissRequest = {
                onShowPinDialogChange(false)
                onPinErrorChange(null)
                newPinAwaitingConfirmation = null
                if (pendingAction == ParentalAction.SetNewPin) {
                    onPendingActionChange(null)
                    onPendingProtectionLevelChange(null)
                }
            },
            onPinEntered = { pin ->
                scope.launch {
                    if (pendingAction == ParentalAction.SetNewPin) {
                        when (val step = nextNewPinEntryStep(newPinAwaitingConfirmation, pin)) {
                            is NewPinEntryStep.NeedsConfirmation -> {
                                newPinAwaitingConfirmation = step.firstPin
                                onPinErrorChange(null)
                            }
                            NewPinEntryStep.Mismatch -> {
                                newPinAwaitingConfirmation = null
                                onPinErrorChange(context.getString(R.string.settings_pin_mismatch))
                            }
                            is NewPinEntryStep.Confirmed -> {
                                newPinAwaitingConfirmation = null
                                onPinErrorChange(null)
                                recovery.savePinAndShowCode { viewModel.changePin(step.pin) }
                                pendingProtectionLevel?.let(viewModel::setParentalControlLevel)
                                onPendingProtectionLevelChange(null)
                                onShowPinDialogChange(false)
                                onPendingActionChange(null)
                            }
                        }
                    } else {
                        if (viewModel.verifyPin(pin)) {
                            onShowPinDialogChange(false)
                            onPinErrorChange(null)
                            when (pendingAction) {
                                ParentalAction.ChangeLevel -> onShowLevelDialogChange(true)
                                ParentalAction.RemovePin -> {
                                    viewModel.removePin()
                                    onPendingActionChange(null)
                                }
                                ParentalAction.ChangePin -> {
                                    onPendingActionChange(ParentalAction.SetNewPin)
                                    onShowPinDialogChange(true)
                                }
                                ParentalAction.NewRecoveryCode -> {
                                    recovery.createCode()
                                    onPendingActionChange(null)
                                }
                                else -> onPendingActionChange(null)
                            }
                        } else {
                            onPinErrorChange(
                                parentalPinRejectedMessage(context, pinLockout.lockoutRemainingMs(), hasRecoveryCode)
                            )
                        }
                    }
                }
            },
            title = if (pendingAction == ParentalAction.SetNewPin) {
                if (newPinAwaitingConfirmation != null) {
                    stringResource(R.string.settings_confirm_new_pin)
                } else {
                    stringResource(R.string.settings_enter_new_pin)
                }
            } else if (pendingAction == ParentalAction.RemovePin) {
                stringResource(R.string.settings_remove_pin_title)
            } else {
                stringResource(R.string.settings_enter_pin)
            },
            error = pinError,
            // Offered wherever the current PIN is asked for, not while a new one is being chosen.
            secondaryLabel = if (pendingAction == ParentalAction.SetNewPin) {
                null
            } else {
                stringResource(R.string.settings_forgot_pin)
            },
            onSecondaryAction = {
                onShowPinDialogChange(false)
                onPinErrorChange(null)
                onPendingActionChange(null)
                onPendingProtectionLevelChange(null)
                recovery.forgotPin()
            }
        )
    }

    if (showLevelDialog) {
        PremiumSelectionDialog(
            title = stringResource(R.string.settings_select_level),
            onDismiss = { onShowLevelDialogChange(false) }
        ) {
            LevelOption(
                level = 0,
                text = stringResource(R.string.settings_level_off_desc),
                subtitle = stringResource(R.string.settings_level_off_subtitle),
                currentLevel = uiState.parentalControlLevel
            ) {
                viewModel.setParentalControlLevel(0)
                onShowLevelDialogChange(false)
            }
            LevelOption(
                level = 1,
                text = stringResource(R.string.settings_level_locked_desc),
                subtitle = stringResource(R.string.settings_level_locked_subtitle),
                currentLevel = uiState.parentalControlLevel
            ) {
                if (uiState.hasParentalPin) {
                    viewModel.setParentalControlLevel(1)
                } else {
                    onPendingProtectionLevelChange(1)
                    onPendingActionChange(ParentalAction.SetNewPin)
                    onShowPinDialogChange(true)
                }
                onShowLevelDialogChange(false)
            }
            LevelOption(
                level = 2,
                text = stringResource(R.string.settings_level_private_desc),
                subtitle = stringResource(R.string.settings_level_private_subtitle),
                currentLevel = uiState.parentalControlLevel
            ) {
                if (uiState.hasParentalPin) {
                    viewModel.setParentalControlLevel(2)
                } else {
                    onPendingProtectionLevelChange(2)
                    onPendingActionChange(ParentalAction.SetNewPin)
                    onShowPinDialogChange(true)
                }
                onShowLevelDialogChange(false)
            }
            LevelOption(
                level = 3,
                text = stringResource(R.string.settings_level_hidden_desc),
                subtitle = stringResource(R.string.settings_level_hidden_subtitle),
                currentLevel = uiState.parentalControlLevel
            ) {
                if (uiState.hasParentalPin) {
                    viewModel.setParentalControlLevel(3)
                } else {
                    onPendingProtectionLevelChange(3)
                    onPendingActionChange(ParentalAction.SetNewPin)
                    onShowPinDialogChange(true)
                }
                onShowLevelDialogChange(false)
            }
        }
    }
}
