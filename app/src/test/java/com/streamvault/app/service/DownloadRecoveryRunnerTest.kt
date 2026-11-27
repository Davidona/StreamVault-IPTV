package com.streamvault.app.service

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadItem
import com.streamvault.domain.model.DownloadRequest
import com.streamvault.domain.model.DownloadStatus
import com.streamvault.domain.model.DownloadStorageConfig
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.DownloadManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DownloadRecoveryRunnerTest {

    @Test
    fun `nothing pending returns idle without asking for a host`() = runTest {
        val manager = FakeDownloadManager(emptyList())
        var hostRequests = 0

        val outcome = DownloadRecoveryRunner(manager, startHost = { hostRequests++; DownloadHost.NONE }).run()

        assertThat(outcome).isEqualTo(DownloadRecoveryOutcome.IDLE)
        assertThat(manager.recoveries).isEqualTo(1)
        assertThat(hostRequests).isEqualTo(0)
    }

    @Test
    fun `a started host ends the worker at once`() = runTest {
        val manager = FakeDownloadManager(listOf(item(DownloadStatus.PENDING)))

        val outcome = DownloadRecoveryRunner(manager, startHost = { DownloadHost.USER_INITIATED_JOB }).run()

        assertThat(outcome).isEqualTo(DownloadRecoveryOutcome.HOSTED_ELSEWHERE)
    }

    @Test
    fun `without a host the worker keeps the process until the queue drains`() = runTest {
        val manager = FakeDownloadManager(listOf(item(DownloadStatus.DOWNLOADING)))
        var outcome: DownloadRecoveryOutcome? = null
        launch {
            outcome = DownloadRecoveryRunner(
                manager,
                startHost = { DownloadHost.NONE },
                hostWindowMs = 60_000L,
                idleGraceMs = 1_000L
            ).run()
        }
        advanceTimeBy(10_000L)
        assertThat(outcome).isNull()

        manager.downloads.value = listOf(item(DownloadStatus.COMPLETED))
        advanceTimeBy(2_000L)

        assertThat(outcome).isEqualTo(DownloadRecoveryOutcome.DRAINED)
    }

    @Test
    fun `a queue still busy when the window ends asks to run again`() = runTest {
        val manager = FakeDownloadManager(listOf(item(DownloadStatus.PAUSED, retryCount = 1)))

        val outcome = DownloadRecoveryRunner(
            manager,
            startHost = { throw IllegalStateException("refused") },
            hostWindowMs = 5_000L
        ).run()

        assertThat(outcome).isEqualTo(DownloadRecoveryOutcome.RETRY)
    }

    private fun item(status: DownloadStatus, retryCount: Int = 0) = DownloadItem(
        id = "d1",
        providerId = 1L,
        contentType = DownloadContentType.MOVIE,
        contentId = 1L,
        contentName = "Movie",
        streamUrl = "https://example.test/movie.mp4",
        status = status,
        retryCount = retryCount
    )

    private class FakeDownloadManager(initial: List<DownloadItem>) : DownloadManager {
        val downloads = MutableStateFlow(initial)
        var recoveries = 0

        override fun observeAllDownloads(): Flow<List<DownloadItem>> = downloads
        override fun observeDownload(id: String): Flow<DownloadItem?> = MutableStateFlow(null)
        override fun observeStorageState(): Flow<DownloadStorageConfig> = MutableStateFlow(DownloadStorageConfig())
        override suspend fun enqueueDownload(request: DownloadRequest): Result<DownloadItem> = Result.error("unused")
        override suspend fun resumeDownload(id: String): Result<Unit> = Result.Success(Unit)
        override suspend fun recoverInterruptedDownloads(): Result<Int> {
            recoveries++
            return Result.Success(0)
        }
        override suspend fun cancelDownload(id: String): Result<Unit> = Result.Success(Unit)
        override fun onPlaybackStarted() = Unit
        override fun onPlaybackStopped() = Unit
        override suspend fun deleteDownload(id: String): Result<Unit> = Result.Success(Unit)
        override suspend fun updateStorageConfig(treeUri: String?, displayName: String?): Result<DownloadStorageConfig> =
            Result.Success(DownloadStorageConfig())
    }
}
