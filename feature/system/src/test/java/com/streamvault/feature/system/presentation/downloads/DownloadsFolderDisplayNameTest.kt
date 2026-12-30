package com.streamvault.feature.system.presentation.downloads

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.manager.TorrentCacheManager
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadRequest
import com.streamvault.domain.model.DownloadStorageConfig
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.TorrentCacheClearResult
import com.streamvault.domain.model.TorrentCacheStatus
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
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.P])
@OptIn(ExperimentalCoroutinesApi::class)
class DownloadsFolderDisplayNameTest {
    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val treeUri: Uri =
        Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AMovies")

    private class Recorder : DownloadManager {
        val storageUpdates = mutableListOf<Pair<String?, String?>>()
        override fun observeAllDownloads(): Flow<List<DownloadItem>> = MutableStateFlow(emptyList())
        override fun observeDownload(id: String): Flow<DownloadItem?> = flowOf(null)
        override fun observeStorageState(): Flow<DownloadStorageConfig> = MutableStateFlow(DownloadStorageConfig())
        override suspend fun enqueueDownload(request: DownloadRequest): Result<DownloadItem> = Result.error("unused")
        override suspend fun resumeDownload(id: String): Result<Unit> = Result.Success(Unit)
        override suspend fun recoverInterruptedDownloads(): Result<Int> = Result.Success(0)
        override suspend fun cancelDownload(id: String): Result<Unit> = Result.Success(Unit)
        override fun onPlaybackStarted() = Unit
        override fun onPlaybackStopped() = Unit
        override suspend fun deleteDownload(id: String): Result<Unit> = Result.Success(Unit)
        override suspend fun updateStorageConfig(treeUri: String?, displayName: String?): Result<DownloadStorageConfig> {
            storageUpdates += treeUri to displayName
            return Result.Success(DownloadStorageConfig())
        }
    }

    private fun viewModel(recorder: Recorder, resolver: ContentResolver): DownloadsViewModel {
        val application = mock<Context>()
        whenever(application.contentResolver).thenReturn(resolver)
        return DownloadsViewModel(
            downloadManager = recorder,
            torrentCacheManager = object : TorrentCacheManager {
                override suspend fun getStatus() = TorrentCacheStatus(0L, 1L, null, 0)
                override suspend fun clearCache() = TorrentCacheClearResult.CLEARED
            },
            application = application,
            downloadServiceStarter = object : SystemDownloadServiceStarter {
                override fun startDownloadService() = Unit
            },
            parentalAccess = mock {
                on { level } doReturn flowOf(0)
                onBlocking { listableDownloads(any(), any()) } doAnswer { it.getArgument(0) }
            }
        )
    }

    @Test
    fun `display name is read from the tree root document not the tree uri`() = runTest {
        val recorder = Recorder()
        val resolver = mock<ContentResolver>()
        val cursor = mock<Cursor>()
        whenever(resolver.query(any(), any(), anyOrNull(), anyOrNull(), anyOrNull())).thenReturn(cursor)
        whenever(cursor.moveToFirst()).thenReturn(true)
        whenever(cursor.getColumnIndex("_display_name")).thenReturn(0)
        whenever(cursor.getString(0)).thenReturn("Movies")

        viewModel(recorder, resolver).onFolderSelected(treeUri)
        advanceUntilIdle()

        val queried = argumentCaptor<Uri>()
        verify(resolver).query(queried.capture(), any(), anyOrNull(), anyOrNull(), anyOrNull())
        assertThat(queried.firstValue.toString()).contains("/document/")
        assertThat(queried.firstValue.toString()).isNotEqualTo(treeUri.toString())
        assertThat(recorder.storageUpdates).containsExactly(treeUri.toString() to "Movies")
    }

    @Test
    fun `missing cursor row stores the folder with a null name`() = runTest {
        val recorder = Recorder()
        val resolver = mock<ContentResolver>()
        val cursor = mock<Cursor>()
        whenever(resolver.query(any(), any(), anyOrNull(), anyOrNull(), anyOrNull())).thenReturn(cursor)
        whenever(cursor.moveToFirst()).thenReturn(false)

        viewModel(recorder, resolver).onFolderSelected(treeUri)
        advanceUntilIdle()

        assertThat(recorder.storageUpdates).containsExactly(treeUri.toString() to null)
    }

    @Test
    fun `query failure still stores the folder with a null name`() = runTest {
        val recorder = Recorder()
        val resolver = mock<ContentResolver>()
        whenever(resolver.query(any(), any(), anyOrNull(), anyOrNull(), anyOrNull()))
            .thenThrow(SecurityException("revoked"))

        viewModel(recorder, resolver).onFolderSelected(treeUri)
        advanceUntilIdle()

        assertThat(recorder.storageUpdates).containsExactly(treeUri.toString() to null)
    }

    @Test
    fun `a uri that is not a tree uri yields no name but is still stored`() = runTest {
        val recorder = Recorder()
        val resolver = mock<ContentResolver>()
        val plain = Uri.parse("content://media/external/file/1")

        viewModel(recorder, resolver).onFolderSelected(plain)
        advanceUntilIdle()

        assertThat(recorder.storageUpdates).containsExactly(plain.toString() to null)
    }
}
