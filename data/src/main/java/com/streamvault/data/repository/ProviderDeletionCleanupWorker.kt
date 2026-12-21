package com.streamvault.data.repository

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.streamvault.data.local.dao.ProviderDeletionCleanupDao
import com.streamvault.data.local.entity.ProviderDeletionCleanupEntity
import com.streamvault.data.manager.recording.RecordingAlarmScheduler
import com.streamvault.data.manager.reminder.ProgramReminderAlarmScheduler
import com.streamvault.data.sync.ProviderSyncLifecycle
import com.streamvault.domain.repository.PlaybackHistoryRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import dagger.hilt.android.qualifiers.ApplicationContext

class ProviderDeletionCleanupWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    @EntryPoint @InstallIn(SingletonComponent::class)
    interface Entry {
        fun providerDeletionCleanupDao(): ProviderDeletionCleanupDao
        fun recordingAlarmScheduler(): RecordingAlarmScheduler
        fun programReminderAlarmScheduler(): ProgramReminderAlarmScheduler
        fun syncLifecycle(): ProviderSyncLifecycle
        fun playbackHistoryRepository(): PlaybackHistoryRepository
    }

    override suspend fun doWork(): Result {
        val entry = EntryPointAccessors.fromApplication(applicationContext, Entry::class.java)
        return when (
            drainProviderDeletionCleanup(
                dao = entry.providerDeletionCleanupDao(),
                cancelRecordingAlarm = entry.recordingAlarmScheduler()::cancel,
                cancelReminderAlarm = entry.programReminderAlarmScheduler()::cancel,
                cleanupSyncRuntime = entry.syncLifecycle()::onProviderDeleted,
                cleanupLiveUsage = { providerId ->
                    when (val result = entry.playbackHistoryRepository().clearHistoryForProvider(providerId)) {
                        is com.streamvault.domain.model.Result.Success -> Unit
                        is com.streamvault.domain.model.Result.Error -> throw result.exception ?: IllegalStateException(result.message)
                        com.streamvault.domain.model.Result.Loading -> throw IllegalStateException()
                    }
                }
            )
        ) {
            ProviderDeletionDrainOutcome.COMPLETE -> Result.success()
            ProviderDeletionDrainOutcome.RETRY -> Result.retry()
        }
    }

    companion object {
        const val RECORDING_ALARM = "RECORDING_ALARM"
        const val REMINDER_ALARM = "REMINDER_ALARM"
        const val SYNC_RUNTIME = "SYNC_RUNTIME"
        const val LIVE_USAGE = "LIVE_USAGE"
        private const val WORK_NAME = "ProviderDeletionCleanup"
        fun enqueue(context: Context) = WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME,
            PROVIDER_DELETION_EXISTING_WORK_POLICY,
            OneTimeWorkRequestBuilder<ProviderDeletionCleanupWorker>().build()
        )
    }
}

class ProviderDeletionCleanupEnqueuer @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    fun enqueue() {
        ProviderDeletionCleanupWorker.enqueue(context)
    }
}

internal enum class ProviderDeletionDrainOutcome {
    COMPLETE,
    RETRY
}

internal suspend fun drainProviderDeletionCleanup(
    dao: ProviderDeletionCleanupDao,
    cancelRecordingAlarm: (String) -> Unit,
    cancelReminderAlarm: (Long) -> Unit,
    cleanupSyncRuntime: suspend (Long) -> Unit,
    cleanupLiveUsage: suspend (Long) -> Unit = { throw IllegalStateException() }
): ProviderDeletionDrainOutcome {
    var lastId = 0L
    var retryableRemaining = false
    while (true) {
        val items = try {
            dao.getBatchAfter(lastId, CLEANUP_BATCH_SIZE)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return ProviderDeletionDrainOutcome.RETRY
        }
        if (items.isEmpty()) {
            return if (retryableRemaining) ProviderDeletionDrainOutcome.RETRY else ProviderDeletionDrainOutcome.COMPLETE
        }

        items.forEach { item ->
            lastId = maxOf(lastId, item.id)
            try {
                when (item.action) {
                    ProviderDeletionCleanupWorker.RECORDING_ALARM -> cancelRecordingAlarm(item.targetId)
                    ProviderDeletionCleanupWorker.REMINDER_ALARM -> cancelReminderAlarm(item.targetId.toLong())
                    ProviderDeletionCleanupWorker.SYNC_RUNTIME -> cleanupSyncRuntime(item.providerId)
                    ProviderDeletionCleanupWorker.LIVE_USAGE -> cleanupLiveUsage(item.providerId)
                    else -> {
                        // An unknown action can never succeed; drop it rather than block the queue.
                        cleanupLogger.warning("Dropping provider cleanup row ${item.id} with unknown action '${item.action}'")
                        dao.delete(item.id)
                        return@forEach
                    }
                }
                dao.delete(item.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (item.attemptCount + 1 >= MAX_CLEANUP_ATTEMPTS) {
                    if (!giveUp(dao, item, error)) retryableRemaining = true
                } else {
                    retryableRemaining = true
                    try {
                        dao.recordFailure(item.id, error.message ?: error.javaClass.simpleName)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        // The tombstone remains durable. Returning retry is more important than
                        // successfully recording diagnostics for this attempt.
                    }
                }
            }
        }
    }
}

/** After [MAX_CLEANUP_ATTEMPTS] failures the row is dropped (logged) so it cannot block the queue forever. */
private suspend fun giveUp(dao: ProviderDeletionCleanupDao, item: ProviderDeletionCleanupEntity, error: Throwable): Boolean {
    cleanupLogger.warning(
        "Giving up provider cleanup row ${item.id} (${item.action}) after $MAX_CLEANUP_ATTEMPTS attempts: " +
            (error.message ?: error.javaClass.simpleName)
    )
    return try {
        dao.delete(item.id)
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        false
    }
}

private val cleanupLogger = java.util.logging.Logger.getLogger("ProviderDeletionCleanup")
internal const val MAX_CLEANUP_ATTEMPTS = 5
private const val CLEANUP_BATCH_SIZE = 100
internal val PROVIDER_DELETION_EXISTING_WORK_POLICY = ExistingWorkPolicy.APPEND_OR_REPLACE
