package com.streamvault.data.manager

import com.streamvault.domain.model.RecordingRecurrence
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToLong

/** The most padding the settings allow on either side of a programme. */
internal const val MAX_RECORDING_PADDING_MS = 30L * 60_000L
private const val DAY_MS = 24L * 60L * 60_000L

internal data class RecordingBackupWindow(
    val requestedStartMs: Long,
    val requestedEndMs: Long,
    val paddingBeforeMs: Long,
    val paddingAfterMs: Long
)

/**
 * The programme window and padding of one run. The requested times come from the schedule row,
 * which keeps the first episode of a series and the original airing of a retried recording, so
 * they are first moved to the run's own airing. Also used to repair backup files whose padding
 * was measured from the first episode.
 */
internal fun recordingBackupWindow(
    requestedStartMs: Long,
    requestedEndMs: Long,
    runStartMs: Long,
    runEndMs: Long,
    recurrence: RecordingRecurrence,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault()
): RecordingBackupWindow {
    val periodDays = when (recurrence) {
        RecordingRecurrence.NONE -> 0L
        RecordingRecurrence.DAILY -> 1L
        RecordingRecurrence.WEEKLY -> 7L
    }
    val requestedLengthMs = requestedEndMs - requestedStartMs
    // Same wall-clock arithmetic as the next run of a series, so daylight saving does not count.
    fun airingStartMs(periods: Long): Long = Instant.ofEpochMilli(requestedStartMs)
        .atZone(zoneId)
        .plusDays(periods * periodDays)
        .toInstant()
        .toEpochMilli()

    var periods = if (periodDays == 0L) {
        0L
    } else {
        ((runStartMs - requestedStartMs).toDouble() / (periodDays * DAY_MS)).roundToLong()
    }
    val startMs = airingStartMs(periods)
    val beforeMs = startMs - runStartMs
    val afterMs = runEndMs - (startMs + requestedLengthMs)
    if (beforeMs in 0L..MAX_RECORDING_PADDING_MS && afterMs in 0L..MAX_RECORDING_PADDING_MS) {
        return RecordingBackupWindow(startMs, startMs + requestedLengthMs, beforeMs, afterMs)
    }
    // A retry or a resumed part: its own window is all that is known about it.
    if (runEndMs - runStartMs <= requestedLengthMs + 2 * MAX_RECORDING_PADDING_MS) {
        return RecordingBackupWindow(runStartMs, runEndMs, 0L, 0L)
    }
    // The run lasts far longer than its programme (restored from a bad backup). Go back to the
    // programme's own length, for a series at the first airing that has not ended.
    if (periodDays != 0L) {
        while (airingStartMs(periods) + requestedLengthMs <= nowMs) periods++
    }
    val airingMs = airingStartMs(periods)
    return RecordingBackupWindow(airingMs, airingMs + requestedLengthMs, 0L, 0L)
}
