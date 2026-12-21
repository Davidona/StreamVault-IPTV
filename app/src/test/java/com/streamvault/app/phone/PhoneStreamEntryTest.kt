package com.streamvault.app.phone

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ManagedPlaylistEntry
import org.junit.Test

class PhoneStreamEntryTest {

    @Test
    fun `a phone form becomes a trimmed stream entry`() {
        val entry = phoneStreamEntry(
            mapOf("url" to " https://cdn.example/a.m3u8 ", "name" to " News ", "user_agent" to "UA", "referer" to "")
        )
        assertThat(entry).isEqualTo(ManagedPlaylistEntry("News", "https://cdn.example/a.m3u8", userAgent = "UA"))
    }

    @Test
    fun `unsupported links and header injection are refused`() {
        assertThat(phoneStreamEntry(mapOf("url" to "javascript:alert(1)"))).isNull()
        assertThat(phoneStreamEntry(mapOf("url" to "file:///data/x"))).isNull()
        assertThat(phoneStreamEntry(mapOf("url" to ""))).isNull()
        assertThat(phoneStreamEntry(mapOf("url" to "https://h/x", "user_agent" to "a\r\nX-Evil: 1"))).isNull()
        assertThat(phoneStreamEntry(mapOf("url" to "https://h/x", "name" to "a\nb"))).isNull()
    }

    @Test
    fun `a pasted link with options is split and keeps its drm`() {
        val entry = phoneStreamEntry(
            mapOf(
                "url" to "https://cdn.example/a.mpd|User-Agent=Mozilla/5.0 (X11)&drmScheme=clearkey" +
                    "&drmLicense=00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100"
            )
        )!!
        assertThat(entry.url).isEqualTo("https://cdn.example/a.mpd")
        assertThat(entry.userAgent).isEqualTo("Mozilla/5.0 (X11)")
        assertThat(entry.drmScheme).isEqualTo(com.streamvault.domain.model.DrmScheme.CLEARKEY)
        assertThat(phoneStreamEntry(mapOf("url" to "https://cdn.example/a.m3u8|Cookie=s=1"))!!.headers)
            .containsExactly("Cookie", "s=1")

        assertThat(phoneStreamEntry(mapOf("url" to "https://cdn.example/a.mpd|drmScheme=widevine&drmLicense=bad"))).isNull()
    }
}
