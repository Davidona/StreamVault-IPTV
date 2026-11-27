package com.streamvault.player.timeshift

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.util.LivePlaybackByteTap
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
import okio.Buffer
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Review 05#18 end to end: a DASH snapshot is a master playlist with the captured audio rendition. */
@RunWith(RobolectricTestRunner::class)
class DashTimeshiftAudioCaptureTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val server = MockWebServer()
    private val requests = CopyOnWriteArrayList<String>()
    private val manager = DefaultLiveTimeshiftManager(context, OkHttpClient(), LivePlaybackByteTap())

    @After
    fun tearDown() {
        runBlocking { manager.close() }
        server.shutdown()
    }

    private val mpd = """
        <?xml version="1.0" encoding="UTF-8"?>
        <MPD type="dynamic" minimumUpdatePeriod="PT1S">
          <Period>
            <AdaptationSet contentType="video">
              <SegmentTemplate timescale="1" initialization="v-init.mp4" media="v-${'$'}Number${'$'}.m4s" startNumber="1">
                <SegmentTimeline><S t="0" d="2" r="3"/></SegmentTimeline>
              </SegmentTemplate>
              <Representation id="v" bandwidth="1000000"/>
            </AdaptationSet>
            <AdaptationSet contentType="audio" lang="en">
              <Role schemeIdUri="urn:mpeg:dash:role:2011" value="main"/>
              <SegmentTemplate timescale="1" initialization="a-init.mp4" media="a-${'$'}Number${'$'}.m4s" startNumber="1">
                <SegmentTimeline><S t="0" d="2" r="3"/></SegmentTimeline>
              </SegmentTemplate>
              <Representation id="a" bandwidth="128000"/>
            </AdaptationSet>
          </Period>
        </MPD>
    """.trimIndent()

    @Test
    fun `dash snapshot includes the default audio adaptation set`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                requests += path
                return if (path.startsWith("/live.mpd")) {
                    MockResponse().setBody(mpd)
                } else {
                    MockResponse().setBody(Buffer().write(ByteArray(64) { 1 }))
                }
            }
        }
        server.start()

        manager.startSession(
            StreamInfo(url = server.url("/live.mpd").toString(), streamType = StreamType.DASH),
            channelKey = "dash-audio",
            config = TimeshiftConfig(enabled = true, depthMinutes = 15)
        )
        withTimeout(20_000L) {
            while (requests.none { it.startsWith("/a-") && it.endsWith(".m4s") } || manager.capturedTotalMs() <= 0L) {
                delay(50L)
            }
            // Let the audio pass of this poll finish.
            while (requests.count { it.startsWith("/a-") && it.endsWith(".m4s") } < 3) delay(50L)
        }

        val snapshot = manager.createSnapshot()!!
        val index = File(URI(snapshot.url))
        val lines = index.readLines()
        assertThat(lines.single { it.startsWith("#EXT-X-MEDIA:") }).contains("TYPE=AUDIO")
        assertThat(lines.single { it.startsWith("#EXT-X-MEDIA:") }).contains("LANGUAGE=\"en\"")
        val audioPlaylist = File(index.parentFile, "audio.m3u8").readLines()
        val videoPlaylist = File(index.parentFile, "video.m3u8").readLines()
        assertThat(audioPlaylist.single { it.startsWith("#EXT-X-MAP") }).contains("audio-init-")
        assertThat(videoPlaylist.single { it.startsWith("#EXT-X-MAP") }).contains("video-init-")
        assertThat(audioPlaylist.count { it.startsWith("file:") && it.endsWith(".mp4") && "audio-segment" in it }).isAtLeast(1)
        // Segments are fetched once each; the first pass starts at the live edge (3 x 2 s).
        assertThat(requests.filter { it.endsWith(".m4s") }.groupingBy { it }.eachCount().values.toSet()).containsExactly(1)
        Unit
    }
}
