package com.streamvault.data.manager

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.StreamVaultDatabase
import com.streamvault.data.local.entity.DownloadEntity
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.remote.xtream.XtreamStreamUrlResolver
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadFailureReasonCodes
import com.streamvault.domain.model.DownloadSourceType
import com.streamvault.domain.model.DownloadStatus
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** This module's tests have no FileProvider in the manifest. */
@Implements(FileProvider::class)
class FileUriProvider {
    companion object {
        @JvmStatic
        @Implementation
        fun getUriForFile(@Suppress("UNUSED_PARAMETER") context: Context, @Suppress("UNUSED_PARAMETER") authority: String, file: File): Uri =
            Uri.fromFile(file)
    }
}

/** A refusal that can pass must not cost the bytes already downloaded. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [FileUriProvider::class], instrumentedPackages = ["androidx.core.content"])
class DownloadPartialFileTest {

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
    fun `a 403 on resume keeps the partial file and schedules a retry`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403))
        val partial = File(downloadDir, "Movie.mp4").apply { writeBytes(ByteArray(64)) }
        database.downloadDao().insert(
            DownloadEntity(
                id = "movie",
                providerId = 1L,
                contentType = DownloadContentType.MOVIE,
                contentId = 1L,
                contentName = "Movie",
                streamUrl = server.url("/movie.mp4").toString(),
                sourceType = DownloadSourceType.DIRECT_URL.name,
                outputUri = "file://${partial.absolutePath}",
                outputDisplayPath = partial.absolutePath,
                bytesWritten = 64L,
                totalBytes = 128L,
                supportsResume = true
            )
        )

        manager.recoverInterruptedDownloads()

        assertThat(server.takeRequest(5, TimeUnit.SECONDS)?.getHeader("Range")).isEqualTo("bytes=64-")
        val row = withTimeout(5_000) {
            database.downloadDao().getById("movie").filterNotNull().first { it.retryCount == 1 }
        }
        assertThat(row.status).isEqualTo(DownloadStatus.PAUSED)
        assertThat(row.bytesWritten).isEqualTo(64L)
        assertThat(partial.length()).isEqualTo(64L)
    }

    @Test
    fun `an error page answered to a resume keeps the partial file`() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html>Max connections</html>"))
        val partial = File(downloadDir, "Movie.mp4").apply { writeBytes(ByteArray(64)) }
        database.downloadDao().insert(
            DownloadEntity(
                id = "movie",
                providerId = 1L,
                contentType = DownloadContentType.MOVIE,
                contentId = 1L,
                contentName = "Movie",
                streamUrl = server.url("/movie.mp4").toString(),
                sourceType = DownloadSourceType.DIRECT_URL.name,
                outputUri = "file://${partial.absolutePath}",
                outputDisplayPath = partial.absolutePath,
                bytesWritten = 64L,
                totalBytes = 128L,
                supportsResume = true
            )
        )

        manager.recoverInterruptedDownloads()

        val row = withTimeout(5_000) {
            database.downloadDao().getById("movie").filterNotNull().first { it.retryCount == 1 }
        }
        assertThat(row.status).isEqualTo(DownloadStatus.PAUSED)
        assertThat(row.failureReason).isEqualTo(DownloadFailureReasonCodes.NOT_A_VIDEO)
        assertThat(row.bytesWritten).isEqualTo(64L)
        assertThat(partial.length()).isEqualTo(64L)
    }

    @Test
    fun `a replaced file is downloaded again from the start`() = runBlocking {
        // With If-Range the server answers a changed file with all of it.
        server.enqueue(MockResponse().setHeader("ETag", "\"new\"").setBody("short new"))
        val partial = File(downloadDir, "Movie.mp4").apply { writeBytes(ByteArray(64)) }
        DownloadValidatorStore(context.filesDir).put("movie", "\"old\"")
        insertPartialMovie(partial)

        manager.recoverInterruptedDownloads()

        assertThat(server.takeRequest(5, TimeUnit.SECONDS)?.getHeader("If-Range")).isEqualTo("\"old\"")
        val row = withTimeout(5_000) {
            database.downloadDao().getById("movie").filterNotNull().first { it.status == DownloadStatus.COMPLETED }
        }
        assertThat(File(row.outputDisplayPath!!).readText()).isEqualTo("short new")
        assertThat(row.bytesWritten).isEqualTo(9L)
    }

    @Test
    fun `the etag of a broken transfer is kept for the resume`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setHeader("ETag", "\"v1\"")
                .setHeader("Accept-Ranges", "bytes")
                .setBody("x".repeat(100_000))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        )
        database.downloadDao().insert(
            DownloadEntity(
                id = "movie",
                providerId = 1L,
                contentType = DownloadContentType.MOVIE,
                contentId = 1L,
                contentName = "Movie",
                streamUrl = server.url("/movie.mp4").toString(),
                sourceType = DownloadSourceType.DIRECT_URL.name
            )
        )

        manager.recoverInterruptedDownloads()

        withTimeout(5_000) {
            database.downloadDao().getById("movie").filterNotNull().first { it.retryCount == 1 }
        }
        assertThat(DownloadValidatorStore(context.filesDir).get("movie")).isEqualTo("\"v1\"")
    }

    private suspend fun insertPartialMovie(partial: File) {
        database.downloadDao().insert(
            DownloadEntity(
                id = "movie",
                providerId = 1L,
                contentType = DownloadContentType.MOVIE,
                contentId = 1L,
                contentName = "Movie",
                streamUrl = server.url("/movie.mp4").toString(),
                sourceType = DownloadSourceType.DIRECT_URL.name,
                outputUri = "file://${partial.absolutePath}",
                outputDisplayPath = partial.absolutePath,
                bytesWritten = 64L,
                totalBytes = 128L,
                supportsResume = true
            )
        )
    }

    @Test
    fun `a playlist address fails at once without a request`() = runBlocking {
        database.downloadDao().insert(
            DownloadEntity(
                id = "hls",
                providerId = 1L,
                contentType = DownloadContentType.MOVIE,
                contentId = 1L,
                contentName = "Movie",
                streamUrl = server.url("/movie.m3u8").toString(),
                sourceType = DownloadSourceType.DIRECT_URL.name
            )
        )

        manager.recoverInterruptedDownloads()

        val row = withTimeout(5_000) {
            database.downloadDao().getById("hls").filterNotNull().first { it.status == DownloadStatus.FAILED }
        }
        assertThat(row.failureReason).isEqualTo(DownloadFailureReasonCodes.STREAM_ONLY)
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun `only empty replies and readable text are refused as video`() {
        val mp4 = byteArrayOf(0, 0, 0, 24) + "ftypmp42".toByteArray()
        for (type in listOf(null, "video/mp4", "application/octet-stream", "text/plain", "text/html")) {
            assertThat(isVideoReply(type, mp4)).isTrue()
        }
        assertThat(isVideoReply(null, "movie bytes".toByteArray())).isTrue()
        assertThat(isVideoReply("video/mp4", ByteArray(0))).isFalse()
        assertThat(isVideoReply("text/plain", "Account expired".toByteArray())).isFalse()
        assertThat(isVideoReply("application/json", "Account expired".toByteArray())).isFalse()
        for (body in listOf("<!DOCTYPE html>", " {\"error\":1}", "#EXTM3U\n#EXTINF:1,", "\uFEFF<?xml ?>")) {
            assertThat(isVideoReply("application/octet-stream", body.toByteArray())).isFalse()
            assertThat(isVideoReply("video/mp4", body.toByteArray())).isFalse()
        }
    }
}
