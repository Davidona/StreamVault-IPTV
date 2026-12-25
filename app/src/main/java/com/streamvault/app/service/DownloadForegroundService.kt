package com.streamvault.app.service

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.pm.ServiceInfo
import android.content.Intent
import android.util.Log
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.streamvault.data.local.dao.DownloadDao
import com.streamvault.data.platform.DataSyncQuotaAcquireResult
import com.streamvault.data.platform.DataSyncQuotaLease
import com.streamvault.data.platform.DataSyncQuotaOwner
import com.streamvault.data.platform.DataSyncServiceOwner
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadStatus
import com.streamvault.domain.repository.DownloadManager
import com.streamvault.feature.system.api.SystemDownloadServiceStarter
import dagger.Binds
import dagger.Module
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class DownloadForegroundService : Service() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DownloadServiceEntryPoint {
        fun downloadManager(): DownloadManager
        fun dataSyncQuotaOwner(): DataSyncQuotaOwner
        fun downloadDao(): DownloadDao
        fun repositoryScope(): CoroutineScope
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null
    private var currentDownloadId: String? = null
    private var queueDrained = false
    private var hostLossHandled = false
    private var dataSyncQuotaOwner: DataSyncQuotaOwner? = null
    private var dataSyncQuotaLease: DataSyncQuotaLease? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val downloadId = intent?.getStringExtra(EXTRA_DOWNLOAD_ID)
        val startMode = resolveDownloadServiceStartMode(downloadId)
        currentDownloadId = downloadId
        queueDrained = false
        hostLossHandled = false
        beginPendingCommand()

        val foregroundStarted = runCatching {
            startDataSyncForeground(
                buildNotification(
                    downloadItem = null,
                    pendingCommand = true
                )
            )
            true
        }.onFailure { error ->
            Log.e(TAG, "Unable to enter foreground", error)
        }.getOrDefault(false)
        if (!foregroundStarted) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        // Promote the service before touching the Hilt graph/Room. Opening the database can
        // block during a migration, and Android's FGS startup deadline applies until this call
        // completes. A slow migration must not make the system believe this service never
        // entered the foreground (which also prevents dataSync timeout callbacks on API 35+).
        val entryPoint = entryPoint()
        ensureDataSyncQuotaLease()

        observeJob?.cancel()
        if (startMode == DownloadServiceStartMode.RECOVER_INTERRUPTED) {
            Log.w(TAG, "Start without download_id; reconciling interrupted downloads")
        }
        // Every start keeps the service alive while any download still needs it (queued, running,
        // or waiting for an automatic retry), not only the one that was requested: the queue runs
        // one download after another, and a deleted or finished item must not strand the service.
        observeJob = serviceScope.launch {
            val manager = entryPoint.downloadManager()
            if (manager.recoverInterruptedDownloads() is com.streamvault.domain.model.Result.Error) {
                Log.w(TAG, "Interrupted download recovery failed; observing the current queue")
            }
            manager.observeAllDownloads().collectLatest { downloads ->
                val active = selectForegroundDownload(downloads)
                currentDownloadId = active?.id
                updateNotification(active)
                if (active == null) {
                    queueDrained = true
                    stopSelf(startId)
                }
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        releaseDataSyncQuotaLease("service_destroyed")
        if (!queueDrained && !hostLossHandled && observeJob != null) {
            // Transfers run in the application scope; without this host they must not continue.
            // START_STICKY / recovery brings the queue back, so ask for it to be re-queued.
            val entryPoint = entryPoint()
            val manager = entryPoint.downloadManager()
            entryPoint.repositoryScope().launch(Dispatchers.IO) {
                manager.pauseActiveForHostLoss(resumeWhenHostReturns = true)
            }
        }
        observeJob?.cancel()
        serviceScope.cancel()
        currentDownloadId = null
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        val downloadId = currentDownloadId
        hostLossHandled = true
        Log.e(TAG, "Foreground-service time allowance exhausted; pausing download $downloadId")

        // Android only gives the service a short grace period after this callback. Release the
        // shared lease before doing database work so another dataSync service cannot be blocked
        // by a slow pause/reconciliation operation.
        DownloadForegroundServiceTimeoutHandler(
            releaseQuotaLease = {
                runCatching { entryPoint().dataSyncQuotaOwner().onPlatformTimeout() }
                releaseDataSyncQuotaLease("android_timeout")
            },
            pauseDownload = {
                if (!downloadId.isNullOrBlank()) {
                    entryPoint().downloadManager().pauseDownloadForForegroundServiceTimeout(downloadId)
                }
            },
            stopForeground = { stopForeground(STOP_FOREGROUND_REMOVE) },
            stopSelf = ::stopSelf
        ).handle(downloadId, startId) { block ->
            serviceScope.launch { block() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(
        downloadItem: DownloadItem?,
        pendingCommand: Boolean = false
    ): Notification = buildDownloadNotification(this, downloadItem, pendingCommand)

    private fun createNotificationChannel() = createDownloadNotificationChannel(this)

    private fun entryPoint(): DownloadServiceEntryPoint =
        EntryPointAccessors.fromApplication(applicationContext, DownloadServiceEntryPoint::class.java)

    private fun startDataSyncForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureDataSyncQuotaLease() {
        if (dataSyncQuotaLease != null) return
        val owner = entryPoint().dataSyncQuotaOwner()
        when (val result = owner.acquire(DataSyncServiceOwner.DOWNLOAD)) {
            is DataSyncQuotaAcquireResult.Granted -> {
                dataSyncQuotaOwner = owner
                dataSyncQuotaLease = result.lease
            }
            is DataSyncQuotaAcquireResult.Exhausted -> {
                dataSyncQuotaOwner = owner
                Log.e(TAG, "Shared dataSync quota is exhausted; Android timeout handling remains authoritative")
            }
        }
    }

    private fun releaseDataSyncQuotaLease(reason: String) {
        val lease = dataSyncQuotaLease ?: return
        dataSyncQuotaLease = null
        runCatching { dataSyncQuotaOwner?.release(lease) }
            .onFailure { error -> Log.w(TAG, "Unable to release dataSync quota lease ($reason)", error) }
        dataSyncQuotaOwner = null
    }

    private fun beginPendingCommand() {
        updateNotification(downloadItem = null, pendingCommand = true)
    }

    private fun updateNotification(downloadItem: DownloadItem?, pendingCommand: Boolean = false) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(
            NOTIFICATION_ID,
            buildNotification(downloadItem, pendingCommand)
        )
    }

    companion object {
        private const val TAG = "DownloadFgService"
        private const val NOTIFICATION_ID = 2001
        private const val EXTRA_DOWNLOAD_ID = "download_id"

        /** Starts the dataSync host; a null [downloadId] reconciles and follows the whole queue. */
        fun startDownload(context: Context, downloadId: String?) {
            val intent = Intent(context, DownloadForegroundService::class.java)
            if (!downloadId.isNullOrBlank()) intent.putExtra(EXTRA_DOWNLOAD_ID, downloadId)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}

/**
 * The download the service represents: the running one first (so a foreground-service timeout
 * pauses the transfer that is actually active), then a queued one, then one waiting for an
 * automatic retry. Null means nothing needs the service any more.
 */
internal fun selectForegroundDownload(downloads: List<DownloadItem>): DownloadItem? =
    downloads.firstOrNull { it.status == DownloadStatus.DOWNLOADING }
        ?: downloads.firstOrNull { it.status == DownloadStatus.PENDING }
        ?: downloads.firstOrNull { it.status == DownloadStatus.PAUSED && it.retryCount > 0 }

/** Starts the download service from feature code that cannot reference the app module. */
@Singleton
class AppSystemDownloadServiceStarter @Inject constructor(
    private val hostLauncher: DownloadHostLauncher
) : SystemDownloadServiceStarter {
    // Called from the Downloads screen (resume), so the app is visible: a UIDT job on API 34+.
    override fun startDownloadService() {
        hostLauncher.startForUserAction(downloadId = null)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DownloadServiceStarterModule {
    @Binds
    abstract fun bindSystemDownloadServiceStarter(impl: AppSystemDownloadServiceStarter): SystemDownloadServiceStarter
}

internal enum class DownloadServiceStartMode {
    OBSERVE_REQUESTED,
    RECOVER_INTERRUPTED
}

internal fun resolveDownloadServiceStartMode(downloadId: String?): DownloadServiceStartMode =
    if (downloadId.isNullOrBlank()) {
        DownloadServiceStartMode.RECOVER_INTERRUPTED
    } else {
        DownloadServiceStartMode.OBSERVE_REQUESTED
    }
