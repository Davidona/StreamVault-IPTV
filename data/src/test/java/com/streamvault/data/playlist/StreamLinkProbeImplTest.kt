package com.streamvault.data.playlist

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.StreamLinkKind
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

class StreamLinkProbeImplTest {

    private lateinit var server: MockWebServer
    private val probe = StreamLinkProbeImpl(OkHttpClient())

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun probe(path: String = "/list.m3u", userAgent: String = "", referer: String = "") =
        runBlocking { probe.probe(server.url(path).toString(), userAgent, referer) }

    @Test
    fun `an iptv list is a provider playlist and the request is a small ranged get`() {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "audio/x-mpegurl").setBody(
                "#EXTM3U\n#EXTINF:-1 tvg-id=\"a\" group-title=\"UK\",A\nhttp://p.example/1\n"
            )
        )

        val kind = probe(userAgent = "Kodi/21", referer = "https://site.example/")

        assertThat(kind).isEqualTo(StreamLinkKind.PROVIDER_PLAYLIST)
        val request = server.takeRequest()
        assertThat(request.getHeader("Range")).isEqualTo("bytes=0-16383")
        assertThat(request.getHeader("User-Agent")).isEqualTo("Kodi/21")
        assertThat(request.getHeader("Referer")).isEqualTo("https://site.example/")
    }

    @Test
    fun `blank headers are not sent`() {
        server.enqueue(MockResponse().setBody("x"))
        probe()
        assertThat(server.takeRequest().getHeader("Referer")).isNull()
    }

    @Test
    fun `an hls playlist is a stream`() {
        server.enqueue(MockResponse().setBody("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\na.ts\n"))
        assertThat(probe("/live.m3u8")).isEqualTo(StreamLinkKind.STREAM)
    }

    @Test
    fun `an endless body is read only up to 16 KiB`() {
        val big = "#EXTM3U\n" + "#EXTINF:-1 group-title=\"G\",C\nhttp://p.example/x\n".repeat(5_000)
        server.enqueue(MockResponse().setBody(big))
        assertThat(probe()).isEqualTo(StreamLinkKind.PROVIDER_PLAYLIST)
    }

    @Test
    fun `errors and html are unknown`() {
        server.enqueue(MockResponse().setResponseCode(403).setBody("#EXTM3U"))
        assertThat(probe()).isEqualTo(StreamLinkKind.UNKNOWN)
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html></html>"))
        assertThat(probe()).isEqualTo(StreamLinkKind.UNKNOWN)
    }

    @Test
    fun `unreachable host and bad urls never throw`() {
        val dead = MockWebServer().also { it.start() }
        val url = dead.url("/x").toString()
        dead.shutdown()
        assertThat(runBlocking { probe.probe(url, "", "") }).isEqualTo(StreamLinkKind.UNKNOWN)
        assertThat(runBlocking { probe.probe("http://", "", "") }).isEqualTo(StreamLinkKind.UNKNOWN)
    }

    @Test
    fun `other schemes are streams without a network call`() {
        assertThat(runBlocking { probe.probe("rtsp://cam.local/live", "", "") }).isEqualTo(StreamLinkKind.STREAM)
        assertThat(runBlocking { probe.probe("udp://@239.0.0.1:1234", "", "") }).isEqualTo(StreamLinkKind.STREAM)
        assertThat(server.requestCount).isEqualTo(0)
    }
}
