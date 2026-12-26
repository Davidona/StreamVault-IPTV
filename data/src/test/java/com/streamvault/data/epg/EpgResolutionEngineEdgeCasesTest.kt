package com.streamvault.data.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.ChannelEpgMappingDao
import com.streamvault.data.local.dao.EpgChannelDao
import com.streamvault.data.local.dao.EpgProgrammeDao
import com.streamvault.data.local.dao.ProgramDao
import com.streamvault.data.local.dao.ProviderEpgSourceDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.data.local.entity.ChannelGuideLookupEntity
import com.streamvault.data.local.entity.EpgChannelEntity
import com.streamvault.data.local.entity.EpgProgrammeEntity
import com.streamvault.data.local.entity.ProgramBrowseEntity
import com.streamvault.data.local.entity.ProviderConfigEntity
import com.streamvault.data.local.entity.ProviderEpgSourceEntity
import com.streamvault.domain.model.EpgMatchType
import com.streamvault.domain.model.EpgSourceType
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.ProviderSnapshotRepository
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

/** Additional [EpgResolutionEngine] cases: policies, retry counters, tie-breaks and chunking. */
class EpgResolutionEngineEdgeCasesTest {

    private val channelDao: ChannelDao = mock()
    private val channelEpgMappingDao: ChannelEpgMappingDao = mock()
    private val providerEpgSourceDao: ProviderEpgSourceDao = mock()
    private val epgChannelDao: EpgChannelDao = mock()
    private val epgProgrammeDao: EpgProgrammeDao = mock()
    private val programDao: ProgramDao = mock()
    private val providerSnapshotDao: ProviderSnapshotDao = mock()
    private val providerSnapshotRepository: ProviderSnapshotRepository = mock()

    private lateinit var engine: EpgResolutionEngine

    private companion object {
        const val PROVIDER_ID = 1L
        const val SOURCE_1 = 10L
        const val SOURCE_2 = 20L
    }

    @Before
    fun setup() {
        runTest {
            whenever(programDao.getChannelIdsWithPrograms(any(), any())).thenReturn(emptyList())
            whenever(programDao.getForChannelsSync(any(), any(), any(), any())).thenReturn(emptyList())
            whenever(providerSnapshotDao.getConfig(any())).thenReturn(config())
            // Unstubbed list-returning DAO calls return null from Mockito; default them to empty.
            whenever(channelEpgMappingDao.getForProvider(any())).thenReturn(emptyList())
            whenever(providerEpgSourceDao.getEnabledForProviderSync(any())).thenReturn(emptyList())
            whenever(epgChannelDao.getBySources(any())).thenReturn(emptyList())
            whenever(channelEpgMappingDao.getResolutionStats(any())).thenReturn(emptyList())
        }
        engine = EpgResolutionEngine(
            channelDao = channelDao,
            channelEpgMappingDao = channelEpgMappingDao,
            providerEpgSourceDao = providerEpgSourceDao,
            epgChannelDao = epgChannelDao,
            epgProgrammeDao = epgProgrammeDao,
            programDao = programDao,
            providerSnapshotDao = providerSnapshotDao,
            providerSnapshotRepository = providerSnapshotRepository
        )
    }

    // ── retry counters ─────────────────────────────────────────────

    @Test
    fun `unresolved channels count attempts cap them and keep the first match time`() = runTest {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(
            listOf(channel(1, "Zzz Unknown1"), channel(2, "Zzz Unknown2"), channel(3, "Zzz Unknown3"))
        )
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(emptyList())
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(
            listOf(
                none(channelId = 1, failedAttempts = 2, matchedAt = 555L),
                none(channelId = 2, failedAttempts = 10, matchedAt = 0L)
            )
        )

        val summary = engine.resolveForProvider(PROVIDER_ID)

        val byChannel = replaced().associateBy { it.providerChannelId }
        assertThat(byChannel.getValue(1L).failedAttempts).isEqualTo(3)
        assertThat(byChannel.getValue(1L).matchedAt).isEqualTo(555L)
        assertThat(byChannel.getValue(2L).failedAttempts).isEqualTo(6)
        assertThat(byChannel.getValue(3L).failedAttempts).isEqualTo(1)
        assertThat(byChannel.getValue(3L).matchedAt).isEqualTo(0L)
        assertThat(byChannel.values.map { it.sourceType }.toSet()).containsExactly(EpgSourceType.NONE.name)
        assertThat(summary.unresolvedChannels).isEqualTo(3)
        // The channel that already used all attempts is no longer a rematch candidate.
        assertThat(summary.rematchCandidateChannels).isEqualTo(2)
    }

