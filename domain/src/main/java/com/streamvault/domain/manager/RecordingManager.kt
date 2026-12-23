package com.streamvault.domain.manager

import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingRequest
import com.streamvault.domain.model.RecordingReconciliationResult
import com.streamvault.domain.model.RecordingReconciliationSummary
import com.streamvault.domain.model.RecordingStorageConfig
import com.streamvault.domain.model.RecordingSmbStorageConfig
import com.streamvault.domain.model.RecordingStorageState
import com.streamvault.domain.model.Result
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map

/** Shared by managers that never raise scheduled connection conflicts. */
private val NoScheduledConflicts: SharedFlow<ScheduledRecordingConflict> =
    MutableSharedFlow<ScheduledRecordingConflict>().asSharedFlow()

/**
 * A scheduled recording is due while another channel of the same provider is being played and
 * that playback is what would exceed the provider's connection limit. The manager holds the
 * recording for [timeoutMs] waiting for [RecordingManager.resolveScheduledConflict].
 */
data class ScheduledRecordingConflict(
    val recordingId: String,
    val providerId: Long,
    val recordingChannelId: Long,
    val recordingChannelName: String,
    /** The channel being played, which the recording would displace. */
    val playingChannelId: Long,
    val limit: Int,
    val timeoutMs: Long = SCHEDULED_CONFLICT_DECISION_TIMEOUT_MS
)

const val SCHEDULED_CONFLICT_DECISION_TIMEOUT_MS = 20_000L

interface RecordingManager {
    fun observeRecordingItems(): Flow<List<RecordingItem>>
    fun observeStorageState(): Flow<RecordingStorageState>
    fun observeActiveRecordingCount(): Flow<Int> = observeRecordingItems().map { items ->
        items.count { it.status == com.streamvault.domain.model.RecordingStatus.RECORDING }
    }

    suspend fun startManualRecording(request: RecordingRequest): Result<RecordingItem>
    suspend fun scheduleRecording(request: RecordingRequest): Result<RecordingItem>
    suspend fun stopRecording(recordingId: String): Result<Unit>
    /** Stops a recording because Android exhausted the foreground-service time allowance. */
    suspend fun stopRecordingForForegroundServiceTimeout(recordingId: String): Result<Unit> =
        stopRecording(recordingId)
    /**
     * Fails a SCHEDULED run whose capture service could not enter the foreground (for example the
     * Android dataSync time allowance is used up), notifies the user and arms the next recurring
     * occurrence. A run that is not SCHEDULED is left alone.
     */
    suspend fun failScheduledRecordingForegroundUnavailable(recordingId: String): Result<Unit> =
        Result.error("Foreground failure handling is not supported by this recording manager.")

    /**
     * Fails a SCHEDULED run whose start alarm fired without exact-alarm access and whose foreground
     * service Android refused to start from the background. The run is failed once with a
     * notification instead of being re-armed; a run that is not SCHEDULED is left alone.
     */
    suspend fun failScheduledRecordingBackgroundStartRefused(recordingId: String): Result<Unit> =
        Result.error("Background start failure handling is not supported by this recording manager.")
    /**
     * Fails the runs that are still waiting for their start when Android's time limit stops the
     * capture service, notifies the user and arms their next recurring occurrences.
     */
    suspend fun failPendingStartsForForegroundServiceTimeout(): Result<Unit> = Result.success(Unit)
    suspend fun cancelRecording(recordingId: String): Result<Unit>

    /**
     * False when Android denies exact alarms (the default on Android 14+). Recordings are then armed
     * with inexact alarms and may start a few minutes late until the user allows exact alarms.
     */
    fun canScheduleExactAlarms(): Boolean = true

    /**
     * Ends everything that still needs [providerId] before it is deleted: running captures stop and
     * keep what they recorded, scheduled and repeating recordings are removed with their alarms.
     */
    suspend fun releaseProviderRecordings(providerId: Long) {}
    suspend fun deleteRecording(recordingId: String): Result<Unit>
    /** Forgets a finished recording and leaves its file: the way out when the file can no longer be reached. */
    suspend fun removeRecordingFromList(recordingId: String): Result<Unit> =
        Result.error("Removing from the list is not supported by this recording manager.")
    suspend fun retryRecording(recordingId: String): Result<Unit> = Result.error("Retry is not supported by this recording manager.")
    suspend fun setScheduleEnabled(recordingId: String, enabled: Boolean): Result<Unit> =
        Result.error("Schedule enablement is not supported by this recording manager.")
    suspend fun updateStorageConfig(config: RecordingStorageConfig): Result<RecordingStorageState> =
        Result.error("Storage configuration is not supported by this recording manager.")
    suspend fun updateSmbStorageConfig(config: RecordingSmbStorageConfig): Result<RecordingStorageState> =
        Result.error("SMB recording storage is not supported by this recording manager.")
    suspend fun reconcileRecordingState(): RecordingReconciliationResult =
        RecordingReconciliationResult.Complete(RecordingReconciliationSummary())
    suspend fun promoteScheduledRecording(recordingId: String): Result<Unit> =
        Result.error("Scheduled promotion is not supported by this recording manager.")
    suspend fun skipOccurrence(recordingId: String): Result<Unit> =
        Result.error("Skip occurrence is not supported by this recording manager.")
    suspend fun forceScheduleRecording(request: RecordingRequest): Result<RecordingItem> =
        Result.error("Force scheduling is not supported by this recording manager.")
    suspend fun getConflictingRecordings(startMs: Long, endMs: Long, providerId: Long): List<RecordingItem> =
        emptyList()

    /**
     * True when, on Android 15+, the recording [recordingId] is projected to run past the app's
     * background foreground-service allowance (6 h per 24 h, reset when the app is opened), so
     * Android may stop it early. Used to warn right after scheduling or starting a recording.
     */
    suspend fun mayExceedBackgroundTimeAllowance(recordingId: String): Boolean = false

    /** Running recordings (status RECORDING) of [providerId], with their channel, for connection accounting. */
    suspend fun getActiveRecordingConnections(providerId: Long): List<ActiveRecordingConnection> = emptyList()

    /** The provider's simultaneous connection limit, or null when it never reported one (treated as unlimited). */
    suspend fun getProviderConnectionLimit(providerId: Long): Int? = null

    /**
     * Answers whether [change] fits the provider's connection limit given the running recordings and
     * [currentPlayback] (the foreground live channel, if any). See [connectionsInUseAfter].
     */
    suspend fun checkConnections(change: ConnectionChange, currentPlayback: LivePlaybackIdentity?): ConnectionCheck {
        val providerId = when (change) {
            is ConnectionChange.PlayChannel -> change.providerId
            is ConnectionChange.StartRecording -> change.providerId
        }
        return connectionsInUseAfter(
            change = change,
            activeRecordings = getActiveRecordingConnections(providerId),
            currentPlayback = currentPlayback,
            providerMaxConnections = getProviderConnectionLimit(providerId)
        )
    }

    /**
     * Emits when a scheduled recording is due and current playback of another channel blocks it.
     * Only a live player screen should collect this; with no collector the recording just starts.
     */
    val connectionConflicts: SharedFlow<ScheduledRecordingConflict> get() = NoScheduledConflicts

    /**
     * Answers a [ScheduledRecordingConflict]: [switchToRecording] true lets the recording start (the
     * player has moved to its channel); false skips the run. Unanswered conflicts resolve to true.
     * Returns false when no conflict is waiting for [recordingId].
     */
    fun resolveScheduledConflict(recordingId: String, switchToRecording: Boolean): Boolean = false
}
