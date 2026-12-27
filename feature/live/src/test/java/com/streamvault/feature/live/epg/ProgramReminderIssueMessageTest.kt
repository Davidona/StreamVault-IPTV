package com.streamvault.feature.live.epg

import com.streamvault.feature.live.presentation.epg.ProgramReminderDeliveryIssue
import com.streamvault.feature.live.presentation.epg.programReminderDeliveryIssue
import com.streamvault.feature.live.presentation.epg.programReminderReasonRes

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ProgramReminder
import com.streamvault.domain.model.ProgramReminderDeliveryState
import com.streamvault.domain.model.ProgramReminderFailureReasonCodes
import com.streamvault.feature.live.R
import org.junit.Test

class ProgramReminderIssueMessageTest {

    @Test
    fun `blocked persisted reminder is surfaced with its reason`() {
        val reminder = ProgramReminder(
            id = 42L,
            providerId = 7L,
            channelId = "bbc1",
            channelName = "BBC One",
            programTitle = "World News",
            programStartTime = 10_000L,
            remindAt = 5_000L,
            deliveryState = ProgramReminderDeliveryState.BLOCKED,
            deliveryFailureReason = "Program reminders channel is disabled"
        )

        assertThat(programReminderDeliveryIssue(listOf(reminder)))
            .isEqualTo(
                ProgramReminderDeliveryIssue(
                    programTitle = "World News",
                    reason = "Program reminders channel is disabled"
                )
            )
    }

    @Test
    fun `failed reminder without a reason leaves the reason null for the UI to localize`() {
        val reminder = ProgramReminder(
            id = 43L,
            providerId = 7L,
            channelId = "bbc1",
            channelName = "BBC One",
            programTitle = "World News",
            programStartTime = 10_000L,
            remindAt = 5_000L,
            deliveryState = ProgramReminderDeliveryState.FAILED,
            deliveryFailureReason = "  "
        )

        assertThat(programReminderDeliveryIssue(listOf(reminder)))
            .isEqualTo(ProgramReminderDeliveryIssue(programTitle = "World News", reason = null))
    }

    @Test
    fun `stored reasons are worded from resources and unknown ones get the general text`() {
        assertThat(programReminderReasonRes(ProgramReminderFailureReasonCodes.NOTIFICATIONS_DISABLED))
            .isEqualTo(R.string.epg_reminder_reason_notifications_off)
        assertThat(programReminderReasonRes(ProgramReminderFailureReasonCodes.CHANNEL_DISABLED))
            .isEqualTo(R.string.epg_reminder_reason_category_off)
        assertThat(programReminderReasonRes("Unable to show program reminder."))
            .isEqualTo(R.string.epg_reminder_reason_default)
        assertThat(programReminderReasonRes(null)).isEqualTo(R.string.epg_reminder_reason_default)
    }

    @Test
    fun `delivered reminders do not surface an issue`() {
        val reminder = ProgramReminder(
            id = 42L,
            providerId = 7L,
            channelId = "bbc1",
            channelName = "BBC One",
            programTitle = "World News",
            programStartTime = 10_000L,
            remindAt = 5_000L,
            deliveryState = ProgramReminderDeliveryState.DELIVERED,
            notifiedAt = 5_000L
        )

        assertThat(programReminderDeliveryIssue(listOf(reminder))).isNull()
    }
}
