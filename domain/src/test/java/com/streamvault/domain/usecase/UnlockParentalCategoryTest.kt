package com.streamvault.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.manager.ParentalControlSessionState
import com.streamvault.domain.manager.ParentalControlSessionStore
import com.streamvault.domain.manager.ParentalPinVerifier
import com.streamvault.domain.model.Result
import kotlinx.coroutines.test.runTest
import org.junit.Test

class UnlockParentalCategoryTest {

    @Test
    fun unlocks_category_when_pin_is_valid() = runTest {
        val useCase = UnlockParentalCategory(
            parentalPinVerifier = FakeParentalPinVerifier(valid = true),
            parentalControlManager = ParentalControlManager(InMemorySessionStore())
        )

        val result = useCase(
            UnlockParentalCategoryCommand(
                providerId = 7L,
                categoryId = 42L,
                pin = "1234"
            )
        )

        assertThat(result is Result.Success).isTrue()
    }

    @Test
    fun rejects_invalid_pin() = runTest {
        val useCase = UnlockParentalCategory(
            parentalPinVerifier = FakeParentalPinVerifier(valid = false),
            parentalControlManager = ParentalControlManager(InMemorySessionStore())
        )

        val result = useCase(
            UnlockParentalCategoryCommand(
                providerId = 7L,
                categoryId = 42L,
                pin = "0000"
            )
        )

        assertThat((result as Result.Error).message).isEqualTo("Incorrect PIN")
    }

    @Test
    fun reports_lockout_instead_of_incorrect_pin() = runTest {
        val useCase = UnlockParentalCategory(
            parentalPinVerifier = FakeParentalPinVerifier(valid = false, lockoutRemainingMs = 90_000L),
            parentalControlManager = ParentalControlManager(InMemorySessionStore())
        )

        val result = useCase(
            UnlockParentalCategoryCommand(
                providerId = 7L,
                categoryId = 42L,
                pin = "1234"
            )
        ) as Result.Error

        assertThat(result.message).isEqualTo(UnlockParentalCategory.LOCKED_OUT_MESSAGE)
        assertThat((result.exception as ParentalPinLockedOutException).remainingMs).isEqualTo(90_000L)
    }

    @Test
    fun classifies_pin_rejections() {
        assertThat(parentalPinRejection(hasParentalPin = false, lockoutRemainingMs = 60_000L))
            .isEqualTo(ParentalPinRejection.NotSet)
        assertThat(parentalPinRejection(hasParentalPin = true, lockoutRemainingMs = 60_001L))
            .isEqualTo(ParentalPinRejection.LockedOut(2))
        assertThat(parentalPinRejection(hasParentalPin = true, lockoutRemainingMs = 0L))
            .isEqualTo(ParentalPinRejection.Incorrect)
    }

    @Test
    fun rejects_missing_context() = runTest {
        val useCase = UnlockParentalCategory(
            parentalPinVerifier = FakeParentalPinVerifier(valid = true),
            parentalControlManager = ParentalControlManager(InMemorySessionStore())
        )

        val result = useCase(
            UnlockParentalCategoryCommand(
                providerId = 0L,
                categoryId = 0L,
                pin = "1234"
            )
        )

        assertThat((result as Result.Error).message).isEqualTo("Locked category context is unavailable.")
    }
}

private class FakeParentalPinVerifier(
    private val valid: Boolean,
    private val lockoutRemainingMs: Long = 0L
) : ParentalPinVerifier {
    override suspend fun verifyParentalPin(pin: String): Boolean = valid

    override fun parentalPinLockoutRemainingMs(): Long = lockoutRemainingMs
}

private class InMemorySessionStore : ParentalControlSessionStore {
    private var state = ParentalControlSessionState()

    override fun readSessionState(): ParentalControlSessionState = state

    override fun writeSessionState(state: ParentalControlSessionState) {
        this.state = state
    }
}