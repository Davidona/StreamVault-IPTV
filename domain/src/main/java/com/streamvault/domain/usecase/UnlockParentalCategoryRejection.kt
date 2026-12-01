package com.streamvault.domain.usecase

/** Why a parental PIN was not accepted, so each screen can show the right localized message. */
sealed interface ParentalPinRejection {
    /** No parental PIN exists yet, so no PIN can match. */
    object NotSet : ParentalPinRejection

    /** Too many wrong PINs; entry is blocked for [remainingMinutes] more minutes (rounded up). */
    data class LockedOut(val remainingMinutes: Int) : ParentalPinRejection

    /** A PIN exists and the entered one did not match. */
    object Incorrect : ParentalPinRejection
}

private const val MILLIS_PER_MINUTE = 60_000L

/**
 * Classifies a rejected parental PIN. A missing PIN wins over a lockout, because a lockout
 * cannot be cleared by entering a PIN that does not exist.
 */
fun parentalPinRejection(hasParentalPin: Boolean, lockoutRemainingMs: Long): ParentalPinRejection {
    if (!hasParentalPin) return ParentalPinRejection.NotSet
    if (lockoutRemainingMs > 0L) {
        val minutes = ((lockoutRemainingMs + MILLIS_PER_MINUTE - 1) / MILLIS_PER_MINUTE).toInt()
        return ParentalPinRejection.LockedOut(minutes)
    }
    return ParentalPinRejection.Incorrect
}

/** Carried by [UnlockParentalCategory]'s error result when PIN entry is locked out. */
class ParentalPinLockedOutException(val remainingMs: Long) :
    IllegalStateException("Parental PIN entry is locked out")
