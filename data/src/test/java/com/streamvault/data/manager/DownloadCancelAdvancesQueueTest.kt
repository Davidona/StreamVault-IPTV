package com.streamvault.data.manager

import android.os.Environment
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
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

/** Cancelling the running download must start the next PENDING one, exactly once. */
@RunWith(RobolectricTestRunner::class)
class DownloadCancelAdvancesQueueTest {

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
            enqueue(MockResponse().setBody("x").setHeadersDelay(60, TimeUnit.SECONDS))
            enqueue(MockResponse().setBody("second"))
            enqueue(MockResponse().setBody("third"))
            start()
        }
        downloadDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "StreamVault")
            .apply { mkdirs() }
        val preferences = mock<PreferencesRepository> {
            on { downloadTreeUri } doReturn flowOf(null)
            on { pauseDownloadsDuringPlayback } doReturn MutableStateFlow(false)
        }
        manager = DownloadManagerImpl(
            context = context,
            downloadDao = database.downloadDao(),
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
        runCatching { server.shutdown() }
        database.close()
        downloadDir.deleteRecursively()
    }

    @Test
    fun `cancelling the running download starts the next pending one once`() = runBlocking {
        listOf("first", "second", "third").forEachIndexed { index, id ->
            database.downloadDao().insert(
                DownloadEntity(
                    id = id,
                    providerId = 1L,
                    contentType = DownloadContentType.MOVIE,
                    contentId = index + 1L,
                    contentName = id,
                    streamUrl = server.url("/$id.mp4").toString(),
                    sourceType = DownloadSourceType.DIRECT_URL.name,
                    createdAt = index + 1L
                )
            )
        }
        manager.recoverInterruptedDownloads()
        assertThat(server.takeRequest(5, TimeUnit.SECONDS)?.path).isEqualTo("/first.mp4")

        manager.cancelDownload("first")

        assertThat(server.takeRequest(5, TimeUnit.SECONDS)?.path).isEqualTo("/second.mp4")
        assertThat(database.downloadDao().getByIdOnce("first")?.status).isEqualTo(DownloadStatus.CANCELLED)
        // The third starts only after the second finished (one transfer at a time, in order),
        // and no request is ever repeated.
        assertThat(server.takeRequest(5, TimeUnit.SECONDS)?.path).isEqualTo("/third.mp4")
        Thread.sleep(500)
        assertThat(server.requestCount).isEqualTo(3)
    }
}
