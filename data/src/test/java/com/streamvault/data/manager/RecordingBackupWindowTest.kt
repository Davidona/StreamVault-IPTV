package com.streamvault.data.manager

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.RecordingScheduleEntity
import com.streamvault.domain.manager.ScheduledRecordingBackup
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingRecurrence
import com.streamvault.domain.model.RecordingRequest
import com.streamvault.domain.model.RecordingStatus
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Test

class RecordingBackupWindowTest {

    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour

    // 20:00-21:00 programme, padded 2 minutes before and 5 after.
    private val firstStart = ZonedDateTime.of(2026, 6, 1, 20, 0, 0, 0, ZoneId.systemDefault())
    private val firstStartMs = firstStart.toInstant().toEpochMilli()
    private val weekLaterMs = firstStart.plusDays(7).toInstant().toEpochMilli()

    private val provider = LegacyProvider(
        id = 7L,
        name = "Provider",
        type = ProviderType.M3U,
        serverUrl = "https://example.com",
        username = "user",
        stalkerMacAddress = ""
    )

    private val schedule = RecordingScheduleEntity(
        id = 21L,
        providerId = 7L,
        channelId = 100L,
        channelName = "One",
        streamUrl = "https://example.com/live.ts",
        programTitle = "News",
        requestedStartMs = firstStartMs,
        requestedEndMs = firstStartMs + hour,
        recurrence = RecordingRecurrence.DAILY
    )

    private fun run(startMs: Long, endMs: Long, recurrence: RecordingRecurrence) = RecordingItem(
        id = "run",
        scheduleId = 21L,
        providerId = 7L,
        channelId = 100L,
        channelName = "One",
        streamUrl = "https://example.com/live.ts",
        scheduledStartMs = startMs,
        scheduledEndMs = endMs,
        programTitle = "News",
        recurrence = recurrence,
        status = RecordingStatus.SCHEDULED
    )

    private fun assertWindow(request: RecordingRequest, startMs: Long, endMs: Long, beforeMs: Long, afterMs: Long) {
        assertThat(request.scheduledStartMs).isEqualTo(startMs)
        assertThat(request.scheduledEndMs).isEqualTo(endMs)
        assertThat(request.paddingBeforeMs).isEqualTo(beforeMs)
        assertThat(request.paddingAfterMs).isEqualTo(afterMs)
    }

    @Test
    fun `later run of a series is exported with its own window and padding`() {
        val item = run(weekLaterMs - 2 * minute, weekLaterMs + hour + 5 * minute, RecordingRecurrence.DAILY)

        val request = item.toScheduledRecordingBackup(provider, schedule, nowMs = weekLaterMs - day)
            .toRecordingRequest(providerId = 7L)

        assertWindow(request, weekLaterMs, weekLaterMs + hour, 2 * minute, 5 * minute)
    }

    @Test
    fun `retried run is exported with its own window`() {
        val retryStart = weekLaterMs + 3 * hour
        val item = run(retryStart, retryStart + hour + 7 * minute, RecordingRecurrence.NONE)

        val request = item.toScheduledRecordingBackup(provider, schedule, nowMs = retryStart - minute)
            .toRecordingRequest(providerId = 7L)

        assertWindow(request, retryStart, retryStart + hour + 7 * minute, 0L, 0L)
    }

    private fun badBackup(runStartMs: Long, runEndMs: Long) = ScheduledRecordingBackup(
        providerServerUrl = provider.serverUrl,
        providerUsername = provider.username,
        channelId = 100L,
        channelName = "One",
        streamUrl = "https://example.com/live.ts",
        scheduledStartMs = runStartMs,
        scheduledEndMs = runEndMs,
        requestedStartMs = firstStartMs,
        requestedEndMs = firstStartMs + hour,
        paddingBeforeMs = 0L,
        paddingAfterMs = runEndMs - (firstStartMs + hour),
        programTitle = "News",
        recurrence = RecordingRecurrence.DAILY,
        recurringRuleId = "rule"
    )

    @Test
    fun `backup written with padding measured from the first episode is repaired`() {
        val backup = badBackup(weekLaterMs - 2 * minute, weekLaterMs + hour + 5 * minute)

        val request = backup.toRecordingRequest(providerId = 7L, nowMs = weekLaterMs - day)

        assertWindow(request, weekLaterMs, weekLaterMs + hour, 2 * minute, 5 * minute)
    }

    @Test
    fun `run that already lasts days is cut back to the next airing`() {
        val backup = badBackup(firstStartMs, weekLaterMs + hour)

        val request = backup.toRecordingRequest(providerId = 7L, nowMs = firstStartMs + 2 * day + 3 * hour)

        val nextAiringMs = firstStart.plusDays(3).toInstant().toEpochMilli()
        assertWindow(request, nextAiringMs, nextAiringMs + hour, 0L, 0L)
    }
}
