package com.streamvault.domain.util

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import org.junit.Test

class AutomaticProviderNameTest {
    private fun name(url: String, vararg taken: String) = AutomaticProviderName.forUrl(url, taken.toList())

    @Test
    fun `a server is named after its host, without login, port or path`() {
        assertThat(name("http://line.example.com:8080")).isEqualTo("line.example.com")
        assertThat(name("https://www.Example.com/c/")).isEqualTo("example.com")
        assertThat(name("http://10.0.2.2:18080")).isEqualTo("10.0.2.2")
        assertThat(name("http://user:secret@example.com:80/x")).isEqualTo("example.com")
    }

    @Test
    fun `a playlist link keeps a telling file name and drops generic ones`() {
        assertThat(name("https://lists.example.com/uk_sports.m3u")).isEqualTo("uk sports")
        listOf(
            "http://example.com:8080/get.php?username=joe&password=secret&type=m3u_plus",
            "https://example.com/playlist.m3u8",
            "https://example.com/tv_channels_joe_plus.m3u",
            "https://example.com/a1b2c3d4e5f6a7b8c9.m3u"
        ).forEach { assertThat(name(it)).isEqualTo("example.com") }
        assertThat(name("file:///data/user/0/app/files/m3u_1734567890123.m3u")).isEqualTo("M3U Playlist")
    }

    @Test
    fun `a second account on the same server gets a number`() {
        assertThat(name("http://example.com", "Example.com")).isEqualTo("example.com (2)")
        assertThat(name("http://example.com", "example.com", "example.com (2)")).isEqualTo("example.com (3)")
    }

    @Test
    fun `only names older versions made up are outdated`() {
        val xtream = LegacyProvider(
            name = "joe@example.com:8080", type = ProviderType.XTREAM_CODES,
            serverUrl = "http://example.com:8080", username = "joe"
        )
        val m3uUrl = "http://example.com/get.php?username=joe"
        val m3u = LegacyProvider(name = "get.php", type = ProviderType.M3U, serverUrl = m3uUrl, m3uUrl = m3uUrl)
        assertThat(AutomaticProviderName.isOutdated(xtream)).isTrue()
        assertThat(AutomaticProviderName.isOutdated(m3u)).isTrue()
        assertThat(AutomaticProviderName.isOutdated(xtream.copy(name = "Living room"))).isFalse()
        assertThat(AutomaticProviderName.isOutdated(xtream.copy(name = "example.com"))).isFalse()
        assertThat(AutomaticProviderName.isOutdated(m3u.copy(name = "example.com"))).isFalse()
    }

    @Test
    fun `every joined name stays visible`() {
        assertThat(joinProviderNames(listOf("Alpha", "Bravo"))).isEqualTo("Alpha + Bravo")
        val joined = joinProviderNames(listOf("very-long-first.example.com", "another-long-second.example.com"))
        assertThat(joined.length).isAtMost(40)
        assertThat(joined).startsWith("very-long")
        assertThat(joined).contains("… + another")
        assertThat(shortSourceName("very-long-first-server.example.com + 1 more", 30)).isEqualTo("very-long-first-serv… + 1 more")
        assertThat(shortSourceName("Living room")).isEqualTo("Living room")
    }
}
