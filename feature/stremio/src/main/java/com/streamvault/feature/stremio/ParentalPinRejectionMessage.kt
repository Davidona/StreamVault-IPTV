package com.streamvault.feature.stremio

import android.content.Context
import com.streamvault.domain.usecase.ParentalPinRejection

/** Localized message for a rejected parental PIN; [incorrectPinMessage] covers a plain wrong PIN. */
internal fun parentalPinRejectedMessage(
    context: Context,
    rejection: ParentalPinRejection,
    incorrectPinMessage: String
): String = when (rejection) {
    ParentalPinRejection.NotSet -> context.getString(R.string.stremio_parental_pin_not_set)
    is ParentalPinRejection.LockedOut ->
        context.getString(R.string.stremio_parental_pin_locked_out, rejection.remainingMinutes)
    ParentalPinRejection.Incorrect -> incorrectPinMessage
}
