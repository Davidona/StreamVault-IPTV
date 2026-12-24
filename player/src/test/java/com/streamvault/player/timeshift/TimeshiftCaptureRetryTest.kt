package com.streamvault.player.timeshift

import android.content.ComponentCallbacks2
import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.util.LivePlaybackByteTap
import java.io.File
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** A capture that failed is started again a few times, spaced out, and only while that can help. */
@RunWith(RobolectricTestRunner::class)
class TimeshiftCaptureRetryTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val server = MockWebServer()
    private val playlistRequests = AtomicInteger()
    private val playlistSequence = AtomicInteger(100)
    @Volatile private var broken = false
    @Volatile private var noVariants = false
    @Volatile private var playing = false
    @Volatile private var clockSkipMs = 0L
    private var manager: DefaultLiveTimeshiftManager? = null

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.startsWith("/other.m3u8")) return MockResponse().setBody(playlist(1))
                if (!path.startsWith("/live.m3u8")) {
                    return MockResponse().setBody(Buffer().write(ByteArray(188) { 0x47 }))
                }
                playlistRequests.incrementAndGet()
                return when {
                    broken -> MockResponse().setResponseCode(500)
                    noVariants -> MockResponse().setBody("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n")
                    else -> MockResponse().setBody(playlist(playlistSequence.getAndIncrement()))
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        runBlocking { manager?.close() }
        server.shutdown()
    }

    @Test
    fun `capture starts again after a failure`() = runBlocking {
        broken = true
        val manager = start(delaysMs = listOf(1_000L))
        awaitStatus(manager, LiveTimeshiftStatus.FAILED)

        broken = false

        awaitStatus(manager, LiveTimeshiftStatus.LIVE)
        assertThat(manager.capturedTotalMs()).isGreaterThan(0L)
    }

    @Test
    fun `retries stop at the limit`() = runBlocking {
        broken = true
        val manager = start(delaysMs = listOf(20L, 20L, 20L))

        withTimeout(20_000L) { while (playlistRequests.get() < 4) delay(20L) }
        delay(500L)

        assertThat(playlistRequests.get()).isEqualTo(4)
        assertThat(manager.state.value.status).isEqualTo(LiveTimeshiftStatus.FAILED)
    }

    @Test
    fun `a long enough healthy capture earns the retries again`() = runBlocking {
        val manager = start(delaysMs = listOf(1_000L), healthyCaptureMs = 4_000L)
        failAndRecover(manager)
        val capturedMs = manager.capturedTotalMs()
        withTimeout(20_000L) { while (manager.capturedTotalMs() < capturedMs + 6_000L) delay(50L) }

        failAndRecover(manager)

        awaitStatus(manager, LiveTimeshiftStatus.LIVE)
    }

    @Test
    fun `a failure soon after a retry counts towards the limit`() = runBlocking {
        val manager = start(delaysMs = listOf(1_000L), healthyCaptureMs = 60 * 60_000L)
        failAndRecover(manager)
        awaitStatus(manager, LiveTimeshiftStatus.LIVE)

        broken = true
        awaitStatus(manager, LiveTimeshiftStatus.FAILED)
        val requests = playlistRequests.get()
        delay(1_500L)

        assertThat(playlistRequests.get()).isEqualTo(requests)
    }

    @Test
    fun `a stream that cannot be captured is not tried again`() = runBlocking {
        noVariants = true
        val manager = start(delaysMs = listOf(20L, 20L, 20L))

        awaitStatus(manager, LiveTimeshiftStatus.FAILED)
        delay(500L)

        assertThat(playlistRequests.get()).isEqualTo(1)
    }

    @Test
    fun `lost storage is not tried again`() = runBlocking {
        val manager = start(delaysMs = listOf(20L, 20L, 20L))
        awaitStatus(manager, LiveTimeshiftStatus.LIVE)
        // A plain file where the session folder was: the next segment cannot be written.
        val sessionDir = File(context.cacheDir, "timeshift").listFiles()!!.single()
        sessionDir.deleteRecursively()
        sessionDir.writeText("")

        awaitStatus(manager, LiveTimeshiftStatus.FAILED)
        val requests = playlistRequests.get()
        delay(500L)

        assertThat(playlistRequests.get()).isEqualTo(requests)
    }

    @Test
    fun `no retry after rewind is stopped`() = assertNoRetryAfter { it.stopSession() }

    @Test
    fun `no retry after the manager is closed`() = assertNoRetryAfter { it.close() }

    @Test
    fun `no retry after a channel change`() = assertNoRetryAfter {
        it.startSession(
            StreamInfo(url = server.url("/other.m3u8").toString(), streamType = StreamType.HLS),
            channelKey = "other",
            config = TimeshiftConfig(enabled = true, depthMinutes = 15)
        )
    }

    @Test
    fun `a retry waits while the app is left paused in the background`() = runBlocking {
        broken = true
        val manager = start(delaysMs = listOf(500L))
        awaitStatus(manager, LiveTimeshiftStatus.FAILED)
        manager.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        clockSkipMs = 5 * 60_000L
        broken = false

        delay(1_200L)
        assertThat(playlistRequests.get()).isEqualTo(1)

        playing = true
        awaitStatus(manager, LiveTimeshiftStatus.LIVE)
    }

    @Test
    fun `a watched snapshot survives a retry`() = runBlocking {
        val manager = start(delaysMs = listOf(1_000L))
        withTimeout(20_000L) { while (manager.capturedTotalMs() < 6_000L) delay(50L) }
        val snapshot = manager.createSnapshot()!!
        manager.setPlayerReadingLive(false)
        val capturedMs = manager.capturedTotalMs()

        failAndRecover(manager)
        withTimeout(20_000L) { while (manager.capturedTotalMs() < capturedMs + 4_000L) delay(50L) }

        val segments = File(URI(snapshot.url)).readLines().filter { it.startsWith("file:") }
        assertThat(segments).isNotEmpty()
        segments.forEach { assertThat(File(URI(it)).exists()).isTrue() }
        assertThat(manager.state.value.bufferReleased).isFalse()
    }

    private fun assertNoRetryAfter(end: suspend (DefaultLiveTimeshiftManager) -> Unit) = runBlocking {
        broken = true
        val manager = start(delaysMs = listOf(1_000L))
        awaitStatus(manager, LiveTimeshiftStatus.FAILED)

        end(manager)
        delay(1_500L)

        assertThat(playlistRequests.get()).isEqualTo(1)
    }

    /** Fails the running capture and lets the next run succeed. */
    private suspend fun failAndRecover(manager: DefaultLiveTimeshiftManager) {
        awaitStatus(manager, LiveTimeshiftStatus.LIVE)
        broken = true
        awaitStatus(manager, LiveTimeshiftStatus.FAILED)
        broken = false
        awaitStatus(manager, LiveTimeshiftStatus.LIVE)
    }

    private suspend fun awaitStatus(manager: DefaultLiveTimeshiftManager, status: LiveTimeshiftStatus) {
        withTimeout(20_000L) { manager.state.first { it.status == status } }
    }

    /** One failed poll ends a capture run here, so failures come quickly. */
    private suspend fun start(
        delaysMs: List<Long>,
        healthyCaptureMs: Long = 5 * 60_000L
    ): DefaultLiveTimeshiftManager {
        val created = DefaultLiveTimeshiftManager(
            context,
            OkHttpClient(),
            LivePlaybackByteTap(),
            isPlayerPlaying = { playing },
            retryPolicy = TimeshiftCaptureRetryPolicy(
                delaysMs = delaysMs,
                healthyCaptureMs = healthyCaptureMs,
                maxConsecutiveErrors = 0,
                blockedRecheckMs = 50L
            ),
            monotonicClockMs = { System.nanoTime() / 1_000_000L + clockSkipMs }
        )
        manager = created
        created.startSession(
            StreamInfo(url = server.url("/live.m3u8").toString(), streamType = StreamType.HLS),
            channelKey = "retry",
            config = TimeshiftConfig(enabled = true, depthMinutes = 15)
        )
        return created
    }

    private fun playlist(firstSequence: Int): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:3")
        appendLine("#EXT-X-TARGETDURATION:2")
        appendLine("#EXT-X-MEDIA-SEQUENCE:$firstSequence")
        for (sequence in firstSequence until firstSequence + 10) {
            appendLine("#EXTINF:2.0,")
            appendLine("seg-$sequence.ts")
        }
    }
}
