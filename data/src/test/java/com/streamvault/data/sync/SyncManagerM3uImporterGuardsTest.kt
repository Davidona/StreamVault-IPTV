package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.parser.M3uParser
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.MediaType
import okio.Buffer
import okio.BufferedSource
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/** Shrink guard, rating/number clamps and decompression rules of [SyncManagerM3uImporter]. */
class SyncManagerM3uImporterGuardsTest {

    // ── pure helpers ───────────────────────────────────────────────

    @Test
    fun `rating sanitizer keeps values in the zero to ten range`() {
        assertThat(sanitizeM3uRating("0")).isEqualTo(0f)
        assertThat(sanitizeM3uRating("10")).isEqualTo(10f)
        assertThat(sanitizeM3uRating(" 7.5 ")).isEqualTo(7.5f)
        assertThat(sanitizeM3uRating("1e1")).isEqualTo(10f)
    }

    @Test
    fun `rating sanitizer maps out of range and non numeric input to zero`() {
        listOf(null, "", "  ", "abc", "10.01", "-0.1", "-1", "85", "NaN", "Infinity", "-Infinity", "7,5")
            .forEach { raw -> assertThat(sanitizeM3uRating(raw)).isEqualTo(0f) }
    }

    @Test
    fun `shrink detection boundaries`() {
        // Below the 50 row minimum nothing is suspicious.
        assertThat(isSuspiciousCatalogShrink(previousCount = 49, newCount = 0)).isFalse()
        // Exactly one tenth is accepted, anything below is suspicious.
        assertThat(isSuspiciousCatalogShrink(previousCount = 50, newCount = 5)).isFalse()
        assertThat(isSuspiciousCatalogShrink(previousCount = 50, newCount = 4)).isTrue()
        assertThat(isSuspiciousCatalogShrink(previousCount = 50, newCount = 0)).isTrue()
        assertThat(isSuspiciousCatalogShrink(previousCount = 100, newCount = 100)).isFalse()
        assertThat(isSuspiciousCatalogShrink(previousCount = 100, newCount = 1_000)).isFalse()
    }

    @Test
    fun `shrink detection does not overflow for very large counts`() {
        assertThat(isSuspiciousCatalogShrink(previousCount = 100, newCount = Int.MAX_VALUE)).isFalse()
        assertThat(isSuspiciousCatalogShrink(previousCount = Int.MAX_VALUE, newCount = Int.MAX_VALUE / 2)).isFalse()
        assertThat(isSuspiciousCatalogShrink(previousCount = Int.MAX_VALUE, newCount = 1)).isTrue()
    }

    // ── shrink guard through the importer ──────────────────────────

    @Test
    fun `a different shrunk result restarts the confirmation count`() = runTest {
        val fixture = fixture(body = playlist("A"))
        suspend fun refused() =
            runCatching { fixture.importer.importPlaylist(provider(), null, previousLiveCount = 500) }

        assertThat(refused().exceptionOrNull()).isInstanceOf(CatalogShrinkRefused::class.java)
        fixture.body = playlist("A", "B")
        assertThat(refused().exceptionOrNull()).isInstanceOf(CatalogShrinkRefused::class.java)
        fixture.body = playlist("A")
        // A changed result in between means this is the first sighting of "A" again.
        assertThat(refused().exceptionOrNull()).isInstanceOf(CatalogShrinkRefused::class.java)
        assertThat(refused().exceptionOrNull()).isInstanceOf(CatalogShrinkRefused::class.java)
        assertThat(fixture.finalizeCount).isEqualTo(0)

        assertThat(refused().exceptionOrNull()).isNull()
        assertThat(fixture.finalizeCount).isEqualTo(1)
    }

    @Test
    fun `an accepted shrink re-arms the guard for the next one`() = runTest {
        val fixture = fixture(body = playlist("A"))
        repeat(2) {
            runCatching { fixture.importer.importPlaylist(provider(), null, previousLiveCount = 500) }
        }
        fixture.importer.importPlaylist(provider(), null, previousLiveCount = 500)
        assertThat(fixture.finalizeCount).isEqualTo(1)

        val next = runCatching { fixture.importer.importPlaylist(provider(), null, previousLiveCount = 500) }
        assertThat(next.exceptionOrNull()).isInstanceOf(CatalogShrinkRefused::class.java)
        assertThat(fixture.finalizeCount).isEqualTo(1)
    }

