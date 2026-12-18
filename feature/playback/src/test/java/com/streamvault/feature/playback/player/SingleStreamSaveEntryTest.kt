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

    @Test
    fun `carries the stream's drm`() {
        val entry = buildSingleStreamSaveEntry(
            "https://example.com/live.mpd",
            "Ch",
            emptyMap(),
            com.streamvault.domain.model.StreamDrmSettings(com.streamvault.domain.model.DrmScheme.CLEARKEY, " 00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100 ")
        )
        assertThat(entry.drmScheme).isEqualTo(com.streamvault.domain.model.DrmScheme.CLEARKEY)
        assertThat(entry.drmLicense).isEqualTo("00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100")
    }
}
