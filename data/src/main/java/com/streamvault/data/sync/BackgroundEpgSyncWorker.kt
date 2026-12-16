package com.streamvault.data.sync

import android.content.Context
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import com.streamvault.data.R
import com.streamvault.data.local.entity.ProviderWorkflowPhase
import com.streamvault.data.local.entity.ProviderWorkflowReason
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.XtreamIndexJobDao
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.ProviderSnapshotRepository
import com.streamvault.domain.sync.AutomaticSyncActivity
import com.streamvault.data.preferences.PreferencesRepository
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

class BackgroundEpgSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface BackgroundEpgSyncWorkerEntryPoint {
        fun syncCommands(): ProviderSyncCommands
        fun providerWorkflowRunner(): ProviderWorkflowRunner
        fun providerDao(): ProviderDao
        fun xtreamIndexJobDao(): XtreamIndexJobDao
        fun automaticSyncRunner(): AutomaticSyncRunner
        fun preferencesRepository(): PreferencesRepository
        fun providerSnapshotRepository(): ProviderSnapshotRepository
    }

    override suspend fun doWork(): Result = coroutineScope {
        val promotion = launch {
            promoteToForegroundWhenLongRunning(
                TAG,
                EPG_SYNC_FOREGROUND_NOTIFICATION_ID,
                R.string.sync_notification_guide_title
            )
        }
        try {
            runEpgWork()
        } finally {
            promotion.cancel()
        }
    }

    /** Required for expedited work (and API < 31 expedited fallback). */
    override suspend fun getForegroundInfo(): ForegroundInfo = buildSyncForegroundInfo(
        applicationContext,
        EPG_SYNC_FOREGROUND_NOTIFICATION_ID,
        R.string.sync_notification_guide_title
    )

    private suspend fun runEpgWork(): Result {
        val providerId = inputData.getLong(KEY_PROVIDER_ID, INVALID_PROVIDER_ID)
        if (providerId == INVALID_PROVIDER_ID) {
            return Result.failure()
        }

        // Defer the run when the device is currently under memory pressure. The streamed
        // Stalker EPG path is heap-frugal but the surrounding sync work (channel inserts,
        // EPG resolution) can still allocate; retrying later avoids piling onto a stressed
        // system. WorkManager will re-enqueue with backoff.
        if (applicationContext.isCurrentlyLowOnMemoryForSync()) {
            Log.w(TAG, "Deferring background EPG sync for provider $providerId: device low on memory")
            return Result.retry()
        }

        val force = inputData.getBoolean(KEY_FORCE_REFRESH, false)
        val userInitiated = inputData.getBoolean(KEY_USER_INITIATED, false)

        return try {
            val entryPoint = EntryPointAccessors.fromApplication(
                applicationContext,
                BackgroundEpgSyncWorkerEntryPoint::class.java
            )
            // A switched-off guide (or Live) makes this queued work a no-op: succeed without any
            // fetch, workflow record or retry.
            if (!ProviderSectionGate(entryPoint.providerSnapshotRepository()).guideEnabled(providerId)) {
                Log.i(TAG, "Skipping background EPG sync for provider $providerId: guide is turned off")
                return Result.success()
            }
            val provider = entryPoint.providerDao().getById(providerId)
            if (provider != null && shouldDeferBackgroundEpgForPlayback(
                    userInitiated = userInitiated,
                    deferWhileBusy = entryPoint.automaticSyncRunner().settings(providerId).deferWhileBusy,
                    playbackActive = AutomaticSyncActivity.hasPlayback
                )) {
                Log.i(TAG, "Deferring background EPG sync for provider $providerId: playback is active")
                return Result.retry()
            }
            if (!force && provider?.type == ProviderType.XTREAM_CODES &&
                entryPoint.xtreamIndexJobDao().hasPendingLiveCatalogWork(providerId)
            ) {
                Log.i(TAG, "Deferring guide work for provider $providerId until queued live indexing completes")
                return Result.retry()
            }
            when (
                executeBackgroundEpg(provider?.type, workflow = { sync ->
                    entryPoint.providerWorkflowRunner().execute(
                        providerId = providerId,
                        phase = ProviderWorkflowPhase.EPG,
                        reason = ProviderWorkflowReason.PERIODIC,
                        force = force,
                        block = sync
                    )
                }) {
                    runGuideWithPlaybackYield(
                        enabled = canYieldInflightGuide(provider?.type, userInitiated),
                        shouldDefer = combine(AutomaticSyncActivity.playbackActive,
                            entryPoint.preferencesRepository().automaticSyncConfiguration) { active, settings ->
                            shouldDeferBackgroundEpgForPlayback(userInitiated,
                                settings.forProvider(providerId).deferWhileBusy, active)
                        }
                    ) {
                        val epgResult = entryPoint.syncCommands().syncEpg(providerId, force = force)
                        when (val result = epgResult) {
                            is com.streamvault.domain.model.Result.Success -> {
                                // A successful EPG sync may still have transient partial failures.
                                val syncState = entryPoint.syncCommands().currentSyncState(providerId)
                                if (syncState is com.streamvault.domain.model.SyncState.Partial &&
                                    syncState.hasRetryableEpgFailure
                                ) {
                                    Log.i(TAG, "Scheduling retry for provider $providerId: EPG completed with retryable failure")
                                    ProviderWorkflowOutcome.Failure(
                                        code = "EPG_PARTIAL_RETRYABLE",
                                        message = "EPG completed with a retryable partial failure.",
                                        retryable = true
                                    )
                                } else {
                                    ProviderWorkflowOutcome.Success(
                                        partial = syncState is com.streamvault.domain.model.SyncState.Partial
                                    )
                                }
                            }
                            is com.streamvault.domain.model.Result.Error -> {
                                // Only a provider deleted mid-run ends quietly; message text such as
                                // "Host not found" must still fail and retry.
                                if (entryPoint.providerDao().getById(providerId) == null) {
                                    ProviderWorkflowOutcome.Success()
                                } else {
                                    ProviderWorkflowOutcome.Failure(
                                        code = "EPG_SYNC",
                                        message = result.message,
                                        cause = result.exception
                                    )
                                }
                            }
                            com.streamvault.domain.model.Result.Loading ->
                                ProviderWorkflowOutcome.Failure(
                                    code = "EPG_LOADING",
                                    message = "EPG operation did not reach a terminal state.",
                                    retryable = true
                                )
                        }
                    }.also { outcome ->
                        if (outcome == ProviderWorkflowOutcome.Deferred) {
                            Log.i(TAG, "Deferring in-flight background EPG sync for provider $providerId: playback became active")
                        }
                    }
                }
            ) {
                ProviderWorkflowDisposition.SUCCEEDED,
                ProviderWorkflowDisposition.SUPERSEDED -> Result.success()
                ProviderWorkflowDisposition.RETRY,
                ProviderWorkflowDisposition.BUSY -> Result.retry()
                ProviderWorkflowDisposition.FAILED -> Result.failure()
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.e(TAG, "Background EPG work failed for provider $providerId", e)
            if (shouldRetry(e)) Result.retry() else Result.failure()
        }
    }

    private fun shouldRetry(error: Throwable?): Boolean {
        return ProviderWorkFailureClassifier.isRetryable(error)
    }

    companion object {
        private const val TAG = "BackgroundEpgWorker"
        private const val KEY_PROVIDER_ID = "provider_id"
        private const val KEY_FORCE_REFRESH = "force_refresh"
        private const val KEY_USER_INITIATED = "user_initiated"
        private const val INVALID_PROVIDER_ID = -1L
        /**
         * Default delay before the first background EPG sync runs after enqueue. This
         * replaces the in-process [kotlinx.coroutines.delay] previously used by the
         * provider repository, which kept a coroutine alive for the duration of the wait.
         */
        private const val DEFAULT_INITIAL_DELAY_SECONDS = 30L

        fun enqueue(
            context: Context,
            providerId: Long,
            force: Boolean = false,
            initialDelaySeconds: Long = DEFAULT_INITIAL_DELAY_SECONDS,
            userInitiated: Boolean = false
        ) {
            if (providerId <= 0L) return
            val request = OneTimeWorkRequestBuilder<BackgroundEpgSyncWorker>()
                .setInputData(
                    Data.Builder()
                        .putLong(KEY_PROVIDER_ID, providerId)
                        .putBoolean(KEY_FORCE_REFRESH, force)
                        .putBoolean(KEY_USER_INITIATED, userInitiated)
                        .build()
                )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .setInitialDelay(initialDelaySeconds.coerceAtLeast(0L), TimeUnit.SECONDS)
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS
                )
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                providerEpgWorkUniqueName(providerId),
                if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context, providerId: Long) {
            if (providerId <= 0L) return
            runCatching {
                WorkManager.getInstance(context).cancelUniqueWork(providerEpgWorkUniqueName(providerId))
            }.onFailure { error ->
                Log.w(TAG, "Skipping background EPG cancellation for provider $providerId", error)
            }
        }

    }
}
