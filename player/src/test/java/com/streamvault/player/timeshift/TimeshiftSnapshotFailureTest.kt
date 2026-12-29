package com.streamvault.player.timeshift

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.model.TimeshiftBackendPreference
import com.streamvault.domain.util.LivePlaybackByteTap
import java.io.File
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

@RunWith(RobolectricTestRunner::class)
class TimeshiftSnapshotFailureTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val server = MockWebServer()
    private val manager = DefaultLiveTimeshiftManager(context, OkHttpClient(), LivePlaybackByteTap())

    @After
    fun tearDown() {
        runBlocking { manager.close() }
        server.shutdown()
    }

    @Test
    fun `snapshot returns null instead of throwing when the memory spill cannot be written`() =
        assertSnapshotFailsQuietly(TimeshiftBackendPreference.MEMORY)

    @Test
    fun `snapshot returns null instead of throwing when the playlist cannot be written`() =
        assertSnapshotFailsQuietly(TimeshiftBackendPreference.STORAGE)

    private fun assertSnapshotFailsQuietly(preference: TimeshiftBackendPreference) = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path.orEmpty().startsWith("/live.m3u8")) {
                    MockResponse().setBody(PLAYLIST)
                } else {
                    MockResponse().setBody(Buffer().write(ByteArray(188) { 0x47 }))
                }
        }
        server.start()
        manager.startSession(
            StreamInfo(url = server.url("/live.m3u8").toString(), streamType = StreamType.HLS),
            channelKey = "failing",
            config = TimeshiftConfig(enabled = true, depthMinutes = 15, backendPreference = preference)
        )
        // The first pass takes the last three segments; wait for all of them so capture is idle.
        withTimeout(20_000L) {
            while (manager.capturedTotalMs() < 6_000L) delay(50L)
        }
        // A plain file where the session folder was: nothing can be written below it.
        val sessionDir = File(context.cacheDir, "timeshift").listFiles()!!.single()
        sessionDir.deleteRecursively()
        sessionDir.writeText("")

        assertThat(manager.createSnapshot()).isNull()
        assertThat(sessionDir.isFile).isTrue()
    }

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
