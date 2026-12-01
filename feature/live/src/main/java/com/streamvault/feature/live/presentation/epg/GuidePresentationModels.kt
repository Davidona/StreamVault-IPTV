package com.streamvault.feature.live.presentation.epg

import com.streamvault.domain.model.ProgramReminder
import com.streamvault.domain.model.ProgramReminderDeliveryState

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
