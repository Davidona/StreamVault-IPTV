package com.streamvault.data.manager

import android.os.Environment
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.DownloadEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.remote.xtream.XtreamStreamUrlResolver
import com.streamvault.domain.manager.TorrentDownloadStreamResolver
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadSourceType
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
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

/** A torrent download releases its torrent whichever way the transfer ends. */
@RunWith(RobolectricTestRunner::class)
class DownloadTorrentReleaseTest {

    private val context = RuntimeEnvironment.getApplication()
    private val events = LinkedBlockingQueue<String>()
    private var secondReleaseDelayMs = 0L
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
        server = MockWebServer().apply { start() }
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
            torrentDownloadStreamResolver = object : TorrentDownloadStreamResolver {
                override suspend fun resolve(magnetUri: String): String {
                    val file = magnetUri.substringAfterLast('=')
                    events.put("resolve $file")
                    return server.url("/$file").toString()
                }

                override fun release(outputUrl: String) {
                    if (secondReleaseDelayMs > 0L && events.any { it.startsWith("release") }) {
                        Thread.sleep(secondReleaseDelayMs)
                    }
                    events.put("release ${outputUrl.substringAfterLast('/')}")
                }
            },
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
    fun `episodes of one season pack download one after the other`() = runBlocking {
        server.enqueue(MockResponse().setBody("first"))
        server.enqueue(MockResponse().setResponseCode(404))
        insertEpisodes()

        manager.recoverInterruptedDownloads()

        assertThat(List(4) { nextEvent() })
            .containsExactly("resolve 1", "release 1", "resolve 2", "release 2")
            .inOrder()
    }

    @Test
    fun `cancelling releases the torrent`() = runBlocking {
        server.enqueue(MockResponse().setBody("x").setHeadersDelay(60, TimeUnit.SECONDS))
        server.enqueue(MockResponse().setBody("second"))
        insertEpisodes()
        manager.recoverInterruptedDownloads()
        assertThat(nextEvent()).isEqualTo("resolve 1")
        assertThat(server.takeRequest(5, TimeUnit.SECONDS)).isNotNull()

        manager.cancelDownload("episode-1")

        assertThat(nextEvent()).isEqualTo("release 1")
    }

    @Test
    fun `the next download waits until a restart from zero is over`() = runBlocking {
        val partial = File(downloadDir, "episode-1.mkv").apply { writeText("abc") }
        // A range answer that does not continue the file makes the download start again.
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-4/5").setBody("first"))
        server.enqueue(MockResponse().setBody("first"))
        server.enqueue(MockResponse().setBody("second"))
        insertEpisodes()
        val row = database.downloadDao().getByIdOnce("episode-1")!!
        database.downloadDao().update(
            row.copy(
                outputUri = "file://${partial.absolutePath}",
                outputDisplayPath = partial.absolutePath,
                bytesWritten = 3L,
                supportsResume = true
            )
        )
        secondReleaseDelayMs = 500L

        manager.recoverInterruptedDownloads()

        assertThat(List(5) { nextEvent() })
            .containsExactly("resolve 1", "resolve 1", "release 1", "release 1", "resolve 2")
            .inOrder()
    }

    private fun nextEvent(): String? = events.poll(5, TimeUnit.SECONDS)

    private suspend fun insertEpisodes() {
        (1..2).forEach { episode ->
            database.downloadDao().insert(
                DownloadEntity(
                    id = "episode-$episode",
                    providerId = 1L,
                    contentType = DownloadContentType.SERIES_EPISODE,
                    contentId = episode.toLong(),
                    contentName = "Show",
                    seasonNumber = 1,
                    episodeNumber = episode,
                    streamUrl = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&so=$episode",
                    sourceType = DownloadSourceType.TORRENT_MAGNET.name,
                    createdAt = episode.toLong()
                )
            )
        }
    }
}
