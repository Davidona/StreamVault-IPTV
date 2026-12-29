package com.streamvault.data.sync.progress

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.streamvault.domain.manager.DriveSyncError
import com.streamvault.domain.model.Result as SyncResult
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException

/**
 * Runs one watch progress upload or download in the background. Only a network failure is retried (bounded by
 * WorkManager backoff and [MAX_RETRIES]); a signed-out or revoked account ends quietly so no retry loop forms.
 */
class WatchProgressSyncWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Entry {
        fun driveWatchProgressSync(): DriveWatchProgressSync
    }

    private var injected: DriveWatchProgressSync? = null

    internal constructor(
        context: Context,
        parameters: WorkerParameters,
        sync: DriveWatchProgressSync,
    ) : this(context, parameters) {
        injected = sync
    }

    private fun sync(): DriveWatchProgressSync = injected
        ?: EntryPointAccessors.fromApplication(applicationContext, Entry::class.java)
            .driveWatchProgressSync().also { injected = it }

    override suspend fun doWork(): Result {
        val mode = inputData.getString(KEY_MODE)
        val outcome = try {
            when (mode) {
                MODE_PULL -> sync().pull()
                MODE_CLOCK_CHANGED -> SyncResult.success(sync().onDeviceClockChanged())
                else -> sync().push()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return Result.success()
        }
        val code = (outcome as? SyncResult.Error)?.message
        return if (shouldRetry(code) && runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
    }

    companion object {
        internal const val KEY_MODE = "mode"
        internal const val MODE_PUSH = "push"
        internal const val MODE_PULL = "pull"
        internal const val MODE_CLOCK_CHANGED = "clock-changed"
        internal const val CLOCK_WORK_NAME = "watch-progress-clock"
        internal const val PUSH_WORK_NAME = "watch-progress-push"
        internal const val PULL_WORK_NAME = "watch-progress-pull"
        internal const val PERIODIC_WORK_NAME = "watch-progress-pull-periodic"
        internal const val PUSH_DELAY_MINUTES = 3L
        internal const val PERIODIC_HOURS = 6L
        internal const val MAX_RETRIES = 5

        /** Only a network failure is worth another attempt; auth problems need the user, not a retry. */
        internal fun shouldRetry(errorCode: String?): Boolean = errorCode == DriveSyncError.NETWORK

        private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        private fun input(mode: String): Data = Data.Builder().putString(KEY_MODE, mode).build()

        /** Local only, so it needs no network. */
        fun requestClockReset(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                CLOCK_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<WatchProgressSyncWorker>()
                    .setInputData(input(MODE_CLOCK_CHANGED))
                    .build(),
            )
        }

        fun requestPush(context: Context, immediate: Boolean) {
            val builder = OneTimeWorkRequestBuilder<WatchProgressSyncWorker>()
                .setConstraints(constraints())
                .setInputData(input(MODE_PUSH))
            if (!immediate) builder.setInitialDelay(PUSH_DELAY_MINUTES, TimeUnit.MINUTES)
            WorkManager.getInstance(context).enqueueUniqueWork(
                PUSH_WORK_NAME,
                if (immediate) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                builder.build(),
            )
        }

        fun requestPull(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                PULL_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<WatchProgressSyncWorker>()
                    .setConstraints(constraints())
                    .setInputData(input(MODE_PULL))
                    .build(),
            )
        }

        fun cancelPeriodic(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
        }

        /** Background catch-up so the Watch Next row is fresh even if the app is not opened. */
        fun enqueuePeriodic(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<WatchProgressSyncWorker>(PERIODIC_HOURS, TimeUnit.HOURS)
                    .setConstraints(constraints())
                    .setInputData(input(MODE_PULL))
                    .build(),
            )
        }
    }
}

/** [WatchProgressSyncScheduler] on WorkManager; pull requests are throttled to one per minute in memory. */
class WorkManagerWatchProgressScheduler internal constructor(
    private val context: Context,
    private val clock: () -> Long,
    private val enqueuePull: () -> Unit = { WatchProgressSyncWorker.requestPull(context) },
) : WatchProgressSyncScheduler {
    override fun setPeriodicPull(enabled: Boolean) {
        if (enabled) WatchProgressSyncWorker.enqueuePeriodic(context) else WatchProgressSyncWorker.cancelPeriodic(context)
    }

    constructor(context: Context) : this(context.applicationContext, System::currentTimeMillis)

    private val lastPullRequestAt = AtomicLong(0L)

    override fun requestPush(immediate: Boolean) = WatchProgressSyncWorker.requestPush(context, immediate)

    override fun requestPull(force: Boolean) {
        val now = clock()
        if (force) {
            lastPullRequestAt.set(now)
        } else {
            val last = lastPullRequestAt.get()
            if (!pullAllowed(last, now) || !lastPullRequestAt.compareAndSet(last, now)) return
        }
        enqueuePull()
    }

    internal companion object {
        const val PULL_THROTTLE_MS = 60_000L
        fun pullAllowed(lastRequestAtMs: Long, nowMs: Long): Boolean =
            lastRequestAtMs == 0L || nowMs - lastRequestAtMs !in 0 until PULL_THROTTLE_MS
    }
}
