package com.streamvault.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import com.streamvault.app.R
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadFailureReasonCodes
import com.streamvault.domain.model.DownloadStatus

internal const val DOWNLOAD_NOTIFICATION_CHANNEL_ID = "streamvault_downloads"

/**
 * Builds the ongoing download notification shared by the foreground-service host (API < 34 and
 * fallback) and the user-initiated data transfer job host (API 34+).
 */
internal fun buildDownloadNotification(
    context: Context,
    downloadItem: DownloadItem?,
    pendingCommand: Boolean = false
): Notification {
    val title = if (pendingCommand) {
        context.getString(R.string.download_service_preparing)
    } else if (downloadItem != null) {
        downloadItem.contentName
    } else {
        context.getString(R.string.download_service_preparing)
    }

    val contentText = when {
        pendingCommand -> context.getString(R.string.download_service_starting)
        downloadItem != null -> {
            when (downloadItem.status) {
                DownloadStatus.COMPLETED -> context.getString(R.string.download_completed)
                DownloadStatus.FAILED -> {
                    val reason = when (val stored = downloadItem.failureReason) {
                        DownloadFailureReasonCodes.NOT_A_VIDEO ->
                            context.getString(R.string.download_failure_not_video)
                        DownloadFailureReasonCodes.STREAM_ONLY ->
                            context.getString(R.string.download_failure_stream_only)
                        else -> stored
                    }
                    if (reason.isNullOrBlank()) {
                        context.getString(R.string.download_failed_generic)
                    } else {
                        context.getString(R.string.download_failed, reason)
                    }
                }
                DownloadStatus.CANCELLED -> context.getString(R.string.download_cancelled)
                DownloadStatus.DOWNLOADING -> {
                    val totalBytesLocal = downloadItem.totalBytes
                    val progressText = if (totalBytesLocal != null && totalBytesLocal > 0L) {
                        val written = formatDownloadBytes(context, downloadItem.bytesWritten)
                        val total = formatDownloadBytes(context, totalBytesLocal)
                        context.getString(R.string.download_notification_progress_total, written, total)
                    } else {
                        context.getString(
                            R.string.download_notification_progress_written,
                            formatDownloadBytes(context, downloadItem.bytesWritten)
                        )
                    }
                    context.getString(R.string.download_in_progress, downloadItem.contentName) + "\n$progressText"
                }
                else -> context.getString(R.string.download_notification_in_progress_named, downloadItem.contentName)
            }
        }
        else -> context.getString(R.string.download_service_preparing)
    }

    return NotificationCompat.Builder(context, DOWNLOAD_NOTIFICATION_CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(title)
        .setContentText(contentText)
        .setOngoing(downloadItem?.status == DownloadStatus.DOWNLOADING || pendingCommand)
        .setOnlyAlertOnce(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setContentIntent(downloadContentIntent(context))
        .build()
}

internal fun createDownloadNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    val channel = NotificationChannel(
        DOWNLOAD_NOTIFICATION_CHANNEL_ID,
        context.getString(R.string.download_notification_channel),
        NotificationManager.IMPORTANCE_LOW
    ).apply {
        description = context.getString(R.string.download_notification_channel_description)
    }
    manager.createNotificationChannel(channel)
}

private fun downloadContentIntent(context: Context): PendingIntent? {
    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
    return PendingIntent.getActivity(
        context,
        1001,
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

private fun formatDownloadBytes(context: Context, bytes: Long): String =
    android.text.format.Formatter.formatFileSize(context, bytes)
