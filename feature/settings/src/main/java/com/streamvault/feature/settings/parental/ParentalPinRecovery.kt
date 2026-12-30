package com.streamvault.feature.settings.parental

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.dialogs.PinDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.components.dialogs.groupedDigits
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.feature.settings.R
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val RECOVERY_CODE_DIGITS = 12

/** Which dialog of the recovery code flow is open. Not data classes: a code must never end up in a log. */
sealed interface ParentalPinRecoveryStep {
    data object Hidden : ParentalPinRecoveryStep

    /** Waiting for storage; no dialog is drawn, but the flow is not over. */
    data object Busy : ParentalPinRecoveryStep

    /** The last code was refused when [refused]; [lockoutRemainingMs] is above zero during a lockout. */
    class EnterCode(val refused: Boolean = false, val lockoutRemainingMs: Long = 0L) : ParentalPinRecoveryStep

    data object NoCode : ParentalPinRecoveryStep

    class EnterNewPin(val firstPin: String? = null, val mismatch: Boolean = false) : ParentalPinRecoveryStep

    class ShowCode(val code: String) : ParentalPinRecoveryStep
}

/** "Forgot PIN?" and the showing of new recovery codes. */
@HiltViewModel
class ParentalPinRecoveryViewModel @Inject constructor(
    private val preferences: SettingsPreferences,
    private val parentalControlManager: ParentalControlManager
) : ViewModel() {

    private val _step = MutableStateFlow<ParentalPinRecoveryStep>(ParentalPinRecoveryStep.Hidden)
    val step: StateFlow<ParentalPinRecoveryStep> = _step.asStateFlow()

    val hasRecoveryCode: StateFlow<Boolean> =
        preferences.hasParentalRecoveryCode.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // The code that was accepted, kept only until the new PIN is stored or the dialogs close.
    private var acceptedCode: String? = null
    private var job: Job? = null

    fun forgotPin() = advance {
        if (preferences.hasParentalRecoveryCode.first()) {
            ParentalPinRecoveryStep.EnterCode()
        } else {
            ParentalPinRecoveryStep.NoCode
        }
    }

    fun submitCode(code: String) = advance(keepDialog = true) {
        if (preferences.verifyParentalRecoveryCode(code)) {
            acceptedCode = code
            ParentalPinRecoveryStep.EnterNewPin()
        } else {
            refusedCode()
        }
    }

    /** The new PIN is typed twice, like any other. */
    fun submitNewPin(pin: String) {
        val current = _step.value as? ParentalPinRecoveryStep.EnterNewPin ?: return
        when (val entry = nextNewPinEntryStep(current.firstPin, pin)) {
            is NewPinEntryStep.NeedsConfirmation ->
                _step.value = ParentalPinRecoveryStep.EnterNewPin(firstPin = entry.firstPin)
            NewPinEntryStep.Mismatch -> _step.value = ParentalPinRecoveryStep.EnterNewPin(mismatch = true)
            is NewPinEntryStep.Confirmed -> advance(keepDialog = true) {
                val code = acceptedCode ?: return@advance ParentalPinRecoveryStep.Hidden
                val newCode = preferences.resetParentalPin(code, entry.pin)
                acceptedCode = null
                if (newCode == null) {
                    refusedCode()
                } else {
                    parentalControlManager.clearUnlockedCategories()
                    ParentalPinRecoveryStep.ShowCode(newCode)
                }
            }
        }
    }

    /** Replaces the recovery code. Only call this after the current PIN was verified. */
    fun createCode() = advance { newCodeStep() }

    /** Stores a PIN the user just chose through [save], then shows the recovery code for it. */
    fun savePinAndShowCode(save: suspend () -> Unit) = advance {
        save()
        newCodeStep()
    }

    fun close() {
        job?.cancel()
        acceptedCode = null
        _step.value = ParentalPinRecoveryStep.Hidden
    }

    private suspend fun newCodeStep(): ParentalPinRecoveryStep =
        preferences.createParentalRecoveryCode()?.let(ParentalPinRecoveryStep::ShowCode)
            ?: ParentalPinRecoveryStep.Hidden

    private fun refusedCode() = ParentalPinRecoveryStep.EnterCode(
        refused = true,
        lockoutRemainingMs = preferences.parentalPinLockoutRemainingMs()
    )

    /**
     * Moves on to the step [next] returns. An entry dialog stays up while its entry is checked ([keepDialog]), so
     * that a refused one does not close and reopen it; anything typed meanwhile is ignored.
     */
    private fun advance(keepDialog: Boolean = false, next: suspend () -> ParentalPinRecoveryStep) {
        if (job?.isActive == true) return
        if (!keepDialog) _step.value = ParentalPinRecoveryStep.Busy
        job = viewModelScope.launch { _step.value = next() }
    }
}

