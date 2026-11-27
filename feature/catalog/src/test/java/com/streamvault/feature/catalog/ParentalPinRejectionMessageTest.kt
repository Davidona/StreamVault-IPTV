package com.streamvault.feature.catalog

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.usecase.ParentalPinRejection
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class ParentalPinRejectionMessageTest {
    private val context: Context = mock()

    @Test
    fun `missing pin explains there is nothing to enter`() {
        whenever(context.getString(eq(R.string.catalog_parental_pin_not_set))).thenReturn("No PIN set")

        val message = parentalPinRejectedMessage(context, ParentalPinRejection.NotSet, "Wrong PIN")

        assertThat(message).isEqualTo("No PIN set")
    }

    @Test
    fun `lockout reports the remaining minutes`() {
        whenever(context.getString(eq(R.string.catalog_parental_pin_locked_out), any<Any>())).thenAnswer { invocation ->
            "Try again in ${invocation.getArgument<Any>(1)} min"
        }

        val message = parentalPinRejectedMessage(context, ParentalPinRejection.LockedOut(7), "Wrong PIN")

        assertThat(message).isEqualTo("Try again in 7 min")
    }

    @Test
    fun `lockout passes the minutes as a number argument`() {
        whenever(context.getString(eq(R.string.catalog_parental_pin_locked_out), any<Any>())).thenReturn("x")

        parentalPinRejectedMessage(context, ParentalPinRejection.LockedOut(3), "Wrong PIN")

        verify(context).getString(R.string.catalog_parental_pin_locked_out, 3)
    }

    @Test
    fun `plain wrong pin uses the caller supplied text without touching resources`() {
        val message = parentalPinRejectedMessage(context, ParentalPinRejection.Incorrect, "Wrong PIN")

        assertThat(message).isEqualTo("Wrong PIN")
        verifyNoInteractions(context)
    }
}
