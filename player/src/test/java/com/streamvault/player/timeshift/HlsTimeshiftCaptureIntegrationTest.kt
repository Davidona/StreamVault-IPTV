package com.streamvault.player.timeshift

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.util.LivePlaybackByteTap
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Review 05#14/#15 end to end: a live HLS playlist whose discontinuity sequence changes on every
 * poll. Capture starts near the live edge, fetches each segment once, and the snapshot is a
 * playlist over the captured files (nothing is copied).
 */
@RunWith(RobolectricTestRunner::class)
class HlsTimeshiftCaptureIntegrationTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val server = MockWebServer()
    private val playlistPolls = AtomicInteger()
    private val segmentRequests = ConcurrentHashMap<String, AtomicInteger>()
    private val manager = DefaultLiveTimeshiftManager(context, OkHttpClient(), LivePlaybackByteTap())

    @After
    fun tearDown() {
        runBlocking { manager.close() }
        server.shutdown()
    }

    @Test
    fun `capture dedupes across discontinuity sequence changes and snapshots by reference`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.startsWith("/live.m3u8")) {
                    val poll = playlistPolls.getAndIncrement()
                    return MockResponse().setBody(playlist(firstSequence = 100L + poll, discontinuitySequence = poll.toLong()))
                }
                segmentRequests.computeIfAbsent(path) { AtomicInteger() }.incrementAndGet()
                return MockResponse().setBody(Buffer().write(ByteArray(188) { 0x47 }))
            }
        }
        server.start()

        manager.startSession(
            StreamInfo(url = server.url("/live.m3u8").toString(), streamType = StreamType.HLS),
            channelKey = "integration",
            config = TimeshiftConfig(enabled = true, depthMinutes = 15)
        )
        withTimeout(20_000L) {
            while (playlistPolls.get() < 4 || manager.capturedTotalMs() < 12_000L) delay(50L)
        }

        // Live edge first pass: 3 target durations (3 x 2 s) of the 10-segment window, not all of it.
        assertThat(segmentRequests.keys).doesNotContain("/seg-100.ts")
        assertThat(segmentRequests.keys).contains("/seg-107.ts")
        assertThat(segmentRequests.values.map { it.get() }.toSet()).containsExactly(1)

        val snapshot = manager.createSnapshot()!!
        val index = File(URI(snapshot.url))
        val snapshotDir = index.parentFile!!
        assertThat(snapshotDir.listFiles()!!.map { it.name }).containsExactly("index.m3u8")
        val segmentLines = index.readLines().filter { it.startsWith("file:") }
        assertThat(segmentLines).isNotEmpty()
        segmentLines.forEach { line ->
            val file = File(URI(line))
            assertThat(file.exists()).isTrue()
            assertThat(file.parentFile).isEqualTo(snapshotDir.parentFile)
        }
        assertThat(snapshot.capturedEndMs).isAtLeast(snapshot.durationMs)
        // Every new poll moved to a new discontinuity sequence, so consecutive segments are split.
        assertThat(index.readLines()).contains("#EXT-X-DISCONTINUITY")
    }

    private fun playlist(firstSequence: Long, discontinuitySequence: Long): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:3")
        appendLine("#EXT-X-TARGETDURATION:2")
        appendLine("#EXT-X-MEDIA-SEQUENCE:$firstSequence")
        appendLine("#EXT-X-DISCONTINUITY-SEQUENCE:$discontinuitySequence")
        for (sequence in firstSequence until firstSequence + 10) {
            // A boundary right before the newest segment slides out on the next poll.
            if (sequence == firstSequence + 9) appendLine("#EXT-X-DISCONTINUITY")
            appendLine("#EXTINF:2.0,")
            appendLine("seg-$sequence.ts")
        }
    }
}
