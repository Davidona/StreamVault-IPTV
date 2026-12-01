package com.streamvault.data.repository

import android.content.ContentResolver
import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.epg.EpgResolutionEngine
import com.streamvault.data.local.DatabaseTransactionRunner
import com.streamvault.data.local.dao.ChannelEpgMappingDao
import com.streamvault.data.local.dao.EpgChannelDao
import com.streamvault.data.local.dao.EpgProgrammeDao
import com.streamvault.data.local.dao.EpgSourceDao
import com.streamvault.data.local.dao.ProviderEpgSourceDao
import com.streamvault.data.local.entity.EpgSourceEntity
import com.streamvault.data.parser.XmltvParser
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.manager.ProgramReminderManager
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.EpgResolutionSummary
import com.streamvault.domain.model.EpgSource
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.XmltvTimezonePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** Reminder reconciliation after resolution, and which source edits invalidate the HTTP validators. */
class EpgSourceRepositoryEdgeCasesTest {

    private val context: Context = mock()
    private val contentResolver: ContentResolver = mock()
    private val epgSourceDao: EpgSourceDao = mock()
    private val providerEpgSourceDao: ProviderEpgSourceDao = mock()
    private val channelEpgMappingDao: ChannelEpgMappingDao = mock()
    private val epgChannelDao: EpgChannelDao = mock()
    private val epgProgrammeDao: EpgProgrammeDao = mock()
    private val xmltvParser: XmltvParser = mock()
    private val okHttpClient: OkHttpClient = mock()
    private val epgHttpClientBuilder: OkHttpClient.Builder = mock()
    private val resolutionEngine: EpgResolutionEngine = mock()
    private val preferencesRepository: PreferencesRepository = mock()
    private val reminderManager: ProgramReminderManager = mock()
    private val transactionRunner = object : DatabaseTransactionRunner {
        override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
    }

    private lateinit var repository: EpgSourceRepositoryImpl

    @Before
    fun setup() {
        whenever(context.contentResolver).thenReturn(contentResolver)
        whenever(preferencesRepository.getHiddenCategoryIds(any(), eq(ContentType.LIVE))).thenReturn(flowOf(emptySet()))
        whenever(okHttpClient.newBuilder()).thenReturn(epgHttpClientBuilder)
        whenever(epgHttpClientBuilder.readTimeout(any<Long>(), any())).thenReturn(epgHttpClientBuilder)
        whenever(epgHttpClientBuilder.build()).thenReturn(okHttpClient)
        repository = newRepository(reminders = true)
    }

    private fun newRepository(reminders: Boolean) = EpgSourceRepositoryImpl(
        context = context,
        epgSourceDao = epgSourceDao,
        providerEpgSourceDao = providerEpgSourceDao,
        channelEpgMappingDao = channelEpgMappingDao,
        epgChannelDao = epgChannelDao,
        epgProgrammeDao = epgProgrammeDao,
        xmltvParser = xmltvParser,
        okHttpClient = okHttpClient,
        resolutionEngine = resolutionEngine,
        preferencesRepository = preferencesRepository,
        transactionRunner = transactionRunner,
        programReminderManager = if (reminders) dagger.Lazy<ProgramReminderManager> { reminderManager } else null
    )

    // ── reminder reconciliation ────────────────────────────────────

    @Test
    fun `resolution reconciles reminders after the mappings are rebuilt`() = runTest {
        val summary = EpgResolutionSummary(totalChannels = 4, exactIdMatches = 3)
        whenever(resolutionEngine.resolveForProvider(7L, setOf(5L))).thenReturn(summary)

        val result = repository.resolveForProvider(7L, setOf(5L))

        assertThat(result).isEqualTo(summary)
        val order = inOrder(resolutionEngine, reminderManager)
        order.verify(resolutionEngine).resolveForProvider(7L, setOf(5L))
        order.verify(reminderManager).reconcile(7L)
    }

