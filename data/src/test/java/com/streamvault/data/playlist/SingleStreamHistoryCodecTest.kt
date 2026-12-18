package com.streamvault.data.playlist

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.ManagedPlaylistEntry
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// org.json is an Android framework class; Robolectric supplies the real implementation.
@RunWith(RobolectricTestRunner::class)
class SingleStreamHistoryCodecTest {

    @Test
    fun `entries round-trip through the stored json`() {
        val entries = listOf(
            ManagedPlaylistEntry(name = "News \"HD\"", url = "https://n.example/x?a=1&b=2", userAgent = "UA/1", referer = "https://r/"),
            ManagedPlaylistEntry(name = "", url = "rtsp://cam.local/live"),
            ManagedPlaylistEntry(name = "Keys", url = "https://c/a.mpd", drmScheme = DrmScheme.CLEARKEY, drmLicense = "00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100"),
            ManagedPlaylistEntry(name = "Cookie", url = "https://c/b.m3u8", headers = linkedMapOf("Cookie" to "a=b", "X-Token" to "t"))
        )

        val decoded = SingleStreamHistoryRepositoryImpl.decode(SingleStreamHistoryRepositoryImpl.encode(entries))

        assertThat(decoded).isEqualTo(entries)
    }

    @Test
    fun `decode drops blank urls, ignores junk and caps the list`() {
        val many = (1..15).joinToString(",", "[", "]") { """{"url":"https://h/$it"}""" }

        assertThat(SingleStreamHistoryRepositoryImpl.decode(many)).hasSize(SingleStreamHistoryRepositoryImpl.MAX_ENTRIES)
        assertThat(SingleStreamHistoryRepositoryImpl.decode("""[{"url":"  "},5,{"name":"x"}]""")).isEmpty()
        assertThat(SingleStreamHistoryRepositoryImpl.decode("")).isEmpty()
    }
}
