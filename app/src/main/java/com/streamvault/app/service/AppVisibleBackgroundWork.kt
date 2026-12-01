package com.streamvault.app.service

import android.os.Build
import android.util.Log
import com.streamvault.data.platform.DataSyncQuotaOwner
import com.streamvault.domain.repository.DownloadManager
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Background-work bookkeeping that is only legal or only meaningful while the app is visible.
 *
 * - Android resets the dataSync foreground-service timer when the user brings the app to the
 *   foreground; the local ledger mirrors that so DVR allowance warnings are not over-cautious.
 * - On API 34+, downloads that were left without a host (process death, a fallback that never
 *   started, the Task Manager stop) get a user-initiated data transfer job. Scheduling one is only
 *   allowed while the app is visible, which is why this sweep runs from the resumed Activity.
 */
@Singleton
class AppVisibleBackgroundWork @Inject constructor(
    private val dataSyncQuotaOwner: Provider<DataSyncQuotaOwner>,
    private val downloadManager: Provider<DownloadManager>,
    private val downloadHostLauncher: Provider<DownloadHostLauncher>
) {
    suspend fun resetDataSyncAllowance() {
        withContext(Dispatchers.IO) {
            runCatching { dataSyncQuotaOwner.get().onAppForegrounded() }
                .onFailure { error -> Log.w(TAG, "Unable to reset the dataSync ledger (${error.javaClass.simpleName})") }
        }
    }

    /** Call only after the database is open; [isStillVisible] guards the scheduling moment. */
    suspend fun hostPendingDownloads(isStillVisible: () -> Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        try {
            val pending = withContext(Dispatchers.IO) {
                selectForegroundDownload(downloadManager.get().observeAllDownloads().first())
            } ?: return
            if (isStillVisible()) {
                downloadHostLauncher.get().startForVisibleApp()
                Log.i(TAG, "Hosting pending download ${pending.id} after the app became visible")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Unable to host pending downloads (${error.javaClass.simpleName})")
        }
    }

    private companion object {
        const val TAG = "AppVisibleBackgroundWork"
    }
}
