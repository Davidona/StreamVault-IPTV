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
    if (overlapping.size >= maxSimultaneousRecordings) return overlapping.firstOrNull()
    val sameProvider = overlapping.filter { it.providerId == candidateProviderId }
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
    providerMaxConnections: Int?
): List<RecordingRunEntity> {
    val byExpendability = overlapping.sortedWith(
        compareBy<RecordingRunEntity> { it.status == RecordingStatus.RECORDING }
            .thenBy { it.priority }
            .thenByDescending { it.createdAt }
    )
    // The provider's connections first: only its own runs free one.
    val sameProvider = byExpendability.filter { it.providerId == providerId }
    val replaced = sameProvider.take(
        providerMaxConnections?.let { (sameProvider.size - it + 1).coerceAtLeast(0) } ?: 0
    )
    val overTotal = (overlapping.size - replaced.size - maxSimultaneousRecordings + 1).coerceAtLeast(0)
    return replaced + byExpendability.filterNot { it in replaced }.take(overTotal)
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
