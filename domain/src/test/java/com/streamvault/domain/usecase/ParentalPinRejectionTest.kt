package com.streamvault.domain.usecase

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ParentalPinRejectionTest {
    @Test
    fun `missing pin wins over lockout`() {
        assertThat(parentalPinRejection(hasParentalPin = false, lockoutRemainingMs = 5L * 60_000L))
            .isEqualTo(ParentalPinRejection.NotSet)
    }

    @Test
    fun `lockout minutes round up at boundaries`() {
        assertThat(parentalPinRejection(true, 1L)).isEqualTo(ParentalPinRejection.LockedOut(1))
        assertThat(parentalPinRejection(true, 59_999L)).isEqualTo(ParentalPinRejection.LockedOut(1))
        assertThat(parentalPinRejection(true, 60_000L)).isEqualTo(ParentalPinRejection.LockedOut(1))
        assertThat(parentalPinRejection(true, 60_001L)).isEqualTo(ParentalPinRejection.LockedOut(2))
        assertThat(parentalPinRejection(true, 15L * 60_000L)).isEqualTo(ParentalPinRejection.LockedOut(15))
    }

    @Test
    fun `expired or negative lockout is a plain incorrect pin`() {
        assertThat(parentalPinRejection(true, 0L)).isEqualTo(ParentalPinRejection.Incorrect)
        assertThat(parentalPinRejection(true, -1L)).isEqualTo(ParentalPinRejection.Incorrect)
    }

    @Test
    fun `locked out exception carries remaining milliseconds`() {
        val error = ParentalPinLockedOutException(42_000L)

        assertThat(error.remainingMs).isEqualTo(42_000L)
        assertThat(error).isInstanceOf(IllegalStateException::class.java)
    }
}
