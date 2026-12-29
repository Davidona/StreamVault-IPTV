package com.streamvault.feature.system.presentation.downloads

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.system.R
import com.streamvault.core.navigation.AppDestination
import com.streamvault.domain.model.DownloadSourceType
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadRequest
import com.streamvault.domain.model.DownloadStorageConfig
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.TorrentCacheClearResult
import com.streamvault.domain.model.TorrentCacheStatus
import com.streamvault.domain.manager.TorrentCacheManager
import com.streamvault.domain.repository.DownloadManager
import com.streamvault.feature.system.api.SystemDownloadServiceStarter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doAnswer
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.manager.ParentalPinVerifier
import com.streamvault.domain.manager.ParentalControlSessionState
import com.streamvault.domain.manager.ParentalControlManager
import com.streamvault.domain.usecase.LocalMediaParentalAccess
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.P])
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private var level = 0
    private val movies = mock<MovieRepository>()
    private val preferences = mock<SettingsPreferences> {
        on { parentalControlLevel } doAnswer { flowOf(level) }
        on { hasParentalPin } doReturn flowOf(true)
        on { protectedRecordingIds } doReturn flowOf(emptySet())
        on { protectedDownloadIds } doReturn flowOf(emptySet())
    }
    private val pinVerifier = mock<ParentalPinVerifier> {
        onBlocking { verifyParentalPin("1234") } doReturn true
    }
    private val parentalAccess by lazy {
        LocalMediaParentalAccess(
            preferences = preferences,
            pinVerifier = pinVerifier,
            parentalControlManager = ParentalControlManager(mock { on { readSessionState() } doReturn ParentalControlSessionState() }),
            movieRepository = movies,
            seriesRepository = mock(),
            channelRepository = mock(),
            categoryRepository = mock { on { getCategories(any()) } doReturn flowOf(emptyList()) }
        )
    }

    @Test
    fun protectedDownloadPlaysOnlyAfterThePin() = runTest {
        level = 1
        val item = downloadFixture("download-7").copy(outputUri = "file:///movie.mp4", contentName = "XXX night")
        val viewModel = createViewModel(RecordingDownloadManager())

        viewModel.open(item)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.pinItem).isEqualTo(item)
        assertThat(viewModel.uiState.value.playbackToStart).isNull()

        viewModel.submitPin("1234")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.pinItem).isNull()
        assertThat(viewModel.uiState.value.playbackToStart).isNotNull()
    }

    @Test
    fun confirmDeleteClearsDialogAndDeletesSelectedItem() = runTest {
        val item = downloadFixture("download-7")
        val manager = RecordingDownloadManager()
        val viewModel = createViewModel(manager)

        viewModel.showDeleteConfirm(item)
        viewModel.confirmDelete()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.deleteConfirmItem).isNull()
        assertThat(manager.deletedIds).containsExactly("download-7")
    }

    @Test
    fun clearingTheCacheSaysSoWhenItWorked() = runTest {
        val viewModel = createViewModel(RecordingDownloadManager())
        advanceUntilIdle()

        viewModel.showClearTorrentCacheConfirm()
        viewModel.confirmClearTorrentCache()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.userMessage).isEqualTo("Temporary cache cleared.")
    }

    @Test
    fun downloadWithoutAFileHasNoPlaybackRequest() {
        val viewModel = createViewModel(RecordingDownloadManager())

        assertThat(viewModel.playbackRequest(downloadFixture("missing-output"))).isNull()
    }

    @Test
    fun providerEpisodePlaysItsFileWithItsCatalogIdentity() {
        val viewModel = createViewModel(RecordingDownloadManager())

        val request = viewModel.playbackRequest(
            downloadFixture("episode").copy(
                contentType = DownloadContentType.SERIES_EPISODE,
                outputUri = "content://downloads/episode",
                seriesId = 5L,
                seasonNumber = 1,
                episodeNumber = 2
            )
        )!!

        assertThat(request.streamUrl).isEqualTo("content://downloads/episode")
        assertThat(request.contentType).isEqualTo("SERIES_EPISODE")
        assertThat(request.internalId).isEqualTo(42L)
        assertThat(request.providerId).isEqualTo(7L)
        assertThat(request.seriesId).isEqualTo(5L)
        assertThat(request.seasonNumber).isEqualTo(1)
        assertThat(request.episodeNumber).isEqualTo(2)
        assertThat(request.returnDestination).isEqualTo(AppDestination.Downloads)
    }

    @Test
    fun addonDownloadPlaysItsFileWithoutACatalogIdentity() {
        val viewModel = createViewModel(RecordingDownloadManager())

        val request = viewModel.playbackRequest(
            downloadFixture("addon").copy(
                sourceType = DownloadSourceType.DIRECT_URL,
                outputUri = "content://downloads/addon",
                seriesId = 5L
            )
        )!!

        assertThat(request.streamUrl).isEqualTo("content://downloads/addon")
        assertThat(request.internalId).isEqualTo(-1L)
        assertThat(request.providerId).isNull()
        assertThat(request.seriesId).isNull()
    }

    @Test
    fun resumeUsesSelectedIdAndPublishesMessage() = runTest {
        val manager = RecordingDownloadManager()
        val viewModel = createViewModel(manager)

        viewModel.resumeDownload(downloadFixture("download-8"))
        advanceUntilIdle()

        assertThat(manager.resumedIds).containsExactly("download-8")
        assertThat(viewModel.uiState.value.userMessage).isEqualTo("Downloads resumed")
        assertThat(serviceStarter.starts).isEqualTo(1)
    }

    @Test
    fun failedResumeReportsFailureAndDoesNotStartService() = runTest {
        val manager = RecordingDownloadManager().apply { resumeResult = Result.error("boom") }
        val viewModel = createViewModel(manager)

        viewModel.resumeDownload(downloadFixture("download-9"))
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.userMessage).isEqualTo("Could not resume")
        assertThat(serviceStarter.starts).isEqualTo(0)
    }

    @Test
    fun failedDeleteReportsFailure() = runTest {
        val manager = RecordingDownloadManager().apply { deleteResult = Result.error("boom") }
        val viewModel = createViewModel(manager)

        viewModel.deleteDownload(downloadFixture("download-10"))
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.userMessage).isEqualTo("Could not delete")
    }

    @Test
    fun aMissingFileIsReportedInsteadOfPlayed() = runTest {
        val manager = RecordingDownloadManager().apply { missingIds = setOf("gone") }
        val viewModel = createViewModel(manager)

        viewModel.open(downloadFixture("gone").copy(outputUri = "content://downloads/gone"))
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.playbackToStart).isNull()
        assertThat(viewModel.uiState.value.missingFileIds).containsExactly("gone")
        assertThat(viewModel.uiState.value.userMessage).isEqualTo("File missing")
    }

    @Test
    fun deletingAMissingFileSaysItMayStillBeOnTheDrive() = runTest {
        val manager = RecordingDownloadManager().apply { missingIds = setOf("gone") }
        val viewModel = createViewModel(manager)

        viewModel.deleteDownload(downloadFixture("gone"))
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.userMessage).isEqualTo("Could not reach the file")
    }

    @Test
    fun folderIsNotSavedWhenPermissionCannotBePersisted() = runTest {
        val manager = RecordingDownloadManager()
        val application = mock<Context>()
        val resolver = mock<android.content.ContentResolver>()
        val treeUri = Uri.parse("content://downloads/tree/movies")
        whenever(application.contentResolver).thenReturn(resolver)
        doThrow(SecurityException("no grant")).whenever(resolver).takePersistableUriPermission(any(), any())
        val viewModel = createViewModel(manager, application)

        viewModel.onFolderSelected(treeUri)
        advanceUntilIdle()

        assertThat(manager.storageUpdates).isEmpty()
        assertThat(viewModel.uiState.value.userMessage).isEqualTo("Folder access failed")
    }

    @Test
    fun folderSelectionPersistsPermissionAndDisplayName() = runTest {
        val manager = RecordingDownloadManager()
        val application = mock<Context>()
        val resolver = mock<android.content.ContentResolver>()
        val cursor = mock<Cursor>()
        val treeUri = Uri.parse("content://downloads/tree/movies")
        whenever(application.contentResolver).thenReturn(resolver)
        whenever(resolver.query(any(), any(), anyOrNull(), anyOrNull(), anyOrNull()))
            .thenReturn(cursor)
        whenever(cursor.moveToFirst()).thenReturn(true)
        whenever(cursor.getColumnIndex("_display_name")).thenReturn(0)
        whenever(cursor.getString(0)).thenReturn("Movies")
        val viewModel = createViewModel(manager, application)

        viewModel.onFolderSelected(treeUri)
        advanceUntilIdle()

        verify(resolver).takePersistableUriPermission(
            treeUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        assertThat(manager.storageUpdates).containsExactly(treeUri.toString() to "Movies")
    }

    @Test
    fun changeDownloadFolderCreatesDocumentTreeIntent() {
        val viewModel = createViewModel(RecordingDownloadManager())

        assertThat(viewModel.changeDownloadFolder().action)
            .isEqualTo("android.intent.action.OPEN_DOCUMENT_TREE")
    }

    private fun createViewModel(
        manager: RecordingDownloadManager,
        application: Context = mock()
    ): DownloadsViewModel {
        whenever(application.getString(R.string.downloads_deleted)).thenReturn("Downloads deleted")
        whenever(application.getString(R.string.downloads_resumed)).thenReturn("Downloads resumed")
        whenever(application.getString(R.string.torrent_cache_cleared)).thenReturn("Temporary cache cleared.")
        whenever(application.getString(R.string.downloads_resume_failed)).thenReturn("Could not resume")
        whenever(application.getString(R.string.downloads_delete_failed)).thenReturn("Could not delete")
        whenever(application.getString(R.string.download_folder_permission_failed)).thenReturn("Folder access failed")
        whenever(application.getString(R.string.downloads_file_missing)).thenReturn("File missing")
        whenever(application.getString(R.string.downloads_delete_file_unreachable))
            .thenReturn("Could not reach the file")
        return DownloadsViewModel(
            downloadManager = manager,
            torrentCacheManager = object : TorrentCacheManager {
                override suspend fun getStatus() = TorrentCacheStatus(
                    cachedBytes = 0L,
                    cacheLimitBytes = 8L * 1024L * 1024L * 1024L,
                    availableStorageBytes = null,
                    activeSessionCount = 0
                )

                override suspend fun clearCache() = TorrentCacheClearResult.CLEARED
            },
            application = application,
            downloadServiceStarter = serviceStarter,
            parentalAccess = parentalAccess
        )
    }

    private val serviceStarter = RecordingServiceStarter()

    private class RecordingServiceStarter : SystemDownloadServiceStarter {
        var starts = 0

        override fun startDownloadService() {
            starts++
        }
    }

    private fun downloadFixture(id: String) = DownloadItem(
        id = id,
        providerId = 7L,
        contentType = DownloadContentType.MOVIE,
        contentId = 42L,
        contentName = "Test movie",
        streamUrl = "https://example.test/movie.mp4"
    )

    private class RecordingDownloadManager : DownloadManager {
        private val downloads = MutableStateFlow<List<DownloadItem>>(emptyList())
        private val storage = MutableStateFlow(DownloadStorageConfig())
        val deletedIds = mutableListOf<String>()
        val resumedIds = mutableListOf<String>()
        val storageUpdates = mutableListOf<Pair<String?, String?>>()
        var resumeResult: Result<Unit> = Result.Success(Unit)
        var deleteResult: Result<Unit> = Result.Success(Unit)
        var missingIds: Set<String> = emptySet()

        override suspend fun findMissingFiles(): Set<String> = missingIds

        override fun observeAllDownloads(): Flow<List<DownloadItem>> = downloads

        override fun observeDownload(id: String): Flow<DownloadItem?> = flowOf(null)

        override fun observeStorageState(): Flow<DownloadStorageConfig> = storage

        override suspend fun enqueueDownload(request: DownloadRequest): Result<DownloadItem> =
            Result.error("not used")

        override suspend fun resumeDownload(id: String): Result<Unit> {
            resumedIds += id
            return resumeResult
        }

        override suspend fun recoverInterruptedDownloads(): Result<Int> = Result.Success(0)

        override suspend fun cancelDownload(id: String): Result<Unit> = Result.Success(Unit)

        override fun onPlaybackStarted() = Unit

        override fun onPlaybackStopped() = Unit

        override suspend fun deleteDownload(id: String): Result<Unit> {
            deletedIds += id
            return deleteResult
        }

        override suspend fun updateStorageConfig(
            treeUri: String?,
            displayName: String?
        ): Result<DownloadStorageConfig> {
            storageUpdates += treeUri to displayName
            return Result.Success(storage.value)
        }
    }

    @Test
    fun progressIsUnknownWithoutASize() {
        val item = downloadFixture("chunked").copy(bytesWritten = 50L)

        assertThat(downloadProgressFraction(item)).isNull()
        assertThat(downloadProgressFraction(item.copy(totalBytes = 100L))).isEqualTo(0.5f)
    }

    @Test
    fun fileSizeFormattingPreservesBinaryThresholds() {
        assertThat(formatDownloadFileSize(1023)).isEqualTo("1023 B")
        assertThat(formatDownloadFileSize(1024)).isEqualTo("1 KB")
        assertThat(formatDownloadFileSize(1024L * 1024)).isEqualTo("1 MB")
        assertThat(formatDownloadFileSize(1024L * 1024 * 1024)).isEqualTo("1 GB")
    }
}
