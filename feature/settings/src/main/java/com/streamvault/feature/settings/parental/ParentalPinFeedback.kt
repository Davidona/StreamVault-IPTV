package com.streamvault.feature.settings.parental

import android.content.Context
import androidx.lifecycle.ViewModel
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.feature.settings.R
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

private const val MILLIS_PER_MINUTE = 60_000L

/** Exposes the parental PIN lockout to Settings dialogs whose view model does not own PIN state. */
@HiltViewModel
class ParentalPinLockoutViewModel @Inject constructor(
    private val preferences: SettingsPreferences
) : ViewModel() {
    fun lockoutRemainingMs(): Long = preferences.parentalPinLockoutRemainingMs()
}

/** Whole minutes left in a PIN lockout, rounded up so the user never retries too early. */
internal fun parentalPinLockoutMinutes(remainingMs: Long): Int {
    if (remainingMs <= 0L) return 0
    return ((remainingMs + MILLIS_PER_MINUTE - 1) / MILLIS_PER_MINUTE).toInt()
}

/**
 * Message for a rejected PIN: the lockout with its remaining time, or a plain "Incorrect PIN". The hint that only
 * clearing the app's data helps is left out when the PIN has a recovery code.
 */
internal fun parentalPinRejectedMessage(
    context: Context,
    lockoutRemainingMs: Long,
    hasRecoveryCode: Boolean = false
): String {
    val minutes = parentalPinLockoutMinutes(lockoutRemainingMs)
    return if (minutes > 0) {
        val lockedOut = context.getString(R.string.settings_pin_locked_out, minutes)
        if (hasRecoveryCode) lockedOut else lockedOut + "\n" + context.getString(R.string.settings_pin_forgot_hint)
    } else {
        context.getString(R.string.home_incorrect_pin)
    }
}

/** Result of one entry while choosing a new PIN, which must be typed twice. */
internal sealed interface NewPinEntryStep {
    data class NeedsConfirmation(val firstPin: String) : NewPinEntryStep
    data class Confirmed(val pin: String) : NewPinEntryStep
    object Mismatch : NewPinEntryStep
}

/** [firstPin] is the earlier entry still awaiting confirmation, or null for the first entry. */
internal fun nextNewPinEntryStep(firstPin: String?, enteredPin: String): NewPinEntryStep = when {
    firstPin == null -> NewPinEntryStep.NeedsConfirmation(enteredPin)
    firstPin == enteredPin -> NewPinEntryStep.Confirmed(enteredPin)
    else -> NewPinEntryStep.Mismatch
}