@Composable
internal fun ParentalPinRecoveryDialogs(viewModel: ParentalPinRecoveryViewModel = hiltViewModel()) {
    val step by viewModel.step.collectAsStateWithLifecycle()
    val context = LocalContext.current
    when (val current = step) {
        ParentalPinRecoveryStep.Hidden, ParentalPinRecoveryStep.Busy -> Unit
        is ParentalPinRecoveryStep.EnterCode -> PinDialog(
            title = stringResource(R.string.settings_recovery_code_enter),
            cancelLabel = stringResource(R.string.pin_dialog_cancel),
            onDismissRequest = viewModel::close,
            onPinEntered = viewModel::submitCode,
            digitCount = RECOVERY_CODE_DIGITS,
            error = when {
                !current.refused -> null
                current.lockoutRemainingMs > 0L -> parentalPinRejectedMessage(
                    context, current.lockoutRemainingMs, hasRecoveryCode = true
                )
                else -> stringResource(R.string.settings_recovery_code_wrong)
            }
        )
        is ParentalPinRecoveryStep.EnterNewPin -> PinDialog(
            title = stringResource(
                if (current.firstPin == null) R.string.settings_enter_new_pin else R.string.settings_confirm_new_pin
            ),
            cancelLabel = stringResource(R.string.pin_dialog_cancel),
            onDismissRequest = viewModel::close,
            onPinEntered = viewModel::submitNewPin,
            error = if (current.mismatch) stringResource(R.string.settings_pin_mismatch) else null
        )
        ParentalPinRecoveryStep.NoCode -> RecoveryMessageDialog(
            title = stringResource(R.string.settings_forgot_pin),
            buttonLabel = stringResource(R.string.player_close),
            onClose = viewModel::close
        ) {
            Text(
                text = stringResource(R.string.settings_recovery_code_missing),
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextPrimary
            )
        }
        is ParentalPinRecoveryStep.ShowCode -> RecoveryMessageDialog(
            title = stringResource(R.string.settings_recovery_code),
            buttonLabel = stringResource(R.string.settings_recovery_code_saved),
            onClose = viewModel::close
        ) {
            Text(
                text = groupedDigits(current.code),
                style = MaterialTheme.typography.headlineMedium.copy(textDirection = TextDirection.Ltr),
                color = AppColors.TextPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = stringResource(R.string.settings_recovery_code_explanation),
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextSecondary
            )
        }
    }
}

/** A dialog with something to read and one primary button, which has the focus. */
@Composable
private fun RecoveryMessageDialog(
    title: String,
    buttonLabel: String,
    onClose: () -> Unit,
    body: @Composable () -> Unit
) {
    PremiumDialog(
        title = title,
        onDismissRequest = onClose,
        content = { body() },
        footer = {
            val focusRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                focusRequester.requestFocusSafely(tag = "ParentalPinRecovery", target = "Dialog button")
            }
            PremiumDialogFooterButton(
                label = buttonLabel,
                onClick = onClose,
                emphasized = true,
                modifier = Modifier.focusRequester(focusRequester)
            )
        }
    )
}
