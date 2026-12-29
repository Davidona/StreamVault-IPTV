package com.streamvault.data.parser

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.GZIPOutputStream

/**
 * Unit tests for [M3uParser].
 *
 * All tests run on the host JVM — no Android framework needed.
 */
class M3uParserTest {

    private lateinit var parser: M3uParser

    @Before
    fun setUp() {
        parser = M3uParser()
    }

    // ── Happy path ─────────────────────────────────────────────────

    @Test
    fun `parse_validPlaylist_returnsEntries`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="cnn" tvg-name="CNN" tvg-logo="http://logo.png" group-title="News",CNN International
            http://stream.example.com/cnn.m3u8
            #EXTINF:-1 tvg-id="bbc" tvg-name="BBC" group-title="News",BBC World
            http://stream.example.com/bbc.ts
            #EXTINF:-1 group-title="Sports",Sports Channel
            http://stream.example.com/sports.ts
        """.trimIndent()

        val entries = parseEntries(m3u)

        assertThat(entries).hasSize(3)

        val cnn = entries[0]
        assertThat(cnn.name).isEqualTo("CNN International")
        assertThat(cnn.tvgId).isEqualTo("cnn")
        assertThat(cnn.tvgName).isEqualTo("CNN")
        assertThat(cnn.tvgLogo).isEqualTo("http://logo.png")
        assertThat(cnn.groupTitle).isEqualTo("News")
        assertThat(cnn.url).isEqualTo("http://stream.example.com/cnn.m3u8")

        val bbc = entries[1]
        assertThat(bbc.name).isEqualTo("BBC World")
        assertThat(bbc.tvgId).isEqualTo("bbc")
        assertThat(bbc.tvgLogo).isNull()

        val sports = entries[2]
        assertThat(sports.name).isEqualTo("Sports Channel")
        assertThat(sports.groupTitle).isEqualTo("Sports")
    }

    @Test
    fun `parse_kodiAdaptiveDirectives_attachesPlaybackMetadataToEntry`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="DRM",Protected channel
            #KODIPROP:inputstream.adaptive.manifest_type=mpd
            #KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha
            #KODIPROP:inputstream.adaptive.license_key=https://license.example/key
            #KODIPROP:inputstream.adaptive.license_headers=Authorization=Bearer%20token
            #EXTVLCOPT:http-user-agent=Mozilla/5.0
            https://stream.example.com/channel.mpd
        """.trimIndent()

        val entry = parseEntries(m3u).single()

