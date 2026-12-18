package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SingleStreamSaveEntryTest {

    @Test
    fun `uses the title as the name`() {
        val entry = buildSingleStreamSaveEntry("https://example.com/live.m3u8", "My Channel", emptyMap())
        assertThat(entry.name).isEqualTo("My Channel")
        assertThat(entry.url).isEqualTo("https://example.com/live.m3u8")
        assertThat(entry.userAgent).isEmpty()
        assertThat(entry.referer).isEmpty()
    }

    @Test
    fun `falls back to the host when the title is blank`() {
        val entry = buildSingleStreamSaveEntry("https://cdn.example.com:8080/live.m3u8", "  ", emptyMap())
        assertThat(entry.name).isEqualTo("cdn.example.com")
    }

    @Test
    fun `reads user agent and referer case-insensitively`() {
        val entry = buildSingleStreamSaveEntry(
            "https://example.com/live.m3u8",
            "Ch",
            mapOf("user-agent" to " VLC/3 ", "REFERER" to "https://example.com/")
        )
        assertThat(entry.userAgent).isEqualTo("VLC/3")
        assertThat(entry.referer).isEqualTo("https://example.com/")
    }

    @Test
    fun `ignores other headers`() {
        val entry = buildSingleStreamSaveEntry(
            "https://example.com/live.m3u8",
            "Ch",
            mapOf("Authorization" to "Bearer x")
        )
        assertThat(entry.userAgent).isEmpty()
        assertThat(entry.referer).isEmpty()
    }
}
