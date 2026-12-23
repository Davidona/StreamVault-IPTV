package com.streamvault.data.manager

import com.streamvault.data.local.entity.RecordingRunEntity
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingStatus

internal fun Iterable<RecordingItem>.findRecordingConflict(
    candidateStartMs: Long,
    candidateEndMs: Long,
    statuses: Set<RecordingStatus>
): RecordingItem? {
    return firstOrNull { item ->
        item.status in statuses &&
            item.scheduledStartMs < candidateEndMs &&
            item.scheduledEndMs > candidateStartMs
    }
}

internal fun Iterable<RecordingRunEntity>.findRecordingRunConflict(
    candidateStartMs: Long,
    candidateEndMs: Long,
    statuses: Set<RecordingStatus>,
    ignoredRunId: String? = null
): RecordingRunEntity? {
    return firstOrNull { item ->
        item.id != ignoredRunId &&
            item.scheduleEnabled &&
            item.status in statuses &&
            item.scheduledStartMs < candidateEndMs &&
            item.scheduledEndMs > candidateStartMs
    }
}

/** The programme or capture time of a run, padding included. */
private val SCHEDULED_WINDOW: (RecordingRunEntity) -> Pair<Long, Long> =
    { it.scheduledStartMs to it.scheduledEndMs }

/**
 * The runs that record together at the busiest moment between [startMs] and [endMs]. Runs that
 * only follow each other never count together.
 */
internal fun busiestMoment(
    runs: List<RecordingRunEntity>,
    startMs: Long,
    endMs: Long,
    window: (RecordingRunEntity) -> Pair<Long, Long> = SCHEDULED_WINDOW
): List<RecordingRunEntity> {
    val windows = runs.map { it to window(it) }
        .filter { (_, times) -> times.first < endMs && times.second > startMs }
    // The count only rises where a run starts, so those moments are enough.
    return windows.map { (_, times) -> maxOf(times.first, startMs) }
        .map { moment ->
            windows.filter { (_, times) -> times.first <= moment && moment < times.second }
                .map { it.first }
        }
        .maxByOrNull { it.size }
        .orEmpty()
}

/**
 * Applies the same capacity policy as scheduling: a candidate conflicts only when the overlapping
 * active runs already use every simultaneous-recording slot, or every connection of its provider.
 * Returns one of the runs that fills the exhausted capacity, or null when the candidate fits.
 */
internal fun Iterable<RecordingRunEntity>.findRecordingRunCapacityConflict(
    candidateStartMs: Long,
    candidateEndMs: Long,
    candidateProviderId: Long,
    maxSimultaneousRecordings: Int,
    providerMaxConnections: Int?,
    statuses: Set<RecordingStatus>,
    ignoredRunId: String? = null
): RecordingRunEntity? {
    val overlapping = filter { item ->
        item.id != ignoredRunId &&
            item.scheduleEnabled &&
            item.status in statuses &&
            item.scheduledStartMs < candidateEndMs &&
            item.scheduledEndMs > candidateStartMs
    }
    val together = busiestMoment(overlapping, candidateStartMs, candidateEndMs)
    if (together.size >= maxSimultaneousRecordings) return together.firstOrNull()
    val sameProvider = busiestMoment(
        overlapping.filter { it.providerId == candidateProviderId },
        candidateStartMs,
        candidateEndMs
    )
    if (providerMaxConnections != null && sameProvider.size >= providerMaxConnections) return sameProvider.firstOrNull()
    return null
}

/**
 * The fewest of the [overlapping] runs whose removal leaves room for one more recording of
 * [providerId]. Waiting runs are given up before running ones, then lower priority, then the newest.
 */
internal fun recordingsToReplace(
    overlapping: List<RecordingRunEntity>,
    providerId: Long,
    maxSimultaneousRecordings: Int,
    providerMaxConnections: Int?,
    startMs: Long = Long.MIN_VALUE,
    endMs: Long = Long.MAX_VALUE,
    window: (RecordingRunEntity) -> Pair<Long, Long> = SCHEDULED_WINDOW
): List<RecordingRunEntity> {
    val byExpendability = overlapping.sortedWith(
        compareBy<RecordingRunEntity> { it.status == RecordingStatus.RECORDING }
            .thenBy { it.priority }
            .thenByDescending { it.createdAt }
    )
    val replaced = mutableListOf<RecordingRunEntity>()
    // Gives up one run at a time, from the busiest moment, until [limit] leaves room for one more.
    fun makeRoom(limit: Int, counts: (RecordingRunEntity) -> Boolean) {
        while (true) {
            val together = busiestMoment(
                byExpendability.filter { it !in replaced && counts(it) },
                startMs,
                endMs,
                window
            )
            if (together.isEmpty() || together.size < limit) return
            replaced += byExpendability.first { it in together }
        }
    }
    // The provider's connections first: only its own runs free one.
    providerMaxConnections?.let { limit -> makeRoom(limit) { it.providerId == providerId } }
    makeRoom(maxSimultaneousRecordings) { true }
    return replaced
}

internal fun RecordingRunEntity.toConflictFailure(
    conflictStartMs: Long,
    conflictEndMs: Long,
    reason: String,
    nowMs: Long = System.currentTimeMillis()
): RecordingRunEntity {
    return copy(
        id = java.util.UUID.randomUUID().toString(),
        status = RecordingStatus.FAILED,
        scheduledStartMs = conflictStartMs,
        scheduledEndMs = conflictEndMs,
        sourceType = com.streamvault.domain.model.RecordingSourceType.UNKNOWN,
        resolvedUrl = null,
        headersJson = "{}",
        userAgent = null,
        expirationTime = null,
        providerLabel = null,
        outputUri = null,
        outputDisplayPath = null,
        bytesWritten = 0L,
        averageThroughputBytesPerSecond = 0L,
        retryCount = 0,
        lastProgressAtMs = null,
        failureCategory = RecordingFailureCategory.SCHEDULE_CONFLICT,
        failureReason = reason,
        terminalAtMs = nowMs,
        startedAtMs = null,
        endedAtMs = nowMs,
        scheduleEnabled = false,
        alarmStartAtMs = null,
        alarmStopAtMs = null,
        createdAt = nowMs,
        updatedAt = nowMs
    )
}