        assertThat(entry.playbackMetadata?.manifestType).isEqualTo(com.streamvault.domain.model.StreamType.DASH)
        assertThat(entry.playbackMetadata?.drmScheme).isEqualTo(com.streamvault.domain.model.DrmScheme.WIDEVINE)
        assertThat(entry.playbackMetadata?.licenseUrl).isEqualTo("https://license.example/key")
        assertThat(entry.playbackMetadata?.licenseHeaders?.get("Authorization")).isEqualTo("Bearer token")
        assertThat(entry.userAgent).isEqualTo("Mozilla/5.0")
    }

    @Test
    fun `parse_extinfUserAgent_isRetainedInPlaybackMetadata`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 user-agent="EntryAgent/1.0" group-title="News",News
            https://stream.example.com/news.m3u8
        """.trimIndent()

        val entry = parseEntries(m3u).single()

        assertThat(entry.userAgent).isEqualTo("EntryAgent/1.0")
        assertThat(entry.playbackMetadata?.userAgent).isEqualTo("EntryAgent/1.0")
    }

    @Test
    fun `parse_headerUserAgent_isRetainedInPlaybackMetadata`() {
        val m3u = """
            #EXTM3U user-agent="GlobalAgent/1.0"
            #EXTINF:-1 group-title="News",News
            https://stream.example.com/news.m3u8
        """.trimIndent()

        val entry = parseEntries(m3u).single()

        assertThat(entry.userAgent).isEqualTo("GlobalAgent/1.0")
        assertThat(entry.playbackMetadata?.userAgent).isEqualTo("GlobalAgent/1.0")
    }

    @Test
    fun `parse_pipeHeadersOnStreamUrl_stripsSuffixAndAttachesMetadata`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-logo="https://img.example/cnn.png" group-title="Notícias",CNN Brasil FHD
            https://stream.example.com/cnnbrasil/index.m3u8|Referer=https://embed.example/&User-Agent=Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36
        """.trimIndent()

        val entry = parseEntries(m3u).single()

        assertThat(entry.url).isEqualTo("https://stream.example.com/cnnbrasil/index.m3u8")
        assertThat(entry.userAgent).isEqualTo(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
        )
        assertThat(entry.playbackMetadata?.referer).isEqualTo("https://embed.example/")
        assertThat(entry.playbackMetadata?.userAgent).isEqualTo(entry.userAgent)
    }

    @Test
    fun `parse_pipeHeadersOnStreamUrl_decodesPercentEncodedValues`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="News",News
            https://stream.example.com/news.m3u8|Referer=https%3A%2F%2Fembed.example%2F&User-Agent=Mozilla%2F5.0%20Test
        """.trimIndent()

        val entry = parseEntries(m3u).single()

        assertThat(entry.playbackMetadata?.referer).isEqualTo("https://embed.example/")
        assertThat(entry.playbackMetadata?.userAgent).isEqualTo("Mozilla/5.0 Test")
    }

    @Test
    fun `parseStreaming_refusesHlsMediaAndMasterPlaylists`() {
        val manifests = listOf(
            "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6.0,\nseg1.ts\n",
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nlow/index.m3u8\n"
        )

        manifests.forEach { manifest ->
            var entries = 0
            val failure = runCatching {
                runBlocking {
                    M3uParser().parseStreaming(manifest.byteInputStream(), onEntry = { entries++ })
                }
            }.exceptionOrNull()

            assertThat(failure).isInstanceOf(M3uLinkIsStreamException::class.java)
            assertThat(entries).isEqualTo(0)
        }
    }

    @Test
    fun `parse_pipeHeadersOnStreamUrl_skipsAnEmptyOption`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1,News
            https://stream.example.com/news.m3u8|User-Agent=VLC&Referer=
        """.trimIndent()

        val entry = parseEntries(m3u).single()

        assertThat(entry.url).isEqualTo("https://stream.example.com/news.m3u8")
        assertThat(entry.userAgent).isEqualTo("VLC")
    }

    @Test
    fun `parse_pipeHeadersOnStreamUrl_keepsAdditionalHeaders`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="News",News
            https://stream.example.com/news.m3u8|Origin=https://embed.example&X-Custom=value
        """.trimIndent()

        val entry = parseEntries(m3u).single()

        assertThat(entry.url).isEqualTo("https://stream.example.com/news.m3u8")
        assertThat(entry.playbackMetadata?.commonHeaders).containsEntry("Origin", "https://embed.example")
        assertThat(entry.playbackMetadata?.commonHeaders).containsEntry("X-Custom", "value")
    }

    @Test
    fun `parse_pipeDrmOnStreamUrl_setsDrmAndIsNeverSentAsHeaders`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1,Keys
            https://cdn.example/a.mpd|User-Agent=UA&drmScheme=clearkey&drmLicense=00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100&Cookie=s=1
            #EXTINF:-1,Server
            https://cdn.example/b.mpd|drmScheme=com.widevine.alpha&drmLicense=https://license.example/wv
            #EXTINF:-1,Keys only
            https://cdn.example/c.mpd|drmLicense=00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100
        """.trimIndent()

        val entries = parseEntries(m3u)
        val keys = entries[0].playbackMetadata!!
        assertThat(entries[0].url).isEqualTo("https://cdn.example/a.mpd")
        assertThat(keys.drmScheme).isEqualTo(com.streamvault.domain.model.DrmScheme.CLEARKEY)
        assertThat(keys.staticClearKeyLicense!!.keys).hasSize(1)
        assertThat(keys.userAgent).isEqualTo("UA")
        assertThat(keys.commonHeaders).containsExactly("Cookie", "s=1")

        val server = entries[1].playbackMetadata!!
        assertThat(server.drmScheme).isEqualTo(com.streamvault.domain.model.DrmScheme.WIDEVINE)
        assertThat(server.licenseUrl).isEqualTo("https://license.example/wv")
        assertThat(server.commonHeaders).isEmpty()

        val keysOnly = entries[2].playbackMetadata!!
        assertThat(keysOnly.drmScheme).isEqualTo(com.streamvault.domain.model.DrmScheme.CLEARKEY)
        assertThat(keysOnly.staticClearKeyLicense).isNotNull()
    }

    @Test
    fun `parseStreaming_pipeDrmOnStreamUrl_setsDrm`() = runBlocking {
        val m3u = """
            #EXTM3U
            #EXTINF:-1,Keys
            https://cdn.example/a.mpd|drmScheme=clearkey&drmLicense=00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100
        """.trimIndent()
        val entries = mutableListOf<M3uParser.M3uEntry>()

        parser.parseStreaming(m3u.byteInputStream(), onEntry = { entries += it })

        val metadata = entries.single().playbackMetadata!!
        assertThat(metadata.drmScheme).isEqualTo(com.streamvault.domain.model.DrmScheme.CLEARKEY)
        assertThat(metadata.commonHeaders).isEmpty()
    }

    @Test
    fun `parse_malformedEntry_skipsGracefully`() {
        // Second entry has no URL line — should be skipped
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="News",Good Channel
            http://stream.example.com/good.ts
            #EXTINF:-1 group-title="News",Bad Channel
            #EXTINF:-1 group-title="News",Another Good Channel
            http://stream.example.com/another.ts
        """.trimIndent()

        val entries = parseEntries(m3u)

        // "Bad Channel" is skipped since its "URL" line is another #EXTINF
        assertThat(entries.map { it.name }).containsExactly("Good Channel", "Another Good Channel")
    }

    @Test
    fun `parse_emptyInputStream_returnsEmptyList`() {
        val entries = parseEntries("")
        assertThat(entries).isEmpty()
    }

    @Test
    fun `parse_noExtinfHeader_skipsLines`() {
        // Bare URLs without #EXTINF preamble should be ignored
        val m3u = """
            http://stream.example.com/channel1.ts
            http://stream.example.com/channel2.ts
        """.trimIndent()

        val entries = parseEntries(m3u)
        assertThat(entries).isEmpty()
    }

    // ── Attribute parsing ─────────────────────────────────────────

    @Test
    fun `parse_quotedAttributes_extractsCorrectly`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="Movies HD" tvg-id="movie1",Action Movie
            http://vod.example.com/movie1.mp4
        """.trimIndent()

        val entries = parseEntries(m3u)

        assertThat(entries).hasSize(1)
        assertThat(entries[0].groupTitle).isEqualTo("Movies HD")
    }

    @Test
    fun `parse_quotedAttributes_withSpacesOrSpecialChars`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="Al Jazeera | Arabic" tvg-name="Al Jazeera",Al Jazeera Arabic
            http://stream.example.com/aljazeera.ts
        """.trimIndent()

        val entries = parseEntries(m3u)

        assertThat(entries).hasSize(1)
        assertThat(entries[0].groupTitle).isEqualTo("Al Jazeera | Arabic")
    }

    @Test
    fun `parse_extgrpDirective_between_extinf_and_url_setsGroupTitle`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="cnn",CNN International
            #EXTGRP:News
            http://stream.example.com/cnn.m3u8
        """.trimIndent()

        val entry = parseEntries(m3u).single()

        assertThat(entry.groupTitle).isEqualTo("News")
    }

    @Test
    fun `parse_extgrpDirective_overrides_missing_groupTitle_even_with_other_directives`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="espn",ESPN
            #EXTVLCOPT:http-user-agent=CustomAgent
            #EXTGRP="Sports"
            http://stream.example.com/espn.m3u8
        """.trimIndent()

        val entry = parseEntries(m3u).single()

        assertThat(entry.groupTitle).isEqualTo("Sports")
    }

    @Test
    fun `parse_headerUrlTvg_extractsGuideUrl`() {
        val result = parser.parse(
            """
            #EXTM3U url-tvg="https://epg.example.com/guide.xml.gz"
            #EXTINF:-1 tvg-id="cnn" group-title="News",CNN
            http://stream.example.com/cnn.m3u8
            """.trimIndent().byteInputStream()
        )

        assertThat(result.header.tvgUrl).isEqualTo("https://epg.example.com/guide.xml.gz")
        assertThat(result.entries.single().tvgId).isEqualTo("cnn")
    }

    @Test
    fun `parse_headerAliases_extractGuideUrl`() {
        val variants = listOf("x-tvg-url", "tvg-url", "url-xml")

        variants.forEach { attribute ->
            val result = parser.parse(
                """
                #EXTM3U $attribute="https://epg.example.com/$attribute.xml.gz"
                #EXTINF:-1 group-title="News",CNN
                http://stream.example.com/cnn.m3u8
                """.trimIndent().byteInputStream()
            )

            assertThat(result.header.tvgUrl).isEqualTo("https://epg.example.com/$attribute.xml.gz")
        }
    }

    @Test
    fun `parse_headerWithUtf8Bom_extractsGuideUrl`() {
        val result = parser.parse(
            (
                "\uFEFF#EXTM3U x-tvg-url=\"https://epg.example.com/guide.xml\"\n" +
                    "#EXTINF:-1 tvg-id=\"foxlivenow_foxlivenow_US\" group-title=\"News\",LiveNOW from FOX\n" +
                    "https://stream.example.com/live.m3u8\n"
                ).byteInputStream()
        )

        assertThat(result.header.tvgUrl).isEqualTo("https://epg.example.com/guide.xml")
        assertThat(result.entries.single().tvgId).isEqualTo("foxlivenow_foxlivenow_US")
    }

    @Test
    fun `parse_headerWithMultipleEpgUrls_retainsDistinctUrlsInOrder`() {
        val result = parser.parse(
            """
            #EXTM3U x-tvg-url="https://epg.example.com/guide.xml.gz, https://backup.example.com/guide.xml"
            #EXTINF:-1 group-title="News",CNN
            http://stream.example.com/cnn.m3u8
            """.trimIndent().byteInputStream()
        )

        assertThat(result.header.tvgUrls).containsExactly(
            "https://epg.example.com/guide.xml.gz",
            "https://backup.example.com/guide.xml"
        ).inOrder()
    }

    @Test
    fun `later EXTM3U lines keep the guide URLs of earlier ones`() = runBlocking {
        val playlist = """
            #EXTM3U
            #EXTM3U x-tvg-url="https://epg.example.com/one.xml.gz"
            #EXTM3U x-tvg-url="https://epg.example.com/two.xml.gz"
            #EXTINF:-1,One
            http://stream.example.com/one.m3u8
            #EXTM3U
            #EXTINF:-1,Two
            http://stream.example.com/two.m3u8
        """.trimIndent()
        val expected = arrayOf("https://epg.example.com/one.xml.gz", "https://epg.example.com/two.xml.gz")

        val parsed = parser.parse(playlist.byteInputStream())
        var streamed = emptyList<String>()
        parser.parseStreaming(
            inputStream = playlist.byteInputStream(),
            onHeader = { streamed = it.tvgUrls },
            onEntry = {}
        )

        assertThat(parsed.header.tvgUrls).containsExactly(*expected).inOrder()
        assertThat(streamed).containsExactly(*expected).inOrder()
    }

    @Test
    fun `parseStreaming_reportsMalformedCandidate`() = runBlocking {
        var invalidEntries = 0

        parser.parseStreaming(
            inputStream = """
                #EXTM3U
                #EXTINF:-1,Missing URL
                not-a-stream-url
            """.trimIndent().byteInputStream(),
            onEntry = { error("Expected malformed entry to be rejected") },
            onInvalidEntry = { invalidEntries++ }
        )

        assertThat(invalidEntries).isEqualTo(1)
    }

    @Test
    fun `parseStreaming_keepsEntriesWithEmptyTitleOrMissingComma`() = runBlocking {
        val entries = mutableListOf<M3uParser.M3uEntry>()
        var invalidEntries = 0

        parser.parseStreaming(
            inputStream = """
                #EXTM3U
                #EXTINF:-1 tvg-id="bbc1" tvg-name="BBC One" group-title="UK",
                https://stream.example.com/bbc1.m3u8
                #EXTINF:-1 tvg-id="itv1" group-title="UK"
                https://stream.example.com/itv1.m3u8
                #EXTINF:-1 group-title="UK",
                https://stream.example.com/live/Channel_Four.ts?token=abc
                #EXTINF
                https://stream.example.com/dropped.ts
            """.trimIndent().byteInputStream(),
            onEntry = entries::add,
            onInvalidEntry = { invalidEntries++ }
        )

        assertThat(entries.map { it.name }).containsExactly("BBC One", "itv1", "Channel_Four").inOrder()
        assertThat(entries.map { it.groupTitle }).containsExactly("UK", "UK", "UK")
        assertThat(invalidEntries).isEqualTo(1)
    }

    @Test
    fun `parseStreaming_reportsUnsupportedSchemeSeparatelyAndEscapesIllegalCharacters`() = runBlocking {
        val entries = mutableListOf<M3uParser.M3uEntry>()
        var invalidEntries = 0
        var unsupportedEntries = 0

        parser.parseStreaming(
            inputStream = """
                #EXTM3U
                #EXTINF:-1,Ace channel
                acestream://0123456789abcdef
                #EXTINF:-1,Spaced movie
                http://vod.example.com/movies/My Movie [2024].mkv
                #EXTINF:-1,Missing URL
                not-a-stream-url
            """.trimIndent().byteInputStream(),
            onEntry = entries::add,
            onInvalidEntry = { invalidEntries++ },
            onUnsupportedUrl = { unsupportedEntries++ }
        )

        assertThat(entries.map { it.url })
            .containsExactly("http://vod.example.com/movies/My%20Movie%20%5B2024%5D.mkv")
        assertThat(unsupportedEntries).isEqualTo(1)
        assertThat(invalidEntries).isEqualTo(1)
    }

    @Test
    fun `parseStreaming_reportsReplacedAndUnterminatedCandidates`() = runBlocking {
        val entries = mutableListOf<M3uParser.M3uEntry>()
        var invalidEntries = 0

        parser.parseStreaming(
            inputStream = """
                #EXTM3U
                #EXTINF:-1,Replaced candidate
                #EXTINF:-1,Valid candidate
                https://stream.example.com/valid.ts
                #EXTINF:-1,Unterminated candidate
            """.trimIndent().byteInputStream(),
            onEntry = entries::add,
            onInvalidEntry = { invalidEntries++ }
        )

        assertThat(entries.map { it.name }).containsExactly("Valid candidate")
        assertThat(invalidEntries).isEqualTo(2)
    }

    @Test
    fun `parse_utf16Bom_decodesPlaylist`() {
        val playlist = "#EXTM3U\n#EXTINF:-1 tvg-id=\"cafe\" group-title=\"Café\",Café\nhttps://stream.example.com/cafe.m3u8\n"
        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + playlist.toByteArray(Charsets.UTF_16LE)

        val result = parser.parse(utf16.inputStream())

        assertThat(result.entries.single().name).isEqualTo("Café")
        assertThat(result.entries.single().groupTitle).isEqualTo("Café")
    }

    @Test
    fun `parse_utf16BigEndianBom_decodesPlaylist`() {
        val playlist = "#EXTM3U\n#EXTINF:-1 tvg-id=\"cafe\" group-title=\"Café\",Café\nhttps://stream.example.com/cafe.m3u8\n"
        val utf16 = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + playlist.toByteArray(Charsets.UTF_16BE)

        val result = parser.parse(utf16.inputStream())

        assertThat(result.entries.single().name).isEqualTo("Café")
        assertThat(result.entries.single().groupTitle).isEqualTo("Café")
    }

    @Test
    fun `parse_windows1252WithoutCharset_usesLegacyFallback`() {
        val windows1252 = Charset.forName("windows-1252")
        val playlist = "#EXTM3U\n#EXTINF:-1 tvg-id=\"café-tv\" group-title=\"Ciné – FR\",Café Télévision\nhttps://stream.example.com/cafe.ts\n"

        val result = parser.parse(playlist.toByteArray(windows1252).inputStream())

        val entry = result.entries.single()
        assertThat(entry.name).isEqualTo("Café Télévision")
        assertThat(entry.groupTitle).isEqualTo("Ciné – FR")
        assertThat(entry.tvgId).isEqualTo("café-tv")
    }

    @Test
    fun `parse_honorsValidatedIso88591Charset`() {
        val iso88591 = Charsets.ISO_8859_1
        val playlist = "#EXTM3U\n#EXTINF:-1 group-title=\"Télévision\",Café\nhttps://stream.example.com/cafe.ts\n"

        val result = parser.parse(
            playlist.toByteArray(iso88591).inputStream(),
            declaredCharset = iso88591
        )

        assertThat(result.entries.single().name).isEqualTo("Café")
        assertThat(result.entries.single().groupTitle).isEqualTo("Télévision")
    }

    @Test
    fun `parse_bomTakesPrecedenceOverDeclaredCharset`() {
        val playlist = "#EXTM3U\n#EXTINF:-1,Café\nhttps://stream.example.com/cafe.ts\n"
        val utf8WithBom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            playlist.toByteArray(Charsets.UTF_8)

        val result = parser.parse(
            utf8WithBom.inputStream(),
            declaredCharset = Charset.forName("windows-1252")
        )

        assertThat(result.entries.single().name).isEqualTo("Café")
    }

    @Test
    fun `parse_ignoresUnsupportedDeclaredCharsetAndUsesUtf8Policy`() {
        val playlist = "#EXTM3U\n#EXTINF:-1,Chaîne Été\nhttps://stream.example.com/ete.ts\n"

        val result = parser.parse(
            playlist.toByteArray(Charsets.UTF_8).inputStream(),
            declaredCharset = Charset.forName("UTF-32BE")
        )

        assertThat(result.entries.single().name).isEqualTo("Chaîne Été")
    }

    @Test
    fun `parse_invalidUtf8Sequence_fallsBackWithoutReplacementCharacters`() {
        val prefix = "#EXTM3U\n#EXTINF:-1 group-title=\"Legacy\",".toByteArray()
        val malformedName = byteArrayOf(0xC3.toByte(), 0x28)
        val suffix = "\nhttps://stream.example.com/legacy.ts\n".toByteArray()

        val result = parser.parse((prefix + malformedName + suffix).inputStream())

        assertThat(result.entries.single().name).isEqualTo("Ã(")
        assertThat(result.entries.single().name).doesNotContain("�")
    }

    @Test
    fun `parseStreaming_windows1252Fallback_preservesAccentedEpgIdentity`() = runBlocking {
        val entries = mutableListOf<M3uParser.M3uEntry>()
        val playlist = "#EXTM3U\n#EXTINF:-1 tvg-id=\"chaîne-é\" group-title=\"Télé\",Chaîne Été\nhttps://stream.example.com/ete.ts\n"

        parser.parseStreaming(
            inputStream = playlist.toByteArray(Charset.forName("windows-1252")).inputStream(),
            onEntry = entries::add
        )

        assertThat(entries.single().tvgId).isEqualTo("chaîne-é")
        assertThat(entries.single().name).isEqualTo("Chaîne Été")
    }

    @Test
    fun `parse_headerGuideUrls_deduplicatesAndCapsAtEightInSourceOrder`() {
        val urls = (1..10).map { "https://epg.example.com/$it.xml" }
        val headerUrls = (urls.take(2) + urls[0] + urls.drop(2)).joinToString(", ")
        val result = parser.parse(
            """
                #EXTM3U x-tvg-url="$headerUrls"
                #EXTINF:-1,News
                https://stream.example.com/news.ts
            """.trimIndent().byteInputStream()
        )

        assertThat(result.header.tvgUrls).containsExactlyElementsIn(urls.take(8)).inOrder()
    }

    @Test
    fun `parse_catchUpAttributes_extracted`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 catchup="xc" catchup-source="http://catchup.example.com/ch1/{utc}-{utcend}.ts" group-title="Live",Live Channel
            http://stream.example.com/ch1.ts
        """.trimIndent()

        val entries = parseEntries(m3u)

        assertThat(entries).hasSize(1)
        with(entries[0]) {
            assertThat(catchUp).isEqualTo("xc")
            assertThat(catchUpSource).isEqualTo("http://catchup.example.com/ch1/{utc}-{utcend}.ts")
        }
    }

    @Test
    fun `parse_catchUpTypeCorrectionAndLegacyTimeshift`() {
        val result = parser.parse(
            """
                #EXTM3U catchup-correction="-2.5"
                #EXTINF:-1 catchup-type="shift" catchup-days="7" catchup-correction="1.25",Shift Channel
                https://stream.example.com/shift.ts
                #EXTINF:-1 timeshift="3",Legacy Channel
                https://stream.example.com/legacy.ts
            """.trimIndent().byteInputStream()
        )

        assertThat(result.header.catchUpCorrectionSeconds).isEqualTo(-9_000)
        assertThat(result.entries).hasSize(2)
        with(result.entries[0]) {
            assertThat(catchUpType).isEqualTo("shift")
            assertThat(catchUpDays).isEqualTo(7)
            assertThat(catchUpCorrectionSeconds).isEqualTo(4_500)
        }
        with(result.entries[1]) {
            assertThat(catchUpType).isEqualTo("shift")
            assertThat(catchUpDays).isEqualTo(3)
            assertThat(catchUpCorrectionSeconds).isEqualTo(-9_000)
        }

        val channels = parser.parseToChannels(
            """
                #EXTM3U catchup-correction="-2.5"
                #EXTINF:-1 catchup-type="shift" catchup-days="7",Shift Channel
                https://stream.example.com/shift.ts
                #EXTINF:-1 timeshift="3",Legacy Channel
                https://stream.example.com/legacy.ts
            """.trimIndent().byteInputStream(),
            providerId = 9L
        )
        assertThat(channels.map { it.catchUpType }).containsExactly("shift", "shift").inOrder()
        assertThat(channels.map { it.catchUpDays }).containsExactly(7, 3).inOrder()
        assertThat(channels.map { it.catchUpCorrectionSeconds }).containsExactly(-9_000, -9_000).inOrder()
    }

    @Test
    fun `header catch-up defaults apply unless the entry has its own or turns it off`() {
        val entries = parser.parse(
            """
                #EXTM3U catchup="shift" catchup-days="7"
                #EXTINF:-1,Default
                https://stream.example.com/default.ts
                #EXTINF:-1 catchup="xc" catchup-days="2",Own
                https://stream.example.com/own.ts
                #EXTINF:-1 catchup="disabled",Off
                https://stream.example.com/off.ts
                #EXTINF:-1 tvg-rec="0",Not Recorded
                https://stream.example.com/none.ts
                #EXTINF:-1 tvg-rec="3",Recorded
                https://stream.example.com/rec.ts
            """.trimIndent().byteInputStream()
        ).entries

        assertThat(entries.map { it.catchUpType }).containsExactly("shift", "xc", null, null, "shift").inOrder()
        assertThat(entries.map { it.catchUpDays }).containsExactly(7, 2, null, null, 3).inOrder()
    }

    @Test
    fun `a channel's own catch-up wins over tvg-rec zero`() {
        val entry = parser.parse(
            """
                #EXTM3U
                #EXTINF:-1 catchup="shift" catchup-days="5" tvg-rec="0",Own
                http://example.com/own.ts
            """.trimIndent().byteInputStream()
        ).entries.single()

        assertThat(entry.catchUpType).isEqualTo("shift")
        assertThat(entry.catchUpDays).isEqualTo(5)
    }

    @Test
    fun `tvg-rec alone marks a channel as having an archive`() {
        val channel = parser.parseToChannels(
            """
                #EXTM3U
                #EXTINF:-1 tvg-rec="4",Recorded
                https://stream.example.com/rec.ts
            """.trimIndent().byteInputStream(),
            providerId = 9L
        ).single()

        assertThat(channel.catchUpSupported).isTrue()
        assertThat(channel.catchUpDays).isEqualTo(4)
        assertThat(channel.catchUpType).isEqualTo("default")
    }

    @Test
    fun `zero legacy timeshift is not advertised as catch-up`() {
        val channels = parser.parseToChannels(
            """
                #EXTM3U
                #EXTINF:-1 timeshift="0",No Archive
                https://stream.example.com/no-archive.ts
            """.trimIndent().byteInputStream(),
            providerId = 9L
        )

        assertThat(channels.single().catchUpSupported).isFalse()
        assertThat(channels.single().catchUpType).isNull()
        assertThat(channels.single().catchUpDays).isEqualTo(0)
    }

    @Test
    fun `parseToChannels_marksCatchUpSupported_whenOnlyCatchUpSourceExists`() {
        val channels = parser.parseToChannels(
            """
            #EXTM3U
            #EXTINF:-1 catchup-source="http://catchup.example.com/ch1/{utc}-{utcend}.ts" group-title="Live",Live Channel
            http://stream.example.com/ch1.ts
            """.trimIndent().byteInputStream(),
            providerId = 99L
        )

        assertThat(channels).hasSize(1)
        assertThat(channels.single().catchUpSupported).isTrue()
    }

    @Test
    fun `parse_unknownAttributes_ignoredGracefully`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="Live" tvg-language="en" custom-attr="custom" another="x",Live Channel
            http://stream.example.com/ch1.ts
        """.trimIndent()

        val entry = parseEntries(m3u).single()

        assertThat(entry.tvgLanguage).isEqualTo("en")
        assertThat(entry.name).isEqualTo("Live Channel")
    }

    @Test
    fun `parse_gzipPlaylist_returnsEntries`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="Live",Compressed
            http://stream.example.com/compressed.ts
        """.trimIndent()

        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(m3u)
        }

        val entries = parseEntries(String(java.util.zip.GZIPInputStream(output.toByteArray().inputStream()).readBytes(), Charsets.UTF_8))
        assertThat(entries).hasSize(1)
        assertThat(entries.single().name).isEqualTo("Compressed")
    }

    @Test
    fun `parse_largeSyntheticPlaylist_returnsAllEntries`() {
        val count = 100_000
        val builder = StringBuilder("#EXTM3U\n")
        repeat(count) { index ->
            builder.append("#EXTINF:-1 group-title=\"Group ${index % 10}\",Channel ${index + 1}\n")
            builder.append("http://stream.example.com/ch${index + 1}.ts\n")
        }

        val entries = parseEntries(builder.toString())

        assertThat(entries).hasSize(count)
        assertThat(entries.first().name).isEqualTo("Channel 1")
        assertThat(entries.last().name).isEqualTo("Channel 100000")
    }

    @Test
    fun `parse_unicodeName_preserved`() {
        val m3u = "#EXTM3U\n" +
                "#EXTINF:-1 group-title=\"Arabic\",قناة الأولى\n" +
                "http://stream.example.com/arabic.ts\n" +
                "#EXTINF:-1 group-title=\"Hebrew\",ערוץ ראשון\n" +
                "http://stream.example.com/hebrew.ts"

        val entries = parseEntries(m3u)

        assertThat(entries).hasSize(2)
        assertThat(entries[0].name).isEqualTo("قناة الأولى")
        assertThat(entries[1].name).isEqualTo("ערוץ ראשון")
    }

    @Test
    fun `parse_tokenizedUrl_preserved`() {
        val tokenizedUrl = "http://stream.example.com/ch1.ts?token=abc123&expire=9999999999&uid=user42"
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="Live",Tokenized Channel
            $tokenizedUrl
        """.trimIndent()

        val entries = parseEntries(m3u)

        assertThat(entries).hasSize(1)
        assertThat(entries[0].url).isEqualTo(tokenizedUrl)
    }

    // ── VOD detection (via SyncManager — canonical isVodEntry) ────

    @Test
    fun `isVodEntry_movieExtension_returnsTrue`() {
        val entries = parseEntries(buildPlaylist(
            "http://vod.example.com/avatar.mp4" to "Movies",
            "http://vod.example.com/inception.mkv" to "VOD",
            "http://vod.example.com/oldfilm.avi" to "Films"
        ))

        assertThat(entries).hasSize(3)
        entries.forEach { entry -> assertThat(M3uParser.isVodEntry(entry)).isTrue() }
    }

    @Test
    fun `isVodEntry_liveStream_returnsFalse`() {
        val entries = parseEntries(buildPlaylist(
            "http://live.example.com/ch1.ts" to "Live",
            "http://live.example.com/ch2.m3u8" to "Sports"
        ))

        assertThat(entries).hasSize(2)
        entries.forEach { entry -> assertThat(M3uParser.isVodEntry(entry)).isFalse() }
    }

    // ── Review fixes: SYNC-04 / 05 / 13 / 25 ─────────────────────────

    @Test
    fun `SYNC-04 directives before EXTINF are applied to the entry`() {
        val m3u = """
            #EXTM3U
            #KODIPROP:inputstream.adaptive.manifest_type=mpd
            #EXTVLCOPT:http-user-agent=PreAgent
            #EXTGRP:Movies
            #EXTINF:-1 tvg-id="a",A
            http://x.example/a.mpd
            #EXTINF:-1 tvg-id="b",B
            http://x.example/b.ts
        """.trimIndent()

        val (a, b) = parseEntries(m3u)

        assertThat(a.playbackMetadata?.manifestType).isEqualTo(com.streamvault.domain.model.StreamType.DASH)
        assertThat(a.playbackMetadata?.userAgent).isEqualTo("PreAgent")
        assertThat(a.groupTitle).isEqualTo("Movies")
        // Discarded at the consumed URL line: nothing leaks into the next entry.
        assertThat(b.playbackMetadata).isNull()
        assertThat(b.groupTitle).isEqualTo("Uncategorized")
    }

    @Test
    fun `EXTHTTP headers attach to their entry before or after EXTINF`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="a",A
            #EXTVLCOPT:http-user-agent=Agent
            #EXTHTTP:{"Cookie":"token=1","Origin":"https://o.example","Referer":"https://o.example/"}
            http://x.example/a.m3u8
            #EXTHTTP:{"Cookie":"token=2"}
            #EXTINF:-1 tvg-id="b",B
            http://x.example/b.m3u8
            #EXTINF:-1 tvg-id="c",C
            http://x.example/c.m3u8
        """.trimIndent()

        val (a, b, c) = parseEntries(m3u)

        assertThat(a.playbackMetadata?.commonHeaders)
            .containsExactly("Cookie", "token=1", "Origin", "https://o.example")
        assertThat(a.playbackMetadata?.referer).isEqualTo("https://o.example/")
        assertThat(a.playbackMetadata?.userAgent).isEqualTo("Agent")
        assertThat(b.playbackMetadata?.commonHeaders).containsExactly("Cookie", "token=2")
        assertThat(c.playbackMetadata).isNull()
    }

    @Test
    fun `SYNC-04 directives after EXTINF win over directives before it`() {
        val m3u = """
            #EXTM3U
            #EXTVLCOPT:http-user-agent=Pre
            #EXTGRP:PreGroup
            #EXTINF:-1,A
            #EXTVLCOPT:http-user-agent=Post
            #EXTGRP:PostGroup
            http://x.example/a.ts
        """.trimIndent()

        val entry = parseEntries(m3u).single()

        assertThat(entry.playbackMetadata?.userAgent).isEqualTo("Post")
        assertThat(entry.groupTitle).isEqualTo("PostGroup")
    }

    @Test
    fun `SYNC-04 pre-EXTINF EXTGRP only fills a missing group-title`() {
        val m3u = "#EXTM3U\n#EXTGRP:Pre\n#EXTINF:-1 group-title=\"Attr\",A\nhttp://x.example/a.ts\n" +
            "#EXTGRP:Pre\n#EXTINF:-1,B\nhttp://x.example/b.ts\n"

        val (a, b) = parseEntries(m3u)

        assertThat(a.groupTitle).isEqualTo("Attr")
        assertThat(b.groupTitle).isEqualTo("Pre")
    }

    @Test
    fun `SYNC-04 streaming parser applies directives before EXTINF`() = runBlocking {
        val m3u = "#EXTM3U\n#EXTVLCOPT:http-referrer=http://ref.example/\n#EXTGRP:G\n#EXTINF:-1,A\nhttp://x.example/a.ts\n" +
            "#EXTINF:-1,B\nhttp://x.example/b.ts\n"
        val entries = mutableListOf<M3uParser.M3uEntry>()

        parser.parseStreaming(m3u.byteInputStream(), onEntry = { entries += it })

        assertThat(entries).hasSize(2)
        assertThat(entries[0].playbackMetadata?.referer).isEqualTo("http://ref.example/")
        assertThat(entries[0].groupTitle).isEqualTo("G")
        assertThat(entries[1].playbackMetadata).isNull()
        assertThat(entries[1].groupTitle).isEqualTo("Uncategorized")
    }

    @Test
    fun `SYNC-05 blank tvg-id group-title and tvg-name normalize to null`() {
        val m3u = "#EXTM3U\n#EXTINF:-1 tvg-id=\"\" tvg-name=\"BBC One\" group-title=\"\",BBC One\nhttp://x.example/a.ts\n" +
            "#EXTINF:-1 tvg-id=\"  \" tvg-name=\"\" group-title=\" \",Other\nhttp://x.example/b.ts\n"

        val (a, b) = parseEntries(m3u)

        assertThat(a.tvgId).isNull()
        assertThat(a.tvgName).isEqualTo("BBC One")
        assertThat(a.groupTitle).isEqualTo("Uncategorized")
        assertThat(a.tvgId ?: a.tvgName).isEqualTo("BBC One")
        assertThat(b.tvgId).isNull()
        assertThat(b.tvgName).isNull()
        // Identity input is unchanged: a blank tvg-id still counts as "blank", not as tvg-name.
        assertThat(a.identityExternalId).isEqualTo("")
        assertThat(b.identityExternalId).isEqualTo("  ")
    }

    @Test
    fun `SYNC-05 parseToChannels uses tvg-name as epg id for blank tvg-id`() {
        val m3u = "#EXTM3U\n#EXTINF:-1 tvg-id=\"\" tvg-name=\"BBC One\",BBC One\nhttp://x.example/a.ts\n"

        val channel = parser.parseToChannels(m3u.byteInputStream(), providerId = 1).single()

        assertThat(channel.epgChannelId).isEqualTo("BBC One")
    }

    @Test
    fun `SYNC-13 EXTINF without duration keeps its first attribute`() {
        val m3u = "#EXTM3U\n#EXTINF:tvg-id=\"bbc1\" tvg-name=\"BBC One\",BBC One\nhttp://x.example/a.ts\n" +
            "#EXTINF:-1 tvg-id=\"c\",C\nhttp://x.example/c.ts\n" +
            "#EXTINF:12.5 tvg-id=\"d\",D\nhttp://x.example/d.ts\n" +
            "#EXTINF:-1,E\nhttp://x.example/e.ts\n"

        val entries = parseEntries(m3u)

        assertThat(entries[0].tvgId).isEqualTo("bbc1")
        assertThat(entries[0].tvgName).isEqualTo("BBC One")
        assertThat(entries[0].durationSeconds).isNull()
        assertThat(entries[1].tvgId).isEqualTo("c")
        assertThat(entries[1].durationSeconds).isEqualTo(-1)
        assertThat(entries[2].tvgId).isEqualTo("d")
        assertThat(entries[3].tvgId).isNull()
        assertThat(entries[3].durationSeconds).isEqualTo(-1)
    }

    @Test
    fun `SYNC-25 relative urls resolve against http and file playlist urls`() = runBlocking {
        val m3u = "#EXTM3U\n#EXTINF:-1,A\nmovies/a b.mkv\n#EXTINF:-1,B\n../b.ts\n#EXTINF:-1,C\n/c.ts\n" +
            "#EXTINF:-1,D\nhttp://other.example/d.ts\n"
        val entries = mutableListOf<M3uParser.M3uEntry>()
        var invalid = 0

        parser.parseStreaming(
            m3u.byteInputStream(),
            onEntry = { entries += it },
            onInvalidEntry = { invalid++ },
            baseUrl = "http://nas/lists/list.m3u?x=1"
        )

        assertThat(invalid).isEqualTo(0)
        assertThat(entries.map { it.url }).containsExactly(
            "http://nas/lists/movies/a%20b.mkv",
            "http://nas/b.ts",
            "http://nas/c.ts",
            "http://other.example/d.ts"
        ).inOrder()

        val fileEntries = parser.parse("#EXTM3U\n#EXTINF:-1,A\nmovies/a.mkv\n".byteInputStream(), baseUrl = "file:///sdcard/list.m3u").entries
        assertThat(fileEntries.single().url).isEqualTo("file:/sdcard/movies/a.mkv")
    }

    @Test
    fun `SYNC-25 relative urls stay invalid without a resolvable base`() = runBlocking {
        val m3u = "#EXTM3U\n#EXTINF:-1,A\nmovies/a.mkv\n"
        for (base in listOf(null, "content://provider/doc/1", "not a url")) {
            var invalid = 0
            val entries = mutableListOf<M3uParser.M3uEntry>()
            parser.parseStreaming(
                m3u.byteInputStream(),
                onEntry = { entries += it },
                onInvalidEntry = { invalid++ },
                baseUrl = base
            )
            assertThat(entries).isEmpty()
            assertThat(invalid).isEqualTo(1)
        }
    }

    // ── Helpers ────────────────────────────────────────────────────

    private fun buildPlaylist(vararg entries: Pair<String, String>): String {
        val sb = StringBuilder("#EXTM3U\n")
        entries.forEachIndexed { index, (url, group) ->
            sb.append("#EXTINF:-1 group-title=\"$group\",Channel ${index + 1}\n")
            sb.append("$url\n")
        }
        return sb.toString()
    }

    @Test
    fun `parse_tvgShiftConvertsHoursToMinutes`() {
        val entries = parseEntries(
            """
                #EXTM3U
                #EXTINF:-1 tvg-id="euro" tvg-shift="+1",Eurosport +1
                https://stream.example.com/a.ts
                #EXTINF:-1 tvg-id="euro" tvg-shift="-4.5",Minus Channel
                https://stream.example.com/b.ts
                #EXTINF:-1 tvg-id="euro" tvg-shift="2",Plain Channel
                https://stream.example.com/c.ts
                #EXTINF:-1 tvg-id="euro" tvg-shift="99",Clamped Channel
                https://stream.example.com/d.ts
                #EXTINF:-1 tvg-id="euro",No Shift
                https://stream.example.com/e.ts
            """.trimIndent()
        )

        assertThat(entries.map { it.epgShiftMinutes }).containsExactly(60, -270, 120, 24 * 60, 0).inOrder()
    }

    @Test
    fun `parse_tvgShiftUnquotedValueEndsAtTheNextAttribute`() {
        val entries = parseEntries(
            """
                #EXTM3U
                #EXTINF:-1 tvg-shift=-1.5 group-title="Sport",Unquoted Channel
                https://stream.example.com/a.ts
            """.trimIndent()
        )

        assertThat(entries.single().epgShiftMinutes).isEqualTo(-90)
        assertThat(entries.single().groupTitle).isEqualTo("Sport")
    }

    @Test
    fun `parse_tvgShiftInvalidValueMeansNoShift`() {
        val entries = parseEntries(
            """
                #EXTM3U
                #EXTINF:-1 tvg-shift="abc",Invalid
                https://stream.example.com/a.ts
                #EXTINF:-1 tvg-shift="",Blank
                https://stream.example.com/b.ts
                #EXTINF:-1 tvg-shift="NaN",Not A Number
                https://stream.example.com/c.ts
            """.trimIndent()
        )

        assertThat(entries.map { it.epgShiftMinutes }).containsExactly(0, 0, 0)
    }

    @Test
    fun `parse_tvgShiftHeaderIsTheDefaultAndEntryOverridesIt`() {
        val result = parser.parse(
            """
                #EXTM3U tvg-shift="1"
                #EXTINF:-1,Inherits Header
                https://stream.example.com/a.ts
                #EXTINF:-1 tvg-shift="-0.5",Own Value
                https://stream.example.com/b.ts
                #EXTINF:-1 tvg-shift="0",Explicit Zero
                https://stream.example.com/c.ts
                #EXTINF:-1 tvg-shift="bad",Invalid Falls Back To Header
                https://stream.example.com/d.ts
            """.trimIndent().byteInputStream()
        )

        assertThat(result.header.epgShiftMinutes).isEqualTo(60)
        assertThat(result.entries.map { it.epgShiftMinutes }).containsExactly(60, -30, 0, 60).inOrder()
    }

    @Test
    fun `parseToChannels_carriesTvgShiftAndLeavesCatchUpTimeshiftAlone`() {
        val channels = parser.parseToChannels(
            """
                #EXTM3U
                #EXTINF:-1 tvg-shift="+1" timeshift="3",Shifted
                https://stream.example.com/a.ts
            """.trimIndent().byteInputStream(),
            providerId = 9L
        )

        assertThat(channels.single().epgShiftMinutes).isEqualTo(60)
        assertThat(channels.single().catchUpDays).isEqualTo(3)
    }

    private fun parseEntries(m3u: String): List<M3uParser.M3uEntry> {
        return parser.parse(m3u.byteInputStream()).entries
    }
}
