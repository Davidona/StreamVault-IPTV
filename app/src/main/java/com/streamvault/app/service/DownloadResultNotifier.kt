package com.streamvault.app.service

import android.app.NotificationManager
import android.content.Context
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadStatus
import com.streamvault.domain.repository.DownloadManager

/**
 * Tells which downloads just finished or failed. The first list only records where things stand, so
 * rows that ended before the app started are never announced again.
 */
internal class DownloadResultTracker {
    private var known: Map<String, DownloadStatus>? = null

    data class Changes(val ended: List<DownloadItem>, val withdrawn: Set<String>)

    fun update(downloads: List<DownloadItem>): Changes {
        val previous = known
        val current = downloads.associate { it.id to it.status }
        known = current
        if (previous == null) return Changes(emptyList(), emptySet())
        return Changes(
            ended = downloads.filter { it.status.isResult && previous[it.id] != it.status },
            // Deleted, or started again: the old notice no longer holds.
            withdrawn = previous.filter { (id, status) -> status.isResult && current[id] != status }.keys
        )
    }

    private val DownloadStatus.isResult: Boolean
        get() = this == DownloadStatus.COMPLETED || this == DownloadStatus.FAILED
}

/** Runs for as long as the process does; transfers only run while it is alive. */
internal suspend fun announceDownloadResults(context: Context, downloadManager: DownloadManager) {
    createDownloadNotificationChannel(context)
    val notifications = context.getSystemService(NotificationManager::class.java) ?: return
    val tracker = DownloadResultTracker()
    downloadManager.observeAllDownloads().collect { downloads ->
        val changes = tracker.update(downloads)
        changes.withdrawn.forEach { notifications.cancel(it, RESULT_NOTIFICATION_ID) }
        changes.ended.forEach { item ->
            runCatching {
                notifications.notify(item.id, RESULT_NOTIFICATION_ID, buildDownloadResultNotification(context, item))
            }
        }
    }
}

private const val RESULT_NOTIFICATION_ID = 2003
