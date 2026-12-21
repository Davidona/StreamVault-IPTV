package com.streamvault.data.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import com.streamvault.data.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Long catalog/guide imports must not be subject to WorkManager's ~10 minute stop, because the M3U
 * importer discards its staging on cancellation and a big provider would never finish. Promoting
 * the worker to a `dataSync` foreground service lifts that limit.
 */
internal const val SYNC_FOREGROUND_CHANNEL_ID = "streamvault_background_sync"
internal const val PROVIDER_SYNC_FOREGROUND_NOTIFICATION_ID = 0x5356_0001
internal const val EPG_SYNC_FOREGROUND_NOTIFICATION_ID = 0x5356_0002

/**
 * Quick no-op checks (most periodic/idle/foreground runs) finish well inside this window, so they
 * never show a notification. Only runs that are actually long are promoted.
 */
internal const val SYNC_FOREGROUND_PROMOTION_DELAY_MILLIS = 15_000L

internal fun buildSyncForegroundInfo(
    context: Context,
    notificationId: Int,
    @StringRes titleRes: Int
): ForegroundInfo {
    ensureSyncNotificationChannel(context)
    val notification = NotificationCompat.Builder(context, SYNC_FOREGROUND_CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setContentTitle(context.getString(titleRes))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setProgress(0, 0, true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .build()
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
        ForegroundInfo(notificationId, notification)
    }
}

private fun ensureSyncNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    manager.createNotificationChannel(
        NotificationChannel(
            SYNC_FOREGROUND_CHANNEL_ID,
            context.getString(R.string.sync_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
    )
}

/**
 * Promotes [this] worker to a foreground service once it has run for
 * [SYNC_FOREGROUND_PROMOTION_DELAY_MILLIS]. Meant to run in a child coroutine that the caller
 * cancels when the work finishes. A refused promotion (for example
 * `ForegroundServiceStartNotAllowedException` on Android 12+, or `IllegalStateException`) is logged
 * and the worker simply continues as a normal, time-limited worker.
 */
internal suspend fun CoroutineWorker.promoteToForegroundWhenLongRunning(
    tag: String,
    notificationId: Int,
    @StringRes titleRes: Int,
    delayMillis: Long = SYNC_FOREGROUND_PROMOTION_DELAY_MILLIS
) {
    delay(delayMillis)
    try {
        setForeground(buildSyncForegroundInfo(applicationContext, notificationId, titleRes))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Log.w(tag, "Could not promote sync worker to foreground; continuing as a background worker", e)
    }
}
