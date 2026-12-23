package com.streamvault.data.repository

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.ProgramDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.entity.ChannelGuideSyncEntity
import com.streamvault.data.local.entity.ProgramEntity
import com.streamvault.data.parser.XmltvLimitExceeded
import com.streamvault.data.parser.XmltvLimitKind
import com.streamvault.data.parser.XmltvParser
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.remote.NetworkTimeoutConfig
import com.streamvault.domain.model.Program
import com.streamvault.domain.repository.EpgSourceRepository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.io.IOException

/** Guards of [EpgRepositoryImpl.refreshEpg]: size limits, catalog filtering and empty-guide protection. */
class EpgRepositoryEdgeCasesTest {

    private val programDao: ProgramDao = mock()
    private val providerDao: ProviderDao = mock()
    private val xmltvParser: XmltvParser = mock()
    private val epgSourceRepository: EpgSourceRepository = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val channelDao: ChannelDao = mock()
    private val transactionRunner = object : DatabaseTransactionRunner {
        override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
    }
    private val inserted = mutableListOf<ProgramEntity>()

    @Before
    fun setUp() {
        runBlocking {
            // Mocked suspend DAO calls returning Int would otherwise yield null.
            whenever(programDao.deleteByProviderChunk(any(), any())).thenReturn(0)
            whenever(programDao.deleteForChannels(any(), any())).thenReturn(0)
            whenever(programDao.moveChannelsToProvider(any(), any(), any())).thenReturn(0)
            whenever(programDao.getChannelIdsForProvider(any())).thenReturn(emptyList())
            whenever(programDao.hasProgramsEndingAfter(any(), any())).thenReturn(false)
        }
        whenever(xmltvParser.maybeDecompressXmltv(any(), any())).thenAnswer { it.getArgument(1) }
        runBlocking {
            whenever(providerDao.getById(any())).thenReturn(null)
            whenever(preferencesRepository.getEpgTimeShiftMinutes(any())).thenReturn(0)
            whenever(preferencesRepository.epgTimeShiftMinutes(any())).thenReturn(flowOf(0))
        }
        runBlocking {
            doAnswer { invocation ->
                inserted += invocation.getArgument<List<ProgramEntity>>(0)
                Unit
            }.whenever(programDao).insertAll(any())
        }
    }

    private fun repository(client: OkHttpClient = client(), withCatalog: Boolean = true) = EpgRepositoryImpl(
        programDao = programDao,
        providerDao = providerDao,
        xmltvParser = xmltvParser,
        okHttpClient = client,
        transactionRunner = transactionRunner,
        epgSourceRepository = epgSourceRepository,
        preferencesRepository = preferencesRepository,
        channelDao = if (withCatalog) channelDao else null
    )

