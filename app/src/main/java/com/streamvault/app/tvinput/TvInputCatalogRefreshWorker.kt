package com.streamvault.app.tvinput

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.streamvault.app.device.isTelevisionDevice
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

/** Coalesces slow Android TV provider publication outside foreground provider sync UX. */
class TvInputCatalogRefreshWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Entry {
        fun tvInputChannelSyncManager(): TvInputChannelSyncManager
    }

    override suspend fun doWork(): Result {
        val manager = EntryPointAccessors.fromApplication(applicationContext, Entry::class.java)
            .tvInputChannelSyncManager()
        return manager.refreshTvInputCatalogResult(onlyIfSetUp = true).fold(
            onSuccess = { Result.success() },
            onFailure = { if (runAttemptCount >= MAX_ATTEMPTS) Result.failure() else Result.retry() }
        )
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "tv-input-catalog-refresh"
        private const val PERIODIC_WORK_NAME = "tv-input-catalog-periodic-refresh"
        private const val MAX_ATTEMPTS = 5
        private const val PERIOD_HOURS = 6L

        /**
         * The published guide only covers the next hours, so it is rewritten even while the app stays closed.
         * Each run does nothing until the TV input has been set up.
         */
        fun enqueuePeriodic(context: Context) {
            if (!context.isTelevisionDevice()) return
            val request = PeriodicWorkRequestBuilder<TvInputCatalogRefreshWorker>(PERIOD_HOURS, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)
                        .setRequiresStorageNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<TvInputCatalogRefreshWorker>().build()
            )
        }
    }
}
