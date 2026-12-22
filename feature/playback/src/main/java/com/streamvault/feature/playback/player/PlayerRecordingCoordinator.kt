package com.streamvault.feature.playback.player

import com.streamvault.domain.util.runSuspendCatching
import com.streamvault.domain.manager.ConnectionCheck
import com.streamvault.domain.manager.ConnectionChange
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.manager.ScheduledRecordingConflict
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingRequest
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.model.Result
import com.streamvault.domain.usecase.ScheduleRecording
import com.streamvault.domain.usecase.ScheduleRecordingCommand
import com.streamvault.domain.usecase.ScheduleRecordingWindow
import com.streamvault.domain.usecase.ScheduleRecordingWindowCommand
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import javax.inject.Inject

/**
 * The recording the player shows and stops for a channel: the running one, else the next scheduled
 * one. A repeating recording has both at once, because the next run is created when one starts.
 */
internal fun selectChannelRecording(
    items: List<RecordingItem>,
    providerId: Long,
    channelId: Long
): RecordingItem? {
    val channelItems = items.filter { it.providerId == providerId && it.channelId == channelId }
    return channelItems.firstOrNull { it.status == RecordingStatus.RECORDING }
        ?: channelItems.filter { it.status == RecordingStatus.SCHEDULED }.minByOrNull { it.scheduledStartMs }
}

/** Owns recording observation and player-originated recording commands. */
class PlayerRecordingCoordinator @Inject constructor(
    private val recordingManager: RecordingManager,
    private val scheduleRecording: ScheduleRecording,
    private val scheduleRecordingWindow: ScheduleRecordingWindow
) {
    internal fun observeRecordingItems(): Flow<List<RecordingItem>> =
        recordingManager.observeRecordingItems()

    internal suspend fun startManualRecording(request: RecordingRequest): Result<RecordingItem> =
        recordingManager.startManualRecording(request)

    internal suspend fun scheduleRecording(command: ScheduleRecordingCommand): Result<RecordingItem> =
        scheduleRecording.invoke(command)

    internal suspend fun scheduleRecordingWindow(command: ScheduleRecordingWindowCommand): Result<RecordingItem> =
        scheduleRecordingWindow.invoke(command)

    /** Due scheduled recordings that need the viewer to choose between them and the playing channel. */
    internal val connectionConflicts: SharedFlow<ScheduledRecordingConflict>
        get() = recordingManager.connectionConflicts

    internal suspend fun checkConnections(
        change: ConnectionChange,
        currentPlayback: LivePlaybackIdentity?
    ): ConnectionCheck = recordingManager.checkConnections(change, currentPlayback)

    internal fun resolveScheduledConflict(recordingId: String, switchToRecording: Boolean): Boolean =
        recordingManager.resolveScheduledConflict(recordingId, switchToRecording)

    internal suspend fun stopRecording(recordingId: String): Result<Unit> =
        recordingManager.stopRecording(recordingId)

    /** Ends a scheduled recording; for a repeating one, the whole series. */
    internal suspend fun cancelRecording(recordingId: String): Result<Unit> =
        recordingManager.cancelRecording(recordingId)

    /** Leaves out one airing of a repeating recording. */
    internal suspend fun skipOccurrence(recordingId: String): Result<Unit> =
        recordingManager.skipOccurrence(recordingId)

    /** False when exact alarms are denied, so scheduled recordings are armed inexactly and may start late. */
    internal fun canScheduleExactAlarms(): Boolean = recordingManager.canScheduleExactAlarms()

    /** Android 15+ background allowance projection for a just scheduled or started recording. */
    internal suspend fun mayExceedBackgroundTimeAllowance(result: Result<RecordingItem>): Boolean {
        val item = (result as? Result.Success)?.data ?: return false
        return runSuspendCatching { recordingManager.mayExceedBackgroundTimeAllowance(item.id) }.getOrDefault(false)
    }
}