    // ── manual overrides ───────────────────────────────────────────

    @Test
    fun `manual override gets a match time and a reset attempt counter`() = runTest {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "A"), channel(2, "B")))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(listOf(assignment(SOURCE_1, 0)))
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(
            listOf(
                manual(channelId = 1, matchedAt = 0L, failedAttempts = 3),
                manual(channelId = 2, matchedAt = 777L, failedAttempts = 0)
            )
        )

        val summary = engine.resolveForProvider(PROVIDER_ID)

        val byChannel = replaced().associateBy { it.providerChannelId }
        assertThat(summary.manualMatches).isEqualTo(2)
        assertThat(byChannel.getValue(1L).matchedAt).isGreaterThan(0L)
        assertThat(byChannel.getValue(1L).failedAttempts).isEqualTo(0)
        assertThat(byChannel.getValue(1L).source).isEqualTo("override")
        assertThat(byChannel.getValue(1L).isManualOverride).isTrue()
        assertThat(byChannel.getValue(2L).matchedAt).isEqualTo(777L)
    }

    @Test
    fun `manual external override stays stored while the policy only allows provider guides`() = runTest {
        whenever(providerSnapshotDao.getConfig(PROVIDER_ID)).thenReturn(config(GuideSourcePolicy.PROVIDER_ONLY))
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "A")))
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(listOf(manual(channelId = 1)))

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.manualMatches).isEqualTo(0)
        assertThat(replaced().single()).isEqualTo(manual(channelId = 1))
    }

    @Test
    fun `a pinned channel reads the provider guide while the policy excludes its pin`() = runTest {
        whenever(providerSnapshotDao.getConfig(PROVIDER_ID)).thenReturn(config(GuideSourcePolicy.PROVIDER_ONLY))
        whenever(channelEpgMappingDao.getForChannels(PROVIDER_ID, listOf(1L))).thenReturn(listOf(manual(channelId = 1)))
        whenever(channelDao.getGuideLookupsByIds(listOf(1L))).thenReturn(
            listOf(ChannelGuideLookupEntity(id = 1, streamId = 0, epgChannelId = "own.id"))
        )
        whenever(programDao.getForChannelsSync(PROVIDER_ID, listOf("own.id"), 0L, 10_000L)).thenReturn(
            listOf(ProgramBrowseEntity(providerId = PROVIDER_ID, channelId = "own.id", title = "Own", startTime = 1L, endTime = 2L))
        )

        val result = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L), 0L, 10_000L)

        assertThat(result.getValue("own.id").map { it.title }).containsExactly("Own")
    }

    @Test
    fun `a pin to an unassigned source is set aside and another source is matched`() = runTest {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "A", "a.id")))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(listOf(assignment(SOURCE_2, 0)))
        whenever(epgChannelDao.getBySources(listOf(SOURCE_2))).thenReturn(
            listOf(EpgChannelEntity(id = 1, epgSourceId = SOURCE_2, xmltvChannelId = "a.id", displayName = "A"))
        )
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(listOf(manual(channelId = 1)))

        engine.resolveForProvider(PROVIDER_ID)

        val row = replaced().single()
        assertThat(row.isManualOverride).isFalse()
        assertThat(row.epgSourceId).isEqualTo(SOURCE_2)
        assertThat(row.storedPin()?.epgSourceId).isEqualTo(SOURCE_1)
        assertThat(row.storedPin()?.xmltvChannelId).isEqualTo("manual.1")
    }

    @Test
    fun `a set aside pin returns when its source is assigned again`() = runTest {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "A")))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(listOf(assignment(SOURCE_1, 0)))
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID))
            .thenReturn(listOf(externalMapping(1, "other").copy(epgSourceId = SOURCE_2).withDormantPin(manual(channelId = 1))))

        val summary = engine.resolveForProvider(PROVIDER_ID)

        val row = replaced().single()
        assertThat(summary.manualMatches).isEqualTo(1)
        assertThat(row.isManualOverride).isTrue()
        assertThat(row.epgSourceId).isEqualTo(SOURCE_1)
        assertThat(row.xmltvChannelId).isEqualTo("manual.1")
    }

    @Test
    fun `a later source with programmes beats one that only declares the channel`() = runTest {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "A", "a.id")))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(assignment(SOURCE_1, 0), assignment(SOURCE_2, 1))
        )
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1, SOURCE_2))).thenReturn(
            listOf(
                EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "a.id", displayName = "A"),
                EpgChannelEntity(id = 2, epgSourceId = SOURCE_2, xmltvChannelId = "a.id", displayName = "A")
            )
        )
        whenever(epgProgrammeDao.getChannelIdsForSource(SOURCE_2)).thenReturn(listOf("a.id"))

        engine.resolveForProvider(PROVIDER_ID)

        assertThat(replaced().single().epgSourceId).isEqualTo(SOURCE_2)
    }

    @Test
    fun `an empty external match reads the provider guide unless the policy is external only`() = runTest {
        whenever(channelEpgMappingDao.getForChannels(PROVIDER_ID, listOf(1L))).thenReturn(listOf(externalMapping(1, "x")))
        whenever(channelDao.getGuideLookupsByIds(listOf(1L))).thenReturn(
            listOf(ChannelGuideLookupEntity(id = 1, streamId = 0, epgChannelId = "own.id"))
        )
        whenever(epgProgrammeDao.getForChannels(SOURCE_1, listOf("x"), 0L, 10_000L)).thenReturn(emptyList())
        whenever(programDao.getForChannelsSync(PROVIDER_ID, listOf("own.id"), 0L, 10_000L)).thenReturn(
            listOf(ProgramBrowseEntity(providerId = PROVIDER_ID, channelId = "own.id", title = "Own", startTime = 1L, endTime = 2L))
        )

        val automatic = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L), 0L, 10_000L)
        whenever(providerSnapshotDao.getConfig(PROVIDER_ID)).thenReturn(config(GuideSourcePolicy.EXTERNAL_ONLY))
        val externalOnly = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L), 0L, 10_000L)

        assertThat(automatic.getValue("own.id").map { it.title }).containsExactly("Own")
        assertThat(externalOnly).isEmpty()
    }

    // ── tie breaks ─────────────────────────────────────────────────

    @Test
    fun `name match uses the first enabled source that has the name`() = runTest {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "BBC One")))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(assignment(SOURCE_1, 0), assignment(SOURCE_2, 1))
        )
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1, SOURCE_2))).thenReturn(
            listOf(
                EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "other.uk", displayName = "Channel Four"),
                EpgChannelEntity(id = 2, epgSourceId = SOURCE_2, xmltvChannelId = "bbc1.second", displayName = "BBC One")
            )
        )

        engine.resolveForProvider(PROVIDER_ID)

        val mapping = replaced().single()
        assertThat(mapping.epgSourceId).isEqualTo(SOURCE_2)
        assertThat(mapping.xmltvChannelId).isEqualTo("bbc1.second")
        assertThat(mapping.matchType).isEqualTo(EpgMatchType.NORMALIZED_NAME.name)
        assertThat(mapping.confidence).isEqualTo(0.7f)
    }

    @Test
    fun `duplicate display names in one source resolve to the first channel`() = runTest {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "BBC One")))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(listOf(assignment(SOURCE_1, 0)))
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(
            listOf(
                EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "first.uk", displayName = "BBC One"),
                EpgChannelEntity(id = 2, epgSourceId = SOURCE_1, xmltvChannelId = "second.uk", displayName = "BBC  ONE")
            )
        )

        engine.resolveForProvider(PROVIDER_ID)

        assertThat(replaced().single().xmltvChannelId).isEqualTo("first.uk")
    }

    @Test
    fun `exact id in a later source still beats a name match in an earlier source`() = runTest {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "BBC One", "bbc1.uk")))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(assignment(SOURCE_1, 0), assignment(SOURCE_2, 1))
        )
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1, SOURCE_2))).thenReturn(
            listOf(
                EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "name.only", displayName = "BBC One"),
                EpgChannelEntity(id = 2, epgSourceId = SOURCE_2, xmltvChannelId = "BBC1.UK", displayName = "Other")
            )
        )

        engine.resolveForProvider(PROVIDER_ID)

        val mapping = replaced().single()
        assertThat(mapping.matchType).isEqualTo(EpgMatchType.EXACT_ID.name)
        assertThat(mapping.epgSourceId).isEqualTo(SOURCE_2)
        assertThat(mapping.xmltvChannelId).isEqualTo("BBC1.UK")
    }

    @Test
    fun `non latin ids are matched case-insensitively and keep the stored spelling`() = runTest {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "x", "россия1.ru")))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(listOf(assignment(SOURCE_1, 0)))
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(
            listOf(EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "Россия1.RU", displayName = "Rossiya"))
        )

        engine.resolveForProvider(PROVIDER_ID)

        val mapping = replaced().single()
        assertThat(mapping.matchType).isEqualTo(EpgMatchType.EXACT_ID.name)
        assertThat(mapping.xmltvChannelId).isEqualTo("Россия1.RU")
    }

    @Test
    fun `names made only of quality tags never match each other`() = runTest {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "HD"), channel(2, "4K 1")))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(listOf(assignment(SOURCE_1, 0)))
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(
            listOf(
                EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "hd", displayName = "HD"),
                EpgChannelEntity(id = 2, epgSourceId = SOURCE_1, xmltvChannelId = "4k1", displayName = "4K 1")
            )
        )

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.normalizedNameMatches).isEqualTo(0)
        assertThat(summary.unresolvedChannels).isEqualTo(2)
    }

    // ── policies ───────────────────────────────────────────────────

    @Test
    fun `external only policy ignores provider native guide data`() = runTest {
        whenever(providerSnapshotDao.getConfig(PROVIDER_ID)).thenReturn(config(GuideSourcePolicy.EXTERNAL_ONLY))
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "Native", "native.id")))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(emptyList())
        whenever(programDao.getChannelIdsWithPrograms(any(), any())).thenReturn(listOf("native.id"))

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.providerNativeMatches).isEqualTo(0)
        assertThat(replaced().single().sourceType).isEqualTo(EpgSourceType.NONE.name)
    }

    @Test
    fun `provider only policy never loads external sources and uses native data`() = runTest {
        whenever(providerSnapshotDao.getConfig(PROVIDER_ID)).thenReturn(config(GuideSourcePolicy.PROVIDER_ONLY))
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "Native", "native.id")))
        whenever(programDao.getChannelIdsWithPrograms(any(), any())).thenReturn(listOf("native.id"))

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.providerNativeMatches).isEqualTo(1)
        assertThat(replaced().single().sourceType).isEqualTo(EpgSourceType.PROVIDER.name)
        verify(providerEpgSourceDao, never()).getEnabledForProviderSync(any())
        verify(epgChannelDao, never()).getBySources(any())
    }

    @Test
    fun `disabled policy leaves every channel unresolved`() = runTest {
        whenever(providerSnapshotDao.getConfig(PROVIDER_ID)).thenReturn(config(GuideSourcePolicy.DISABLED))
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "Native", "native.id")))
        whenever(programDao.getChannelIdsWithPrograms(any(), any())).thenReturn(listOf("native.id"))

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.unresolvedChannels).isEqualTo(1)
        assertThat(replaced().single().sourceType).isEqualTo(EpgSourceType.NONE.name)
        verify(providerEpgSourceDao, never()).getEnabledForProviderSync(any())
    }

    @Test
    fun `whitespace only epg ids are not looked up as provider native ids`() = runTest {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel(1, "Zzz Blank", "   ")))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(emptyList())

        engine.resolveForProvider(PROVIDER_ID)

        verify(programDao, never()).getChannelIdsWithPrograms(any(), any())
        assertThat(replaced().single().sourceType).isEqualTo(EpgSourceType.NONE.name)
    }

    // ── getResolvedProgrammes ──────────────────────────────────────

    @Test
    fun `resolved programmes of no channels do not touch the database`() = runTest {
        assertThat(engine.getResolvedProgrammes(PROVIDER_ID, emptyList(), 0L, 1L)).isEmpty()

        verifyNoInteractions(channelEpgMappingDao)
        verifyNoInteractions(channelDao)
    }

    @Test
    fun `mapping lookups for more than five hundred channels are chunked`() = runTest {
        val ids = (1L..600L).toList()
        whenever(channelEpgMappingDao.getForChannels(eq(PROVIDER_ID), any())).thenReturn(emptyList())

        val result = engine.getResolvedProgrammes(PROVIDER_ID, ids, 0L, 1L)

        assertThat(result).isEmpty()
        val captor = argumentCaptor<List<Long>>()
        verify(channelEpgMappingDao, times(2)).getForChannels(eq(PROVIDER_ID), captor.capture())
        assertThat(captor.allValues.map { it.size }).containsExactly(500, 100).inOrder()
        verify(channelDao, never()).getGuideLookupsByIds(any())
    }

    @Test
    fun `external programmes are sorted by start time and shared by channels mapped to one xmltv id`() = runTest {
        whenever(channelEpgMappingDao.getForChannels(PROVIDER_ID, listOf(1L, 2L))).thenReturn(
            listOf(externalMapping(1, "shared"), externalMapping(2, "shared"))
        )
        whenever(channelDao.getGuideLookupsByIds(listOf(1L, 2L))).thenReturn(
            listOf(
                ChannelGuideLookupEntity(id = 1, streamId = 0, epgChannelId = "one"),
                ChannelGuideLookupEntity(id = 2, streamId = 0, epgChannelId = "two")
            )
        )
        whenever(epgProgrammeDao.getForChannels(SOURCE_1, listOf("shared"), 0L, 10_000L)).thenReturn(
            listOf(
                EpgProgrammeEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "shared", startTime = 2_000L, endTime = 3_000L, title = "Later"),
                EpgProgrammeEntity(id = 2, epgSourceId = SOURCE_1, xmltvChannelId = "shared", startTime = 1_000L, endTime = 2_000L, title = "Earlier")
            )
        )

        val result = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L, 2L), 0L, 10_000L)

        assertThat(result.keys).containsExactly("one", "two")
        assertThat(result.getValue("one").map { it.title }).containsExactly("Earlier", "Later").inOrder()
        assertThat(result.getValue("two").map { it.title }).containsExactly("Earlier", "Later").inOrder()
    }

    @Test
    fun `channels without a stream id or epg id are left out of resolved programmes`() = runTest {
        whenever(channelEpgMappingDao.getForChannels(PROVIDER_ID, listOf(1L))).thenReturn(listOf(externalMapping(1, "x")))
        whenever(channelDao.getGuideLookupsByIds(listOf(1L))).thenReturn(
            listOf(ChannelGuideLookupEntity(id = 1, streamId = 0, epgChannelId = "  "))
        )
        whenever(epgProgrammeDao.getForChannels(SOURCE_1, listOf("x"), 0L, 10_000L)).thenReturn(
            listOf(EpgProgrammeEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "x", startTime = 1L, endTime = 2L, title = "T"))
        )

        assertThat(engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L), 0L, 10_000L)).isEmpty()
    }

    // ── helpers ────────────────────────────────────────────────────

    private suspend fun replaced(): List<ChannelEpgMappingEntity> {
        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        return captor.firstValue
    }

    private fun channel(id: Long, name: String, epgChannelId: String? = null) = ChannelEntity(
        id = id,
        name = name,
        epgChannelId = epgChannelId,
        providerId = PROVIDER_ID
    )

    private fun assignment(sourceId: Long, priority: Int) =
        ProviderEpgSourceEntity(id = sourceId, providerId = PROVIDER_ID, epgSourceId = sourceId, priority = priority)

    private fun none(channelId: Long, failedAttempts: Int, matchedAt: Long) = ChannelEpgMappingEntity(
        providerChannelId = channelId,
        providerId = PROVIDER_ID,
        sourceType = EpgSourceType.NONE.name,
        failedAttempts = failedAttempts,
        matchedAt = matchedAt
    )

    private fun manual(channelId: Long, matchedAt: Long = 500L, failedAttempts: Int = 0) = ChannelEpgMappingEntity(
        id = 90 + channelId,
        providerChannelId = channelId,
        providerId = PROVIDER_ID,
        sourceType = EpgSourceType.EXTERNAL.name,
        epgSourceId = SOURCE_1,
        xmltvChannelId = "manual.$channelId",
        matchType = EpgMatchType.MANUAL.name,
        confidence = 1.0f,
        matchedAt = matchedAt,
        failedAttempts = failedAttempts,
        isManualOverride = true,
        updatedAt = 1_000L
    )

    private fun externalMapping(channelId: Long, xmltvId: String) = ChannelEpgMappingEntity(
        providerChannelId = channelId,
        providerId = PROVIDER_ID,
        sourceType = EpgSourceType.EXTERNAL.name,
        epgSourceId = SOURCE_1,
        xmltvChannelId = xmltvId,
        matchType = EpgMatchType.EXACT_ID.name,
        confidence = 1.0f
    )

    private fun config(policy: GuideSourcePolicy = GuideSourcePolicy.AUTO) = ProviderConfigEntity(
        providerId = PROVIDER_ID,
        type = ProviderType.XTREAM_CODES,
        schemaVersion = 1,
        configurationGeneration = 1L,
        identityKey = "identity",
        encryptedConfigJson = "{}",
        guideSourcePolicy = policy,
        updatedAt = 1L
    )
}
