package com.streamvault.feature.system.presentation.downloads

import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadStorageConfig
import com.streamvault.domain.model.TorrentCacheStatus

/**
 * UI state for the Downloads screen.
 */
data class DownloadsUiState(
    val downloads: List<DownloadItem> = emptyList(),
    val isLoading: Boolean = true,
    val storageConfig: DownloadStorageConfig = DownloadStorageConfig(),
    val torrentCacheStatus: TorrentCacheStatus? = null,
    val isClearingTorrentCache: Boolean = false,
    val showClearTorrentCacheConfirm: Boolean = false,
    val userMessage: String? = null,
    val deleteConfirmItem: DownloadItem? = null,
    /** Finished downloads whose file cannot be found right now. */
    val missingFileIds: Set<String> = emptySet(),
    /** The protected download waiting for the parental PIN. */
    val pinItem: DownloadItem? = null,
    val pinError: String? = null,
    val playbackToStart: com.streamvault.core.navigation.PlayerNavigationRequest? = null
)
