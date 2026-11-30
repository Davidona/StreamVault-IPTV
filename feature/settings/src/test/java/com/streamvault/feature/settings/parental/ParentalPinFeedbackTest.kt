package com.streamvault.feature.settings.parental

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ParentalPinFeedbackTest {
    @Test
    fun `no lockout reports zero minutes so the incorrect PIN message is used`() {
        assertThat(parentalPinLockoutMinutes(0L)).isEqualTo(0)
        assertThat(parentalPinLockoutMinutes(-5L)).isEqualTo(0)
    }

    @Test
    fun `lockout minutes round up so the user never retries too early`() {
        assertThat(parentalPinLockoutMinutes(1L)).isEqualTo(1)
        assertThat(parentalPinLockoutMinutes(60_000L)).isEqualTo(1)
        assertThat(parentalPinLockoutMinutes(60_001L)).isEqualTo(2)
        assertThat(parentalPinLockoutMinutes(15 * 60_000L)).isEqualTo(15)
    }

    @Test
    fun `a new PIN is only accepted after a matching second entry`() {
        val first = nextNewPinEntryStep(firstPin = null, enteredPin = "1234")
        assertThat(first).isEqualTo(NewPinEntryStep.NeedsConfirmation("1234"))

        assertThat(nextNewPinEntryStep(firstPin = "1234", enteredPin = "1235"))
            .isEqualTo(NewPinEntryStep.Mismatch)
        assertThat(nextNewPinEntryStep(firstPin = "1234", enteredPin = "1234"))
            .isEqualTo(NewPinEntryStep.Confirmed("1234"))
    }
}
