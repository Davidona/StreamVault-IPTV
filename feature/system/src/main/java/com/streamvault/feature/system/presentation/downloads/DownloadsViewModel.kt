package com.streamvault.feature.system.presentation.downloads

import com.streamvault.domain.util.runSuspendCatching
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.feature.system.R
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.navigation.PlayerNavigationRequest
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadSourceType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.TorrentCacheClearResult
import com.streamvault.domain.repository.DownloadManager
import com.streamvault.domain.manager.TorrentCacheManager
import com.streamvault.domain.usecase.LocalMediaParentalAccess
import com.streamvault.domain.usecase.ParentalPinRejection
import com.streamvault.domain.usecase.parentalPinRejection
import com.streamvault.feature.system.api.SystemDownloadServiceStarter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel

/**
 * ViewModel for the Downloads screen.
 *
 * Manages download state, playback requests, deletion, and storage folder configuration.
 */
@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val downloadManager: DownloadManager,
    private val torrentCacheManager: TorrentCacheManager,
    @param:ApplicationContext private val application: Context,
    private val downloadServiceStarter: SystemDownloadServiceStarter,
    private val parentalAccess: LocalMediaParentalAccess
) : ViewModel() {

    private val _uiState = MutableStateFlow(DownloadsUiState())
    val uiState: StateFlow<DownloadsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(downloadManager.observeAllDownloads(), parentalAccess.level) { downloads, level ->
                parentalAccess.listableDownloads(downloads, level)
            }.collect { downloads ->
                _uiState.update {
                    it.copy(downloads = downloads, isLoading = false)
                }
            }
        }

        viewModelScope.launch {
            downloadManager.observeStorageState().collect { storageConfig ->
                _uiState.update { it.copy(storageConfig = storageConfig) }
            }
        }

        refreshTorrentCacheStatus()
        refreshMissingFiles()
    }

    fun refreshMissingFiles() {
        viewModelScope.launch { findMissingFiles() }
    }

    private suspend fun findMissingFiles(): Set<String> {
        val missing = runSuspendCatching { downloadManager.findMissingFiles() }.getOrDefault(emptySet())
        _uiState.update { it.copy(missingFileIds = missing) }
        return missing
    }

    /**
     * Returns the request that plays [item]'s file in the app's player, or null if it has no file.
     */
    fun playbackRequest(item: DownloadItem): PlayerNavigationRequest? {
        val uri = item.outputUri?.takeIf { it.isNotBlank() } ?: return null
        // Only provider downloads point at the catalog, which resume and next episode need. A Stremio
        // download holds an add-on id where the provider id goes.
        val inCatalog = item.sourceType == DownloadSourceType.PROVIDER
        return PlayerNavigationRequest(
            streamUrl = uri,
            title = item.contentName,
            internalId = if (inCatalog) item.contentId else -1L,
            providerId = item.providerId.takeIf { inCatalog },
            contentType = item.contentType.name,
            artworkUrl = item.posterUrl,
            returnDestination = AppDestination.Downloads,
            seriesId = item.seriesId?.takeIf { inCatalog },
            seasonNumber = item.seasonNumber,
            episodeNumber = item.episodeNumber
        )
    }

    /** Plays [item] if its file is (still or again) there, asking for the parental PIN first when it is protected. */
    fun open(item: DownloadItem) {
        viewModelScope.launch {
            if (item.id in findMissingFiles()) {
                val message = application.getString(R.string.downloads_file_missing)
                _uiState.update { it.copy(userMessage = message) }
            } else if (parentalAccess.requiresPin(item)) {
                _uiState.update { it.copy(pinItem = item, pinError = null) }
            } else {
                _uiState.update { it.copy(playbackToStart = playbackRequest(item)) }
            }
        }
    }

    fun submitPin(pin: String) {
        val item = _uiState.value.pinItem ?: return
        viewModelScope.launch {
            if (parentalAccess.verifyPin(pin)) {
                _uiState.update {
                    it.copy(pinItem = null, pinError = null, playbackToStart = playbackRequest(item))
                }
            } else {
                val message = when (
                    val rejection = parentalPinRejection(parentalAccess.hasPin(), parentalAccess.pinLockoutRemainingMs())
                ) {
                    ParentalPinRejection.NotSet -> application.getString(R.string.downloads_pin_not_set)
                    is ParentalPinRejection.LockedOut ->
                        application.getString(R.string.downloads_pin_locked_out, rejection.remainingMinutes)
                    ParentalPinRejection.Incorrect -> application.getString(R.string.downloads_pin_incorrect)
                }
                _uiState.update { it.copy(pinError = message) }
            }
        }
    }

    fun dismissPin() {
        _uiState.update { it.copy(pinItem = null, pinError = null) }
    }

    fun playbackStarted() {
        _uiState.update { it.copy(playbackToStart = null) }
    }

    /**
     * Deletes the download [item] and sets a user message confirming deletion.
     */
    fun deleteDownload(item: DownloadItem) {
        viewModelScope.launch {
            val fileUnreachable = item.id in findMissingFiles()
            val result = downloadManager.deleteDownload(item.id)
            val message = if (result is Result.Error) {
                application.getString(R.string.downloads_delete_failed)
            } else if (fileUnreachable) {
                application.getString(R.string.downloads_delete_file_unreachable)
            } else {
                application.getString(R.string.downloads_deleted)
            }
            _uiState.update { it.copy(userMessage = message) }
        }
    }

    fun resumeDownload(item: DownloadItem) {
        viewModelScope.launch {
            val result = downloadManager.resumeDownload(item.id)
            val message = if (result is Result.Error) {
                application.getString(R.string.downloads_resume_failed)
            } else {
                // The resumed download needs the foreground service to survive leaving the app.
                runCatching { downloadServiceStarter.startDownloadService() }
                application.getString(R.string.downloads_resumed)
            }
            _uiState.update { it.copy(userMessage = message) }
        }
    }

    fun showDeleteConfirm(item: DownloadItem) {
        _uiState.update { it.copy(deleteConfirmItem = item) }
    }

    fun dismissDeleteConfirm() {
        _uiState.update { it.copy(deleteConfirmItem = null) }
    }

    fun confirmDelete() {
        val item = _uiState.value.deleteConfirmItem ?: return
        _uiState.update { it.copy(deleteConfirmItem = null) }
        deleteDownload(item)
    }

    /**
     * Returns an [Intent] with [Intent.ACTION_OPEN_DOCUMENT_TREE] to let the user pick
     * a download folder.
     */
    fun changeDownloadFolder(): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
    }

    /**
     * Handles the result from [changeDownloadFolder] after the user selects a folder.
     * Persists the [treeUri] and its display name via [DownloadManager.updateStorageConfig].
     */
    fun onFolderSelected(treeUri: Uri) {
        viewModelScope.launch {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val persisted = runCatching {
                application.contentResolver.takePersistableUriPermission(treeUri, flags)
            }.isSuccess
            if (!persisted) {
                // Without a persisted grant, downloads into this folder fail after a reboot.
                val message = application.getString(R.string.download_folder_permission_failed)
                _uiState.update { it.copy(userMessage = message) }
                return@launch
            }
            // The previous folder's grant is kept: paused or completed downloads may still live there.
            val displayName = getDisplayName(treeUri)
            downloadManager.updateStorageConfig(treeUri.toString(), displayName)
        }
    }

    /**
     * Resets the user-facing message to null.
     */
    fun clearUserMessage() {
        _uiState.update { it.copy(userMessage = null) }
    }

    fun showClearTorrentCacheConfirm() {
        if (_uiState.value.torrentCacheStatus?.activeSessionCount == 0) {
            _uiState.update { it.copy(showClearTorrentCacheConfirm = true) }
        }
    }

    fun dismissClearTorrentCacheConfirm() {
        _uiState.update { it.copy(showClearTorrentCacheConfirm = false) }
    }

    fun confirmClearTorrentCache() {
        if (_uiState.value.isClearingTorrentCache) return
        _uiState.update {
            it.copy(showClearTorrentCacheConfirm = false, isClearingTorrentCache = true)
        }
        viewModelScope.launch {
            val result = runSuspendCatching { torrentCacheManager.clearCache() }
                .getOrElse { TorrentCacheClearResult.FAILED }
            val status = runSuspendCatching { torrentCacheManager.getStatus() }.getOrNull()
            val message = when (result) {
                TorrentCacheClearResult.CLEARED -> application.getString(R.string.torrent_cache_cleared)
                TorrentCacheClearResult.PLAYBACK_ACTIVE -> application.getString(R.string.torrent_cache_active)
                TorrentCacheClearResult.FAILED -> application.getString(R.string.torrent_cache_clear_failed)
            }
            _uiState.update {
                it.copy(
                    torrentCacheStatus = status ?: it.torrentCacheStatus,
                    isClearingTorrentCache = false,
                    userMessage = message
                )
            }
        }
    }

    fun refreshTorrentCacheStatus() {
        viewModelScope.launch {
            runSuspendCatching { torrentCacheManager.getStatus() }.getOrNull()?.let { status ->
                _uiState.update { it.copy(torrentCacheStatus = status) }
            }
        }
    }

    private fun getDisplayName(uri: Uri): String? {
        return try {
            // A tree URI has no display name of its own; query the tree's root document.
            val documentUri = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
            val displayNameColumn = DocumentsContract.Document.COLUMN_DISPLAY_NAME
            application.contentResolver.query(
                documentUri,
                arrayOf(displayNameColumn),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(displayNameColumn)
                    if (index >= 0) cursor.getString(index) else null
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    override fun onCleared() {
        super.onCleared()
        viewModelScope.cancel()
    }
}
