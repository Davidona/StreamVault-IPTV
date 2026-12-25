package com.streamvault.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.Result as DomainResult
import com.streamvault.domain.repository.DownloadManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What the recovery worker does after it asked [DownloadHostLauncher] for a host. */
internal enum class DownloadRecoveryOutcome {
    /** Nothing is queued, running or waiting for an automatic retry. */
    IDLE,

    /** A UIDT job or the dataSync service now hosts the queue. */
    HOSTED_ELSEWHERE,

    /** The worker hosted the queue until it drained. */
    DRAINED,

    /** The worker's window ended with downloads left; run again. */
    RETRY
}

/**
 * Runs interrupted-download recovery and makes sure the queue gets a host without needing the app
 * to come to the foreground. A UIDT job can only be scheduled while the app is visible on API 34+,
 * and API 31+ refuses background foreground-service starts, so when [DownloadHostLauncher] cannot
 * start a host this worker keeps the process running (transfers resume with Range) for up to
 * [hostWindowMs] and then asks WorkManager to run it again.
 */
internal class DownloadRecoveryRunner(
    private val downloadManager: DownloadManager,
    private val startHost: () -> DownloadHost,
    private val hostWindowMs: Long = HOST_WINDOW_MS,
    private val idleGraceMs: Long = IDLE_GRACE_MS
) {
    suspend fun run(): DownloadRecoveryOutcome {
        if (downloadManager.recoverInterruptedDownloads() is DomainResult.Error) {
            Log.w(TAG, "Interrupted download recovery failed; checking the current queue")
        }
        selectForegroundDownload(downloadManager.observeAllDownloads().first())
            ?: return DownloadRecoveryOutcome.IDLE
        val host = runCatching(startHost).getOrDefault(DownloadHost.NONE)
        if (host != DownloadHost.NONE) return DownloadRecoveryOutcome.HOSTED_ELSEWHERE
        val drained = withTimeoutOrNull(hostWindowMs) {
            downloadManager.observeAllDownloads().idleAfterGrace(idleGraceMs).first { it }
        }
        return if (drained == true) DownloadRecoveryOutcome.DRAINED else DownloadRecoveryOutcome.RETRY
    }

    companion object {
        private const val TAG = "DownloadRecovery"

        /** WorkManager stops a worker after 10 minutes; leave room to report the result. */
        const val HOST_WINDOW_MS = 9L * 60L * 1000L
        const val IDLE_GRACE_MS = 3_000L
    }
}

/** Emits true once the queue has needed no host for [graceMs] (a new download resets the wait). */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private fun Flow<List<DownloadItem>>.idleAfterGrace(graceMs: Long): Flow<Boolean> =
    transformLatest { downloads ->
        if (selectForegroundDownload(downloads) == null) {
            delay(graceMs)
            emit(true)
        } else {
            emit(false)
        }
    }

class DownloadRecoveryWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DownloadRecoveryEntryPoint {
        fun downloadManager(): DownloadManager
        fun downloadHostLauncher(): DownloadHostLauncher
    }

    override suspend fun doWork(): Result {
        val entryPoint = EntryPointAccessors.fromApplication(applicationContext, DownloadRecoveryEntryPoint::class.java)
        val launcher = entryPoint.downloadHostLauncher()
        val outcome = DownloadRecoveryRunner(
            downloadManager = entryPoint.downloadManager(),
            startHost = launcher::startForBackgroundRecovery
        ).run()
        Log.i(TAG, "Download recovery outcome=$outcome attempt=$runAttemptCount")
        return if (outcome == DownloadRecoveryOutcome.RETRY) Result.retry() else Result.success()
    }

    companion object {
        private const val TAG = "DownloadRecoveryWorker"
        internal const val WORK_NAME = "DownloadRecoveryWorker"

        /** Safe to call from any process state: WorkManager runs it once the network is up. */
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<DownloadRecoveryWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30L, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }

        /** Enqueues the worker only when a download still needs a host. */
        suspend fun enqueueIfDownloadsPending(context: Context, downloadManager: DownloadManager) {
            if (selectForegroundDownload(downloadManager.observeAllDownloads().first()) != null) {
                enqueue(context)
            }
        }
    }
}

/**
 * Device boot or app update: below API 34 the broadcast may start the dataSync service directly;
 * in every case the recovery worker is queued so the downloads continue without opening the app.
 */
class DownloadRecoveryReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DownloadRecoveryReceiverEntryPoint {
        fun downloadManager(): DownloadManager
        fun downloadHostLauncher(): DownloadHostLauncher
        fun repositoryScope(): CoroutineScope
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val appContext = context.applicationContext
        val pending = goAsync()
        val entryPoint = runCatching {
            EntryPointAccessors.fromApplication(
                appContext,
                DownloadRecoveryReceiverEntryPoint::class.java
            )
        }.onFailure { error ->
            Log.w(TAG, "Boot download recovery failed (${error.javaClass.simpleName})")
            runCatching { DownloadRecoveryWorker.enqueue(appContext) }
            pending.finish()
        }.getOrNull() ?: return
        entryPoint.repositoryScope().launch(Dispatchers.IO) {
            try {
                val needsHost = withTimeoutOrNull(RECEIVER_QUERY_TIMEOUT_MS) {
                    selectForegroundDownload(entryPoint.downloadManager().observeAllDownloads().first()) != null
                } ?: true
                if (needsHost) {
                    val host = bootRecoveryHost(entryPoint.downloadHostLauncher()::startForBootRecovery)
                    Log.i(TAG, "Boot download recovery host=$host")
                    // The worker re-runs recovery and hosts the queue itself when no host started.
                    DownloadRecoveryWorker.enqueue(appContext)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Boot download recovery failed (${error.javaClass.simpleName})")
                runCatching { DownloadRecoveryWorker.enqueue(appContext) }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "DownloadRecoveryReceiver"
        const val RECEIVER_QUERY_TIMEOUT_MS = 5_000L
    }
}

internal fun bootRecoveryHost(startForBootRecovery: () -> DownloadHost): DownloadHost =
    runCatching(startForBootRecovery).getOrDefault(DownloadHost.NONE)