    @Test
    fun `a normal import clears an earlier refusal`() = runTest {
        val fixture = fixture(body = playlist("A"))
        repeat(2) {
            runCatching { fixture.importer.importPlaylist(provider(), null, previousLiveCount = 500) }
        }
        // No previous catalog: the import commits and forgets the two refusals.
        fixture.importer.importPlaylist(provider(), null, previousLiveCount = 0)
        assertThat(fixture.finalizeCount).isEqualTo(1)

        val next = runCatching { fixture.importer.importPlaylist(provider(), null, previousLiveCount = 500) }
        assertThat(next.exceptionOrNull()).isInstanceOf(CatalogShrinkRefused::class.java)
    }

    @Test
    fun `confirmation counts are tracked per provider`() = runTest {
        val fixture = fixture(body = playlist("A"))
        repeat(2) {
            runCatching { fixture.importer.importPlaylist(provider(id = 41L), null, previousLiveCount = 500) }
        }
        val other = runCatching {
            fixture.importer.importPlaylist(provider(id = 42L), null, previousLiveCount = 500)
        }

        assertThat(other.exceptionOrNull()).isInstanceOf(CatalogShrinkRefused::class.java)
        assertThat(fixture.finalizeCount).isEqualTo(0)
    }

    @Test
    fun `refusal message names both counts and staging is discarded`() = runTest {
        val fixture = fixture(body = playlist("A"))
        val failure = runCatching {
            fixture.importer.importPlaylist(provider(), null, previousLiveCount = 500)
        }.exceptionOrNull()

        assertThat(failure).isInstanceOf(CatalogShrinkRefused::class.java)
        assertThat(failure!!.message).contains("1 entries")
        assertThat(failure.message).contains("500")
        verify(fixture.store, atLeastOnce()).discardStagedImport(PROVIDER_ID, SESSION_ID)
    }

