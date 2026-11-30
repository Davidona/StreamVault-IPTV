package com.streamvault.domain.manager

interface ParentalPinVerifier {
    /** Returns false when no PIN is stored; such calls never count toward the lockout. */
    suspend fun verifyParentalPin(pin: String): Boolean

    /** Time left before PIN entry is accepted again after too many wrong PINs; 0 when not locked out. */
    fun parentalPinLockoutRemainingMs(): Long = 0L
}