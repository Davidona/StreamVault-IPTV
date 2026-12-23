package com.streamvault.data.manager

import android.os.Environment
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.dao.DownloadDao
import com.streamvault.data.local.entity.DownloadEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.remote.xtream.XtreamStreamUrlResolver
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadSourceType
import com.streamvault.domain.model.DownloadStatus
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Losing the download host (UIDT job / foreground service) must stop running transfers. */
@RunWith(RobolectricTestRunner::class)
class DownloadHostLossTest {

    private val context = RuntimeEnvironment.getApplication()
    private lateinit var database: StreamVaultDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var server: MockWebServer
    private lateinit var downloadDir: File
    private lateinit var manager: DownloadManagerImpl

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        server = MockWebServer().apply {
            // Response headers stall so the first download is still running when the host is lost.
            enqueue(MockResponse().setBody("x").setHeadersDelay(60, TimeUnit.SECONDS))
            enqueue(MockResponse().setBody("second"))
            enqueue(MockResponse().setBody("third"))
            start()
        }
        downloadDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "StreamVault")
            .apply { mkdirs() }
        manager = newManager()
    }

    private fun newManager(dao: DownloadDao = database.downloadDao()): DownloadManagerImpl {
        val preferences = mock<PreferencesRepository> {
            on { downloadTreeUri } doReturn flowOf(null)
            on { pauseDownloadsDuringPlayback } doReturn MutableStateFlow(false)
        }
        return DownloadManagerImpl(
            context = context,
            downloadDao = dao,
            movieDao = org.mockito.kotlin.mock(),
            preferencesRepository = preferences,
            okHttpClient = OkHttpClient(),
            xtreamStreamUrlResolver = mock<XtreamStreamUrlResolver>(),
            torrentDownloadStreamResolver = { it },
            applicationScope = scope
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
        // A stalled mock response can delay shutdown; the outcome is irrelevant to the test.
        runCatching { server.shutdown() }
        database.close()
        downloadDir.deleteRecursively()
    }

    @Test
    fun `host loss cancels the active transfer and keeps it paused and resumable`() = runBlocking {
        startRunningDownload()

        val result = manager.pauseActiveForHostLoss(resumeWhenHostReturns = false)

        assertThat((result as com.streamvault.domain.model.Result.Success).data).isEqualTo(1)
        val row = database.downloadDao().getByIdOnce("first")!!
        assertThat(row.status).isEqualTo(DownloadStatus.PAUSED)
        assertThat(row.ownerId).isNull()
        // The queued second download must not start while the host is gone.
        Thread.sleep(500)
        assertThat(server.requestCount).isEqualTo(1)
        assertThat(database.downloadDao().getByIdOnce("second")?.status).isEqualTo(DownloadStatus.PENDING)

        // The user can resume it explicitly.
        manager.resumeDownload("first")
        assertThat(server.takeRequest(5, TimeUnit.SECONDS)).isNotNull()
    }

    @Test
    fun `a download the user stopped stays paused after a restart of the app`() = runBlocking {
        startRunningDownload()
        manager.pauseActiveForHostLoss(resumeWhenHostReturns = false)
        database.downloadDao().deleteById("second")

        // A new process: a new manager over the same rows.
        newManager().recoverInterruptedDownloads()

        Thread.sleep(500)
        assertThat(server.requestCount).isEqualTo(1)
        assertThat(database.downloadDao().getByIdOnce("first")?.status).isEqualTo(DownloadStatus.PAUSED)
    }

    @Test
    fun `host loss with a returning host re-queues the transfer`() = runBlocking {
        startRunningDownload()

        manager.pauseActiveForHostLoss(resumeWhenHostReturns = true)

        assertThat(database.downloadDao().getByIdOnce("first")?.status).isEqualTo(DownloadStatus.PENDING)
        Thread.sleep(500)
        assertThat(server.requestCount).isEqualTo(1)

        // The next host start recovers the queue.
        manager.recoverInterruptedDownloads()
        assertThat(server.takeRequest(5, TimeUnit.SECONDS)).isNotNull()
    }

    @Test
    fun `a job that finds its row gone does not stall the queue`() = runBlocking {
        val rows = database.downloadDao()
        var reads = 0
        // The row vanishes between the claim and the job's first look at it, as a delete can make it.
        val dao = object : DownloadDao by rows {
            override suspend fun getByIdOnce(id: String): DownloadEntity? =
                if (id == "first" && ++reads == 2) null else rows.getByIdOnce(id)
        }
        insertQueue()

        newManager(dao).recoverInterruptedDownloads()

        assertThat(server.takeRequest(5, TimeUnit.SECONDS)).isNotNull()
    }

    @Test
    fun `host loss with nothing running is a no-op`() = runBlocking {
        val result = manager.pauseActiveForHostLoss(resumeWhenHostReturns = true)

        assertThat((result as com.streamvault.domain.model.Result.Success).data).isEqualTo(0)
    }

    private suspend fun startRunningDownload() {
        insertQueue()
        manager.recoverInterruptedDownloads()
        assertThat(server.takeRequest(5, TimeUnit.SECONDS)).isNotNull()
        Thread.sleep(300)
        val running = database.downloadDao().getByIdOnce("first")
        assertWithMessage("reason=${running?.failureReason}").that(running?.status).isEqualTo(DownloadStatus.DOWNLOADING)
    }

    private suspend fun insertQueue() {
        listOf("first", "second").forEach { id ->
            database.downloadDao().insert(
                DownloadEntity(
                    id = id,
                    providerId = 1L,
                    contentType = DownloadContentType.MOVIE,
                    contentId = if (id == "first") 1L else 2L,
                    contentName = id,
                    streamUrl = server.url("/$id.mp4").toString(),
                    sourceType = DownloadSourceType.DIRECT_URL.name,
                    createdAt = if (id == "first") 1L else 2L
                )
            )
        }
    }
}
