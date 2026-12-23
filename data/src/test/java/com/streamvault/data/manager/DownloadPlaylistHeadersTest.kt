package com.streamvault.data.manager

import android.os.Environment
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.dao.MovieDao
import com.streamvault.data.local.entity.DownloadEntity
import com.streamvault.data.local.entity.MovieEntity
import com.streamvault.data.parser.M3uParser
import com.streamvault.data.parser.M3uPlaybackMetadataCodec
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.remote.xtream.XtreamStreamUrlResolver
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadFailureReasonCodes
import com.streamvault.domain.model.DownloadStatus
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Downloading a playlist movie sends its headers, and refuses one that is DRM protected. */
@RunWith(RobolectricTestRunner::class)
class DownloadPlaylistHeadersTest {

    private val context = RuntimeEnvironment.getApplication()
    private val movieDao = mock<MovieDao>()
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
            movieDao = movieDao,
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
    fun `the request carries the entry's User-Agent and Referer`() = runBlocking {
        server.enqueue(MockResponse().setBody("video"))
        givenMovie(
            "#EXTVLCOPT:http-user-agent=PlaylistAgent",
            "#EXTVLCOPT:http-referrer=https://panel.example/"
        )

        manager.recoverInterruptedDownloads()

        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertThat(request.getHeader("User-Agent")).isEqualTo("PlaylistAgent")
        assertThat(request.getHeader("Referer")).isEqualTo("https://panel.example/")
    }

    @Test
    fun `a DRM protected movie is refused`() = runBlocking {
        givenMovie(
            "#KODIPROP:inputstream.adaptive.license_type=org.w3.clearkey",
            "#KODIPROP:inputstream.adaptive.license_key=00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100"
        )

        manager.recoverInterruptedDownloads()

        val failed = withTimeout(5_000) {
            database.downloadDao().getById("movie").first { it?.status == DownloadStatus.FAILED }
        }
        assertThat(failed?.failureReason).isEqualTo(DownloadFailureReasonCodes.DRM_PROTECTED)
        assertThat(server.requestCount).isEqualTo(0)
    }

    private suspend fun givenMovie(vararg directives: String) {
        val url = server.url("/movie.mp4").toString()
        val playlist = (listOf("#EXTM3U", "#EXTINF:-1,Movie") + directives + url).joinToString("\n")
        val entry = M3uParser().parse(playlist.byteInputStream()).entries.single()
        whenever(movieDao.getById(any())).thenReturn(
            MovieEntity(
                id = 5L,
                streamId = 50L,
                name = "Movie",
                streamUrl = url,
                providerId = 1L,
                playbackMetadataJson = M3uPlaybackMetadataCodec.encode(entry.playbackMetadata!!)
            )
        )
        database.downloadDao().insert(
            DownloadEntity(
                id = "movie",
                providerId = 1L,
                contentType = DownloadContentType.MOVIE,
                contentId = 5L,
                contentName = "Movie",
                streamUrl = url
            )
        )
    }
}
