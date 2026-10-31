package com.streamvault.app.update

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters

/** Compatibility tombstone for work scheduled by versions using GitHub updates. */
class AppUpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = Result.success()

    companion object {
        fun cancelLegacyChecks(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork("app-update-check")
        }
    }
}
