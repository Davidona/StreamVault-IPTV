package com.streamvault.data.remote.xtream

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class XtreamUrlFactoryTest {

    @Test
    fun `normalizeServerUrl leaves clean urls unchanged`() {
        assertThat(XtreamUrlFactory.normalizeServerUrl("http://host:8080")).isEqualTo("http://host:8080")
        assertThat(XtreamUrlFactory.normalizeServerUrl("https://host/panel")).isEqualTo("https://host/panel")
    }

    @Test
    fun `normalizeServerUrl trims trailing slashes`() {
        assertThat(XtreamUrlFactory.normalizeServerUrl("http://host:8080//")).isEqualTo("http://host:8080")
    }

    @Test
    fun `normalizeServerUrl drops query and fragment`() {
        assertThat(XtreamUrlFactory.normalizeServerUrl("http://host:8080/?x=y")).isEqualTo("http://host:8080")
        assertThat(XtreamUrlFactory.normalizeServerUrl("http://host:8080/panel#frag")).isEqualTo("http://host:8080/panel")
    }

    @Test
    fun `normalizeServerUrl strips endpoint file names and keeps path prefix`() {
        assertThat(
            XtreamUrlFactory.normalizeServerUrl("http://host:8080/player_api.php?username=u&password=p")
        ).isEqualTo("http://host:8080")
        assertThat(XtreamUrlFactory.normalizeServerUrl("http://host/panel/get.php")).isEqualTo("http://host/panel")
        assertThat(XtreamUrlFactory.normalizeServerUrl("http://host/panel/XMLTV.php/")).isEqualTo("http://host/panel")
    }

    @Test
    fun `buildPlayerApiUrl works for stored urls that include player_api php and query`() {
        val url = XtreamUrlFactory.buildPlayerApiUrl(
            serverUrl = "http://host:8080/panel/player_api.php?username=u&password=p",
            username = "u",
            password = "p"
        )

        assertThat(url).isEqualTo("http://host:8080/panel/player_api.php?username=u&password=p")
    }

    @Test
    fun `buildPlaybackUrl uses the normalized base`() {
        val url = XtreamUrlFactory.buildPlaybackUrl(
            serverUrl = "http://host/get.php?x=y",
            username = "u",
            password = "p",
            kind = XtreamStreamKind.LIVE,
            streamId = 5L
        )

        assertThat(url).isEqualTo("http://host/live/u/p/5.ts")
    }

    @Test
    fun `direct source with spaces is kept percent-encoded`() {
        val internal = XtreamUrlFactory.buildInternalStreamUrl(
            providerId = 1L,
            kind = XtreamStreamKind.MOVIE,
            streamId = 9L,
            directSource = "http://cdn/x/My Movie (2020).mkv"
        )
        val token = XtreamUrlFactory.parseInternalStreamUrl(internal)
        assertThat(token?.directSource).isEqualTo("http://cdn/x/My%20Movie%20(2020).mkv")
    }

    @Test
    fun `direct source with disallowed scheme or control characters is still dropped`() {
        listOf(
            "javascript:alert(1)",
            "data:text/plain,hi",
            "ftp://cdn/a b.mkv",
            "http://cdn/a\nb.mkv",
            "http://cdn/a\r\nHost: x",
            "http://cdn/a%0Ab.mkv"
        ).forEach { source ->
            val internal = XtreamUrlFactory.buildInternalStreamUrl(1L, XtreamStreamKind.MOVIE, 9L, directSource = source)
            assertThat(XtreamUrlFactory.parseInternalStreamUrl(internal)?.directSource).isNull()
        }
    }
}
