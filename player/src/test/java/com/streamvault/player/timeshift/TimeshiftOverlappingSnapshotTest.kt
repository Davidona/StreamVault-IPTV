package com.streamvault.player.timeshift

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.model.TimeshiftBackendPreference
import com.streamvault.domain.util.LivePlaybackByteTap
import java.io.File
import java.net.URI
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** A second snapshot asked for while the first is still being written must not lose the first one. */
@RunWith(RobolectricTestRunner::class)
class TimeshiftOverlappingSnapshotTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val server = MockWebServer()
    private val manager = DefaultLiveTimeshiftManager(context, OkHttpClient(), LivePlaybackByteTap())

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path.orEmpty().startsWith("/live.m3u8")) {
                    MockResponse().setBody(PLAYLIST)
                } else {
                    MockResponse().setBody(Buffer().write(ByteArray(188) { 0x47 }))
                }
        }
        server.start()
    }

    @After
    fun tearDown() {
        runBlocking { manager.close() }
        server.shutdown()
    }

    @Test
    fun `two overlapping snapshots leave one lease and no orphan directory`() = runBlocking<Unit> {
        val (older, newer) = twoSnapshotsAtOnce()

        manager.releaseRetiredSnapshots(newer)

        assertThat(snapshotDirs()).containsExactly(directoryOf(newer))
        assertThat(directoryOf(older).exists()).isFalse()

        manager.retireSnapshot(newer)
        manager.releaseRetiredSnapshots()

        assertThat(snapshotDirs()).isEmpty()
    }

    @Test
    fun `the snapshot the player was just prepared with is kept when a newer one exists`() = runBlocking<Unit> {
        val (older, newer) = twoSnapshotsAtOnce()

        manager.releaseRetiredSnapshots(older)

        assertThat(snapshotDirs()).containsExactly(directoryOf(older), directoryOf(newer))
    }

    /** Oldest first. */
    private suspend fun twoSnapshotsAtOnce(): List<LiveTimeshiftSnapshot> = coroutineScope {
        manager.startSession(
            StreamInfo(url = server.url("/live.m3u8").toString(), streamType = StreamType.HLS),
            channelKey = "overlap",
            config = TimeshiftConfig(enabled = true, backendPreference = TimeshiftBackendPreference.MEMORY)
        )
        withTimeout(20_000L) { while (manager.capturedTotalMs() < 6_000L) delay(50L) }
        listOf(async { manager.createSnapshot()!! }, async { manager.createSnapshot()!! })
            .awaitAll()
            .sortedBy { directoryOf(it).name.substringAfter('-').toLong() }
    }

    private fun directoryOf(snapshot: LiveTimeshiftSnapshot): File = File(URI(snapshot.url)).parentFile!!

    private fun snapshotDirs(): List<File> = File(context.cacheDir, "timeshift").listFiles()!!.single()
        .listFiles()!!.filter { it.isDirectory && it.name.startsWith("snapshot-") }

    private companion object {
        val PLAYLIST = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:3")
            appendLine("#EXT-X-TARGETDURATION:2")
            appendLine("#EXT-X-MEDIA-SEQUENCE:100")
            for (sequence in 100 until 110) {
                appendLine("#EXTINF:2.0,")
                appendLine("seg-$sequence.ts")
            }
        }
    }
}
