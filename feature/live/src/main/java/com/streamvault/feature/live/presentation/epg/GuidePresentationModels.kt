package com.streamvault.feature.live.presentation.epg

import androidx.annotation.StringRes
import com.streamvault.domain.model.ProgramReminder
import com.streamvault.domain.model.ProgramReminderDeliveryState
import com.streamvault.domain.model.ProgramReminderFailureReasonCodes
import com.streamvault.feature.live.R

enum class GuideChannelMode {
    ALL,
    ANCHORED,
    ARCHIVE_READY
}

enum class GuideDensity {
    COMPACT,
    COMFORTABLE,
    CINEMATIC
}

/** A reminder whose notification was blocked or failed. [reason] is null when the system gave none. */
data class ProgramReminderDeliveryIssue(
    val programTitle: String,
    val reason: String?
)

/** The wording of a stored delivery failure reason; unknown ones get the general text. */
@StringRes
internal fun programReminderReasonRes(reason: String?): Int = when (reason) {
    ProgramReminderFailureReasonCodes.NOTIFICATIONS_DISABLED -> R.string.epg_reminder_reason_notifications_off
    ProgramReminderFailureReasonCodes.CHANNEL_DISABLED -> R.string.epg_reminder_reason_category_off
    else -> R.string.epg_reminder_reason_default
}

fun programReminderDeliveryIssue(reminders: List<ProgramReminder>): ProgramReminderDeliveryIssue? {
    val issue = reminders.firstOrNull {
        it.deliveryState == ProgramReminderDeliveryState.BLOCKED ||
            it.deliveryState == ProgramReminderDeliveryState.FAILED
    } ?: return null
    return ProgramReminderDeliveryIssue(
        programTitle = issue.programTitle,
        reason = issue.deliveryFailureReason?.takeIf { it.isNotBlank() }
    )
}
