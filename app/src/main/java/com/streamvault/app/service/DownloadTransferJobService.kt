package com.streamvault.app.service

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadStatus
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.DownloadManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * API 34+ download host: a user-initiated data transfer (UIDT) job. Like [DownloadForegroundService]
 * it does not transfer bytes itself; [DownloadManager] runs the queue in the application scope and
 * this job keeps the process eligible to run while anything is queued, running or waiting for an
 * automatic retry. UIDT jobs are not subject to the dataSync 6 h/24 h foreground-service cap.
 *
 * One job (fixed id in its own namespace) hosts the whole queue. If the process dies, JobScheduler
 * reschedules the job and [onStartJob] re-runs interrupted-download recovery (Range resume).
 */
// JobScheduler.forNamespace keeps this job ID separate from WorkManager's IDs.
@SuppressLint("SpecifyJobSchedulerIdRange")
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class DownloadTransferJobService : JobService() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DownloadTransferJobEntryPoint {
        fun downloadManager(): DownloadManager
    }

    private val exceptionHandler = CoroutineExceptionHandler { _, error ->
        Log.e(TAG, "Unhandled download job failure (${error.javaClass.simpleName})")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    private val hostLossScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private var hostJob: Job? = null
    private var estimatedDownloadId: String? = null

    override fun onCreate() {
        super.onCreate()
        createDownloadNotificationChannel(this)
    }

    override fun onStartJob(params: JobParameters): Boolean {
        // A UIDT job must attach its notification promptly after it starts.
        setNotification(
            params,
            NOTIFICATION_ID,
            buildDownloadNotification(this, downloadItem = null, pendingCommand = true),
            JOB_END_NOTIFICATION_POLICY_REMOVE
        )
        hostJob?.cancel()
        estimatedDownloadId = null
        hostJob = scope.launch {
            val manager = EntryPointAccessors
                .fromApplication(applicationContext, DownloadTransferJobEntryPoint::class.java)
                .downloadManager()
            if (manager.recoverInterruptedDownloads() is Result.Error) {
                Log.w(TAG, "Interrupted download recovery failed; observing the current queue")
            }
            val idle = CompletableDeferred<Unit>()
            val observer = launch {
                manager.observeAllDownloads().collectLatest { downloads ->
                    val active = selectForegroundDownload(downloads)
                    if (active != null) {
                        onActiveDownload(params, active)
                    } else {
                        // collectLatest cancels this grace delay when the queue changes again, so a
                        // download enqueued right after the last one finished keeps this host.
                        delay(IDLE_GRACE_MS)
                        idle.complete(Unit)
                    }
                }
            }
            idle.await()
            observer.cancel()
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        hostJob?.cancel()
        hostJob = null
        val reason = params.stopReason
        Log.w(TAG, "Download job stopped by the system (stopReason=$reason)")
        // Do not reschedule after the app or user cancelled it.
        val reschedule = reason != JobParameters.STOP_REASON_CANCELLED_BY_APP &&
            reason != JobParameters.STOP_REASON_USER
        // Transfers run in the application scope, so they would otherwise keep going without a
        // host. Pause them (partial output is kept); when the job comes back, onStartJob's
        // recovery resumes the queue with Range.
        val manager = EntryPointAccessors
            .fromApplication(applicationContext, DownloadTransferJobEntryPoint::class.java)
            .downloadManager()
        hostLossScope.launch {
            manager.pauseActiveForHostLoss(resumeWhenHostReturns = reschedule)
        }
        return reschedule
    }

    override fun onDestroy() {
        hostJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun onActiveDownload(params: JobParameters, item: DownloadItem) {
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, buildDownloadNotification(this, item))
        }
        val total = item.totalBytes
        if (item.status == DownloadStatus.DOWNLOADING && total != null && total > 0L &&
            estimatedDownloadId != item.id
        ) {
            estimatedDownloadId = item.id
            runCatching {
                updateEstimatedNetworkBytes(
                    params,
                    (total - item.bytesWritten).coerceAtLeast(0L),
                    0L
                )
            }.onFailure { error ->
                Log.w(TAG, "Unable to update the estimated transfer size (${error.javaClass.simpleName})")
            }
        }
    }

    companion object {
        private const val TAG = "DownloadTransferJob"
        private const val JOB_NAMESPACE = "streamvault.downloads"
        private const val JOB_ID = 1
        private const val NOTIFICATION_ID = 2002
        private const val IDLE_GRACE_MS = 3_000L

        /**
         * Schedules the UIDT host. Must run while the app is visible (or otherwise allowed to start
         * activities from the background); otherwise JobScheduler returns RESULT_FAILURE and the
         * caller falls back (see [fallbackDownloadHost]). An already pending or running host is
         * reused: rescheduling the same id would stop the running job.
         */
        fun schedule(context: Context): Boolean {
            val scheduler = context.getSystemService(JobScheduler::class.java)
                ?.forNamespace(JOB_NAMESPACE)
                ?: return false
            if (scheduler.getPendingJob(JOB_ID) != null) return true
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, DownloadTransferJobService::class.java))
                .setUserInitiated(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build()
            return scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
        }
    }
}
