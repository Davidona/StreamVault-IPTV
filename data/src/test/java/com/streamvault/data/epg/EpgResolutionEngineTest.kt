package com.streamvault.data.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.ChannelEpgMappingDao
import com.streamvault.data.local.dao.EpgChannelDao
import com.streamvault.data.local.dao.EpgProgrammeDao
import com.streamvault.data.local.dao.ProgramDao
import com.streamvault.data.local.dao.ProviderSnapshotDao
import com.streamvault.data.local.dao.ProviderEpgSourceDao
import com.streamvault.data.local.entity.ChannelEntity
import com.streamvault.data.local.entity.ChannelEpgMappingEntity
import com.streamvault.data.local.entity.ChannelEpgShiftEntity
import com.streamvault.data.local.entity.ChannelGuideLookupEntity
import com.streamvault.data.local.entity.EpgChannelEntity
import com.streamvault.data.local.entity.EpgProgrammeEntity
import com.streamvault.data.local.entity.EpgProgrammeSearchRow
import com.streamvault.data.local.entity.ProgramBrowseEntity
import com.streamvault.data.local.entity.ProviderConfigEntity
import com.streamvault.data.local.entity.ProviderEpgSourceEntity
import com.streamvault.data.util.guideTextPatterns
import com.streamvault.domain.model.EpgMatchType
import com.streamvault.domain.model.EpgSourceType
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.ProviderSnapshot
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.ProviderSnapshotRepository
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class EpgResolutionEngineTest {

    private val channelDao: ChannelDao = mock()
    private val channelEpgMappingDao: ChannelEpgMappingDao = mock()
    private val providerEpgSourceDao: ProviderEpgSourceDao = mock()
    private val epgChannelDao: EpgChannelDao = mock()
    private val epgProgrammeDao: EpgProgrammeDao = mock()
    private val programDao: ProgramDao = mock()
    private val providerSnapshotDao: ProviderSnapshotDao = mock()
    private val providerSnapshotRepository: ProviderSnapshotRepository = mock()

    private lateinit var engine: EpgResolutionEngine

    companion object {
        private const val PROVIDER_ID = 1L
        private const val SOURCE_1 = 10L
        private const val SOURCE_2 = 20L
    }

    @Before
    fun setup() {
        runTest {
            whenever(programDao.getChannelIdsWithPrograms(any(), any())).thenReturn(emptyList())
            whenever(programDao.getForChannelsSync(any(), any(), any(), any())).thenReturn(emptyList())
            whenever(providerSnapshotDao.getConfig(any())).thenReturn(makeProviderConfig())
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

    // ── resolveForProvider ─────────────────────────────────────────

    @Test
    fun `resolveForProvider_exactIdMatch_resolvesAsExternalExactId`() = runTest {
        val channel = makeChannel(id = 1, name = "BBC One", epgChannelId = "bbc1.uk")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0))
        )
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(
            listOf(EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "bbc1.uk", displayName = "BBC One", normalizedName = "bbcone"))
        )
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.exactIdMatches).isEqualTo(1)
        assertThat(summary.totalChannels).isEqualTo(1)

        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val mapping = captor.firstValue.single()
        assertThat(mapping.sourceType).isEqualTo(EpgSourceType.EXTERNAL.name)
        assertThat(mapping.matchType).isEqualTo(EpgMatchType.EXACT_ID.name)
        assertThat(mapping.xmltvChannelId).isEqualTo("bbc1.uk")
        assertThat(mapping.confidence).isEqualTo(1.0f)
    }

    @Test
    fun `resolveForProvider_accentedExactId_remainsAnExactMatch`() = runTest {
        val channel = makeChannel(id = 1, name = "Chaîne Été", epgChannelId = "chaîne-é")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0))
        )
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(
            listOf(
                EpgChannelEntity(
                    id = 1,
                    epgSourceId = SOURCE_1,
                    xmltvChannelId = "chaîne-é",
                    displayName = "Chaîne Été",
                    normalizedName = EpgNameNormalizer.normalize("Chaîne Été")
                )
            )
        )
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.exactIdMatches).isEqualTo(1)
        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        assertThat(captor.firstValue.single().xmltvChannelId).isEqualTo("chaîne-é")
        assertThat(captor.firstValue.single().matchType).isEqualTo(EpgMatchType.EXACT_ID.name)
    }

    @Test
    fun `resolveForProvider_normalizedNameFallback_resolvesAsNormalizedName`() = runTest {
        // Channel has no matching epgChannelId but name matches after normalization
        val channel = makeChannel(id = 1, name = "CNN International", epgChannelId = null)
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0))
        )
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(
            listOf(EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "cnn.intl", displayName = "CNN International", normalizedName = EpgNameNormalizer.normalize("CNN International")))
        )
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.normalizedNameMatches).isEqualTo(1)

        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val mapping = captor.firstValue.single()
        assertThat(mapping.matchType).isEqualTo(EpgMatchType.NORMALIZED_NAME.name)
        assertThat(mapping.xmltvChannelId).isEqualTo("cnn.intl")
        assertThat(mapping.confidence).isEqualTo(0.7f)
    }

    @Test
    fun `resolveForProvider_providerNativeFallback_resolvesAsProvider`() = runTest {
        // Channel has epgChannelId but no external source matches — falls back to provider native
        val channel = makeChannel(id = 1, name = "Local Channel", epgChannelId = "local.ch1")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(emptyList())
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())
        whenever(programDao.getChannelIdsWithPrograms(PROVIDER_ID, listOf("local.ch1"))).thenReturn(listOf("local.ch1"))

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.providerNativeMatches).isEqualTo(1)

        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val mapping = captor.firstValue.single()
        assertThat(mapping.sourceType).isEqualTo(EpgSourceType.PROVIDER.name)
        assertThat(mapping.matchType).isEqualTo(EpgMatchType.PROVIDER_NATIVE.name)
    }

    @Test
    fun `resolveForProvider_unresolvedChannel_noEpg`() = runTest {
        val channel = makeChannel(id = 1, name = "Mystery Channel", epgChannelId = null)
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(emptyList())
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.unresolvedChannels).isEqualTo(1)

        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val mapping = captor.firstValue.single()
        assertThat(mapping.sourceType).isEqualTo(EpgSourceType.NONE.name)
        assertThat(mapping.matchType).isNull()
        assertThat(mapping.failedAttempts).isEqualTo(1)
    }

    @Test
    fun `resolveForProvider_providerNativeCountsAsLowConfidenceRematchCandidate`() = runTest {
        val channel = makeChannel(id = 1, name = "Local Channel", epgChannelId = "local.ch1")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(emptyList())
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())
        whenever(programDao.getChannelIdsWithPrograms(PROVIDER_ID, listOf("local.ch1"))).thenReturn(listOf("local.ch1"))

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.providerNativeMatches).isEqualTo(1)
        assertThat(summary.lowConfidenceChannels).isEqualTo(1)
        assertThat(summary.rematchCandidateChannels).isEqualTo(1)
    }

    @Test
    fun `resolveForProvider_higherPrioritySourceWins`() = runTest {
        // Both sources match the same channel by exact ID — source with lower priority index wins
        val channel = makeChannel(id = 1, name = "BBC One", epgChannelId = "bbc1")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel))
        // assignment order = priority order (source_1 first)
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(listOf(
            ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0),
            ProviderEpgSourceEntity(id = 2, providerId = PROVIDER_ID, epgSourceId = SOURCE_2, priority = 1)
        ))
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1, SOURCE_2))).thenReturn(listOf(
            EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "bbc1", displayName = "BBC One", normalizedName = "bbcone"),
            EpgChannelEntity(id = 2, epgSourceId = SOURCE_2, xmltvChannelId = "bbc1", displayName = "BBC 1", normalizedName = "bbc1")
        ))
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.exactIdMatches).isEqualTo(1)

        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val mapping = captor.firstValue.single()
        // SOURCE_1 should win because it appears first in the priority-ordered list
        assertThat(mapping.epgSourceId).isEqualTo(SOURCE_1)
    }

    @Test
    fun `resolveForProvider_manualOverridePreserved`() = runTest {
        val channel = makeChannel(id = 1, name = "BBC One", epgChannelId = "bbc1")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(
                ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0),
                ProviderEpgSourceEntity(id = 2, providerId = PROVIDER_ID, epgSourceId = SOURCE_2, priority = 1)
            )
        )
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1, SOURCE_2))).thenReturn(
            listOf(EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "bbc1", displayName = "BBC One", normalizedName = "bbcone"))
        )
        // Existing manual override
        val manualMapping = ChannelEpgMappingEntity(
            id = 99, providerChannelId = 1, providerId = PROVIDER_ID,
            sourceType = EpgSourceType.EXTERNAL.name, epgSourceId = SOURCE_2,
            xmltvChannelId = "bbc1.manual", matchType = EpgMatchType.MANUAL.name,
            confidence = 1.0f, isManualOverride = true, updatedAt = 1000L
        )
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(listOf(manualMapping))

        engine.resolveForProvider(PROVIDER_ID)

        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val mapping = captor.firstValue.single()
        // Manual override should be preserved with updated timestamp
        assertThat(mapping.isManualOverride).isTrue()
        assertThat(mapping.xmltvChannelId).isEqualTo("bbc1.manual")
        assertThat(mapping.epgSourceId).isEqualTo(SOURCE_2)
    }

    @Test
    fun `resolveForProvider_emptyChannelList_clearsAndReturnsEmpty`() = runTest {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(emptyList())

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.totalChannels).isEqualTo(0)
        verify(channelEpgMappingDao).deleteByProvider(PROVIDER_ID)
    }

    @Test
    fun `resolveForProvider_exactIdBeatsNormalizedName`() = runTest {
        // Channel has both exact ID and name match — exact ID should win
        val channel = makeChannel(id = 1, name = "BBC One HD", epgChannelId = "bbc.one.hd")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0))
        )
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(listOf(
            // Has exact ID match
            EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "bbc.one.hd", displayName = "BBC 1 HD", normalizedName = "bbc1hd"),
            // Also has a name match (normalizes to same thing)
            EpgChannelEntity(id = 2, epgSourceId = SOURCE_1, xmltvChannelId = "bbc.one.sd", displayName = "BBC One HD", normalizedName = EpgNameNormalizer.normalize("BBC One HD"))
        ))
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.exactIdMatches).isEqualTo(1)
        assertThat(summary.normalizedNameMatches).isEqualTo(0)

        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val mapping = captor.firstValue.single()
        assertThat(mapping.matchType).isEqualTo(EpgMatchType.EXACT_ID.name)
        assertThat(mapping.xmltvChannelId).isEqualTo("bbc.one.hd")
    }

    @Test
    fun `resolveForProvider_duplicateSourceDoesNotCreateDuplicateMappings`() = runTest {
        // Two channels that map to the same source — each gets its own mapping
        val ch1 = makeChannel(id = 1, name = "Channel A", epgChannelId = "ch-a")
        val ch2 = makeChannel(id = 2, name = "Channel B", epgChannelId = "ch-b")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(ch1, ch2))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0))
        )
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(listOf(
            EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "ch-a", displayName = "Channel A", normalizedName = "channela"),
            EpgChannelEntity(id = 2, epgSourceId = SOURCE_1, xmltvChannelId = "ch-b", displayName = "Channel B", normalizedName = "channelb")
        ))
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.exactIdMatches).isEqualTo(2)
        assertThat(summary.totalChannels).isEqualTo(2)

        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val mappings = captor.firstValue
        assertThat(mappings).hasSize(2)
        // Each channel gets exactly one mapping — no duplicates
        assertThat(mappings.map { it.providerChannelId }.toSet()).containsExactly(1L, 2L)
    }

    @Test
    fun `resolveForProvider_providerNativeFallback_requiresCoverageForEachChannel`() = runTest {
        val coveredChannel = makeChannel(id = 1, name = "Local One", epgChannelId = "local.one")
        val uncoveredChannel = makeChannel(id = 2, name = "Local Two", epgChannelId = "local.two")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(coveredChannel, uncoveredChannel))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(emptyList())
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())
        whenever(programDao.getChannelIdsWithPrograms(PROVIDER_ID, listOf("local.one", "local.two"))).thenReturn(listOf("local.one"))

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.providerNativeMatches).isEqualTo(1)
        assertThat(summary.unresolvedChannels).isEqualTo(1)

        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val mappings = captor.firstValue.associateBy { it.providerChannelId }
        assertThat(mappings.getValue(1L).sourceType).isEqualTo(EpgSourceType.PROVIDER.name)
        assertThat(mappings.getValue(2L).sourceType).isEqualTo(EpgSourceType.NONE.name)
    }

    @Test
    fun `resolveForProvider_providerOnly_replaces_stale_external_mapping_with_provider_mapping`() = runTest {
        whenever(providerSnapshotDao.getConfig(PROVIDER_ID)).thenReturn(
            makeProviderConfig(GuideSourcePolicy.PROVIDER_ONLY)
        )
        val channel = makeChannel(id = 1, name = "Local One", epgChannelId = "local.one")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(emptyList())
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(
            listOf(
                ChannelEpgMappingEntity(
                    id = 1,
                    providerChannelId = 1,
                    providerId = PROVIDER_ID,
                    sourceType = EpgSourceType.EXTERNAL.name,
                    epgSourceId = SOURCE_1,
                    xmltvChannelId = "external.one",
                    matchType = EpgMatchType.EXACT_ID.name,
                    confidence = 1.0f,
                    isManualOverride = false,
                    updatedAt = 1000L
                )
            )
        )
        whenever(programDao.getChannelIdsWithPrograms(PROVIDER_ID, listOf("local.one"))).thenReturn(listOf("local.one"))

        engine.resolveForProvider(PROVIDER_ID)

        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val mapping = captor.firstValue.single()
        assertThat(mapping.sourceType).isEqualTo(EpgSourceType.PROVIDER.name)
        assertThat(mapping.xmltvChannelId).isEqualTo("local.one")
    }

    // ── getResolvedProgrammes ──────────────────────────────────────

    @Test
    fun `getResolvedProgrammes_externalSource_returnsProgrammes`() = runTest {
        val now = System.currentTimeMillis()
        val startTime = now - 3600_000
        val endTime = now + 3600_000

        whenever(channelEpgMappingDao.getForChannels(PROVIDER_ID, listOf(1L))).thenReturn(listOf(
            ChannelEpgMappingEntity(
                id = 1, providerChannelId = 1, providerId = PROVIDER_ID,
                sourceType = EpgSourceType.EXTERNAL.name, epgSourceId = SOURCE_1,
                xmltvChannelId = "bbc1", matchType = EpgMatchType.EXACT_ID.name,
                confidence = 1.0f, updatedAt = now
            )
        ))
        whenever(channelDao.getGuideLookupsByIds(listOf(1L))).thenReturn(listOf(
            makeGuideLookup(id = 1, epgChannelId = "bbc1")
        ))
        whenever(epgProgrammeDao.getForChannels(SOURCE_1, listOf("bbc1"), startTime, endTime)).thenReturn(listOf(
            EpgProgrammeEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "bbc1", startTime = startTime, endTime = endTime, title = "News")
        ))

        val result = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L), startTime, endTime)

        assertThat(result).containsKey("bbc1")
        assertThat(result["bbc1"]).hasSize(1)
        assertThat(result["bbc1"]!![0].title).isEqualTo("News")
    }

    @Test
    fun `getResolvedProgrammes_usesStreamIdWhenEpgIdsCollide`() = runTest {
        val now = System.currentTimeMillis()
        val startTime = now - 3600_000
        val endTime = now + 3600_000
        whenever(channelEpgMappingDao.getForChannels(PROVIDER_ID, listOf(1L, 2L))).thenReturn(
            listOf(
                ChannelEpgMappingEntity(
                    id = 1,
                    providerChannelId = 1,
                    providerId = PROVIDER_ID,
                    sourceType = EpgSourceType.EXTERNAL.name,
                    epgSourceId = SOURCE_1,
                    xmltvChannelId = "external.one",
                    matchType = EpgMatchType.MANUAL.name,
                    confidence = 1.0f,
                    updatedAt = now
                ),
                ChannelEpgMappingEntity(
                    id = 2,
                    providerChannelId = 2,
                    providerId = PROVIDER_ID,
                    sourceType = EpgSourceType.EXTERNAL.name,
                    epgSourceId = SOURCE_1,
                    xmltvChannelId = "external.two",
                    matchType = EpgMatchType.MANUAL.name,
                    confidence = 1.0f,
                    updatedAt = now
                )
            )
        )
        whenever(channelDao.getGuideLookupsByIds(listOf(1L, 2L))).thenReturn(
            listOf(
                makeGuideLookup(id = 1L, epgChannelId = "shared.epg", streamId = 101L),
                makeGuideLookup(id = 2L, epgChannelId = "shared.epg", streamId = 202L)
            )
        )
        whenever(epgProgrammeDao.getForChannels(SOURCE_1, listOf("external.one", "external.two"), startTime, endTime)).thenReturn(
            listOf(
                EpgProgrammeEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "external.one", startTime = startTime, endTime = endTime, title = "One News"),
                EpgProgrammeEntity(id = 2, epgSourceId = SOURCE_1, xmltvChannelId = "external.two", startTime = startTime, endTime = endTime, title = "Two News")
            )
        )

        val result = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L, 2L), startTime, endTime)

        assertThat(result.keys).containsExactly("101", "202")
        assertThat(result["101"]!!.single().title).isEqualTo("One News")
        assertThat(result["202"]!!.single().title).isEqualTo("Two News")
    }

    @Test
    fun `getResolvedProgrammes_providerNative_returnsProgrammes`() = runTest {
        val now = System.currentTimeMillis()
        val startTime = now - 3600_000
        val endTime = now + 3600_000

        whenever(channelEpgMappingDao.getForChannels(PROVIDER_ID, listOf(1L))).thenReturn(listOf(
            ChannelEpgMappingEntity(
                id = 1, providerChannelId = 1, providerId = PROVIDER_ID,
                sourceType = EpgSourceType.PROVIDER.name, epgSourceId = null,
                xmltvChannelId = "local.ch1", matchType = EpgMatchType.PROVIDER_NATIVE.name,
                confidence = 0.5f, updatedAt = now
            )
        ))
        whenever(channelDao.getGuideLookupsByIds(listOf(1L))).thenReturn(listOf(
            makeGuideLookup(id = 1, epgChannelId = "local.ch1")
        ))
        whenever(programDao.getForChannelsSync(PROVIDER_ID, listOf("local.ch1"), startTime, endTime)).thenReturn(listOf(
            ProgramBrowseEntity(id = 1, providerId = PROVIDER_ID, channelId = "local.ch1", title = "Local News", startTime = startTime, endTime = endTime)
        ))

        val result = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L), startTime, endTime)

        assertThat(result).containsKey("local.ch1")
        assertThat(result["local.ch1"]!!.first().title).isEqualTo("Local News")
    }

    @Test
    fun `getResolvedProgrammes_channelsSharingAnXmltvIdGetTheirOwnShift`() = runTest {
        val hour = 3_600_000L
        val stored = EpgProgrammeEntity(
            id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "euro",
            startTime = 10 * hour, endTime = 11 * hour, title = "Match"
        )
        stubSharedXmltvChannels(stored)

        val result = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L, 2L), 10 * hour, 12 * hour)

        assertThat(result["101"]!!.map { it.startTime to it.endTime }).containsExactly(10 * hour to 11 * hour)
        assertThat(result["102"]!!.map { it.startTime to it.endTime }).containsExactly(11 * hour to 12 * hour)
        // One query per XMLTV id, widened by the offsets of the channels that share it.
        verify(epgProgrammeDao).getForChannels(SOURCE_1, listOf("euro"), 9 * hour, 12 * hour)
    }

    @Test
    fun `getResolvedProgrammes_programmeThatOnlyEntersTheWindowAfterShiftingIsReturned`() = runTest {
        val hour = 3_600_000L
        val stored = EpgProgrammeEntity(
            id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "euro",
            startTime = 10 * hour, endTime = 11 * hour, title = "Match"
        )
        stubSharedXmltvChannels(stored)

        // Window 11:30-12:00 does not overlap the stored 10:00-11:00 slot; only the +60 channel reaches it.
        val windowStart = 11 * hour + hour / 2
        val result = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L, 2L), windowStart, 12 * hour)

        assertThat(result).doesNotContainKey("101")
        assertThat(result["102"]!!.single().startTime).isEqualTo(11 * hour)
        verify(epgProgrammeDao).getForChannels(SOURCE_1, listOf("euro"), windowStart - hour, 12 * hour)
    }

    @Test
    fun `getResolvedProgrammes_providerNativeProgrammesAreShiftedPerChannel`() = runTest {
        val hour = 3_600_000L
        whenever(channelEpgMappingDao.getForChannels(PROVIDER_ID, listOf(1L))).thenReturn(listOf(
            ChannelEpgMappingEntity(
                id = 1, providerChannelId = 1, providerId = PROVIDER_ID,
                sourceType = EpgSourceType.PROVIDER.name, epgSourceId = null,
                xmltvChannelId = "euro", matchType = EpgMatchType.PROVIDER_NATIVE.name,
                confidence = 0.5f, updatedAt = 1L
            )
        ))
        whenever(channelDao.getGuideLookupsByIds(listOf(1L))).thenReturn(listOf(
            makeGuideLookup(id = 1, epgChannelId = "euro", epgShiftMinutes = -90)
        ))
        whenever(programDao.getForChannelsSync(PROVIDER_ID, listOf("euro"), 10 * hour + 90 * 60_000L, 12 * hour + 90 * 60_000L))
            .thenReturn(listOf(
                ProgramBrowseEntity(
                    id = 1, providerId = PROVIDER_ID, channelId = "euro", title = "Late",
                    startTime = 12 * hour, endTime = 13 * hour
                )
            ))

        val result = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L), 10 * hour, 12 * hour)

        assertThat(result["euro"]!!.single().startTime).isEqualTo(12 * hour - 90 * 60_000L)
    }

    @Test
    fun `searchResolvedProgrammes_shiftsHitsPerChannelAndRefiltersTheWindow`() = runTest {
        val hour = 3_600_000L
        whenever(channelDao.getNonZeroEpgShifts(PROVIDER_ID)).thenReturn(
            listOf(ChannelEpgShiftEntity(id = 2, epgShiftMinutes = 60))
        )
        val stored = EpgProgrammeEntity(
            id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "euro",
            startTime = 10 * hour, endTime = 11 * hour, title = "Match"
        )
        whenever(epgProgrammeDao.searchMappedProgrammes(eq(PROVIDER_ID), any(), anyOrNull(), eq(10 * hour), eq(12 * hour), any()))
            .thenReturn(listOf(
                EpgProgrammeSearchRow(providerChannelId = 1, programme = stored),
                EpgProgrammeSearchRow(providerChannelId = 2, programme = stored)
            ))

        // Window 11:00-12:00 widened to 10:00-12:00 for the SQL query; only the +60 channel's copy lands in it.
        val result = engine.searchResolvedProgrammes(PROVIDER_ID, "match", 11 * hour, 12 * hour, null, 10)

        assertThat(result.keys).containsExactly(2L)
        assertThat(result[2L]!!.single().startTime).isEqualTo(11 * hour)
        verify(epgProgrammeDao).searchMappedProgrammes(eq(PROVIDER_ID), any(), anyOrNull(), eq(10 * hour), eq(12 * hour), any())
    }

    @Test
    fun `searchResolvedProgrammes looks for the folded spelling too, in all channels and in some`() = runTest {
        val patterns = guideTextPatterns("مُحمد")
        whenever(epgProgrammeDao.searchMappedProgrammes(any(), any(), anyOrNull(), any(), any(), any())).thenReturn(emptyList())
        whenever(epgProgrammeDao.searchMappedProgrammesForChannels(any(), any(), any(), anyOrNull(), any(), any(), any()))
            .thenReturn(emptyList())

        engine.searchResolvedProgrammes(PROVIDER_ID, " مُحمد ", 0L, 10L, null, 10)
        engine.searchResolvedProgrammes(PROVIDER_ID, "مُحمد", 0L, 10L, listOf(1L), 10)

        verify(epgProgrammeDao).searchMappedProgrammes(PROVIDER_ID, patterns.pattern, patterns.foldedPattern, 0L, 10L, 10)
        verify(epgProgrammeDao).searchMappedProgrammesForChannels(
            PROVIDER_ID, listOf(1L), patterns.pattern, patterns.foldedPattern, 0L, 10L, 10
        )
    }

    @Test
    fun `getResolvedProgrammes_unmappedChannel_returnsEmpty`() = runTest {
        val now = System.currentTimeMillis()
        whenever(channelEpgMappingDao.getForChannels(PROVIDER_ID, listOf(1L))).thenReturn(listOf(
            ChannelEpgMappingEntity(
                id = 1, providerChannelId = 1, providerId = PROVIDER_ID,
                sourceType = EpgSourceType.NONE.name, updatedAt = now
            )
        ))
        whenever(channelDao.getGuideLookupsByIds(listOf(1L))).thenReturn(listOf(
            makeGuideLookup(id = 1, epgChannelId = null)
        ))

        val result = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L), now - 3600_000, now + 3600_000)

        assertThat(result).isEmpty()
    }

    @Test
    fun `getResolvedProgrammes_providerOnly_ignores_stale_external_mapping`() = runTest {
        val now = System.currentTimeMillis()
        whenever(providerSnapshotDao.getConfig(PROVIDER_ID)).thenReturn(
            makeProviderConfig(GuideSourcePolicy.PROVIDER_ONLY)
        )
        whenever(channelEpgMappingDao.getForChannels(PROVIDER_ID, listOf(1L))).thenReturn(
            listOf(
                ChannelEpgMappingEntity(
                    id = 1,
                    providerChannelId = 1,
                    providerId = PROVIDER_ID,
                    sourceType = EpgSourceType.EXTERNAL.name,
                    epgSourceId = SOURCE_1,
                    xmltvChannelId = "external.one",
                    matchType = EpgMatchType.EXACT_ID.name,
                    confidence = 1.0f,
                    updatedAt = now
                )
            )
        )

        val result = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L), now - 3600_000, now + 3600_000)

        assertThat(result).isEmpty()
    }

    @Test
    fun `getResolvedProgrammes_disabled_ignores_all_mappings`() = runTest {
        val now = System.currentTimeMillis()
        whenever(providerSnapshotDao.getConfig(PROVIDER_ID)).thenReturn(
            makeProviderConfig(GuideSourcePolicy.DISABLED)
        )

        val result = engine.getResolvedProgrammes(PROVIDER_ID, listOf(1L), now - 3600_000, now + 3600_000)

        assertThat(result).isEmpty()
    }

    @Test
    fun `resolveForProvider_overFiveHundredChannels_chunks_native_program_lookup`() = runTest {
        val channels = (1..600).map { i ->
            makeChannel(id = i.toLong(), name = "Channel $i", epgChannelId = "ch.$i")
        }
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(channels)
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(emptyList())
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())

        engine.resolveForProvider(PROVIDER_ID)

        val captor = argumentCaptor<List<String>>()
        verify(programDao, times(2)).getChannelIdsWithPrograms(eq(PROVIDER_ID), captor.capture())
        assertThat(captor.allValues.map { it.size }).isEqualTo(listOf(500, 100))
        assertThat(captor.allValues.flatten().distinct().size).isEqualTo(600)
    }

    @Test
    fun `resolveForProvider_nonLatinNames_matchTheirOwnXmltvChannel`() = runTest {
        val ntv = makeChannel(id = 1, name = "НТВ HD")
        val tnt = makeChannel(id = 2, name = "ТНТ HD")
        val genericOnly = makeChannel(id = 3, name = "HD")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(ntv, tnt, genericOnly))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0))
        )
        // Stored keys come from an older normalizer that erased Cyrillic ("hd" for both).
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(listOf(
            EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "stc.ru", displayName = "СТС HD", normalizedName = "hd"),
            EpgChannelEntity(id = 2, epgSourceId = SOURCE_1, xmltvChannelId = "ntv.ru", displayName = "НТВ HD", normalizedName = "hd"),
            EpgChannelEntity(id = 3, epgSourceId = SOURCE_1, xmltvChannelId = "tnt.ru", displayName = "ТНТ HD", normalizedName = "hd")
        ))
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.normalizedNameMatches).isEqualTo(2)
        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val byChannel = captor.firstValue.associateBy { it.providerChannelId }
        assertThat(byChannel.getValue(1L).xmltvChannelId).isEqualTo("ntv.ru")
        assertThat(byChannel.getValue(2L).xmltvChannelId).isEqualTo("tnt.ru")
        assertThat(byChannel.getValue(3L).sourceType).isEqualTo(EpgSourceType.NONE.name)
    }

    @Test
    fun `resolveForProvider_hiddenCategoryKeepsManualOverride`() = runTest {
        val visible = makeChannel(id = 1, name = "News", epgChannelId = "news")
        val hidden = makeChannel(id = 2, name = "Sky Sports 1", epgChannelId = "sky1").copy(categoryId = 50L)
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(visible, hidden))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(emptyList())
        val manual = ChannelEpgMappingEntity(
            id = 7, providerChannelId = 2, providerId = PROVIDER_ID,
            sourceType = EpgSourceType.EXTERNAL.name, epgSourceId = SOURCE_1,
            xmltvChannelId = "sky.sports.1", matchType = EpgMatchType.MANUAL.name,
            confidence = 1.0f, isManualOverride = true, updatedAt = 1000L
        )
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(listOf(manual))

        val summary = engine.resolveForProvider(PROVIDER_ID, hiddenLiveCategoryIds = setOf(50L))

        assertThat(summary.totalChannels).isEqualTo(1)
        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val byChannel = captor.firstValue.associateBy { it.providerChannelId }
        assertThat(byChannel.keys).containsExactly(1L, 2L)
        assertThat(byChannel.getValue(2L)).isEqualTo(manual)
    }

    @Test
    fun `resolveForProvider_allChannelsHiddenKeepsManualOverride`() = runTest {
        val hidden = makeChannel(id = 2, name = "Sky Sports 1", epgChannelId = "sky1").copy(categoryId = 50L)
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(hidden))
        val manual = ChannelEpgMappingEntity(
            id = 7, providerChannelId = 2, providerId = PROVIDER_ID,
            sourceType = EpgSourceType.EXTERNAL.name, epgSourceId = SOURCE_1,
            xmltvChannelId = "sky.sports.1", matchType = EpgMatchType.MANUAL.name,
            confidence = 1.0f, isManualOverride = true, updatedAt = 1000L
        )
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(listOf(manual))

        engine.resolveForProvider(PROVIDER_ID, hiddenLiveCategoryIds = setOf(50L))

        verify(channelEpgMappingDao).replaceForProvider(PROVIDER_ID, listOf(manual))
    }

    @Test
    fun `resolveForProvider_exactIdMatchIgnoresCaseAndKeepsStoredId`() = runTest {
        val channel = makeChannel(id = 1, name = "Totally Different", epgChannelId = " BBCOne.uk ")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(channel))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0))
        )
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(
            listOf(EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "bbcone.uk", displayName = "BBC One"))
        )
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())

        val summary = engine.resolveForProvider(PROVIDER_ID)

        assertThat(summary.exactIdMatches).isEqualTo(1)
        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        assertThat(captor.firstValue.single().xmltvChannelId).isEqualTo("bbcone.uk")
        assertThat(captor.firstValue.single().matchType).isEqualTo(EpgMatchType.EXACT_ID.name)
    }

    @Test
    fun `exactIdIndex_prefersExactCaseOverFoldedMatch`() {
        val index = EpgResolutionEngine.ExactIdIndex.build(listOf("abc.tv", "ABC.tv"))

        assertThat(index.lookup("ABC.tv")).isEqualTo("ABC.tv")
        assertThat(index.lookup("abc.tv")).isEqualTo("abc.tv")
        assertThat(index.lookup("Abc.TV")).isEqualTo("abc.tv")
        assertThat(index.lookup("  ")).isNull()
    }

    // ── Helpers ────────────────────────────────────────────────────

    @Test
    fun `resolveForProvider_matchesAnotherDisplayNameOnlyWhenNoFirstNameAndNoOtherChannelDoes`() = runTest {
        val other = makeChannel(id = 1, name = "BBC One")
        val first = makeChannel(id = 2, name = "ITV")
        val shared = makeChannel(id = 3, name = "Regional")
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(other, first, shared))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0))
        )
        fun guideChannel(id: Long, xmltvId: String, vararg names: String) = EpgChannelEntity(
            id = id, epgSourceId = SOURCE_1, xmltvChannelId = xmltvId, displayName = names.first(),
            normalizedName = EpgNameNormalizer.storedKeys(names.first(), names.toList())
        )
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(listOf(
            guideChannel(1, "bbc.london", "BBC One London", "BBC One"),
            guideChannel(2, "itv.alias", "ITV London", "ITV", "Regional"),
            guideChannel(3, "itv", "ITV"),
            guideChannel(4, "other.region", "Other", "Regional")
        ))
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())

        engine.resolveForProvider(PROVIDER_ID)

        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        val byChannel = captor.firstValue.associateBy { it.providerChannelId }
        assertThat(byChannel.getValue(1L).xmltvChannelId).isEqualTo("bbc.london")
        assertThat(byChannel.getValue(2L).xmltvChannelId).isEqualTo("itv")
        assertThat(byChannel.getValue(3L).sourceType).isEqualTo(EpgSourceType.NONE.name)
    }

    @Test
    fun `resolveForProvider_hiddenCategoryIsMatchedButNotCounted`() = runTest {
        val hidden = makeChannel(id = 2, name = "Sky Sports 1", epgChannelId = "sky1").copy(categoryId = 50L)
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(listOf(hidden))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0))
        )
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(
            listOf(EpgChannelEntity(id = 1, epgSourceId = SOURCE_1, xmltvChannelId = "sky1", displayName = "Sky"))
        )
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())

        val summary = engine.resolveForProvider(PROVIDER_ID, hiddenLiveCategoryIds = setOf(50L))

        assertThat(summary.totalChannels).isEqualTo(0)
        assertThat(summary.exactIdMatches).isEqualTo(0)
        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        assertThat(captor.firstValue.single().xmltvChannelId).isEqualTo("sky1")
    }

    @Test
    fun `resolveForProvider_pinFollowsAChannelThatWasDroppedAndListedAgain`() = runTest {
        val pin = ChannelEpgMappingEntity(
            id = 7, providerChannelId = 2, providerId = PROVIDER_ID,
            sourceType = EpgSourceType.EXTERNAL.name, epgSourceId = SOURCE_1,
            xmltvChannelId = "sky", matchType = EpgMatchType.MANUAL.name,
            confidence = 1.0f, source = "override:500", isManualOverride = true
        )
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(listOf(pin))
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0))
        )

        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(emptyList())

        // Gone: the pin is kept and remembers since when.
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(emptyList())
        engine.resolveForProvider(PROVIDER_ID)
        val kept = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), kept.capture())
        assertThat(kept.firstValue.single().source).startsWith("override:500:")

        // Back under a new row id.
        whenever(channelDao.getByProviderSync(PROVIDER_ID))
            .thenReturn(listOf(makeChannel(id = 9, name = "Sky", streamId = 500)))
        engine.resolveForProvider(PROVIDER_ID)
        verify(channelEpgMappingDao).movePin(pin, 9L)
        val written = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao, times(2)).replaceForProvider(any(), written.capture())
        val rebound = written.allValues.last().single()
        assertThat(rebound.providerChannelId).isEqualTo(9L)
        assertThat(rebound.xmltvChannelId).isEqualTo("sky")
        assertThat(rebound.source).isEqualTo("override:500")
    }

    @Test
    fun `a set aside pin follows a channel that was dropped and listed again`() = runTest {
        var rows = listOf(
            ChannelEpgMappingEntity(
                id = 7, providerChannelId = 2, providerId = PROVIDER_ID,
                sourceType = EpgSourceType.EXTERNAL.name, epgSourceId = SOURCE_1,
                xmltvChannelId = "sky:hd", matchType = EpgMatchType.MANUAL.name,
                confidence = 1.0f, source = "override", isManualOverride = true
            )
        )
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenAnswer { rows }
        whenever(channelEpgMappingDao.replaceForProvider(eq(PROVIDER_ID), any())).thenAnswer {
            rows = it.getArgument(1)
            Unit
        }
        // Its source is off, and the pin is older than the stream id stored with pins.
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(emptyList())
        whenever(channelDao.getByProviderSync(PROVIDER_ID))
            .thenReturn(listOf(makeChannel(id = 2, name = "Sky", streamId = 500)))
        engine.resolveForProvider(PROVIDER_ID)

        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(emptyList())
        engine.resolveForProvider(PROVIDER_ID)
        val missing = rows.single()
        assertThat(missing.storedPin()?.pinMissingSince()).isNotNull()

        whenever(channelDao.getByProviderSync(PROVIDER_ID))
            .thenReturn(listOf(makeChannel(id = 9, name = "Sky", streamId = 500)))
        engine.resolveForProvider(PROVIDER_ID)

        verify(channelEpgMappingDao).movePin(missing, 9L)
        val pin = rows.single().storedPin()
        assertThat(rows.single().providerChannelId).isEqualTo(9L)
        assertThat(pin?.xmltvChannelId).isEqualTo("sky:hd")
        assertThat(pin?.pinnedStreamId()).isEqualTo(500L)
        assertThat(pin?.pinMissingSince()).isNull()
    }

    @Test
    fun `an older pin of a hidden channel gets its stream id`() = runTest {
        val pin = ChannelEpgMappingEntity(
            id = 7, providerChannelId = 1, providerId = PROVIDER_ID,
            sourceType = EpgSourceType.EXTERNAL.name, epgSourceId = SOURCE_1,
            xmltvChannelId = "sky", matchType = EpgMatchType.MANUAL.name,
            confidence = 1.0f, source = "override", isManualOverride = true
        )
        whenever(channelDao.getByProviderSync(PROVIDER_ID))
            .thenReturn(listOf(makeChannel(id = 1, name = "Sky", streamId = 500).copy(categoryId = 3L)))
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(listOf(pin))

        engine.resolveForProvider(PROVIDER_ID, hiddenLiveCategoryIds = setOf(3L))

        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        assertThat(captor.firstValue.single().source).isEqualTo("override:500")
    }

    // ── playlist header guide beside an entered EPG URL ────────────

    @Test
    fun `header guide gives way where the entered EPG URL has programmes and fills the rest`() = runTest {
        stubHeaderGuide(coveredByEnteredUrl = listOf("one.uk"))

        val mappings = resolvedMappings()

        assertThat(mappings.getValue(1L).sourceType).isEqualTo(EpgSourceType.PROVIDER.name)
        assertThat(mappings.getValue(2L).sourceType).isEqualTo(EpgSourceType.EXTERNAL.name)
        assertThat(mappings.getValue(2L).epgSourceId).isEqualTo(SOURCE_1)
    }

    @Test
    fun `header guide covers every channel while the entered EPG URL has nothing to show`() = runTest {
        stubHeaderGuide(coveredByEnteredUrl = emptyList())
        // Old programmes of a URL that stopped working are still stored.
        whenever(programDao.getChannelIdsWithPrograms(PROVIDER_ID, listOf("one.uk", "two.uk")))
            .thenReturn(listOf("one.uk", "two.uk"))

        assertThat(resolvedMappings().values.map { it.epgSourceId }).containsExactly(SOURCE_1, SOURCE_1)
    }

    @Test
    fun `header guide is used again once the EPG URL is cleared`() = runTest {
        stubHeaderGuide(coveredByEnteredUrl = listOf("one.uk", "two.uk"), epgUrl = "")

        assertThat(resolvedMappings().values.map { it.epgSourceId }).containsExactly(SOURCE_1, SOURCE_1)
    }

    @Test
    fun `external only policy keeps the header guide beside an entered EPG URL`() = runTest {
        stubHeaderGuide(coveredByEnteredUrl = listOf("one.uk", "two.uk"))
        whenever(providerSnapshotDao.getConfig(PROVIDER_ID))
            .thenReturn(makeProviderConfig(GuideSourcePolicy.EXTERNAL_ONLY))

        assertThat(resolvedMappings().values.map { it.epgSourceId }).containsExactly(SOURCE_1, SOURCE_1)
    }

    @Test
    fun `a match picked by hand in the header guide beats the entered EPG URL`() = runTest {
        stubHeaderGuide(coveredByEnteredUrl = listOf("one.uk", "two.uk"))
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(
            listOf(
                ChannelEpgMappingEntity(
                    id = 5, providerChannelId = 1, providerId = PROVIDER_ID,
                    sourceType = EpgSourceType.EXTERNAL.name, epgSourceId = SOURCE_1, xmltvChannelId = "two.uk",
                    matchType = EpgMatchType.MANUAL.name, confidence = 1.0f, isManualOverride = true
                )
            )
        )

        val picked = resolvedMappings().getValue(1L)

        assertThat(picked.isManualOverride).isTrue()
        assertThat(picked.xmltvChannelId).isEqualTo("two.uk")
    }

    /** Channels 1 and 2 are both in the header guide [SOURCE_1] and have EPG ids of their own. */
    private suspend fun stubHeaderGuide(
        coveredByEnteredUrl: List<String>,
        epgUrl: String = "https://entered/epg.xml"
    ) {
        whenever(channelDao.getByProviderSync(PROVIDER_ID)).thenReturn(
            listOf(
                makeChannel(id = 1, name = "One", epgChannelId = "one.uk", streamId = 101),
                makeChannel(id = 2, name = "Two", epgChannelId = "two.uk", streamId = 102)
            )
        )
        whenever(providerEpgSourceDao.getEnabledForProviderSync(PROVIDER_ID)).thenReturn(
            listOf(ProviderEpgSourceEntity(id = 1, providerId = PROVIDER_ID, epgSourceId = SOURCE_1, priority = 0))
        )
        whenever(providerEpgSourceDao.getPlaylistSourceIdsExcept(PROVIDER_ID, epgUrl)).thenReturn(listOf(SOURCE_1))
        whenever(epgChannelDao.getBySources(listOf(SOURCE_1))).thenReturn(
            listOf("one.uk", "two.uk").mapIndexed { index, id ->
                EpgChannelEntity(id = index + 1L, epgSourceId = SOURCE_1, xmltvChannelId = id, displayName = id, normalizedName = id)
            }
        )
        whenever(channelEpgMappingDao.getForProvider(PROVIDER_ID)).thenReturn(emptyList())
        whenever(programDao.getChannelIdsWithPrograms(PROVIDER_ID, listOf("one.uk", "two.uk")))
            .thenReturn(coveredByEnteredUrl)
        whenever(programDao.getChannelIdsWithProgramsEndingAfter(eq(PROVIDER_ID), any(), any()))
            .thenReturn(coveredByEnteredUrl)
        val snapshot = mock<ProviderSnapshot> {
            on { configuration } doReturn M3uConfig(playlistUrl = "https://list/a.m3u", epgUrl = epgUrl)
        }
        whenever(providerSnapshotRepository.getSnapshot(PROVIDER_ID)).thenReturn(snapshot)
    }

    private suspend fun resolvedMappings(): Map<Long, ChannelEpgMappingEntity> {
        engine.resolveForProvider(PROVIDER_ID)
        val captor = argumentCaptor<List<ChannelEpgMappingEntity>>()
        verify(channelEpgMappingDao).replaceForProvider(any(), captor.capture())
        return captor.firstValue.associateBy { it.providerChannelId }
    }

    private fun makeChannel(
        id: Long,
        name: String,
        epgChannelId: String? = null,
        streamId: Long = 0L
    ) = ChannelEntity(
        id = id,
        name = name,
        epgChannelId = epgChannelId,
        streamId = streamId,
        providerId = PROVIDER_ID
    )

    private fun makeGuideLookup(
        id: Long,
        epgChannelId: String? = null,
        streamId: Long = 0L,
        epgShiftMinutes: Int = 0
    ) = ChannelGuideLookupEntity(
        id = id,
        streamId = streamId,
        epgChannelId = epgChannelId,
        epgShiftMinutes = epgShiftMinutes
    )

    /** "Eurosport" (no shift) and "Eurosport +1" (+60 min) share the XMLTV id `euro`. */
    private suspend fun stubSharedXmltvChannels(stored: EpgProgrammeEntity) {
        fun mapping(id: Long) = ChannelEpgMappingEntity(
            id = id, providerChannelId = id, providerId = PROVIDER_ID,
            sourceType = EpgSourceType.EXTERNAL.name, epgSourceId = SOURCE_1,
            xmltvChannelId = "euro", matchType = EpgMatchType.EXACT_ID.name,
            confidence = 1.0f, updatedAt = 1L
        )
        whenever(channelEpgMappingDao.getForChannels(PROVIDER_ID, listOf(1L, 2L)))
            .thenReturn(listOf(mapping(1), mapping(2)))
        whenever(channelDao.getGuideLookupsByIds(listOf(1L, 2L))).thenReturn(listOf(
            makeGuideLookup(id = 1, epgChannelId = "euro", streamId = 101),
            makeGuideLookup(id = 2, epgChannelId = "euro", streamId = 102, epgShiftMinutes = 60)
        ))
        whenever(epgProgrammeDao.getForChannels(eq(SOURCE_1), eq(listOf("euro")), any(), any()))
            .thenReturn(listOf(stored))
    }

    private fun makeProviderConfig(
        guideSourcePolicy: GuideSourcePolicy = GuideSourcePolicy.AUTO
    ) = ProviderConfigEntity(
        providerId = PROVIDER_ID,
        type = ProviderType.XTREAM_CODES,
        schemaVersion = 1,
        configurationGeneration = 1L,
        identityKey = "identity",
        encryptedConfigJson = "{}",
        guideSourcePolicy = guideSourcePolicy,
        updatedAt = 1L
    )
}
