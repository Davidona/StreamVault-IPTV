package com.streamvault.data.manager.recording

import android.content.ContentResolver
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.RecordingSourceType
import com.streamvault.domain.util.LivePlaybackByteTap
import com.streamvault.domain.util.LivePlaybackSession
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import com.streamvault.domain.util.LivePlaybackStreamKind
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.Dispatcher
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock

/**
 * Recording an MPEG-TS channel the viewer has paused: the player stops reading once its buffer is full.
 * One letter in the results is one packet: P came through the player, O over the recording's own connection.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TsRecordingPausedPlayerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val identity = LivePlaybackIdentity(1L, 2L)
    private val session = LivePlaybackSession(
        identity, "https://portal.invalid/live/2.ts", streamKind = LivePlaybackStreamKind.MPEG_TS
    )
    private val tap = LivePlaybackByteTap()
    private val registry = LivePlaybackSessionRegistry()
    private val requestedAt = mutableListOf<Long>()
    private var paused = false
    private var ownPacketRead = false
    private var publisher = play()

    private fun play(): LivePlaybackByteTap.Publisher {
        registry.register(PLAYER, session, isPaused = { paused })
        return tap.begin(identity, session.requestFingerprint())
    }

    /** The player reads one packet a second. */
    private suspend fun playerReads(seconds: Int) = repeat(seconds) {
        publisher.publish(ByteArray(PACKET) { 'P'.code.toByte() }, 0, PACKET)
        delay(1_000)
    }

    @Test
    fun recordingUsesItsOwnConnectionSoonAfterAPausedPlayerStopsReading() = runTest {
        launch {
            playerReads(10)
            paused = true
            playerReads(10) // Its buffer still has room.
        }

        val packets = record(endMs = 60_000) { stream() }

        assertThat(requestedAt).hasSize(1)
        assertThat(requestedAt.single()).isIn(24_000L..26_000L)
        assertThat(packets).matches("P{20}O{30,40}")
    }

    @Test
    fun recordingWaitsLongerForAPlayerThatIsNotPaused() = runTest {
        launch {
            playerReads(10)
            delay(40_000) // Enough in its buffer: it reads nothing for a while.
            playerReads(10)
        }

        val packets = record(endMs = 60_000) { stream() }

        assertThat(requestedAt).isEmpty()
        assertThat(packets).isEqualTo("P".repeat(20))
    }

    @Test
    fun recordingGoesOnWithThePlayerWhenItsOwnConnectionIsRefused() = runTest {
        launch {
            playerReads(10)
            paused = true
            delay(90_000)
            paused = false
            playerReads(30)
        }

        val packets = record(endMs = 130_000) { null }

        assertThat(packets).isEqualTo("P".repeat(40))
        // Refused once soon after the pause and once a minute later, not every few seconds.
        assertThat(requestedAt).hasSize(2)
        assertThat(requestedAt[1] - requestedAt[0]).isAtLeast(60_000L)
    }

    @Test
    fun recordingStartedDuringAPauseIsNotGivenUpWhenItsOwnConnectionIsRefused() = runTest {
        paused = true
        launch {
            delay(30_000)
            paused = false
            playerReads(10)
        }

        assertThat(record(endMs = 45_000) { null }).isEqualTo("P".repeat(10))
    }

    @Test
    fun recordingReadsThePlayerAgainWhenTheViewerPlaysOnAndTheProviderAllowsOneConnection() = runTest {
        var playerIsBack = false
        launch {
            playerReads(10)
            paused = true
            delay(50_000)
            // The provider had closed the player's connection. Its new one closes the recording's.
            paused = false
            publisher.close()
            playerIsBack = true
            delay(700)
            publisher = tap.begin(identity, session.requestFingerprint())
            playerReads(30)
        }

        val packets = record(endMs = 85_000) { stream(endsWhen = { playerIsBack }) }

        assertThat(packets).matches("P{10}O{40,46}P{20,30}")
        assertThat(requestedAt).hasSize(1)
    }

    @Test
    fun stoppingEndsTheRecordingInsteadOfReadingThePlayerAgain() = runTest {
        var returned = false
        val recording = launch {
            record(endMs = 120_000) { stream() }
            returned = true
        }
        playerReads(5)
        paused = true
        delay(20_000)
        paused = false // The player plays on while the recording still has its own connection.
        delay(5_000)
        assertThat(requestedAt).hasSize(1)

        recording.cancelAndJoin()

        // A capture that returns normally counts as one that reached its end.
        assertThat(returned).isFalse()
    }

    @Test
    fun messageThePlayerGetsInsteadOfVideoIsNotRecorded() = runTest {
        launch {
            val message = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n".toByteArray()
            publisher.publish(message, 0, message.size)
            delay(1_000)
            publisher.close()
            delay(1_000)
            publisher = play() // The viewer tries again, and now the channel is on.
            delay(1_000)
            playerReads(5)
        }

        assertThat(record(endMs = 9_000) { stream() }).isEqualTo("PPPPP")
    }

    @Test
    fun recordingEndsOnTimeWhileThePlayerReadsNothing() = runTest {
        launch { playerReads(5) }

        assertThat(record(endMs = 20_000) { stream() }).isEqualTo("PPPPP")
        assertThat(currentTime).isAtMost(21_000L)
    }

    /** Records until [endMs]; [answer] gives the body of the recording's own connection, null refuses it. */
    private suspend fun TestScope.record(endMs: Long, answer: () -> ResponseBody?): String {
        val client = OkHttpClient.Builder().dispatcher(Dispatcher(answersAtOnce)).addInterceptor { chain ->
            requestedAt += currentTime
            val body = answer()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (body == null) 403 else 200).message("")
                .body(body ?: "".toResponseBody()).build()
        }.build()
        val output = tempFolder.newFile()
        TsPassThroughCaptureEngine(RecordingHttpClientFactory { client }, tap, registry)
            .apply { clock = { testScheduler.currentTime } }
            .capture(
                ResolvedRecordingSource(session.url, RecordingSourceType.TS, livePlaybackIdentity = identity),
                RecordingOutputTarget.FileTarget(output), mock<ContentResolver>(), endMs,
                // The recording's own connection also gives one packet a second.
                onProgress = {
                    if (ownPacketRead) {
                        ownPacketRead = false
                        delay(1_000)
                    }
                }
            )
        return output.readBytes().toList().chunked(PACKET).joinToString("") { it.first().toInt().toChar().toString() }
    }

    private fun stream(endsWhen: () -> Boolean = { false }) = object : ResponseBody() {
        override fun contentType(): MediaType? = null
        override fun contentLength() = -1L
        override fun source(): BufferedSource = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (endsWhen()) return -1L
                ownPacketRead = true
                sink.write(ByteArray(PACKET) { 'O'.code.toByte() })
                return PACKET.toLong()
            }
            override fun timeout() = Timeout.NONE
            override fun close() = Unit
        }.buffer()
    }

    /** Runs requests on the calling thread, or virtual time would go on while one is answered. */
    private val answersAtOnce = object : AbstractExecutorService() {
        override fun execute(command: Runnable) = command.run()
        override fun shutdown() = Unit
        override fun shutdownNow(): List<Runnable> = emptyList()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    private companion object {
        val PLAYER = Any()
        const val PACKET = 188
    }
}