    private fun client(headers: Map<String, String> = emptyMap(), code: Int = 200): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder().apply { headers.forEach { (k, v) -> addHeader(k, v) } }
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("test")
                    .body("<tv></tv>".toByteArray().toResponseBody("application/xml".toMediaType()))
                    .build()
            }
            .build()

    private suspend fun catalog(vararg entries: ChannelGuideSyncEntity) {
        whenever(channelDao.getGuideSyncEntriesByProvider(7L)).thenReturn(entries.toList())
    }

    private fun emitting(vararg channelIds: String) {
        runBlocking {
            whenever(xmltvParser.parseStreaming(any(), anyOrNull(), any())).thenAnswerParsed { invocation ->
                val onProgram = invocation.getArgument<suspend (Program) -> Unit>(2)
                runBlocking {
                    channelIds.forEach { id -> onProgram(Program(channelId = id, title = id, startTime = 1L, endTime = 2L)) }
                }
            }
        }
    }

    // ── size and limits ────────────────────────────────────────────

    @Test
    fun `a declared content length above the limit is rejected before parsing`() = runTest {
        val tooLarge = NetworkTimeoutConfig.EPG_MAX_SIZE_BYTES + 1
        val result = repository(client(mapOf("Content-Length" to tooLarge.toString()))).refreshEpg(7L, "https://example.com/epg.xml")

        assertThat(result.isError).isTrue()
        assertThat(result.errorMessageOrNull()).contains("EPG file too large")
        assertThat(result.errorMessageOrNull()).contains("limit")
        verify(programDao, never()).insertAll(any())
        verify(programDao, never()).moveChannelsToProvider(any(), any(), any())
    }

    @Test
    fun `a content length exactly at the limit is accepted`() = runTest {
        emitting("a")
        val atLimit = NetworkTimeoutConfig.EPG_MAX_SIZE_BYTES

        val result = repository(client(mapOf("Content-Length" to atLimit.toString()))).refreshEpg(7L, "https://example.com/epg.xml")

        assertThat(result.isSuccess).isTrue()
    }

    @Test
    fun `programme cap is reported with its kind and maximum and keeps the live guide`() = runTest {
        whenever(xmltvParser.parseStreaming(any(), anyOrNull(), any()))
            .thenAnswer { throw XmltvLimitExceeded(XmltvLimitKind.PROGRAMMES, 1_000_000L) }

        val result = repository().refreshEpg(7L, "https://example.com/epg.xml")

        assertThat(result.errorMessageOrNull()).isEqualTo("EPG programmes exceeded safety limit (1000000)")
        verify(programDao, atLeastOnce()).deleteByProviderChunk(eq(-7L), any())
        verify(programDao, never()).deleteForChannels(eq(7L), any())
        verify(programDao, never()).moveChannelsToProvider(any(), any(), any())
    }

    @Test
    fun `an io failure mid parse is a generic refresh error and keeps the live guide`() = runTest {
        whenever(xmltvParser.parseStreaming(any(), anyOrNull(), any())).thenAnswer { throw IOException("connection reset") }

        val result = repository().refreshEpg(7L, "https://example.com/epg.xml")

        assertThat(result.errorMessageOrNull()).isEqualTo("Failed to refresh EPG: connection reset")
        verify(programDao, atLeastOnce()).deleteByProviderChunk(eq(-7L), any())
        verify(programDao, never()).deleteForChannels(eq(7L), any())
    }

    @Test
    fun `http errors do not touch staged or live data`() = runTest {
        val result = repository(client(code = 404)).refreshEpg(7L, "https://example.com/epg.xml")

        assertThat(result.isError).isTrue()
        assertThat(result.errorMessageOrNull()).contains("HTTP 404")
        verify(programDao, never()).deleteForChannels(eq(7L), any())
        verify(programDao, never()).moveChannelsToProvider(any(), any(), any())
    }

    // ── catalog filter ─────────────────────────────────────────────

    @Test
    fun `a guide with no programme for any carried channel reports the skipped count and keeps the live guide`() = runTest {
        catalog(ChannelGuideSyncEntity(name = "BBC One", streamId = 0L, epgChannelId = "bbc1.uk"))
        emitting("foreign.one", "foreign.two")

        val result = repository().refreshEpg(7L, "https://example.com/epg.xml")

        val failure = (result as com.streamvault.domain.model.Result.Error).exception as EpgNoMatchingIdsException
        assertThat(failure.skippedProgrammes).isEqualTo(2)
        assertThat(inserted).isEmpty()
        verify(programDao, never()).deleteForChannels(eq(7L), any())
        verify(programDao, never()).moveChannelsToProvider(any(), any(), any())
    }

    @Test
    fun `programme channel ids are matched after trimming`() = runTest {
        catalog(ChannelGuideSyncEntity(name = "BBC One", streamId = 0L, epgChannelId = "bbc1.uk"))
        emitting(" bbc1.uk ", "foreign")

        val result = repository().refreshEpg(7L, "https://example.com/epg.xml")

        assertThat(result.isSuccess).isTrue()
        // SYNC-16: the feed's channel= is trimmed and stored under the playlist spelling.
        assertThat(inserted.map { it.channelId }).containsExactly("bbc1.uk")
    }

    @Test
    fun `catalog channel ids are matched case insensitively and stored under the playlist spelling`() = runTest {
        catalog(ChannelGuideSyncEntity(name = "BBC One", streamId = 0L, epgChannelId = "BBC1.UK"))
        emitting("bbc1.uk", "BBC1.UK")

        repository().refreshEpg(7L, "https://example.com/epg.xml")

        // SYNC-16: both feed spellings match the playlist's channel and are stored as "BBC1.UK".
        assertThat(inserted.map { it.channelId }).containsExactly("BBC1.UK", "BBC1.UK")
    }

    @Test
    fun `a catalog without any usable keys imports everything`() = runTest {
        catalog(
            ChannelGuideSyncEntity(name = "No ids", streamId = 0L, epgChannelId = ""),
            ChannelGuideSyncEntity(name = "Null id", streamId = -1L, epgChannelId = null)
        )
        emitting("anything", "else")

        val result = repository().refreshEpg(7L, "https://example.com/epg.xml")

        assertThat(result.isSuccess).isTrue()
        assertThat(inserted.map { it.channelId }).containsExactly("anything", "else")
    }

    @Test
    fun `without a channel dao every programme is imported`() = runTest {
        emitting("anything")

        val result = repository(withCatalog = false).refreshEpg(7L, "https://example.com/epg.xml")

        assertThat(result.isSuccess).isTrue()
        assertThat(inserted).hasSize(1)
    }

    @Test
    fun `stream id keys match numeric programme channel ids`() = runTest {
        catalog(ChannelGuideSyncEntity(name = "Stream keyed", streamId = 4242L, epgChannelId = null))
        emitting("4242", "4243")

        repository().refreshEpg(7L, "https://example.com/epg.xml")

        assertThat(inserted.map { it.channelId }).containsExactly("4242")
    }

    @Test
    fun `a successful refresh swaps staging into the live guide exactly once`() = runTest {
        emitting("a", "b")

        val result = repository(withCatalog = false).refreshEpg(7L, "https://example.com/epg.xml")

        assertThat(result.isSuccess).isTrue()
        verify(programDao).deleteForChannels(7L, listOf("a", "b"))
        verify(programDao).moveChannelsToProvider(-7L, 7L, listOf("a", "b"))
        verify(programDao, never()).deleteByProvider(any())
    }

    @Test
    fun `the swap runs one short transaction per channel group and drops channels the feed no longer lists`() = runTest {
        val channels = (1..(EpgRepositoryImpl.PROGRAM_SWAP_CHANNEL_CHUNK + 1)).map { "ch$it" }
        emitting(*channels.toTypedArray())
        whenever(programDao.getChannelIdsForProvider(7L)).thenReturn(listOf("ch1", "gone.one"))

        val result = repository(withCatalog = false).refreshEpg(7L, "https://example.com/epg.xml")

        assertThat(result.isSuccess).isTrue()
        verify(programDao).moveChannelsToProvider(-7L, 7L, channels.take(EpgRepositoryImpl.PROGRAM_SWAP_CHANNEL_CHUNK))
        verify(programDao).moveChannelsToProvider(-7L, 7L, channels.drop(EpgRepositoryImpl.PROGRAM_SWAP_CHANNEL_CHUNK))
        verify(programDao).deleteForChannels(7L, listOf("gone.one"))
        verify(programDao, never()).deleteByProvider(any())
    }

    @Test
    fun `staging is cleared in bounded chunks until a short chunk`() = runTest {
        whenever(programDao.deleteByProviderChunk(eq(-7L), any()))
            .thenReturn(EpgRepositoryImpl.PROGRAM_DELETE_CHUNK_ROWS, EpgRepositoryImpl.PROGRAM_DELETE_CHUNK_ROWS, 3)
        whenever(xmltvParser.parseStreaming(any(), anyOrNull(), any())).thenAnswer { throw IOException("reset") }

        repository().refreshEpg(7L, "https://example.com/epg.xml")

        // Pre-ingest clear loops three times; the failure cleanup then gets a short chunk again.
        verify(programDao, times(4)).deleteByProviderChunk(-7L, EpgRepositoryImpl.PROGRAM_DELETE_CHUNK_ROWS)
        verify(programDao, never()).deleteForChannels(any(), any())
    }
}
