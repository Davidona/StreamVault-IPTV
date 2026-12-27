package com.streamvault.feature.playback.cast

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.playback.api.CastSubtitleTrack
import com.streamvault.player.castbridge.CastBridgeResource
import com.streamvault.player.castbridge.CastBridgeSession
import com.streamvault.player.castbridge.CastBridgeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CastMediaServerTest {

    private val server = CastMediaServer { "127.0.0.1" }

    @Test
    fun `knows whether the phone still has the address it serves on`() {
        assertThat(server.isCurrentAddress("http://127.0.0.1:8080/cast-media/x/index.m3u8")).isTrue()
        assertThat(server.isCurrentAddress("http://192.168.1.20:8080/cast-media/x/index.m3u8")).isFalse()
        assertThat(CastMediaServer { null }.isCurrentAddress("http://127.0.0.1:8080/x")).isFalse()
    }

    @After
    fun tearDown() = server.stop()

    @Test
    fun `serves published subtitles with CORS and forgets them on the next publish`() {
        val first = server.publish(listOf("WEBVTT\n\nfirst")).orEmpty().single()

        val connection = URL(first).openConnection() as HttpURLConnection
        assertThat(connection.responseCode).isEqualTo(200)
        assertThat(connection.getHeaderField("Access-Control-Allow-Origin")).isEqualTo("*")
        assertThat(connection.contentType).startsWith("text/vtt")
        assertThat(connection.inputStream.bufferedReader().readText()).isEqualTo("WEBVTT\n\nfirst")

        server.publish(listOf("WEBVTT\n\nsecond"))
        assertThat((URL(first).openConnection() as HttpURLConnection).responseCode).isEqualTo(404)
    }

    @Test
    fun `only published paths and read methods are answered`() {
        val url = server.publish(listOf("WEBVTT")).orEmpty().single()
        val path = URL(url).path
        assertThat(server.respondTo("GET", path).status).isEqualTo(200)
        assertThat(server.respondTo("HEAD", path).status).isEqualTo(200)
        assertThat(server.respondTo("OPTIONS", path).status).isEqualTo(204)
        assertThat(server.respondTo("POST", path).status).isEqualTo(405)
        assertThat(server.respondTo("GET", "/cast-subtitles/guess.vtt").status).isEqualTo(404)
        assertThat(server.respondTo("GET", "/").status).isEqualTo(404)
        // Paths are 128-bit random tokens.
        assertThat(path.removePrefix("/cast-subtitles/").removeSuffix(".vtt")).hasLength(32)
    }

    private class FakeBridge : CastBridgeSession {
        val asked = mutableListOf<String>()
        override val state: StateFlow<CastBridgeState> = MutableStateFlow(CastBridgeState.Ready)
        override val isLive = true
        override fun read(name: String): CastBridgeResource? {
            asked += name
            return when (name) {
                "index.m3u8" -> CastBridgeResource("#EXTM3U\n".toByteArray(), "application/vnd.apple.mpegurl")
                "live-0.m4s" -> CastBridgeResource(ByteArray(3000) { 7 }, "video/iso.segment")
                else -> null
            }
        }
        override fun stop() = Unit
    }

    @Test
    fun `serves a bridge session's playlist and segments under its token`() {
        val bridge = FakeBridge()
        val playlistUrl = server.publishBridge(bridge)!!
        assertThat(playlistUrl).endsWith("/index.m3u8")

        val playlist = URL(playlistUrl).openConnection() as HttpURLConnection
        assertThat(playlist.responseCode).isEqualTo(200)
        assertThat(playlist.contentType).isEqualTo("application/vnd.apple.mpegurl")
        assertThat(playlist.getHeaderField("Access-Control-Allow-Origin")).isEqualTo("*")
        val segment = URL(playlistUrl.replace("index.m3u8", "live-0.m4s")).openConnection() as HttpURLConnection
        assertThat(segment.inputStream.readBytes()).hasLength(3000)

        val base = URL(playlistUrl).path.removeSuffix("index.m3u8")
        assertThat(server.respondTo("GET", base + "missing.m4s").status).isEqualTo(404)
        assertThat(server.respondTo("GET", base + "../index.m3u8").status).isEqualTo(404)
        assertThat(server.respondTo("GET", "/cast-media/0123456789abcdef0123456789abcdef/index.m3u8").status).isEqualTo(404)
        assertThat(server.respondTo("HEAD", base + "live-0.m4s").body).isNull()
    }

    @Test
    fun `clearing subtitles keeps a running bridge served`() {
        val bridge = FakeBridge()
        val playlistUrl = server.publishBridge(bridge)!!
        server.publish(listOf("WEBVTT"))
        server.clearSubtitles()

        assertThat((URL(playlistUrl).openConnection() as HttpURLConnection).responseCode).isEqualTo(200)

        server.unpublishBridge(bridge)
        assertThat(server.respondTo("GET", URL(playlistUrl).path).status).isEqualTo(404)
    }

    @Test
    fun `publishing without a network address serves nothing`() {
        val offline = CastMediaServer { null }
        assertThat(offline.publish(listOf("WEBVTT"))).isNull()
        assertThat(offline.publish(emptyList())).isEmpty()
    }

    @Test
    fun `preparer serves converted copies and keeps the shown subtitle first`() = runTest {
        val loaded = java.util.Collections.synchronizedList(mutableListOf<String>()) // loads run in parallel
        val preparer = CastSubtitlePreparer(
            loader = { track -> loaded += track.url; track.url.toByteArray() },
            server = server,
            converter = { data, _, _ -> "WEBVTT\n\n" + String(data) }
        )
        val prepared = preparer.prepare(
            listOf(
                CastSubtitleTrack("https://cdn.test/fr.srt", "", "fr"),
                CastSubtitleTrack("file:///cache/en.srt", "", "en", selected = true),
                CastSubtitleTrack("https://cdn.test/fr.srt", "", "fr")
            )
        )

        assertThat(loaded).containsExactly("file:///cache/en.srt", "https://cdn.test/fr.srt")
        assertThat(prepared.map { it.language }).containsExactly("en", "fr").inOrder()
        assertThat(prepared.first().selected).isTrue()
        assertThat(prepared.all { it.url.startsWith("http://127.0.0.1:") && it.mimeType == CAST_MIME_VTT }).isTrue()
        val body = (URL(prepared.first().url).openConnection() as HttpURLConnection).inputStream.bufferedReader().readText()
        assertThat(body).isEqualTo("WEBVTT\n\nfile:///cache/en.srt")
    }

    @Test
    fun `preparer drops files it cannot read or convert`() = runTest {
        val preparer = CastSubtitlePreparer(
            loader = { track -> if (track.url.contains("missing")) null else ByteArray(1) },
            server = server,
            converter = { _, _, url -> if (url.orEmpty().contains("image")) null else "WEBVTT" }
        )
        val prepared = preparer.prepare(
            listOf(
                CastSubtitleTrack("https://cdn.test/missing.srt", ""),
                CastSubtitleTrack("https://cdn.test/image.sup", ""),
                CastSubtitleTrack("https://cdn.test/ok.srt", "", "de")
            )
        )
        assertThat(prepared.map { it.language }).containsExactly("de")
    }

    @Test
    fun `without a network address the preparer falls back to links the TV can fetch`() = runTest {
        val preparer = CastSubtitlePreparer(
            loader = { ByteArray(1) },
            server = CastMediaServer { null },
            converter = { _, _, _ -> "WEBVTT" }
        )
        val prepared = preparer.prepare(
            listOf(
                CastSubtitleTrack("https://cdn.test/a.vtt", "text/vtt"),
                CastSubtitleTrack("https://cdn.test/b.srt", ""),
                CastSubtitleTrack("https://cdn.test/c.vtt", "text/vtt", headers = mapOf("Referer" to "x")),
                CastSubtitleTrack("file:///cache/d.vtt", "text/vtt")
            )
        )
        assertThat(prepared.map { it.url }).containsExactly("https://cdn.test/a.vtt")
    }
}
