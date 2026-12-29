package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.M3uClassificationDao
import com.streamvault.data.local.entity.M3uClassificationOverrideEntity
import com.streamvault.data.parser.M3uParser
import com.streamvault.data.parser.M3uPlaybackMetadataCodec
import com.streamvault.data.parser.M3uSourceIdentity
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.util.ChannelNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream

class SyncManagerM3uImporterTest {

    @Test fun `complete Live-only playlist commits an empty Movie section for reconciliation`() = runTest {
        val fixture = fixture(
            body = playlistEntry("News", "https://stream.example.com/news.ts").toByteArray(),
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4096, maxM3uLineBytes = 1024)
        )
        fixture.importer.importPlaylist(provider(), onProgress = null, includeLive = true, includeMovies = true)
        verify(fixture.store).finalizeStagedImport(eq(PROVIDER_ID), eq(SESSION_ID), anyOrNull(), anyOrNull(), eq(true), eq(true), anyOrNull())
    }

    @Test
    fun `unknown length input accepts the exact decompressed byte limit`() = runTest {
        val playlist = playlistEntry("News", "https://stream.example.com/news.ts").toByteArray()
        val fixture = fixture(
            body = playlist,
            limits = CatalogSizeLimits(
                maxM3uDecompressedBytes = playlist.size.toLong(),
                maxM3uLineBytes = 1_024
            )
        )

        val stats = fixture.importer.importPlaylist(provider(), onProgress = null)

        assertThat(stats.liveCount).isEqualTo(1)
        assertThat(fixture.finalized).isTrue()
        verify(fixture.store).discardStagedImport(PROVIDER_ID, SESSION_ID)
    }

    @Test
    fun `gzip expansion beyond the decompressed limit aborts before catalog apply`() = runTest {
        val playlist = playlistEntry("News", "https://stream.example.com/news.ts").toByteArray()
        val fixture = fixture(
            body = gzip(playlist),
            contentEncoding = "gzip",
            limits = CatalogSizeLimits(
                maxM3uDecompressedBytes = playlist.size.toLong() - 1,
                maxM3uLineBytes = 1_024
            )
        )

        val failure = runCatching {
            fixture.importer.importPlaylist(provider(), onProgress = null)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(CatalogAdmissionExceeded::class.java)
        assertThat(failure).hasMessageThat().contains("decompressed byte limit")
        assertThat(fixture.finalized).isFalse()
        verify(fixture.store).discardStagedImport(PROVIDER_ID, SESSION_ID)
    }

    @Test
    fun `declared response length beyond the limit is rejected before parsing`() = runTest {
        val fixture = fixture(
            body = playlistEntry("News", "https://stream.example.com/news.ts").toByteArray(),
            reportedLength = 8_192,
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )

        val failure = runCatching {
            fixture.importer.importPlaylist(provider(), onProgress = null)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(CatalogAdmissionExceeded::class.java)
        assertThat(failure).hasMessageThat().contains("response length limit")
        assertThat(fixture.finalized).isFalse()
    }

    private suspend fun captureChannels(fixture: Fixture): () -> List<com.streamvault.data.local.entity.ChannelEntity> {
        val staged = mutableListOf<com.streamvault.data.local.entity.ChannelEntity>()
        doAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            staged += (invocation.arguments[2] as List<com.streamvault.data.local.entity.ChannelEntity>)
            (invocation.arguments[2] as List<*>).size
        }.whenever(fixture.store).stageM3uChannelBatch(any(), any(), any())
        return { staged.toList() }
    }

    @Test
    fun `overlong line is skipped and counted invalid instead of aborting the import`() = runTest {
        val playlist = (
            "#EXTM3U\n" +
                "#EXTINF:-1,${"N".repeat(200)}\nhttps://stream.example.com/long.ts\n" +
                "#EXTINF:-1,Good\nhttps://stream.example.com/good.ts\n"
            ).toByteArray()
        val fixture = fixture(
            body = playlist,
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 64)
        )
        val channels = captureChannels(fixture)

        val stats = fixture.importer.importPlaylist(provider(), onProgress = null)

        assertThat(stats.liveCount).isEqualTo(1)
        assertThat(channels().single().name).isEqualTo("Good")
        assertThat(fixture.finalized).isTrue()
    }

    @Test
    fun `overlong url line drops only that entry`() = runTest {
        val playlist = (
            "#EXTM3U\n" +
                "#EXTINF:-1,Long url\nhttps://stream.example.com/${"p".repeat(200)}.ts\n" +
                "#EXTINF:-1,Good\nhttps://stream.example.com/good.ts\n"
            ).toByteArray()
        val fixture = fixture(
            body = playlist,
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 64)
        )
        val channels = captureChannels(fixture)

        val stats = fixture.importer.importPlaylist(provider(), onProgress = null)

        assertThat(stats.liveCount).isEqualTo(1)
        assertThat(channels().single().name).isEqualTo("Good")
    }

    @Test
    fun `overlong lines still count toward the invalid ratio and the byte cap stays fatal`() = runTest {
        val playlist = buildString {
            appendLine("#EXTM3U")
            repeat(101) { appendLine("#EXTINF:-1,${"N".repeat(200)}"); appendLine("https://stream.example.com/$it.ts") }
        }.toByteArray()
        val fixture = fixture(
            body = playlist,
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 64_000, maxM3uLineBytes = 64)
        )

        val failure = runCatching {
            fixture.importer.importPlaylist(provider(), onProgress = null)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(CatalogAdmissionExceeded::class.java)
        assertThat(failure).hasMessageThat().contains("invalid-entry ratio")
    }

    @Test
    fun `overlong tvg-id makes the entry invalid but not fatal`() = runTest {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="${"t".repeat(65)}" group-title="News",Bad
            https://stream.example.com/bad.ts
            #EXTINF:-1 tvg-id="ok" group-title="News",Good
            https://stream.example.com/good.ts
        """.trimIndent().toByteArray()
        val fixture = fixture(
            body = playlist,
            limits = CatalogSizeLimits(
                maxM3uDecompressedBytes = 4_096,
                maxM3uLineBytes = 1_024,
                maxM3uFieldLength = 64
            )
        )
        val channels = captureChannels(fixture)

        val stats = fixture.importer.importPlaylist(provider(), onProgress = null)

        assertThat(stats.liveCount).isEqualTo(1)
        assertThat(channels().single().name).isEqualTo("Good")
    }

    @Test
    fun `overlong logo and catch-up source are dropped but the channel is kept`() = runTest {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="ch1" tvg-logo="data:image/png;base64,${"A".repeat(100)}" catchup="default" catchup-source="https://c.example.com/${"s".repeat(100)}" group-title="News",Channel
            https://stream.example.com/ch1.ts
        """.trimIndent().toByteArray()
        val fixture = fixture(
            body = playlist,
            limits = CatalogSizeLimits(
                maxM3uDecompressedBytes = 8_192,
                maxM3uLineBytes = 2_048,
                maxM3uFieldLength = 64
            )
        )
        val channels = captureChannels(fixture)

        val stats = fixture.importer.importPlaylist(provider(), onProgress = null)

        assertThat(stats.liveCount).isEqualTo(1)
        val channel = channels().single()
        assertThat(channel.name).isEqualTo("Channel")
        assertThat(channel.logoUrl).isNull()
        assertThat(channel.catchUpSource).isNull()
        assertThat(channel.epgChannelId).isEqualTo("ch1")
    }

    @Test
    fun `overlong header epg url is ignored instead of aborting the import`() = runTest {
        val playlist = (
            "#EXTM3U x-tvg-url=\"https://epg.example.com/${"e".repeat(100)}.xml\"\n" +
                "#EXTINF:-1,Good\nhttps://stream.example.com/good.ts\n"
            ).toByteArray()
        val fixture = fixture(
            body = playlist,
            limits = CatalogSizeLimits(
                maxM3uDecompressedBytes = 8_192,
                maxM3uLineBytes = 2_048,
                maxM3uFieldLength = 64
            )
        )

        val stats = fixture.importer.importPlaylist(provider(), onProgress = null)

        assertThat(stats.liveCount).isEqualTo(1)
        assertThat(stats.header.tvgUrls).isEmpty()
    }

    @Test
    fun `relative stream urls are resolved against the playlist url`() = runTest {
        val playlist = buildString {
            appendLine("#EXTM3U")
            repeat(120) { appendLine("#EXTINF:-1,Movie $it"); appendLine("movies/m$it.mkv") }
            appendLine("#EXTINF:-1,Abs"); appendLine("/live/abs.ts")
        }.toByteArray()
        val fixture = fixture(
            body = playlist,
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 64_000, maxM3uLineBytes = 1_024)
        )
        val channels = captureChannels(fixture)

        val stats = fixture.importer.importPlaylist(provider(), onProgress = null)

        assertThat(stats.liveCount).isEqualTo(121)
        assertThat(channels().first().streamUrl).isEqualTo("https://playlist.example.com/movies/m0.mkv")
        assertThat(channels().last().streamUrl).isEqualTo("https://playlist.example.com/live/abs.ts")
    }

    @Test
    fun `playlist above the previous 100 MB cap is no longer rejected by the default limit`() {
        assertThat(CatalogSizeLimits().maxM3uDecompressedBytes).isAtLeast(400L * 1024L * 1024L)
    }

    @Test
    fun `blank tvg-id keeps its url-only identity while epg falls back to tvg-name`() = runTest {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="" tvg-name="BBC One" group-title="News",BBC One
            https://stream.example.com/bbc1.ts
        """.trimIndent().toByteArray()
        val fixture = fixture(
            body = playlist,
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )
        val channels = captureChannels(fixture)

        fixture.importer.importPlaylist(provider(), onProgress = null)

        val channel = channels().single()
        assertThat(channel.epgChannelId).isEqualTo("BBC One")
        // Same stream id the importer produced before blank tvg-id was normalized (URL-only v2 form).
        val legacyEntry = com.streamvault.data.parser.M3uParser.M3uEntry(
            name = "BBC One", groupTitle = "News", tvgId = "", tvgName = "BBC One", tvgLogo = null,
            tvgChno = null, tvgLanguage = null, tvgCountry = null, catchUp = null, catchUpDays = null,
            catchUpSource = null, timeshift = null, url = "https://stream.example.com/bbc1.ts"
        )
        assertThat(channel.streamId).isEqualTo(
            com.streamvault.data.parser.M3uSourceIdentity.stableLongId(PROVIDER_ID, legacyEntry)
        )
    }

    @Test
    fun `adaptive metadata is included in staged channel entity`() = runTest {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 group-title="Protected",Protected channel
            #KODIPROP:inputstream.adaptive.manifest_type=mpd
            #KODIPROP:inputstream.adaptive.license_type=clearkey
            #KODIPROP:inputstream.adaptive.license_key=00112233445566778899aabbccddeeff:ffeeddccbbaa99887766554433221100
            #EXTVLCOPT:http-user-agent=Mozilla/5.0
            https://stream.example.com/protected.mpd
        """.trimIndent().toByteArray()
        val fixture = fixture(
            body = playlist,
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )
        var stagedChannels = emptyList<com.streamvault.data.local.entity.ChannelEntity>()
        doAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            stagedChannels = (invocation.arguments[2] as List<com.streamvault.data.local.entity.ChannelEntity>).toList()
            stagedChannels.size
        }.whenever(fixture.store).stageM3uChannelBatch(any(), any(), any())

        fixture.importer.importPlaylist(provider(), onProgress = null)

        val metadata = M3uPlaybackMetadataCodec.decode(stagedChannels.single().playbackMetadataJson)
        assertThat(metadata?.manifestType).isEqualTo(com.streamvault.domain.model.StreamType.DASH)
        assertThat(metadata?.staticClearKeyLicense?.keys).hasSize(1)
        assertThat(metadata?.userAgent).isEqualTo("Mozilla/5.0")
    }

    @Test
    fun `pipe headers are staged as playback metadata`() = runTest {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 group-title="Notícias",CNN Brasil FHD
            https://stream.example.com/cnnbrasil/index.m3u8|Referer=https://embed.example/&User-Agent=Mozilla/5.0 (Windows NT 10.0; Win64; x64)
        """.trimIndent().toByteArray()
        val fixture = fixture(
            body = playlist,
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )
        var stagedChannels = emptyList<com.streamvault.data.local.entity.ChannelEntity>()
        doAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            stagedChannels = (invocation.arguments[2] as List<com.streamvault.data.local.entity.ChannelEntity>).toList()
            stagedChannels.size
        }.whenever(fixture.store).stageM3uChannelBatch(any(), any(), any())

        val stats = fixture.importer.importPlaylist(provider(), onProgress = null)

        assertThat(stats.liveCount).isEqualTo(1)
        val channel = stagedChannels.single()
        assertThat(channel.streamUrl).isEqualTo("https://stream.example.com/cnnbrasil/index.m3u8")
        val metadata = M3uPlaybackMetadataCodec.decode(channel.playbackMetadataJson)
        assertThat(metadata?.referer).isEqualTo("https://embed.example/")
        assertThat(metadata?.userAgent).isEqualTo("Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
    }

    @Test
    fun `http content type charset is honored by the streaming importer`() = runTest {
        val iso88591 = Charsets.ISO_8859_1
        val playlist = "#EXTM3U\n#EXTINF:-1 tvg-id=\"café-tv\" group-title=\"Télévision\",Café\nhttps://stream.example.com/cafe.ts\n"
        val fixture = fixture(
            body = playlist.toByteArray(iso88591),
            contentType = "application/x-mpegURL; charset=ISO-8859-1".toMediaType(),
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )
        var stagedChannels = emptyList<com.streamvault.data.local.entity.ChannelEntity>()
        doAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            stagedChannels = (invocation.arguments[2] as List<com.streamvault.data.local.entity.ChannelEntity>).toList()
            stagedChannels.size
        }.whenever(fixture.store).stageM3uChannelBatch(any(), any(), any())

        fixture.importer.importPlaylist(provider(), onProgress = null)

        val channel = stagedChannels.single()
        assertThat(channel.name).isEqualTo("Café")
        assertThat(channel.groupTitle).isEqualTo("Télévision")
        assertThat(channel.epgChannelId).isEqualTo("café-tv")
    }

    @Test
    fun `provider override disabled keeps vod-looking entries in live tv`() = runTest {
        val fixture = fixture(
            body = playlistEntry("Feature", "https://cdn.example.com/feature.mp4").toByteArray(),
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )
        var stagedChannels = emptyList<com.streamvault.data.local.entity.ChannelEntity>()
        doAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            stagedChannels = (invocation.arguments[2] as List<com.streamvault.data.local.entity.ChannelEntity>).toList()
            stagedChannels.size
        }.whenever(fixture.store).stageM3uChannelBatch(any(), any(), any())

        val stats = fixture.importer.importPlaylist(
            provider(vodClassificationEnabled = false),
            onProgress = null
        )

        assertThat(stats.liveCount).isEqualTo(1)
        assertThat(stats.movieCount).isEqualTo(0)
        assertThat(stagedChannels.single().name).isEqualTo("Feature")
        verify(fixture.store).finalizeStagedImport(
            any(), any(), anyOrNull(), anyOrNull(), eq(true), eq(true), anyOrNull()
        )
    }

    @Test
    fun `full refresh classifies vod and prunes the now-empty live section`() = runTest {
        val fixture = fixture(
            body = playlistEntry("Feature", "https://cdn.example.com/feature.mp4?token=abc").toByteArray(),
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )
        var stagedMovies = emptyList<com.streamvault.data.local.entity.MovieEntity>()
        doAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            stagedMovies = (invocation.arguments[2] as List<com.streamvault.data.local.entity.MovieEntity>).toList()
            stagedMovies.size
        }.whenever(fixture.store).stageM3uMovieBatch(any(), any(), any())

        val stats = fixture.importer.importPlaylist(
            provider(vodClassificationEnabled = true),
            onProgress = null
        )

        assertThat(stats.liveCount).isEqualTo(0)
        assertThat(stats.movieCount).isEqualTo(1)
        assertThat(stagedMovies.single().name).isEqualTo("Feature")
        verify(fixture.store).finalizeStagedImport(
            any(), any(), anyOrNull(), anyOrNull(), eq(true), eq(true), anyOrNull()
        )
    }

    @Test
    fun `invalid ratio is enforced when valid entries cross the sample threshold`() = runTest {
        val playlist = buildString {
            appendLine("#EXTM3U")
            repeat(51) { index ->
                appendLine("#EXTINF:-1,Invalid $index")
                appendLine("http://[bad-host/x.ts")
            }
            repeat(49) { index ->
                appendLine("#EXTINF:-1,Valid $index")
                appendLine("https://stream.example.com/$index.ts")
            }
        }.toByteArray()
        val fixture = fixture(
            body = playlist,
            limits = CatalogSizeLimits(
                maxM3uDecompressedBytes = 64_000,
                maxM3uLineBytes = 1_024,
                maxM3uInvalidEntryRatioPercent = 50
            )
        )

        val failure = runCatching {
            fixture.importer.importPlaylist(provider(), onProgress = null)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(CatalogAdmissionExceeded::class.java)
        assertThat(failure).hasMessageThat().contains("invalid-entry ratio limit")
        assertThat(fixture.finalized).isFalse()
        verify(fixture.store).discardStagedImport(PROVIDER_ID, SESSION_ID)
    }

    @Test
    fun `entry live movie and category maxima reject the first item beyond the boundary`() = runTest {
        val liveEntries = buildString {
            appendLine("#EXTM3U")
            append(playlistRows("First", "News", "https://stream.example.com/1.ts"))
            append(playlistRows("Second", "Sports", "https://stream.example.com/2.ts"))
        }
        val movieEntries = buildString {
            appendLine("#EXTM3U")
            append(playlistRows("First", "Movies", "https://stream.example.com/1.mp4"))
            append(playlistRows("Second", "Movies", "https://stream.example.com/2.mp4"))
        }
        val cases = listOf(
            Triple(
                liveEntries,
                CatalogSizeLimits(maxM3uEntries = 1, maxM3uDecompressedBytes = 8_192, maxM3uLineBytes = 1_024),
                "entry limit"
            ),
            Triple(
                liveEntries,
                CatalogSizeLimits(maxChannelsPerProvider = 1, maxM3uDecompressedBytes = 8_192, maxM3uLineBytes = 1_024),
                "channel limit"
            ),
            Triple(
                movieEntries,
                CatalogSizeLimits(maxMoviesPerProvider = 1, maxM3uDecompressedBytes = 8_192, maxM3uLineBytes = 1_024),
                "movie limit"
            ),
            Triple(
                liveEntries,
                CatalogSizeLimits(maxM3uCategoriesPerType = 1, maxM3uDecompressedBytes = 8_192, maxM3uLineBytes = 1_024),
                "category limit"
            )
        )

        cases.forEach { (playlist, limits, expectedMessage) ->
            val fixture = fixture(body = playlist.toByteArray(), limits = limits)
            val failure = runCatching {
                fixture.importer.importPlaylist(
                    provider = provider(vodClassificationEnabled = expectedMessage == "movie limit"),
                    onProgress = null
                )
            }.exceptionOrNull()

            assertThat(failure).isInstanceOf(CatalogAdmissionExceeded::class.java)
            assertThat(failure).hasMessageThat().contains(expectedMessage)
            assertThat(fixture.finalized).isFalse()
        }
    }

    @Test
    fun `duplicate heavy input remains governed by the total entry limit`() = runTest {
        val playlist = buildString {
            appendLine("#EXTM3U")
            repeat(3) { index ->
                append(playlistRows("Duplicate $index", "News", "https://stream.example.com/same.ts"))
            }
        }
        val fixture = fixture(
            body = playlist.toByteArray(),
            limits = CatalogSizeLimits(
                maxM3uEntries = 2,
                maxM3uDecompressedBytes = 8_192,
                maxM3uLineBytes = 1_024
            )
        )

        val failure = runCatching {
            fixture.importer.importPlaylist(provider(), onProgress = null)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(CatalogAdmissionExceeded::class.java)
        assertThat(failure).hasMessageThat().contains("entry limit")
        assertThat(fixture.finalized).isFalse()
    }

    @Test
    fun `staging failure discards the session without applying the catalog`() = runTest {
        val fixture = fixture(
            body = playlistEntry("News", "https://stream.example.com/news.ts").toByteArray(),
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )
        doAnswer { throw IOException("database full") }
            .whenever(fixture.store)
            .stageM3uChannelBatch(any(), any(), any())

        val failure = runCatching {
            fixture.importer.importPlaylist(provider(), onProgress = null, batchSize = 1)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(fixture.finalized).isFalse()
        verify(fixture.store).discardStagedImport(PROVIDER_ID, SESSION_ID)
    }

    @Test
    fun `cancellation propagates after staging cleanup`() = runTest {
        val fixture = fixture(
            body = playlistEntry("News", "https://stream.example.com/news.ts").toByteArray(),
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )
        doAnswer { throw CancellationException("cancelled") }
            .whenever(fixture.store)
            .stageM3uChannelBatch(any(), any(), any())

        val failure = runCatching {
            fixture.importer.importPlaylist(provider(), onProgress = null, batchSize = 1)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(CancellationException::class.java)
        assertThat(fixture.finalized).isFalse()
        verify(fixture.store).discardStagedImport(PROVIDER_ID, SESSION_ID)
    }

    @Test
    fun `playlist whose every entry has an unsupported scheme commits nothing and warns`() = runTest {
        val playlist = buildString {
            appendLine("#EXTM3U")
            repeat(120) { index ->
                append(playlistRows("Ace $index", "News", "acestream://$index"))
            }
        }
        val fixture = fixture(
            body = playlist.toByteArray(),
            limits = CatalogSizeLimits(
                maxM3uDecompressedBytes = 64_000,
                maxM3uLineBytes = 1_024,
                maxM3uInvalidEntryRatioPercent = 50
            )
        )

        val stats = fixture.importer.importPlaylist(provider(), onProgress = null)

        assertThat(stats.liveCount).isEqualTo(0)
        assertThat(stats.movieCount).isEqualTo(0)
        assertThat(stats.warnings.map(com.streamvault.domain.sync.SyncMessages::english))
            .contains("Ignored 120 insecure playlist stream URL(s).")
        verify(fixture.store).finalizeStagedImport(
            any(), any(), anyOrNull(), anyOrNull(), eq(false), eq(false), anyOrNull()
        )
    }

    @Test
    fun `urls with spaces and brackets are escaped instead of dropped`() = runTest {
        val playlist = buildString {
            appendLine("#EXTM3U")
            append(playlistRows("The Matrix", "Movies", "http://host.example.com/movies/The Matrix (1999).mkv"))
            append(playlistRows("Film", "Movies", "http://host.example.com/Film [1080p].mp4"))
        }
        val fixture = fixture(
            body = playlist.toByteArray(),
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )
        val stagedMovies = mutableListOf<com.streamvault.data.local.entity.MovieEntity>()
        doAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            stagedMovies += invocation.arguments[2] as List<com.streamvault.data.local.entity.MovieEntity>
            (invocation.arguments[2] as List<*>).size
        }.whenever(fixture.store).stageM3uMovieBatch(any(), any(), any())

        val stats = fixture.importer.importPlaylist(provider(vodClassificationEnabled = true), onProgress = null)

        assertThat(stats.movieCount).isEqualTo(2)
        assertThat(stagedMovies.map { it.streamUrl }).containsExactly(
            "http://host.example.com/movies/The%20Matrix%20(1999).mkv",
            "http://host.example.com/Film%20%5B1080p%5D.mp4"
        )
    }

    @Test
    fun `out of range provider ratings are stored as zero`() = runTest {
        val playlist = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXTINF:-1 rating=\"-1\" group-title=\"Movies\",Negative")
            appendLine("https://vod.example.com/negative.mp4")
            appendLine("#EXTINF:-1 rating=\"85\" group-title=\"Movies\",Hundred scale")
            appendLine("https://vod.example.com/hundred.mp4")
            appendLine("#EXTINF:-1 rating=\"NaN\" group-title=\"Movies\",Not a number")
            appendLine("https://vod.example.com/nan.mp4")
            appendLine("#EXTINF:-1 rating=\"7.5\" group-title=\"Movies\",Valid")
            appendLine("https://vod.example.com/valid.mp4")
        }
        val fixture = fixture(
            body = playlist.toByteArray(),
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )
        val stagedMovies = mutableListOf<com.streamvault.data.local.entity.MovieEntity>()
        doAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            stagedMovies += invocation.arguments[2] as List<com.streamvault.data.local.entity.MovieEntity>
            (invocation.arguments[2] as List<*>).size
        }.whenever(fixture.store).stageM3uMovieBatch(any(), any(), any())

        fixture.importer.importPlaylist(provider(vodClassificationEnabled = true), onProgress = null)

        assertThat(stagedMovies.associate { it.name to it.rating }).containsExactly(
            "Negative", 0f,
            "Hundred scale", 0f,
            "Not a number", 0f,
            "Valid", 7.5f
        )
    }

    @Test
    fun `drastically smaller playlist is refused until the same result repeats`() = runTest {
        val fixture = fixture(
            body = playlistEntry("Account expired", "https://stream.example.com/expired.ts").toByteArray(),
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )

        repeat(2) {
            val failure = runCatching {
                fixture.importer.importPlaylist(provider(), onProgress = null, previousLiveCount = 500)
            }.exceptionOrNull()
            assertThat(failure).isInstanceOf(CatalogShrinkRefused::class.java)
            assertThat(fixture.finalized).isFalse()
        }

        val stats = fixture.importer.importPlaylist(provider(), onProgress = null, previousLiveCount = 500)

        assertThat(stats.liveCount).isEqualTo(1)
        assertThat(fixture.finalized).isTrue()
    }

    @Test
    fun `deliberate shrink and small catalogs are committed immediately`() = runTest {
        val fixture = fixture(
            body = playlistEntry("News", "https://stream.example.com/news.ts").toByteArray(),
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )

        fixture.importer.importPlaylist(
            provider(),
            onProgress = null,
            previousLiveCount = 500,
            allowCatalogShrink = true
        )
        assertThat(fixture.finalized).isTrue()

        fixture.finalized = false
        // Below the minimum catalog size the guard does not apply.
        fixture.importer.importPlaylist(provider(), onProgress = null, previousLiveCount = 49)
        assertThat(fixture.finalized).isTrue()
        assertThat(isSuspiciousCatalogShrink(previousCount = 100, newCount = 10)).isFalse()
        assertThat(isSuspiciousCatalogShrink(previousCount = 100, newCount = 9)).isTrue()
    }

    @Test
    fun `transient retry restarts counters and staging from scratch`() = runTest {
        val rows = (1..5).map { index -> playlistRows("Channel $index", "News", "https://stream.example.com/$index.ts") }
        val complete = ("#EXTM3U\n" + rows.joinToString("")).toByteArray()
        val truncated = ("#EXTM3U\n" + rows.take(3).joinToString("")).toByteArray()
        val fixture = fixture(
            body = complete,
            limits = CatalogSizeLimits(maxM3uEntries = 5, maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024),
            firstAttemptBody = { FailingAfterBytesResponseBody(truncated) },
            retryTransient = { operation ->
                try {
                    operation()
                } catch (_: IOException) {
                    operation()
                }
            }
        )

        val stats = fixture.importer.importPlaylist(provider(), onProgress = null, batchSize = 1)

        assertThat(stats.liveCount).isEqualTo(5)
        assertThat(fixture.finalized).isTrue()
    }

    @Test
    fun `live channels get non-blank logical group ids and variants share one group`() = runTest {
        val playlist = buildString {
            appendLine("#EXTM3U")
            append(playlistRows("BBC One HD", "News", "https://stream.example.com/bbc-hd.ts"))
            append(playlistRows("BBC One SD", "News", "https://stream.example.com/bbc-sd.ts"))
            append(playlistRows("ITV", "News", "https://stream.example.com/itv.ts"))
        }
        val fixture = fixture(
            body = playlist.toByteArray(),
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024)
        )
        val channels = captureChannels(fixture)

        fixture.importer.importPlaylist(provider(), onProgress = null)

        val byName = channels().associateBy { it.name }
        assertThat(byName.keys).containsExactly("BBC One HD", "BBC One SD", "ITV")
        assertThat(byName.values.map { it.logicalGroupId }).containsNoneOf("", null)
        byName.forEach { (name, channel) ->
            assertThat(channel.logicalGroupId)
                .isEqualTo(ChannelNormalizer.getLogicalGroupId(name, PROVIDER_ID))
        }
        assertThat(byName.getValue("BBC One HD").logicalGroupId)
            .isEqualTo(byName.getValue("BBC One SD").logicalGroupId)
        assertThat(byName.getValue("BBC One HD").logicalGroupId)
            .isNotEqualTo(byName.getValue("ITV").logicalGroupId)
    }

    @Test
    fun `live channels classified as series also get logical group ids`() = runTest {
        val hdUrl = "https://stream.example.com/series-hd.ts"
        val sdUrl = "https://stream.example.com/series-sd.ts"
        val playlist = buildString {
            appendLine("#EXTM3U")
            append(playlistRows("BBC One HD", "Series", hdUrl))
            append(playlistRows("BBC One SD", "Series", sdUrl))
        }
        val classificationDao = mock<M3uClassificationDao>()
        val fixture = fixture(
            body = playlist.toByteArray(),
            limits = CatalogSizeLimits(maxM3uDecompressedBytes = 4_096, maxM3uLineBytes = 1_024),
            classificationDao = classificationDao
        )
        val channels = captureChannels(fixture)
        whenever(classificationDao.getOverrides(PROVIDER_ID)).thenReturn(
            listOf(
                M3uClassificationOverrideEntity(
                    providerId = PROVIDER_ID,
                    sourceKey = M3uSourceIdentity.sourceKeyOf(PROVIDER_ID, null, hdUrl),
                    streamId = 777L,
                    targetType = "SERIES"
                ),
                M3uClassificationOverrideEntity(
                    providerId = PROVIDER_ID,
                    sourceKey = M3uSourceIdentity.sourceKeyOf(PROVIDER_ID, null, sdUrl),
                    streamId = 778L,
                    targetType = "SERIES"
                )
            )
        )

        fixture.importer.importPlaylist(provider(), onProgress = null)

        val staged = channels()
        assertThat(staged.map { it.streamId }).containsExactly(777L, 778L)
        assertThat(staged.map { it.logicalGroupId }).containsNoneOf("", null)
        assertThat(staged.map { it.logicalGroupId }.distinct()).hasSize(1)
    }

    private suspend fun fixture(
        body: ByteArray,
        limits: CatalogSizeLimits,
        contentEncoding: String? = null,
        reportedLength: Long = -1L,
        contentType: MediaType? = null,
        firstAttemptBody: (() -> ResponseBody)? = null,
        retryTransient: suspend (suspend () -> Unit) -> Unit = { operation -> operation() },
        classificationDao: M3uClassificationDao? = null
    ): Fixture {
        val store = mock<SyncCatalogStore>()
        whenever(store.newSessionId()).thenReturn(SESSION_ID)
        val stagedChannelIds = mutableSetOf<Long>()
        whenever(store.stageM3uChannelBatch(any(), any(), any())).thenAnswer { invocation ->
            val incomingIds = invocation.getArgument<List<com.streamvault.data.local.entity.ChannelEntity>>(2)
                .map { it.streamId }
                .distinct()
                .filterNot(stagedChannelIds::contains)
            if (stagedChannelIds.size + incomingIds.size > limits.maxChannelsPerProvider) {
                throw CatalogAdmissionExceeded("Staged channel limit exceeded")
            }
            stagedChannelIds.addAll(incomingIds)
            incomingIds.size
        }
        val stagedMovieIds = mutableSetOf<Long>()
        whenever(store.stageM3uMovieBatch(any(), any(), any())).thenAnswer { invocation ->
            val incomingIds = invocation.getArgument<List<com.streamvault.data.local.entity.MovieEntity>>(2)
                .map { it.streamId }
                .distinct()
                .filterNot(stagedMovieIds::contains)
            if (stagedMovieIds.size + incomingIds.size > limits.maxMoviesPerProvider) {
                throw CatalogAdmissionExceeded("Staged movie limit exceeded")
            }
            stagedMovieIds.addAll(incomingIds)
            incomingIds.size
        }
        // Mirror the real store: discarding or clearing staging forgets previously staged ids.
        doAnswer {
            stagedChannelIds.clear()
            stagedMovieIds.clear()
            Unit
        }.whenever(store).discardStagedImport(any(), any())
        doAnswer {
            stagedChannelIds.clear()
            stagedMovieIds.clear()
            Unit
        }.whenever(store).clearProviderStaging(any())
        val fixture = Fixture(store)
        doAnswer {
            fixture.finalized = true
            Unit
        }.whenever(store).finalizeStagedImport(
            any(),
            any(),
            anyOrNull(),
            anyOrNull(),
            any(),
            any(),
            anyOrNull()
        )
        var requestCount = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCount++
                val responseBody = firstAttemptBody?.takeIf { requestCount == 1 }?.invoke()
                    ?: TestResponseBody(body, reportedLength, contentType)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .apply {
                        if (contentEncoding != null) header("Content-Encoding", contentEncoding)
                    }
                    .body(responseBody)
                    .build()
            }
            .build()
        fixture.importer = SyncManagerM3uImporter(
            m3uParser = M3uParser(),
            okHttpClient = client,
            syncCatalogStore = store,
            retryTransient = retryTransient,
            progress = { _, _, _ -> },
            emitProgress = { _, _ -> },
            sizeLimits = limits,
            classificationDao = classificationDao
        )
        return fixture
    }

    private fun provider(vodClassificationEnabled: Boolean = false) = Provider(
        id = PROVIDER_ID,
        name = "Test playlist",
        type = ProviderType.M3U,
        serverUrl = PLAYLIST_URL,
        m3uUrl = PLAYLIST_URL,
        m3uVodClassificationEnabled = vodClassificationEnabled
    )

    private fun playlistEntry(name: String, url: String): String = """
        #EXTM3U
        #EXTINF:-1 group-title="News",$name
        $url
    """.trimIndent()

    private fun playlistRows(name: String, group: String, url: String): String =
        "#EXTINF:-1 group-title=\"$group\",$name\n$url\n"

    private fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().use { output ->
        GZIPOutputStream(output).use { it.write(bytes) }
        output.toByteArray()
    }

    private class Fixture(val store: SyncCatalogStore) {
        lateinit var importer: SyncManagerM3uImporter
        var finalized: Boolean = false
    }

    private class TestResponseBody(
        bytes: ByteArray,
        private val reportedLength: Long,
        private val mediaType: MediaType?
    ) : ResponseBody() {
        private val source = Buffer().write(bytes)

        override fun contentType(): MediaType? = mediaType
        override fun contentLength(): Long = reportedLength
        override fun source(): BufferedSource = source
    }

    /** Serves [bytes], then fails the next read like a connection reset mid-body. */
    private class FailingAfterBytesResponseBody(bytes: ByteArray) : ResponseBody() {
        private val source = object : Source {
            private val data = Buffer().write(bytes)

            override fun read(sink: Buffer, byteCount: Long): Long {
                if (data.exhausted()) throw IOException("connection reset")
                return data.read(sink, byteCount)
            }

            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = Unit
        }.buffer()

        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = -1L
        override fun source(): BufferedSource = source
    }

    private companion object {
        const val PROVIDER_ID = 41L
        const val SESSION_ID = 73L
        const val PLAYLIST_URL = "https://playlist.example.com/list.m3u"
    }
}
