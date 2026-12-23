package com.streamvault.torrent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.StatFs
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.streamvault.app.R
import com.streamvault.domain.manager.TorrentStorageFullException
import com.streamvault.domain.model.TorrentCacheClearResult
import com.streamvault.domain.model.TorrentCacheStatus
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay

/** Hosts the app's built-in torrent engine and its loopback-only playback endpoint. */
class TorrentPlaybackService : Service() {
    @Volatile private var engine: TorrentEngine? = null
    @Volatile private var server: LocalRangeServer? = null
    @Volatile private var destroyed = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val idleStop = Runnable {
        if (engine?.isIdle() == true) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }
    private val refreshNotification = object : Runnable {
        override fun run() {
            val activeEngine = engine ?: return
            activeEngine.expireIdleSessions()
            activeEngine.enforceStorageLimit()
            val snapshot = activeEngine.statusSnapshot()
            if (snapshot.activeCount == 0) {
                scheduleStopIfIdle()
            } else {
                val label = snapshot.activeSessions.firstOrNull()
                    ?.let { getString(R.string.download_in_progress, it) }
                    ?: getString(R.string.torrent_resolving_metadata)
                startForegroundCompat(buildNotification(label))
                mainHandler.postDelayed(this, NOTIFICATION_REFRESH_MILLIS)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForegroundCompat(buildNotification(getString(R.string.home_loading)))

        // Native library load, session start and orphan cleanup are slow; keep them off the main
        // thread. The single engine thread also serializes create/close across service instances.
        engineExecutor.execute { createEngine() }
    }

    private fun createEngine() {
        var createdEngine: TorrentEngine? = null
        var createdServer: LocalRangeServer? = null
        try {
            createdEngine = TorrentEngine(this, TorrentPreferences(this))
            createdServer = LocalRangeServer(createdEngine)
            createdEngine.setLoopbackBaseUrl(createdServer.baseUrl)
            val publish = synchronized(serviceLock) {
                if (destroyed) {
                    false
                } else {
                    engine = createdEngine
                    server = createdServer
                    instance = this
                    true
                }
            }
            if (!publish) {
                runCatching { createdServer.close() }
                runCatching { createdEngine.close() }
                startupGate.fail(IllegalStateException("Torrent service stopped during startup"))
                return
            }
            startupGate.complete(this)
            mainHandler.postDelayed(refreshNotification, NOTIFICATION_REFRESH_MILLIS)
        } catch (error: Throwable) {
            runCatching { createdServer?.close() }
            runCatching { createdEngine?.close() }
            startupGate.fail(error)
            mainHandler.post { stopSelf() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        val closingServer: LocalRangeServer?
        val closingEngine: TorrentEngine?
        synchronized(serviceLock) {
            destroyed = true
            if (instance === this) instance = null
            closingServer = server
            closingEngine = engine
            server = null
            engine = null
        }
        // Stopping the libtorrent session can block on tracker announces; never do it on main.
        // The single engine thread guarantees a later service start waits for this close.
        engineExecutor.execute {
            runCatching { closingServer?.close() }
            runCatching { closingEngine?.close() }
        }
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(status: String): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val contentIntent = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(status.take(120))
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(NOTIFICATION_CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun scheduleStopIfIdle() {
        mainHandler.removeCallbacks(idleStop)
        mainHandler.postDelayed(idleStop, IDLE_STOP_DELAY_MILLIS)
    }

    private fun stopServiceIfIdle() {
        if (engine?.isIdle() == true) scheduleStopIfIdle()
        else {
            mainHandler.removeCallbacks(idleStop)
            mainHandler.post(refreshNotification)
        }
    }

    companion object {
        private const val NOTIFICATION_CHANNEL = "torrent_playback"
        private const val NOTIFICATION_ID = 7319
        private const val NOTIFICATION_REFRESH_MILLIS = 2_500L
        private const val IDLE_STOP_DELAY_MILLIS = 1_500L
        private const val STARTUP_TIMEOUT_SECONDS = 20L
        private const val READINESS_POLL_MILLIS = 250L
        private val serviceLock = Any()

        @Volatile private var instance: TorrentPlaybackService? = null
        private val startupGate = StartupGate<TorrentPlaybackService>()
        private val engineExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "torrent-engine").apply { isDaemon = true }
        }

        internal fun prepare(context: Context, magnet: String, hold: TorrentHold): PreparedTorrent {
            return prepareInternal(context, magnet, hold)
        }

        internal fun prepareDownload(context: Context, magnet: String): PreparedTorrent {
            return prepareInternal(context, magnet, TorrentHold.DOWNLOAD)
        }

        private fun prepareInternal(
            context: Context,
            magnet: String,
            hold: TorrentHold
        ): PreparedTorrent {
            val service = ensureStarted(context)
            val prepared = checkNotNull(service.engine).prepare(magnet, hold)
            service.mainHandler.removeCallbacks(service.refreshNotification)
            service.mainHandler.removeCallbacks(service.idleStop)
            service.mainHandler.post(service.refreshNotification)
            return prepared
        }

        /**
         * Waits until the torrent behind [outputUrl] has its metadata and its file is known to fit.
         * The engine bounds the wait with its metadata timeout.
         */
        internal suspend fun awaitPlayable(outputUrl: String) {
            while (true) {
                val readiness = instance?.engine?.readiness(outputUrl)
                    ?: throw IllegalStateException("Torrent service stopped")
                when (readiness) {
                    TorrentReadiness.Ready -> return
                    TorrentReadiness.Pending -> delay(READINESS_POLL_MILLIS)
                    is TorrentReadiness.Failed ->
                        if (readiness.storageFull) throw TorrentStorageFullException(readiness.message)
                        else throw IllegalStateException(readiness.message)
                }
            }
        }

        internal fun stopPlayback(outputUrl: String) = release(outputUrl, TorrentHold.PLAYER)

        internal fun releaseDownload(outputUrl: String) = release(outputUrl, TorrentHold.DOWNLOAD)

        private fun release(outputUrl: String, hold: TorrentHold) {
            val service = instance ?: return
            service.engine?.release(outputUrl, hold)
            service.stopServiceIfIdle()
        }

        internal fun cacheStatus(context: Context): TorrentCacheStatus {
            val activeEngine = synchronized(serviceLock) { instance?.engine }
            if (activeEngine != null) return activeEngine.cacheStatus()

            val root = TorrentStorageLocations.torrentDirectory(
                context.applicationContext,
                TorrentPreferences(context.applicationContext).storageLocationIndex
            )
            return TorrentStorageLocations.withCacheLock {
                TorrentStorageLocations.cleanupOrphanedSessionDirectories(root)
                val available = runCatching { StatFs(root.absolutePath).availableBytes }.getOrNull()
                TorrentCacheStatus(
                    cachedBytes = 0L,
                    cacheLimitBytes = TorrentCachePolicy.usableBytes(available ?: 0L),
                    availableStorageBytes = available,
                    activeSessionCount = 0
                )
            }
        }

        internal fun clearDownloadedData(context: Context): TorrentCacheClearResult {
            val activeEngine = synchronized(serviceLock) { instance?.engine }
            if (activeEngine != null) return activeEngine.clearDownloadedData()

            val appContext = context.applicationContext
            val root = TorrentStorageLocations.torrentDirectory(
                appContext,
                TorrentPreferences(appContext).storageLocationIndex
            )
            return TorrentStorageLocations.withCacheLock {
                if (TorrentStorageLocations.clearSessionDirectories(root)) {
                    TorrentCacheClearResult.CLEARED
                } else {
                    TorrentCacheClearResult.FAILED
                }
            }
        }

        private fun ensureStarted(context: Context): TorrentPlaybackService {
            instance?.let { return it }
            check(TorrentAbiSupport.isSupported(Build.SUPPORTED_ABIS)) {
                "Torrent playback is not supported on this device architecture"
            }
            val appContext = context.applicationContext
            return startupGate.await(
                STARTUP_TIMEOUT_SECONDS,
                TimeUnit.SECONDS,
                ready = { instance }
            ) {
                ContextCompat.startForegroundService(
                    appContext,
                    Intent(appContext, TorrentPlaybackService::class.java)
                )
            }
        }
    }
}
