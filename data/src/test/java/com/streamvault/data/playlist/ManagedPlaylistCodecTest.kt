package com.streamvault.data.playlist

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.parser.M3uParser
import com.streamvault.data.parser.M3uSourceIdentity
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.ManagedPlaylistException
import com.streamvault.domain.model.ManagedPlaylistIssue
import com.streamvault.domain.model.ManagedPlaylists
import org.junit.Assert.assertThrows
import org.junit.Test

class ManagedPlaylistCodecTest {

    private val entries = listOf(
        ManagedPlaylistEntry(name = "News, live", url = "https://news.example/live/index.m3u8"),
        ManagedPlaylistEntry(
            name = "Sport \"HD\" ✓",
            url = "http://10.0.0.5:8080/stream.ts?token=ab",
            userAgent = "Mozilla/5.0 (Linux)",
            referer = "https://sport.example/"
        ),
        ManagedPlaylistEntry(name = "Camera", url = "rtsp://cam.local/live")
    )

    @Test
    fun `encode then parse round-trips names, urls and headers`() {
        val parsed = ManagedPlaylistCodec.parse(ManagedPlaylistCodec.encode(entries))

        assertThat(parsed).isEqualTo(entries)
    }

    @Test
    fun `encoded playlist is read by the real M3U parser with headers as playback metadata`() {
        val encoded = ManagedPlaylistCodec.encode(entries)

        val result = M3uParser().parse(encoded.byteInputStream())

        assertThat(result.entries.map { it.name })
            .containsExactly("News, live", "Sport \"HD\" ✓", "Camera").inOrder()
        assertThat(result.entries.map { it.url }).containsExactly(
            "https://news.example/live/index.m3u8",
            "http://10.0.0.5:8080/stream.ts?token=ab",
            "rtsp://cam.local/live"
        ).inOrder()
        val sport = result.entries[1].playbackMetadata
        assertThat(sport?.userAgent).isEqualTo("Mozilla/5.0 (Linux)")
        assertThat(sport?.referer).isEqualTo("https://sport.example/")
        assertThat(result.entries[0].playbackMetadata?.userAgent).isNull()
    }

    @Test
    fun `a long cookie that can be saved is still sent with the imported channel`() {
        val cookie = "c=" + "x".repeat(5_000)
        val clean = ManagedPlaylistCodec.sanitize(
            ManagedPlaylistEntry(name = "a", url = "https://h.example/x", headers = mapOf("Cookie" to cookie))
        )

        val parsed = M3uParser().parse(ManagedPlaylistCodec.encode(listOf(clean)).byteInputStream())

        val metadata = parsed.entries.single().playbackMetadata!!
        assertThat((metadata.commonHeaders + metadata.streamHeaders)["Cookie"]).isEqualTo(cookie)
        assertThat(ManagedPlaylists.isValidHeaderValue("x".repeat(8_193))).isFalse()
    }

    @Test
    fun `a renamed entry keeps its channel identity`() {
        val before = ManagedPlaylistEntry(name = "News", url = "https://n.example/live.m3u8")
        val renamed = before.copy(name = "World News", identityName = "News")

        val encoded = ManagedPlaylistCodec.encode(listOf(renamed))
        val parsedBefore = M3uParser().parse(ManagedPlaylistCodec.encode(listOf(before)).byteInputStream())
        val parsedAfter = M3uParser().parse(encoded.byteInputStream())

        assertThat(parsedAfter.entries.single().name).isEqualTo("World News")
        assertThat(M3uSourceIdentity.stableLongId(1L, parsedAfter.entries.single()))
            .isEqualTo(M3uSourceIdentity.stableLongId(1L, parsedBefore.entries.single()))
        assertThat(ManagedPlaylistCodec.parse(encoded)).containsExactly(renamed)
    }

    @Test
    fun `a pipe in a stream url is stored encoded so the parser does not read it as headers`() {
        val clean = ManagedPlaylistCodec.sanitize(ManagedPlaylistEntry(name = "a", url = "https://h/x?k=a|b"))
        assertThat(clean.url).isEqualTo("https://h/x?k=a%7Cb")

        val parsed = M3uParser().parse(ManagedPlaylistCodec.encode(listOf(clean)).byteInputStream())
        assertThat(parsed.entries.single().url).isEqualTo("https://h/x?k=a%7Cb")
        assertThat(ManagedPlaylistCodec.sameStream("https://h/x?k=a|b", clean.url)).isTrue()
    }

    @Test
    fun `parse tolerates blank lines, unknown directives and a missing title`() {
        val content = """
            #EXTM3U

            #EXTINF:-1 tvg-name="x" group-title="A, B",
            #EXTGRP:Ignored
            https://host.example/a.m3u8

            https://other.example/b.m3u8
        """.trimIndent()

        val parsed = ManagedPlaylistCodec.parse(content)

        assertThat(parsed.map { it.name }).containsExactly("host.example", "other.example").inOrder()
        assertThat(parsed.map { it.url })
            .containsExactly("https://host.example/a.m3u8", "https://other.example/b.m3u8").inOrder()
    }

    @Test
    fun `sanitize trims values and defaults the name to the host`() {
        val clean = ManagedPlaylistCodec.sanitize(
            ManagedPlaylistEntry(name = "  ", url = "  https://user@cdn.example:443/x.m3u8 ", userAgent = " UA ")
        )

        assertThat(clean.url).isEqualTo("https://user@cdn.example:443/x.m3u8")
        assertThat(clean.name).isEqualTo("cdn.example")
        assertThat(clean.userAgent).isEqualTo("UA")
    }

