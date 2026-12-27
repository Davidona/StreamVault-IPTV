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

/** "Pause downloads while playing": downloads wait while the player plays and resume when it stops. */
@RunWith(RobolectricTestRunner::class)
class DownloadPlaybackHoldTest {

    private val context = RuntimeEnvironment.getApplication()
    private lateinit var database: StreamVaultDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var server: MockWebServer
    private lateinit var downloadDir: File
    private val pauseSetting = MutableStateFlow(false)
    private lateinit var manager: DownloadManagerImpl

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, StreamVaultDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        server = MockWebServer().apply {
            repeat(8) { enqueue(MockResponse().setBody("movie bytes")) }
            start()
        }
        downloadDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "StreamVault")
            .apply { mkdirs() }
        val preferences = mock<PreferencesRepository> {
            on { downloadTreeUri } doReturn flowOf(null)
            on { pauseDownloadsDuringPlayback } doReturn pauseSetting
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
        server.shutdown()
        database.close()
        downloadDir.deleteRecursively()
    }

    @Test
    fun `setting off keeps downloading during playback`() = runBlocking {
        pauseSetting.value = false
        manager.onPlaybackStarted()
        settle()

        queueDownload()

        assertThat(server.takeRequest(5, TimeUnit.SECONDS)).isNotNull()
    }

    @Test
    fun `setting on holds the queue while playing and resumes when playback stops`() = runBlocking {
        pauseSetting.value = true
        manager.onPlaybackStarted()
        settle()

        queueDownload()
        settle()

        assertThat(server.requestCount).isEqualTo(0)
        assertThat(database.downloadDao().getByIdOnce(DOWNLOAD_ID)?.status).isEqualTo(DownloadStatus.PENDING)

        manager.onPlaybackStopped()

        assertThat(server.takeRequest(5, TimeUnit.SECONDS)).isNotNull()
    }

    @Test
    fun `turning the setting off during playback releases the hold`() = runBlocking {
        pauseSetting.value = true
        manager.onPlaybackStarted()
        settle()
        queueDownload()
        settle()
        assertThat(server.requestCount).isEqualTo(0)

        pauseSetting.value = false

        assertThat(server.takeRequest(5, TimeUnit.SECONDS)).isNotNull()
    }

    @Test
    fun `a preview on the only connection holds the queue until it closes`() = runBlocking {
        pauseSetting.value = true
        val screen = Any()
        manager.setPreviewStreaming(screen, true)
        settle()

        queueDownload()
        settle()
        assertThat(server.requestCount).isEqualTo(0)

        manager.setPreviewStreaming(screen, false)

        assertThat(server.takeRequest(5, TimeUnit.SECONDS)).isNotNull()
    }

    @Test
    fun `hold policy needs both playback and the setting`() {
        assertThat(shouldHoldDownloadsForPlayback(playerPlaying = true, pauseDuringPlaybackEnabled = true)).isTrue()
        assertThat(shouldHoldDownloadsForPlayback(playerPlaying = true, pauseDuringPlaybackEnabled = false)).isFalse()
        assertThat(shouldHoldDownloadsForPlayback(playerPlaying = false, pauseDuringPlaybackEnabled = true)).isFalse()
    }

    private suspend fun queueDownload() {
        database.downloadDao().insert(
            DownloadEntity(
                id = DOWNLOAD_ID,
                providerId = 1L,
                contentType = DownloadContentType.MOVIE,
                contentId = 2L,
                contentName = "Hold test",
                streamUrl = server.url("/movie.mp4").toString(),
                sourceType = DownloadSourceType.DIRECT_URL.name
            )
        )
        manager.recoverInterruptedDownloads()
    }

    private fun settle() = Thread.sleep(400)

    private companion object {
        const val DOWNLOAD_ID = "hold-1"
    }
}
