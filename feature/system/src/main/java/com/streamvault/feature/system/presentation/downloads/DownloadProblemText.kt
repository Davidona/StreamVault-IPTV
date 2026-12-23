package com.streamvault.feature.system.presentation.downloads

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadProblem
import com.streamvault.domain.model.DownloadStatus
import com.streamvault.domain.model.downloadProblemOf
import com.streamvault.feature.system.R

/** The short reason shown on a download card and in its notification. */
@StringRes
fun downloadProblemTextRes(problem: DownloadProblem): Int = when (problem) {
    DownloadProblem.STORAGE_FULL -> R.string.downloads_reason_storage_full
    DownloadProblem.STORAGE -> R.string.downloads_reason_storage
    DownloadProblem.ACCESS_REFUSED -> R.string.downloads_reason_access_refused
    DownloadProblem.NOT_FOUND -> R.string.downloads_reason_not_found
    DownloadProblem.SERVER -> R.string.downloads_reason_server
    DownloadProblem.NETWORK -> R.string.downloads_reason_network
    DownloadProblem.NOT_A_VIDEO -> R.string.downloads_reason_not_video
    DownloadProblem.STREAM_ONLY -> R.string.downloads_reason_stream_only
    DownloadProblem.DRM_PROTECTED -> R.string.downloads_reason_drm
    DownloadProblem.WAITING_FOR_PLAYBACK -> R.string.downloads_reason_waiting_playback
    DownloadProblem.INTERRUPTED -> R.string.downloads_reason_interrupted
}

/** Why a failed or paused download is not running, or null when there is nothing to say. */
@Composable
internal fun downloadReason(download: DownloadItem): String? {
    if (download.status != DownloadStatus.FAILED && download.status != DownloadStatus.PAUSED) return null
    return downloadProblemOf(download.failureReason)?.let { stringResource(downloadProblemTextRes(it)) }
}
