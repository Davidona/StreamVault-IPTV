package com.streamvault.data.manager

import android.os.Environment
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.DownloadEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.remote.xtream.XtreamStreamUrlResolver
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadRequest
import com.streamvault.domain.model.DownloadSourceType
import com.streamvault.domain.model.DownloadStatus
import com.streamvault.domain.model.Result
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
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

/** Asking for a title that is already listed must not add a second row. */
@RunWith(RobolectricTestRunner::class)
class DownloadDuplicateTest {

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
            movieDao = database.movieDao(),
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
    fun `the same movie is listed once until its download fails or its file is gone`() = runBlocking {
        val request = DownloadRequest(
            providerId = 1L,
            contentType = DownloadContentType.MOVIE,
            contentId = 5L,
            contentName = "Movie",
            streamUrl = server.url("/movie.mp4").toString()
        )

        val first = (manager.enqueueDownload(request) as Result.Success).data
        val second = (manager.enqueueDownload(request) as Result.Success).data

        assertThat(second.id).isEqualTo(first.id)
        assertThat(first.alreadyListed).isFalse()
        assertThat(second.alreadyListed).isTrue()
        assertThat(database.downloadDao().getAll().first()).hasSize(1)

        manager.cancelDownload(first.id)
        val third = (manager.enqueueDownload(request) as Result.Success).data

        assertThat(third.alreadyListed).isFalse()
        assertThat(database.downloadDao().getAll().first()).hasSize(2)
    }
}