    @Test
    fun `sanitize rejects line breaks, local files and unsupported schemes`() {
        listOf(
            ManagedPlaylistEntry(name = "a", url = "https://host/a\n#EXTINF:-1,evil"),
            ManagedPlaylistEntry(name = "a\r\nb", url = "https://host/a"),
            ManagedPlaylistEntry(name = "a", url = "https://host/a", referer = "x\ny"),
            ManagedPlaylistEntry(name = "a", url = "file:///sdcard/a.ts"),
            ManagedPlaylistEntry(name = "a", url = "content://media/1"),
            ManagedPlaylistEntry(name = "a", url = "javascript:alert(1)"),
            ManagedPlaylistEntry(name = "a", url = "https://"),
            ManagedPlaylistEntry(name = "a", url = "https://host/with space"),
            ManagedPlaylistEntry(name = "a", url = "")
        ).forEach { entry ->
            val error = assertThrows(ManagedPlaylistException::class.java) { ManagedPlaylistCodec.sanitize(entry) }
            assertThat(error.issue).isEqualTo(ManagedPlaylistIssue.INVALID_INPUT)
        }
    }

    @Test
    fun `supported schemes match what the importer accepts for stream entries`() {
        listOf(
            "http://h/a", "https://h/a", "rtsp://h/a", "rtsps://h/a", "rtmp://h/live/a",
            "udp://@239.0.0.1:1234", "rtp://239.0.0.1:5004"
        ).forEach { url ->
            assertThat(ManagedPlaylistCodec.isSupportedStreamUrl(url)).isTrue()
            assertThat(com.streamvault.data.util.UrlSecurityPolicy.isAllowedStreamEntryUrl(url)).isTrue()
        }
    }

    @Test
    fun `sameStream ignores scheme and host case but not path case`() {
        assertThat(ManagedPlaylistCodec.sameStream("HTTPS://Host.Example/Live", " https://host.example/Live ")).isTrue()
        assertThat(ManagedPlaylistCodec.sameStream("https://host.example/Live", "https://host.example/live")).isFalse()
    }

    @Test
    fun `drm round-trips and the real M3U parser reads it as playback metadata`() {
        val drm = listOf(
            ManagedPlaylistEntry(
                name = "Keys",
                url = "https://cdn.example/a.mpd",
                drmScheme = DrmScheme.CLEARKEY,
                drmLicense = "00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100"
            ),
            ManagedPlaylistEntry(
                name = "Server",
                url = "https://cdn.example/b.mpd",
                drmScheme = DrmScheme.WIDEVINE,
                drmLicense = "https://license.example/wv?token=1"
            ),
            ManagedPlaylistEntry(name = "Manifest", url = "https://cdn.example/c.mpd", drmScheme = DrmScheme.PLAYREADY),
            ManagedPlaylistEntry(name = "Plain", url = "https://cdn.example/d.m3u8")
        )
        val encoded = ManagedPlaylistCodec.encode(drm)

        assertThat(ManagedPlaylistCodec.parse(encoded)).isEqualTo(drm)

        val metadata = M3uParser().parse(encoded.byteInputStream()).entries.map { it.playbackMetadata }
        assertThat(metadata[0]?.drmScheme).isEqualTo(DrmScheme.CLEARKEY)
        assertThat(metadata[0]?.staticClearKeyLicense?.keys).hasSize(1)
        assertThat(metadata[1]?.drmScheme).isEqualTo(DrmScheme.WIDEVINE)
        assertThat(metadata[1]?.licenseUrl).isEqualTo("https://license.example/wv?token=1")
        assertThat(metadata[2]?.drmScheme).isEqualTo(DrmScheme.PLAYREADY)
        assertThat(metadata[3]?.drmScheme).isNull()
    }

    @Test
    fun `an invalid drm license is refused and a license without a scheme is dropped`() {
        val error = assertThrows(ManagedPlaylistException::class.java) {
            ManagedPlaylistCodec.sanitize(
                ManagedPlaylistEntry(name = "a", url = "https://h/x.mpd", drmScheme = DrmScheme.WIDEVINE, drmLicense = "00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100")
            )
        }
        assertThat(error.issue).isEqualTo(ManagedPlaylistIssue.INVALID_INPUT)

        val clean = ManagedPlaylistCodec.sanitize(ManagedPlaylistEntry(name = "a", url = "https://h/x.mpd", drmLicense = "00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100"))
        assertThat(clean.drmLicense).isEmpty()
    }

    @Test
    fun `other headers round-trip as one EXTHTTP line the importer sends`() {
        val entry = ManagedPlaylistEntry(
            name = "Cookie \"quoted\"",
            url = "https://cdn.example/live.m3u8",
            headers = linkedMapOf("Cookie" to "SESSIONID=a\"b\\c", "Origin" to "https://site.example")
        )
        val encoded = ManagedPlaylistCodec.encode(listOf(entry))

        assertThat(encoded.lines().count { it.startsWith("#EXTHTTP:") }).isEqualTo(1)
        assertThat(ManagedPlaylistCodec.parse(encoded)).containsExactly(entry)

        val metadata = M3uParser().parse(encoded.byteInputStream()).entries.single().playbackMetadata!!
        assertThat(metadata.commonHeaders).containsEntry("Cookie", "SESSIONID=a\"b\\c")
        assertThat(metadata.commonHeaders).containsEntry("Origin", "https://site.example")
    }

    @Test
    fun `headers that cannot be sent are refused`() {
        val error = assertThrows(ManagedPlaylistException::class.java) {
            ManagedPlaylistCodec.sanitize(ManagedPlaylistEntry(name = "a", url = "https://h/x", headers = mapOf("Host" to "evil")))
        }
        assertThat(error.issue).isEqualTo(ManagedPlaylistIssue.INVALID_INPUT)
    }
}
