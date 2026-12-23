package com.streamvault.player.timeshift

import android.content.ComponentCallbacks2
import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.util.LivePlaybackByteTap
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import java.util.concurrent.TimeUnit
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
 * MPEG-TS rewind copies the player's bytes. While the player shows a snapshot nothing is published,
 * so capture reads the provider itself, and only then.
 */
@RunWith(RobolectricTestRunner::class)
class ProgressivePausedCaptureTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val server = MockWebServer()
    private var recording = false
    @Volatile private var playing = false
    @Volatile private var clockSkipMs = 0L
    private val liveSessions = LivePlaybackSessionRegistry()
    private val manager = DefaultLiveTimeshiftManager(
        context,
        OkHttpClient(),
        LivePlaybackByteTap(),
        isChannelRecording = { recording },
        liveSessions = liveSessions,
        isPlayerPlaying = { playing },
        monotonicClockMs = { System.nanoTime() / 1_000_000L + clockSkipMs }
    )

    @Before
    fun setUp() {
        val body = Buffer().write(ByteArray(188 * 600) { 0x47 })
        server.enqueue(MockResponse().setBody(body).throttleBody(188, 50, TimeUnit.MILLISECONDS))
        server.start()
    }

    @After
    fun tearDown() {
        runBlocking { manager.close() }
        server.shutdown()
    }

    private suspend fun start() = manager.startSession(
        StreamInfo(
            url = server.url("/live.ts").toString(),
            streamType = StreamType.MPEG_TS,
            playbackContentKind = PlaybackContentKind.LIVE,
            livePlaybackIdentity = LivePlaybackIdentity(providerId = 1L, channelId = 2L)
        ),
        channelKey = "paused",
        config = TimeshiftConfig(enabled = true, depthMinutes = 15)
    )

    @Test
    fun `capture reads the provider only while the player shows a snapshot`() = runBlocking {
        start()
        delay(700L)
        assertThat(server.requestCount).isEqualTo(0)

        manager.setPlayerReadingLive(false)
        withTimeout(20_000L) { while (manager.capturedTotalMs() <= 0L) delay(50L) }

        manager.setPlayerReadingLive(true)
        delay(1_000L)
        val captured = manager.capturedTotalMs()
        delay(2_500L)
        assertThat(manager.capturedTotalMs()).isEqualTo(captured)
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `no own connection while a recording of the channel is running`() = runBlocking {
        recording = true
        start()

        manager.setPlayerReadingLive(false)
        delay(1_500L)

        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun `the paused capture's connection is registered as playing until the player goes back`() = runBlocking {
        start()
        manager.setPlayerReadingLive(false)
        withTimeout(20_000L) { while (liveSessions.current.value == null) delay(50L) }
        assertThat(liveSessions.current.value?.identity).isEqualTo(LivePlaybackIdentity(1L, 2L))

        manager.setPlayerReadingLive(true)
        delay(500L)

        assertThat(liveSessions.current.value).isNull()
    }

    @Test
    fun `the registration ends when a recording of the channel takes over`() = runBlocking {
        start()
        manager.setPlayerReadingLive(false)
        withTimeout(20_000L) { while (liveSessions.current.value == null) delay(50L) }

        recording = true

        withTimeout(20_000L) { while (liveSessions.current.value != null) delay(50L) }
    }

    @Test
    fun `a channel left paused in the background stops downloading and keeps the buffer`() = runBlocking {
        start()
        manager.setPlayerReadingLive(false)
        withTimeout(20_000L) { while (manager.capturedTotalMs() <= 0L) delay(50L) }

        manager.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        delay(500L)
        // A short while away changes nothing.
        assertThat(liveSessions.current.value).isNotNull()

        clockSkipMs = 5 * 60_000L
        withTimeout(20_000L) { while (liveSessions.current.value != null) delay(50L) }
        assertThat(manager.capturedTotalMs()).isGreaterThan(0L)
    }

    @Test
    fun `background playback behind live keeps capturing`() = runBlocking {
        playing = true
        start()
        manager.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        clockSkipMs = 5 * 60_000L

        manager.setPlayerReadingLive(false)

        withTimeout(20_000L) { while (manager.capturedTotalMs() <= 0L) delay(50L) }
    }
}
