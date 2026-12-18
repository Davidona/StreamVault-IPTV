package com.streamvault.player.timeshift

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.util.LivePlaybackByteTap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Review PLAYER-10: chunk duration and rotation are driven by the injected monotonic clock, never by
 * the wall clock, so an NTP/DVB clock jump cannot collapse or stall the rewind window.
 */
@RunWith(RobolectricTestRunner::class)
class ProgressiveTimeshiftClockTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val server = MockWebServer()
    private val clockMs = AtomicLong(1_000_000L)
    private val manager = DefaultLiveTimeshiftManager(
        context,
        OkHttpClient(),
        LivePlaybackByteTap()
    ) { clockMs.get() }

    @Before
    fun setUp() {
        // 16 TS packets over ~2.5 s of real time: longer than the 2 s rotation interval in wall-clock terms.
        val body = Buffer().write(ByteArray(188 * 16) { 0x47 })
        server.enqueue(MockResponse().setBody(body).throttleBody(188, 150, TimeUnit.MILLISECONDS))
        server.start()
    }

    @After
    fun tearDown() {
        runBlocking { manager.close() }
        server.shutdown()
    }

    private suspend fun start() = manager.startSession(
        StreamInfo(url = server.url("/live.ts").toString(), streamType = StreamType.MPEG_TS),
        channelKey = "clock",
        config = TimeshiftConfig(enabled = true, depthMinutes = 15)
    )

    @Test
    fun `frozen monotonic clock never rotates or ages a chunk regardless of real elapsed time`() = runBlocking {
        start()
        // The response ends after ~2.5 s of real time; the clock never moved, so the whole stream is one chunk
        // finalised at end-of-stream with the minimum duration.
        withTimeout(20_000L) { while (manager.capturedTotalMs() <= 0L) delay(50L) }

        assertThat(manager.capturedTotalMs()).isLessThan(100L)
    }

    @Test
    fun `chunk duration follows the injected monotonic clock`() = runBlocking {
        start()
        withTimeout(20_000L) { while (server.requestCount < 1) delay(20L) }
        delay(400L)
        clockMs.addAndGet(5_000L) // 5 s of monotonic time passes while the stream is flowing

        withTimeout(20_000L) { while (manager.capturedTotalMs() < 5_000L) delay(50L) }

        assertThat(manager.capturedTotalMs()).isAtLeast(5_000L)
    }
}
