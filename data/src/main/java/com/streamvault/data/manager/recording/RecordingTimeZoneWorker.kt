package com.streamvault.data.manager.recording

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.streamvault.domain.util.rethrowIfCancellation
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

class RecordingTimeZoneWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface TimeZoneEntryPoint {
        fun timeZoneRebaser(): RecordingTimeZoneRebaser
    }

    override suspend fun doWork(): Result = try {
        EntryPointAccessors.fromApplication(applicationContext, TimeZoneEntryPoint::class.java)
            .timeZoneRebaser()
            .rebaseIfZoneChanged()
        Result.success()
    } catch (error: Throwable) {
        error.rethrowIfCancellation()
        Result.retry()
    }

    companion object {
        private const val WORK_NAME = "RecordingTimeZoneWorker"

        fun enqueue(context: Context) {
            // REPLACE: a newer broadcast must see the newest zone, and the run is idempotent.
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<RecordingTimeZoneWorker>().build()
            )
        }
    }
}
