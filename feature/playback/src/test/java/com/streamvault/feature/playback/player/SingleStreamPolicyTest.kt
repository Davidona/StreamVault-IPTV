package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.core.navigation.StremioPlaybackReference
import org.junit.Test

class SingleStreamPolicyTest {

    private val headers = mapOf("User-Agent" to "VLC/3.0", "Referer" to "https://example.com/")

    private fun stremioReference() = StremioPlaybackReference(
        mediaType = "movie",
        exactVideoId = "tt1",
        catalogOriginKey = "catalog",
        streamOriginKey = "stream"
    )

    @Test
    fun `no reference and no headers resolves to none`() {
        val result = resolveRequestHeaderPolicy("https://example.com/live.m3u8", null, emptyMap(), emptyMap())
        assertThat(result).isEqualTo(RequestHeaderResolution.None)
    }

    @Test
    fun `request headers are scoped to the stream origin`() {
        val result = resolveRequestHeaderPolicy("https://example.com/live.m3u8", null, emptyMap(), headers)
        assertThat(result).isInstanceOf(RequestHeaderResolution.Scoped::class.java)
        val scoped = (result as RequestHeaderResolution.Scoped).value
        assertThat(scoped.origin).isEqualTo("https://example.com:443")
        assertThat(scoped.headers).isEqualTo(headers)
    }

    @Test
    fun `links with a login, an underscore host or unescaped characters keep their headers`() {
        val expected = mapOf(
            "http://user:pass@example.com/s.ts" to "http://example.com:80",
            "http://my_box.lan:8000/s.ts" to "http://my_box.lan:8000",
            "https://example.com/live/{id}|[1].ts" to "https://example.com:443"
        )

        expected.forEach { (url, origin) ->
            val result = resolveRequestHeaderPolicy(url, null, emptyMap(), headers)
            assertThat((result as RequestHeaderResolution.Scoped).value.origin).isEqualTo(origin)
        }
    }

    @Test
    fun `non http streams carry no headers`() {
        val result = resolveRequestHeaderPolicy("rtsp://example.com/stream", null, emptyMap(), headers)
        assertThat(result).isEqualTo(RequestHeaderResolution.None)
    }

    @Test
    fun `forbidden or malformed request headers are invalid`() {
        val forbidden = resolveRequestHeaderPolicy(
            "https://example.com/live.m3u8", null, emptyMap(), mapOf("Host" to "evil.example")
        )
        val newline = resolveRequestHeaderPolicy(
            "https://example.com/live.m3u8", null, emptyMap(), mapOf("Referer" to "a\r\nb")
        )
        assertThat(forbidden).isEqualTo(RequestHeaderResolution.Invalid)
        assertThat(newline).isEqualTo(RequestHeaderResolution.Invalid)
    }

    @Test
    fun `stremio reference keeps using the add-on headers and ignores request headers`() {
        val addOn = mapOf("X-Token" to "abc")
        val result = resolveRequestHeaderPolicy("https://example.com/v.mp4", stremioReference(), addOn, headers)
        val scoped = (result as RequestHeaderResolution.Scoped).value
        assertThat(scoped.headers).isEqualTo(addOn)
    }

    @Test
    fun `host label is the stream host or null`() {
        assertThat(singleStreamHostLabel("https://cdn.example.com:8080/a/b.m3u8")).isEqualTo("cdn.example.com")
        assertThat(singleStreamHostLabel("rtsp://192.168.1.5/stream")).isEqualTo("192.168.1.5")
        assertThat(singleStreamHostLabel("http://user:pw@my_nas:8000/live.ts")).isEqualTo("my_nas")
        assertThat(singleStreamHostLabel("not a url")).isNull()
    }
}
