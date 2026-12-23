package com.streamvault.feature.playback.cast

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.streamvault.feature.playback.R
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Keeps the phone converting audio for the TV while the screen is off or the app is in the background. */
interface CastBridgeForegroundController {
    fun start(receiverName: String?)
    fun stop()
}

@Singleton
class DefaultCastBridgeForegroundController @Inject constructor(
    @param:ApplicationContext private val context: Context
) : CastBridgeForegroundController {
    // Both only touched on the main thread.
    private var startPending = false
    private var stopRequested = false

    override fun start(receiverName: String?) {
        stopRequested = false
        val intent = Intent(context, CastBridgeService::class.java)
            .setAction(CastBridgeService.ACTION_START)
            .putExtra(CastBridgeService.EXTRA_RECEIVER_NAME, receiverName)
        try {
            ContextCompat.startForegroundService(context, intent)
            startPending = true
        } catch (error: RuntimeException) {
            // Android 12+ refuses a start from the background; the conversion still runs while the app is open.
            Log.w(TAG, "Cast bridge service did not start: ${error.javaClass.simpleName}")
        }
    }

    override fun stop() {
        // Stopping a service before it has called startForeground crashes the app; it stops itself then.
        if (startPending) {
            stopRequested = true
            return
        }
        runCatching { context.stopService(Intent(context, CastBridgeService::class.java)) }
    }

    /** The service has handled its start. True when it is no longer wanted and should stop. */
    fun onStartHandled(): Boolean {
        startPending = false
        return stopRequested.also { stopRequested = false }
    }

    private companion object {
        const val TAG = "CastBridgeService"
    }
}

/**
 * Foreground service for the Cast audio bridge: an ongoing notification with a Stop action, and
 * a partial wake lock plus a Wi-Fi lock so the CPU and, up to Android 13, the radio keep up with
 * the screen off.
 */
@AndroidEntryPoint
class CastBridgeService : Service() {
    @Inject
    lateinit var castManager: CastManager

    @Inject
    lateinit var foregroundController: DefaultCastBridgeForegroundController

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_CASTING -> {
                castManager.stopCasting()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val notification = buildNotification(intent?.getStringExtra(EXTRA_RECEIVER_NAME))
                try {
                    ServiceCompat.startForeground(
                        this,
                        NOTIFICATION_ID,
                        notification,
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                        } else {
                            0
                        }
                    )
                } catch (error: RuntimeException) {
                    Log.w(TAG, "Cast bridge could not enter the foreground: ${error.javaClass.simpleName}")
                    foregroundController.onStartHandled()
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (foregroundController.onStartHandled()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                acquireLocks()
            }
        }
        // A restarted service would have no conversion to keep alive.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }

    @SuppressLint("WakelockTimeout") // Held exactly as long as the cast converts; released in onDestroy.
    private fun acquireLocks() {
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StreamVault:CastAudioBridge")
                ?.apply { setReferenceCounted(false); acquire() }
        }
        if (wifiLock == null) {
            // Not LOW_LATENCY: that mode only holds with the screen on and the app in front.
            // From Android 14 on the system treats HIGH_PERF like it, so no lock helps there.
            @Suppress("DEPRECATION")
            val mode = WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = applicationContext.getSystemService(WifiManager::class.java)
                ?.createWifiLock(mode, "StreamVault:CastAudioBridge")
                ?.apply { setReferenceCounted(false); acquire() }
        }
    }

    private fun releaseLocks() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        wifiLock?.takeIf { it.isHeld }?.release()
        wifiLock = null
    }

    private fun buildNotification(receiverName: String?): Notification {
        createChannel()
        val stopIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            Intent(this, CastBridgeService::class.java).setAction(ACTION_STOP_CASTING),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            PendingIntent.getActivity(this, REQUEST_OPEN, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val title = receiverName?.takeIf { it.isNotBlank() }
            ?.let { getString(R.string.cast_bridge_notification_title, it) }
            ?: getString(R.string.cast_bridge_notification_title_generic)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setContentText(getString(R.string.cast_bridge_notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.cast_bridge_notification_stop), stopIntent)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.cast_bridge_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    companion object {
        internal const val ACTION_START = "com.streamvault.cast.bridge.START"
        internal const val ACTION_STOP_CASTING = "com.streamvault.cast.bridge.STOP_CASTING"
        internal const val EXTRA_RECEIVER_NAME = "receiver_name"
        private const val CHANNEL_ID = "cast_audio_bridge"
        private const val NOTIFICATION_ID = 4_721
        private const val REQUEST_STOP = 4_722
        private const val REQUEST_OPEN = 4_723
        private const val TAG = "CastBridgeService"
    }
}
