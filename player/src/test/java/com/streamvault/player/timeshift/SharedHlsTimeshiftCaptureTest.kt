package com.streamvault.player.timeshift

import android.content.Context
import android.os.SystemClock
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.util.LivePlaybackByteTap
import com.streamvault.domain.util.livePlaybackRequestFingerprint
import com.streamvault.player.playback.effectivePlaybackRequestProperties
import java.io.File
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Review 05#5: HLS rewind with a live playback identity reads what the foreground player loaded
 * (playlists, segments, maps) from [LivePlaybackByteTap] instead of opening its own provider
 * connection. It only polls the provider while the player shows a local snapshot.
 */
@RunWith(RobolectricTestRunner::class)
class SharedHlsTimeshiftCaptureTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val server = MockWebServer()
    private val requests = CopyOnWriteArrayList<String>()
    private val tap = LivePlaybackByteTap()
    @Volatile private var recording = false
    private val manager = DefaultLiveTimeshiftManager(
        context,
        OkHttpClient(),
        tap,
        isChannelRecording = { recording },
        monotonicClockMs = { SystemClock.elapsedRealtime() }
    )
    private val identity = LivePlaybackIdentity(providerId = 1L, channelId = 2L)

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request.path.orEmpty()
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/hi.m3u8") -> MockResponse().setBody(variantPlaylist(200L, "hi"))
                    path.endsWith(".ts") -> MockResponse().setBody(okio.Buffer().write(ByteArray(188) { 0x47 }))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        runBlocking { manager.close() }
        server.shutdown()
    }

    private fun url(path: String) = server.url(path).toString()

    private val masterUrl get() = url("/master.m3u8")

    private val fingerprint
        get() = livePlaybackRequestFingerprint(masterUrl, effectivePlaybackRequestProperties(emptyMap(), null))

    /** What the player's data source does for each completed HLS load. */
    private fun playerLoads(
        path: String,
        body: ByteArray,
        isPlaylist: Boolean,
        sourceFingerprint: String = fingerprint
    ) {
        val resource = url(path)
        tap.beginHlsResource(identity, sourceFingerprint, resource, resource, isPlaylist).apply {
            publish(body, 0, body.size)
            complete()
        }
    }

    private fun masterPlaylist() = """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=500000
        lo.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=1500000
        mid.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=4000000
        hi.m3u8
    """.trimIndent()

    private fun variantPlaylist(firstSequence: Long, name: String, count: Int = 4) = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-TARGETDURATION:2")
        appendLine("#EXT-X-MEDIA-SEQUENCE:$firstSequence")
        for (sequence in firstSequence until firstSequence + count) {
            appendLine("#EXTINF:2.0,")
            appendLine("$name-$sequence.ts")
        }
    }

    private fun segment(sequence: Long) = ByteArray(188) { (sequence and 0x7F).toByte() }.also { it[0] = 0x47 }

    @Test
    fun `capture follows the player's variant from the shared tap without provider requests`() = runBlocking {
        playerLoads("/master.m3u8", masterPlaylist().toByteArray(), isPlaylist = true)
        manager.startSession(
            StreamInfo(
                url = masterUrl,
                streamType = StreamType.HLS,
                playbackContentKind = PlaybackContentKind.LIVE,
                livePlaybackIdentity = identity
            ),
            channelKey = "shared-hls",
            config = TimeshiftConfig(enabled = true, depthMinutes = 15)
        )

        // The player plays the low variant (ABR), not the median one capture would pick itself.
        withTimeout(20_000L) {
            var sequence = 100L
            while (manager.capturedTotalMs() < 6_000L) {
                playerLoads("/lo.m3u8", variantPlaylist(sequence - 3, "lo").toByteArray(), isPlaylist = true)
                playerLoads("/lo-$sequence.ts", segment(sequence), isPlaylist = false)
                sequence++
                delay(300L)
            }
        }

        assertThat(requests).isEmpty()
        val snapshot = manager.createSnapshot()!!
        val lines = File(URI(snapshot.url)).readLines()
        val files = lines.filter { it.startsWith("file:") }.map { File(URI(it)) }
        assertThat(files).isNotEmpty()
        files.forEach { file ->
            assertThat(file.exists()).isTrue()
            assertThat(file.readBytes()[0]).isEqualTo(0x47.toByte())
        }
    }

    @Test
    fun `capture follows the new variant urls of a reloaded master playlist`() = runBlocking {
        playerLoads("/master.m3u8", masterPlaylist().toByteArray(), isPlaylist = true)
        manager.startSession(
            StreamInfo(
                url = masterUrl,
                streamType = StreamType.HLS,
                playbackContentKind = PlaybackContentKind.LIVE,
                livePlaybackIdentity = identity
            ),
            channelKey = "shared-hls-new-master",
            config = TimeshiftConfig(enabled = true, depthMinutes = 15)
        )
        var sequence = 300L
        suspend fun playUntilCaptured(variant: String, capturedMs: Long) = withTimeout(20_000L) {
            while (manager.capturedTotalMs() < capturedMs) {
                playerLoads("/$variant.m3u8", variantPlaylist(sequence - 3, variant).toByteArray(), isPlaylist = true)
                playerLoads("/$variant-$sequence.ts", segment(sequence), isPlaylist = false)
                sequence++
                delay(300L)
            }
        }
        playUntilCaptured("lo", 2_000L)

        // "Go live": the player loads the master again, and it now names a new variant URL.
        playerLoads(
            "/master.m3u8",
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=500000\nlo-token2.m3u8\n".toByteArray(),
            isPlaylist = true
        )
        playUntilCaptured("lo-token2", manager.capturedTotalMs() + 6_000L)

        assertThat(requests).isEmpty()
    }

    @Test
    fun `capture moves to the stream entry of a renewed address`() = runBlocking {
        fun source(address: String) = StreamInfo(
            url = address,
            streamType = StreamType.HLS,
            playbackContentKind = PlaybackContentKind.LIVE,
            livePlaybackIdentity = identity
        )
        playerLoads("/master.m3u8", masterPlaylist().toByteArray(), isPlaylist = true)
        manager.startSession(
            source(masterUrl),
            channelKey = "shared-hls-renewed",
            config = TimeshiftConfig(enabled = true, depthMinutes = 15)
        )
        var sequence = 400L
        suspend fun playUntilCaptured(variant: String, capturedMs: Long, entry: String) = withTimeout(20_000L) {
            while (manager.capturedTotalMs() < capturedMs) {
                playerLoads("/$variant.m3u8", variantPlaylist(sequence - 3, variant).toByteArray(), true, entry)
                playerLoads("/$variant-$sequence.ts", segment(sequence), false, entry)
                sequence++
                delay(300L)
            }
        }
        playUntilCaptured("lo", 2_000L, fingerprint)

        val renewed = url("/master.m3u8?token=2")
        val renewedEntry = livePlaybackRequestFingerprint(renewed, effectivePlaybackRequestProperties(emptyMap(), null))
        manager.updatePlaybackSource(source(renewed))
        playerLoads(
            "/master.m3u8?token=2",
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=500000\nlo-token2.m3u8\n".toByteArray(),
            true,
            renewedEntry
        )
        playUntilCaptured("lo-token2", manager.capturedTotalMs() + 6_000L, renewedEntry)

        assertThat(requests).isEmpty()
    }

    @Test
    fun `provider is polled only while the player shows a snapshot`() = runBlocking {
        playerLoads("/master.m3u8", masterPlaylist().toByteArray(), isPlaylist = true)
        manager.startSession(
            StreamInfo(
                url = masterUrl,
                streamType = StreamType.HLS,
                playbackContentKind = PlaybackContentKind.LIVE,
                livePlaybackIdentity = identity
            ),
            channelKey = "shared-hls-fallback",
            config = TimeshiftConfig(enabled = true, depthMinutes = 15)
        )
        withTimeout(20_000L) {
            var sequence = 200L
            while (manager.capturedTotalMs() < 2_000L) {
                playerLoads("/hi.m3u8", variantPlaylist(sequence - 3, "hi").toByteArray(), isPlaylist = true)
                playerLoads("/hi-$sequence.ts", segment(sequence), isPlaylist = false)
                sequence++
                delay(300L)
            }
        }
        assertThat(requests).isEmpty()

        // The player switched to a local snapshot: no provider connection of its own.
        manager.setPlayerReadingLive(false)
        withTimeout(20_000L) {
            while (requests.none { it.startsWith("/hi.m3u8") }) delay(50L)
        }
        // Back to live: own polling stops.
        manager.setPlayerReadingLive(true)
        delay(500L)
        val countAfterReturn = requests.size
        delay(2_000L)
        assertThat(requests.size).isEqualTo(countAfterReturn)
    }

    @Test
    fun `provider is not polled while the channel is being recorded`() = runBlocking {
        playerLoads("/master.m3u8", masterPlaylist().toByteArray(), isPlaylist = true)
        manager.startSession(
            StreamInfo(
                url = masterUrl,
                streamType = StreamType.HLS,
                playbackContentKind = PlaybackContentKind.LIVE,
                livePlaybackIdentity = identity
            ),
            channelKey = "shared-hls-recording",
            config = TimeshiftConfig(enabled = true, depthMinutes = 15)
        )
        withTimeout(20_000L) {
            var sequence = 200L
            while (manager.capturedTotalMs() < 2_000L) {
                playerLoads("/hi.m3u8", variantPlaylist(sequence - 3, "hi").toByteArray(), isPlaylist = true)
                playerLoads("/hi-$sequence.ts", segment(sequence), isPlaylist = false)
                sequence++
                delay(300L)
            }
        }

        recording = true
        manager.setPlayerReadingLive(false)
        delay(2_000L)

        assertThat(requests).isEmpty()
    }
}
