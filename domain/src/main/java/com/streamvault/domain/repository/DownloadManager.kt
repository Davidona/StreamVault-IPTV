package com.streamvault.domain.repository

import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadRequest
import com.streamvault.domain.model.DownloadStorageConfig
import com.streamvault.domain.model.Result
import kotlinx.coroutines.flow.Flow

/**
 * Interface for managing downloads across the app.
 */
interface DownloadManager {

    /**
     * Observe all downloads.
     */
    fun observeAllDownloads(): Flow<List<DownloadItem>>

    /**
     * Observe a single download by [id].
     */
    fun observeDownload(id: String): Flow<DownloadItem?>

    /**
     * Observe the current storage configuration state.
     */
    fun observeStorageState(): Flow<DownloadStorageConfig>

    /**
     * Ids of finished downloads whose file cannot be found now, for example on an unplugged drive.
     * Nothing is changed or deleted: the file may come back.
     */
    suspend fun findMissingFiles(): Set<String> = emptySet()

    /**
     * Enqueue a new download with the given [request].
     */
    suspend fun enqueueDownload(request: DownloadRequest): Result<DownloadItem>

    /**
     * Resume a paused download by [id].
     */
    suspend fun resumeDownload(id: String): Result<Unit>

    /** Reclaims downloads whose persisted active owner died with the app process. */
    suspend fun recoverInterruptedDownloads(): Result<Int>

    /** Pauses an active download after Android exhausts the foreground-service time allowance. */
    suspend fun pauseDownloadForForegroundServiceTimeout(id: String): Result<Unit> =
        Result.error("Foreground-service timeout handling is not supported by this download manager.")

    /**
     * Pauses every running transfer because the host that keeps the process eligible to run (UIDT
     * job or foreground service) was stopped, so transfers must not continue without a host.
     * Partial output is kept and the downloads stay resumable. While the host is lost no queued
     * download starts, until [recoverInterruptedDownloads], [resumeDownload] or [enqueueDownload].
     *
     * @param resumeWhenHostReturns true when the host will be rescheduled and the paused
     * downloads should be re-queued for it; false when the user stopped the host and the
     * downloads stay paused until the user resumes them.
     * @return the number of transfers that were paused.
     */
    suspend fun pauseActiveForHostLoss(resumeWhenHostReturns: Boolean): Result<Int> = Result.success(0)

    /**
     * Cancel a download by [id].
     */
    suspend fun cancelDownload(id: String): Result<Unit>

    /**
     * Notify downloads that the in-app player is playing. When "Pause downloads while playing" is
     * on, running downloads pause (and keep their partial file) until [onPlaybackStopped].
     */
    fun onPlaybackStarted()

    /**
     * Notify downloads that the in-app player stopped or closed; held downloads resume.
     */
    fun onPlaybackStopped()

    /**
     * Notify downloads that the phone streams from the provider to convert a cast. Held like
     * playback, and apart from it: the player is stopped then and reports that.
     */
    fun setCastStreaming(active: Boolean) = Unit

    /**
     * Notify downloads that multiview tiles stream from the provider. Held like playback, and apart
     * from it, so that closing the player does not release multiview's hold.
     */
    fun setMultiViewStreaming(active: Boolean) = Unit

    /**
     * The live preview of [screen] uses (or no longer uses) the account's only connection. Downloads
     * are held for it like for the player, when "pause while playing" is on.
     */
    fun setPreviewStreaming(screen: Any, active: Boolean) = Unit

    /**
     * Delete a download by [id], removing its persisted state.
     */
    suspend fun deleteDownload(id: String): Result<Unit>

    /**
     * Update the download storage configuration.
     */
    suspend fun updateStorageConfig(
        treeUri: String?,
        displayName: String?
    ): Result<DownloadStorageConfig>
}