    @Test
    fun `a reminder failure does not fail the guide refresh`() = runTest {
        val summary = EpgResolutionSummary(totalChannels = 1)
        whenever(resolutionEngine.resolveForProvider(any(), any())).thenReturn(summary)
        whenever(reminderManager.reconcile(any())).thenThrow(IllegalStateException("alarm service gone"))

        val result = repository.resolveForProvider(7L, emptySet())

        assertThat(result).isEqualTo(summary)
        verify(reminderManager).reconcile(7L)
    }

    @Test
    fun `cancellation during reminder reconciliation is not swallowed`() = runTest {
        whenever(resolutionEngine.resolveForProvider(any(), any())).thenReturn(EpgResolutionSummary())
        whenever(reminderManager.reconcile(any())).thenAnswer { throw CancellationException("cancelled") }

        val failure = runCatching { repository.resolveForProvider(7L, emptySet()) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun `resolution works without a reminder manager`() = runTest {
        val summary = EpgResolutionSummary(totalChannels = 2)
        whenever(resolutionEngine.resolveForProvider(any(), any())).thenReturn(summary)

        assertThat(newRepository(reminders = false).resolveForProvider(7L, emptySet())).isEqualTo(summary)
    }

    @Test
    fun `reminders are not reconciled when resolution itself fails`() = runTest {
        whenever(resolutionEngine.resolveForProvider(any(), any())).thenThrow(IllegalStateException("db closed"))

        val failure = runCatching { repository.resolveForProvider(7L, emptySet()) }.exceptionOrNull()

        assertThat(failure).isInstanceOf(IllegalStateException::class.java)
        verify(reminderManager, never()).reconcile(any())
    }

    // ── source edits ───────────────────────────────────────────────

    private fun existing(
        timezonePolicy: XmltvTimezonePolicy = XmltvTimezonePolicy.REQUIRE_OFFSET,
        timezoneId: String? = null
    ) = EpgSourceEntity(
        id = 10L,
        name = "Primary",
        url = "https://example.com/epg.xml",
        lastRefreshAt = 5_000L,
        etag = "etag-1",
        lastModifiedHeader = "Wed, 01 Jan 2025 00:00:00 GMT",
        timezonePolicy = timezonePolicy,
        timezoneId = timezoneId
    )

    private suspend fun update(existing: EpgSourceEntity, edited: EpgSource): EpgSourceEntity {
        whenever(epgSourceDao.getById(existing.id)).thenReturn(existing)
        val result = repository.updateSource(edited)
        assertThat(result).isInstanceOf(Result.Success::class.java)
        val captor = argumentCaptor<EpgSourceEntity>()
        verify(epgSourceDao).update(captor.capture())
        return captor.firstValue
    }

    private fun edit(e: EpgSourceEntity) = EpgSource(
        id = e.id,
        name = e.name,
        url = e.url,
        timezonePolicy = e.timezonePolicy,
        timezoneId = e.timezoneId
    )

    @Test
    fun `changing the url clears validators and the rate limit`() = runTest {
        val e = existing()

        val saved = update(e, edit(e).copy(url = "https://example.com/other.xml"))

        assertThat(saved.url).isEqualTo("https://example.com/other.xml")
        assertThat(saved.etag).isNull()
        assertThat(saved.lastModifiedHeader).isNull()
        assertThat(saved.lastRefreshAt).isEqualTo(0L)
    }

    @Test
    fun `a url that only differs by surrounding whitespace keeps validators`() = runTest {
        val e = existing()

        val saved = update(e, edit(e).copy(url = "  ${e.url}  "))

        assertThat(saved.url).isEqualTo(e.url)
        assertThat(saved.etag).isEqualTo("etag-1")
        assertThat(saved.lastRefreshAt).isEqualTo(5_000L)
    }

    @Test
    fun `enabling or reprioritizing a source keeps validators`() = runTest {
        val e = existing()

        val saved = update(e, edit(e).copy(enabled = false, priority = 4))

        assertThat(saved.enabled).isFalse()
        assertThat(saved.priority).isEqualTo(4)
        assertThat(saved.etag).isEqualTo("etag-1")
        assertThat(saved.lastModifiedHeader).isEqualTo(e.lastModifiedHeader)
        assertThat(saved.lastRefreshAt).isEqualTo(5_000L)
    }

    @Test
    fun `changing only the explicit zone id clears validators`() = runTest {
        val e = existing(XmltvTimezonePolicy.EXPLICIT_ZONE, "Europe/Paris")

        val saved = update(e, edit(e).copy(timezoneId = " Asia/Tokyo "))

        assertThat(saved.timezoneId).isEqualTo("Asia/Tokyo")
        assertThat(saved.etag).isNull()
        assertThat(saved.lastRefreshAt).isEqualTo(0L)
    }

    @Test
    fun `the same explicit zone with padding keeps validators`() = runTest {
        val e = existing(XmltvTimezonePolicy.EXPLICIT_ZONE, "Europe/Paris")

        val saved = update(e, edit(e).copy(timezoneId = " Europe/Paris "))

        assertThat(saved.timezoneId).isEqualTo("Europe/Paris")
        assertThat(saved.etag).isEqualTo("etag-1")
    }

    @Test
    fun `switching to utc drops a stale zone id and clears validators`() = runTest {
        val e = existing(XmltvTimezonePolicy.EXPLICIT_ZONE, "Europe/Paris")

        val saved = update(e, edit(e).copy(timezonePolicy = XmltvTimezonePolicy.UTC, timezoneId = "Europe/Paris"))

        assertThat(saved.timezonePolicy).isEqualTo(XmltvTimezonePolicy.UTC)
        assertThat(saved.timezoneId).isNull()
        assertThat(saved.etag).isNull()
    }

    @Test
    fun `a blank name keeps the existing name`() = runTest {
        val e = existing()

        val saved = update(e, edit(e).copy(name = "   "))

        assertThat(saved.name).isEqualTo("Primary")
    }

    @Test
    fun `an invalid explicit zone is rejected without touching the row`() = runTest {
        val e = existing()
        whenever(epgSourceDao.getById(e.id)).thenReturn(e)

        val result = repository.updateSource(
            edit(e).copy(timezonePolicy = XmltvTimezonePolicy.EXPLICIT_ZONE, timezoneId = "Mars/Base")
        )

        assertThat(result).isInstanceOf(Result.Error::class.java)
        verify(epgSourceDao, never()).update(any())
    }

    @Test
    fun `an unknown source cannot be updated`() = runTest {
        whenever(epgSourceDao.getById(99L)).thenReturn(null)

        val result = repository.updateSource(EpgSource(id = 99L, name = "Ghost", url = "https://example.com/g.xml"))

        assertThat(result).isInstanceOf(Result.Error::class.java)
        verify(epgSourceDao, never()).update(any())
    }

    // ── timezone policy validation ─────────────────────────────────

    @Test
    fun `timezone validation trims valid zones and ignores them for other policies`() {
        assertThat(validateXmltvTimezonePolicy(XmltvTimezonePolicy.EXPLICIT_ZONE, "  Europe/Paris ").let { (it as Result.Success).data })
            .isEqualTo("Europe/Paris")
        assertThat(validateXmltvTimezonePolicy(XmltvTimezonePolicy.UTC, "Europe/Paris").let { (it as Result.Success).data }).isNull()
        assertThat(validateXmltvTimezonePolicy(XmltvTimezonePolicy.REQUIRE_OFFSET, "garbage").let { (it as Result.Success).data }).isNull()
    }

    @Test
    fun `explicit zone policy needs a non blank valid zone`() {
        listOf(null, "", "   ", "Mars/Base", "europe/paris").forEach { zone ->
            assertThat(validateXmltvTimezonePolicy(XmltvTimezonePolicy.EXPLICIT_ZONE, zone))
                .isInstanceOf(Result.Error::class.java)
        }
    }
}