    @Test
    fun `previous movie and live counts are combined for the guard`() = runTest {
        val fixture = fixture(body = playlist("A"))
        val failure = runCatching {
            fixture.importer.importPlaylist(provider(), null, previousLiveCount = 30, previousMovieCount = 30)
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(CatalogShrinkRefused::class.java)
    }

    @Test
    fun `a section that is not refreshed does not count towards the guard`() = runTest {
        val fixture = fixture(body = playlist("A"))
        // Only Live is refreshed, so the 30 previous movies are irrelevant: 30 < 50 minimum.
        fixture.importer.importPlaylist(
            provider(),
            null,
            includeMovies = false,
            previousLiveCount = 30,
            previousMovieCount = 30
        )
        assertThat(fixture.finalizeCount).isEqualTo(1)
    }

    @Test
    fun `header only playlist commits nothing and is not treated as a shrink`() = runTest {
        val fixture = fixture(body = "#EXTM3U\n".toByteArray())

        val stats = fixture.importer.importPlaylist(provider(), null, previousLiveCount = 500)

        assertThat(stats.liveCount).isEqualTo(0)
        assertThat(stats.movieCount).isEqualTo(0)
        verify(fixture.store).finalizeStagedImport(
            any(), any(), anyOrNull(), anyOrNull(), eq(false), eq(false), anyOrNull()
        )
    }

    // ── clamps ─────────────────────────────────────────────────────

    @Test
    fun `zero or missing timeshift is not catch-up and positive timeshift is`() = runTest {
        val fixture = fixture(
            body = """
                #EXTM3U
                #EXTINF:-1 timeshift="0",Zero
                https://stream.example.com/zero.ts
                #EXTINF:-1 timeshift="5",Five
                https://stream.example.com/five.ts
                #EXTINF:-1,Plain
                https://stream.example.com/plain.ts
            """.trimIndent().toByteArray()
        )

        fixture.importer.importPlaylist(provider(), null)

        val byName = fixture.stagedChannels.associateBy { it.name }
        assertThat(byName.getValue("Zero").catchUpSupported).isFalse()
        assertThat(byName.getValue("Zero").catchUpDays).isEqualTo(0)
        assertThat(byName.getValue("Five").catchUpSupported).isTrue()
        assertThat(byName.getValue("Five").catchUpDays).isEqualTo(5)
        assertThat(byName.getValue("Plain").catchUpSupported).isFalse()
    }

    @Test
    fun `channel numbers and catch-up days are never negative`() = runTest {
        val fixture = fixture(
            body = """
                #EXTM3U
                #EXTINF:-1 tvg-chno="-4" catchup-days="-2",Negative
                https://stream.example.com/negative.ts
                #EXTINF:-1 tvg-chno="8" catchup-days="3" catchup="default",Valid
                https://stream.example.com/valid.ts
            """.trimIndent().toByteArray()
        )

        fixture.importer.importPlaylist(provider(), null)

        val byName = fixture.stagedChannels.associateBy { it.name }
        assertThat(byName.getValue("Negative").number).isEqualTo(0)
        assertThat(byName.getValue("Negative").catchUpDays).isEqualTo(0)
        assertThat(byName.getValue("Valid").number).isEqualTo(8)
        assertThat(byName.getValue("Valid").catchUpDays).isEqualTo(3)
    }

    // ── decompression ──────────────────────────────────────────────

    @Test
    fun `plain text served under a gz name is not decompressed`() = runTest {
        val fixture = fixture(body = playlist("A"))

        val stats = fixture.importer.importPlaylist(
            provider(url = "https://playlist.example.com/list.m3u.gz"),
            null
        )

        assertThat(stats.liveCount).isEqualTo(1)
    }

    @Test
    fun `plain text with a gzip content encoding header is not decompressed twice`() = runTest {
        val fixture = fixture(body = playlist("A"), contentEncoding = "gzip")

        val stats = fixture.importer.importPlaylist(provider(), null)

        assertThat(stats.liveCount).isEqualTo(1)
    }

    @Test
    fun `gzip magic bytes are decoded even without any hint`() = runTest {
        val gz = ByteArrayOutputStream().use { out ->
            GZIPOutputStream(out).use { it.write(playlist("A", "B")) }
            out.toByteArray()
        }
        val fixture = fixture(body = gz)

        val stats = fixture.importer.importPlaylist(provider(), null)

        assertThat(stats.liveCount).isEqualTo(2)
    }

    // ── line terminators ───────────────────────────────────────────

    private fun names40() = (1..40).map { "Channel $it" }.toTypedArray()

    @Test
    fun `cr only playlist is split into lines instead of tripping the line limit`() = runTest {
        val body = String(playlist(*names40())).replace('\n', '\r').toByteArray()
        assertThat(body.size).isGreaterThan(1_024)

        val stats = fixture(body = body).importer.importPlaylist(provider(), null)

        assertThat(stats.liveCount).isEqualTo(40)
    }

    @Test
    fun `crlf and mixed terminators import every entry once`() = runTest {
        val crlf = String(playlist(*names40())).replace("\n", "\r\n").toByteArray()
        assertThat(fixture(body = crlf).importer.importPlaylist(provider(), null).liveCount).isEqualTo(40)

        val mixed = String(playlist(*names40())).split("\n")
            .mapIndexed { i, l -> l + listOf("\r\n", "\r", "\n")[i % 3] }
            .joinToString("").toByteArray()
        assertThat(fixture(body = mixed).importer.importPlaylist(provider(), null).liveCount).isEqualTo(40)
    }

    @Test
    fun `overlong cr terminated line is dropped without swallowing following lines`() = runTest {
        val long = "#EXTINF:-1 tvg-name=\"" + "x".repeat(2_000) + "\",Long"
        val body = ("#EXTM3U\r" + long + "\rhttps://s.example.com/l.ts\r\n" +
            "#EXTINF:-1,Good\r\nhttps://s.example.com/g.ts\r\n").toByteArray()

        val stats = fixture(body = body).importer.importPlaylist(provider(), null)

        assertThat(stats.liveCount).isEqualTo(1)
    }

    // ── xtream series episodes ─────────────────────────────────────

    @Test
    fun `xtream series episode urls are not imported as movies`() = runTest {
        val body = ("#EXTM3U\n" +
            "#EXTINF:-1 group-title=\"Movies\",Real Movie\nhttps://h.example.com/movie/u/p/9.mkv\n" +
            "#EXTINF:-1 group-title=\"Shows\",Show S01E01\nhttps://h.example.com/series/u/p/123.mkv\n").toByteArray()

        val stats = fixture(body = body).importer.importPlaylist(
            provider().copy(m3uVodClassificationEnabled = true),
            null
        )

        assertThat(stats.movieCount).isEqualTo(1)
        assertThat(stats.liveCount).isEqualTo(0)
        // The skipped episodes are reported to the user instead of disappearing silently.
        assertThat(stats.warnings).contains(
            com.streamvault.domain.sync.SyncMessages.encode(
                com.streamvault.domain.sync.SyncMessageCode.WARN_M3U_SKIPPED_SERIES_EPISODES, 1
            )
        )
    }

    @Test
    fun `series-first playlist from a get-php source still excludes xtream episodes`() = runTest {
        val body = ("#EXTM3U\n" +
            "#EXTINF:-1 group-title=\"Shows\",Show S01E01\nhttps://h.example.com/series/u/p/123.mkv\n" +
            "#EXTINF:-1 group-title=\"Movies\",Real Movie\nhttps://h.example.com/movie/u/p/9.mkv\n").toByteArray()

        val stats = fixture(body = body).importer.importPlaylist(
            provider(url = "https://h.example.com/get.php?username=u&password=p&type=m3u_plus")
                .copy(m3uVodClassificationEnabled = true),
            null
        )

        assertThat(stats.movieCount).isEqualTo(1)
    }

    @Test
    fun `a series folder on a plain file server is imported as ordinary files`() = runTest {
        val body = ("#EXTM3U\n" +
            "#EXTINF:-1 group-title=\"Shows\",Friends 01\nhttps://nas.example.com/series/Friends/S01/01.mkv\n").toByteArray()

        val stats = fixture(body = body).importer.importPlaylist(
            provider().copy(m3uVodClassificationEnabled = true),
            null
        )

        assertThat(stats.movieCount).isEqualTo(1)
        assertThat(stats.warnings).doesNotContain(
            com.streamvault.domain.sync.SyncMessages.encode(
                com.streamvault.domain.sync.SyncMessageCode.WARN_M3U_SKIPPED_SERIES_EPISODES, 1
            )
        )
    }

    // ── fixture ────────────────────────────────────────────────────

    private fun playlist(vararg names: String): ByteArray = buildString {
        appendLine("#EXTM3U")
        names.forEach { name ->
            appendLine("#EXTINF:-1 group-title=\"News\",$name")
            appendLine("https://stream.example.com/${name.lowercase()}.ts")
        }
    }.toByteArray()

    private fun provider(id: Long = PROVIDER_ID, url: String = PLAYLIST_URL) = Provider(
        id = id,
        name = "Test playlist",
        type = ProviderType.M3U,
        serverUrl = url,
        m3uUrl = url
    )

    private class Fixture(var body: ByteArray, val store: SyncCatalogStore) {
        lateinit var importer: SyncManagerM3uImporter
        val stagedChannels = mutableListOf<ChannelEntity>()
        var finalizeCount = 0
    }

    private suspend fun fixture(body: ByteArray, contentEncoding: String? = null): Fixture {
        val store = mock<SyncCatalogStore>()
        whenever(store.newSessionId()).thenReturn(SESSION_ID)
        val fixture = Fixture(body, store)
        doAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            val rows = invocation.arguments[2] as List<ChannelEntity>
            fixture.stagedChannels += rows
            rows.map { it.streamId }.distinct().size
        }.whenever(store).stageM3uChannelBatch(any(), any(), any())
        whenever(store.stageM3uMovieBatch(any(), any(), any())).thenAnswer { invocation ->
            (invocation.arguments[2] as List<*>).size
        }
        doAnswer {
            fixture.finalizeCount++
            Unit
        }.whenever(store).finalizeStagedImport(any(), any(), anyOrNull(), anyOrNull(), any(), any(), anyOrNull())
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .apply { if (contentEncoding != null) header("Content-Encoding", contentEncoding) }
                    .body(BytesBody(fixture.body))
                    .build()
            }
            .build()
        fixture.importer = SyncManagerM3uImporter(
            m3uParser = M3uParser(),
            okHttpClient = client,
            syncCatalogStore = store,
            retryTransient = { operation -> operation() },
            progress = { _, _, _ -> },
            emitProgress = { _, _ -> },
            sizeLimits = CatalogSizeLimits(maxM3uDecompressedBytes = 64_000, maxM3uLineBytes = 1_024)
        )
        return fixture
    }

    private class BytesBody(bytes: ByteArray) : ResponseBody() {
        private val source = Buffer().write(bytes)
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
