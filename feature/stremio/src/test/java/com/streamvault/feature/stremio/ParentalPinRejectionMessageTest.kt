package com.streamvault.feature.stremio

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.usecase.ParentalPinRejection
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class ParentalPinRejectionMessageTest {
    @Test
    fun `not set uses the dedicated message`() {
        val ctx: Context = mock()
        whenever(ctx.getString(R.string.stremio_parental_pin_not_set)).thenReturn("not-set")

        assertThat(parentalPinRejectedMessage(ctx, ParentalPinRejection.NotSet, "wrong"))
            .isEqualTo("not-set")
    }

    @Test
    fun `incorrect pin keeps the caller supplied message without touching resources`() {
        val ctx: Context = mock()

        assertThat(parentalPinRejectedMessage(ctx, ParentalPinRejection.Incorrect, "wrong"))
            .isEqualTo("wrong")
        verifyNoInteractions(ctx)
    }

    @Test
    fun `locked out formats remaining minutes`() {
        val ctx: Context = mock()
        whenever(ctx.getString(R.string.stremio_parental_pin_locked_out, 7)).thenReturn("locked 7")

        assertThat(parentalPinRejectedMessage(ctx, ParentalPinRejection.LockedOut(7), "wrong"))
            .isEqualTo("locked 7")
        verify(ctx).getString(R.string.stremio_parental_pin_locked_out, 7)
    }
}
