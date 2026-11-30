package com.streamvault.domain.usecase

import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ParentalPinVerifier
import com.streamvault.domain.model.Result
import javax.inject.Inject

data class UnlockParentalCategoryCommand(
    val providerId: Long,
    val categoryId: Long,
    val pin: String
)

class UnlockParentalCategory @Inject constructor(
    private val parentalPinVerifier: ParentalPinVerifier,
    private val parentalControlManager: ParentalControlManager
) {
    suspend operator fun invoke(command: UnlockParentalCategoryCommand): Result<Unit> {
        if (command.providerId <= 0L || command.categoryId <= 0L) {
            return Result.error("Locked category context is unavailable.")
        }
        if (command.pin.isBlank()) {
            return Result.error("PIN is required.")
        }
        val verified = parentalPinVerifier.verifyParentalPin(command.pin)
        if (!verified) {
            val lockoutRemainingMs = parentalPinVerifier.parentalPinLockoutRemainingMs()
            if (lockoutRemainingMs > 0L) {
                return Result.error(
                    LOCKED_OUT_MESSAGE,
                    ParentalPinLockedOutException(lockoutRemainingMs)
                )
            }
            return Result.error(INCORRECT_PIN_MESSAGE)
        }
        parentalControlManager.unlockCategory(command.providerId, command.categoryId)
        return Result.success(Unit)
    }

    companion object {
        const val INCORRECT_PIN_MESSAGE = "Incorrect PIN"
        const val LOCKED_OUT_MESSAGE = "Too many incorrect PINs"
    }
}