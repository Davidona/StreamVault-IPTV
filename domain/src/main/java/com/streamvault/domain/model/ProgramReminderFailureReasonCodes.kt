package com.streamvault.domain.model

/**
 * Stored reasons of an undelivered reminder that screens word themselves. The values are the texts
 * that reminders saved by earlier versions already hold.
 */
object ProgramReminderFailureReasonCodes {
    const val NOTIFICATIONS_DISABLED = "Notifications are disabled for program reminders."
    const val CHANNEL_DISABLED = "The Program reminders notification channel is disabled."
}
