package com.streamvault.feature.playback.cast

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.playback.api.CastSubtitleTrack
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CastSubtitleServerTest {

    private val server = CastSubtitleServer { "127.0.0.1" }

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

    @Test
    fun `publishing without a network address serves nothing`() {
        val offline = CastSubtitleServer { null }
        assertThat(offline.publish(listOf("WEBVTT"))).isNull()
        assertThat(offline.publish(emptyList())).isEmpty()
    }

    @Test
    fun `preparer serves converted copies and keeps the shown subtitle first`() = runTest {
        val loaded = mutableListOf<String>()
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
            server = CastSubtitleServer { null },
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
