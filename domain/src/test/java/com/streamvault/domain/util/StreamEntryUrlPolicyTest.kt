package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StreamEntryUrlPolicyTest {

    @Test
    fun `playlist manifests are told apart from video files`() {
        listOf("http://h/movie/1.m3u8", "http://h/a.MPD?token=1.mp4", "http://h/list.m3u|User-Agent=x").forEach {
            assertThat(StreamEntryUrlPolicy.isPlaylistManifestUrl(it)).isTrue()
        }
        listOf("http://h/movie/1.mp4", "http://h/play?file=a.m3u8", "http://h.m3u8/movie", "http://h/movie/1").forEach {
            assertThat(StreamEntryUrlPolicy.isPlaylistManifestUrl(it)).isFalse()
        }
    }

    @Test
    fun `valid urls are returned unchanged`() {
        listOf(
            "https://example.com/live/stream.m3u8?token=a%20b&x=1#frag",
            "http://[2001:db8::1]:8080/path/file.ts",
            "rtsp://camera.local:554/stream",
            "file:///storage/movie.mkv"
        ).forEach { url ->
            assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters(url)).isEqualTo(url)
        }
    }

    @Test
    fun `illegal path and query characters are percent encoded`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/movies/The Matrix (1999).mkv"))
            .isEqualTo("http://host/movies/The%20Matrix%20(1999).mkv")
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/Film [1080p].mp4?q={a}|b"))
            .isEqualTo("http://host/Film%20%5B1080p%5D.mp4?q=%7Ba%7D%7Cb")
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/100%.ts"))
            .isEqualTo("http://host/100%25.ts")
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/a#b#c"))
            .isEqualTo("http://host/a#b%23c")
    }

    @Test
    fun `ipv6 host brackets are preserved while path brackets are encoded`() {
        assertThat(StreamEntryUrlPolicy.encodeIllegalCharacters("http://[::1]:80/a [b].ts"))
            .isEqualTo("http://[::1]:80/a%20%5Bb%5D.ts")
    }

    @Test
    fun `encoded urls pass the policy while control separators are still rejected`() {
        val encoded = StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/My Movie.mp4")
        assertThat(StreamEntryUrlPolicy.isAllowed(encoded)).isTrue()
        assertThat(StreamEntryUrlPolicy.isAllowed(StreamEntryUrlPolicy.encodeIllegalCharacters("http://host/a\tb")))
            .isFalse()
    }

    @Test
    fun `scheme is extracted without full uri parsing`() {
        assertThat(StreamEntryUrlPolicy.schemeOf("acestream://abc def")).isEqualTo("acestream")
        assertThat(StreamEntryUrlPolicy.schemeOf("HTTP://host/a b")).isEqualTo("http")
        assertThat(StreamEntryUrlPolicy.schemeOf("not-a-stream-url")).isNull()
        assertThat(StreamEntryUrlPolicy.isAllowedScheme("acestream")).isFalse()
        assertThat(StreamEntryUrlPolicy.isAllowedScheme("RTSP")).isTrue()
    }

    @Test
    fun `unencoded urls are accepted once encoded at the boundary while strict checks stay`() {
        val encoded = StreamEntryUrlPolicy.encodeIllegalCharacters("http://cdn/x/My Movie (2020)|[1].mkv")
        assertThat(encoded).isEqualTo("http://cdn/x/My%20Movie%20(2020)%7C%5B1%5D.mkv")
        assertThat(StreamEntryUrlPolicy.isAllowed(encoded)).isTrue()
        listOf("javascript:alert(1)", "data:text/plain,a b", "ftp://h/a b", "//host/a b", "a b").forEach {
            assertThat(StreamEntryUrlPolicy.isAllowed(StreamEntryUrlPolicy.encodeIllegalCharacters(it))).isFalse()
        }
        listOf("http://h/a\n" + "b", "http://h/a\r\nb", "http://h/a\u0000b", "http://h/a%0Ab").forEach {
            assertThat(StreamEntryUrlPolicy.isAllowed(StreamEntryUrlPolicy.encodeIllegalCharacters(it))).isFalse()
        }
    }
}
