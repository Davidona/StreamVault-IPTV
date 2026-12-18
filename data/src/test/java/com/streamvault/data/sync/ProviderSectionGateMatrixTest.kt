package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.dao.CategoryDao
import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.ProviderDao
import com.streamvault.data.local.dao.StalkerIndexJobDao
import com.streamvault.data.local.dao.XtreamIndexJobDao
import com.streamvault.data.local.entity.CategoryEntity
import com.streamvault.data.local.entity.ProviderEntity
import com.streamvault.data.local.entity.XtreamIndexJobEntity
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.Provider
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderSnapshot
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.StalkerCatalogMode
import com.streamvault.domain.model.StalkerConfig
import com.streamvault.domain.model.StalkerDeviceIdentity
import com.streamvault.domain.model.SyncMetadata
import com.streamvault.domain.model.XtreamConfig
import com.streamvault.domain.model.contentPolicy
import com.streamvault.domain.provider.CapabilityResolution
import com.streamvault.domain.repository.SyncMetadataRepository
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * The per-provider content switches must close every sync gate that does not need a network
 * fake. End-to-end gate tests that drive SyncManager live in SyncManagerTest.
 */
class ProviderSectionGateMatrixTest {
    private fun xtreamSnapshot(
        disabled: Set<ProviderContentSection>? = null,
        guide: GuideSourcePolicy = GuideSourcePolicy.AUTO
    ) = ProviderSnapshot(
        provider = Provider(id = 9L, name = "Xtream", type = ProviderType.XTREAM_CODES),
        configuration = XtreamConfig(
            serverUrl = "https://example.com",
            username = "user",
            password = "password",
            guideSourcePolicy = guide,
            disabledContentSections = disabled
        ),
        configurationGeneration = 1L
    )

    private fun stalkerSnapshot(disabled: Set<ProviderContentSection>? = null) = ProviderSnapshot(
        provider = Provider(id = 8L, name = "Portal", type = ProviderType.STALKER_PORTAL),
        configuration = StalkerConfig(
            portalUrl = "https://portal.example.com",
            device = StalkerDeviceIdentity(macAddress = "00:11:22:33:44:55"),
            disabledContentSections = disabled
        ),
        configurationGeneration = 1L
    )

    private val allIndexWork = listOf(ContentType.LIVE, ContentType.MOVIE, ContentType.SERIES).map {
        SyncContinuation(SyncContinuationOperation.INDEX_CATALOG, section = it, reason = "test")
    } + SyncContinuation(SyncContinuationOperation.REFRESH_GUIDE, reason = "test guide")

    // ---- ProviderContinuationScheduler backstop ----

    @Test
    fun `nothing disabled schedules every continuation`() = runTest {
        val scheduler = mock<ProviderSyncWorkScheduler>()
        ProviderContinuationScheduler(scheduler).schedule(xtreamSnapshot(), allIndexWork)
        verify(scheduler).scheduleXtreamIndex(9L, ContentType.LIVE, false)
        verify(scheduler).scheduleXtreamIndex(9L, ContentType.MOVIE, false)
        verify(scheduler).scheduleXtreamIndex(9L, ContentType.SERIES, false)
        verify(scheduler).scheduleBackgroundEpg(9L)
    }

    @Test
    fun `xtream live off drops the live index and the guide continuation`() = runTest {
        val scheduler = mock<ProviderSyncWorkScheduler>()
        ProviderContinuationScheduler(scheduler)
            .schedule(xtreamSnapshot(setOf(ProviderContentSection.LIVE)), allIndexWork)
        verify(scheduler, never()).scheduleXtreamIndex(9L, ContentType.LIVE, false)
        verify(scheduler).scheduleXtreamIndex(9L, ContentType.MOVIE, false)
        verify(scheduler).scheduleXtreamIndex(9L, ContentType.SERIES, false)
        verify(scheduler, never()).scheduleBackgroundEpg(any(), any())
        verify(scheduler, never()).scheduleBackgroundEpg(9L)
    }

    @Test
    fun `xtream movies off and series off drop only their own index continuation`() = runTest {
        val scheduler = mock<ProviderSyncWorkScheduler>()
        ProviderContinuationScheduler(scheduler)
            .schedule(xtreamSnapshot(setOf(ProviderContentSection.MOVIES)), allIndexWork)
        verify(scheduler, never()).scheduleXtreamIndex(9L, ContentType.MOVIE, false)
        verify(scheduler).scheduleXtreamIndex(9L, ContentType.SERIES, false)
        verify(scheduler).scheduleXtreamIndex(9L, ContentType.LIVE, false)
        verify(scheduler).scheduleBackgroundEpg(9L)

        val second = mock<ProviderSyncWorkScheduler>()
        ProviderContinuationScheduler(second)
            .schedule(xtreamSnapshot(setOf(ProviderContentSection.SERIES)), allIndexWork)
        verify(second, never()).scheduleXtreamIndex(9L, ContentType.SERIES, false)
        verify(second).scheduleXtreamIndex(9L, ContentType.MOVIE, false)
    }

    @Test
    fun `a disabled guide policy drops only the guide continuation`() = runTest {
        val scheduler = mock<ProviderSyncWorkScheduler>()
        ProviderContinuationScheduler(scheduler)
            .schedule(xtreamSnapshot(guide = GuideSourcePolicy.DISABLED), allIndexWork)
        verify(scheduler, never()).scheduleBackgroundEpg(9L)
        verify(scheduler).scheduleXtreamIndex(9L, ContentType.LIVE, false)
        verify(scheduler).scheduleXtreamIndex(9L, ContentType.MOVIE, false)
    }

    @Test
    fun `stalker schedules no index worker when every VOD section is off`() = runTest {
        val scheduler = mock<ProviderSyncWorkScheduler>()
        ProviderContinuationScheduler(scheduler).schedule(
            stalkerSnapshot(setOf(ProviderContentSection.MOVIES, ProviderContentSection.SERIES)),
            allIndexWork.filter { it.section != ContentType.LIVE }
        )
        verify(scheduler, never()).scheduleStalkerIndex(any(), any(), any(), any(), any())
        verify(scheduler).scheduleBackgroundEpg(8L)
    }

    @Test
    fun `stalker keeps the index worker while one VOD section is on`() = runTest {
        val scheduler = mock<ProviderSyncWorkScheduler>()
        ProviderContinuationScheduler(scheduler).schedule(
            stalkerSnapshot(setOf(ProviderContentSection.MOVIES)),
            allIndexWork
        )
        verify(scheduler).scheduleStalkerIndex(any(), any(), any(), any(), any())
    }

    // ---- SyncCoordinator guide skip ----

    private fun coordinatorThatFailsOnGuide(): SyncCoordinator {
        val plans = ProviderType.entries.map { type ->
            LambdaCatalogSyncPlan(
                providerType = type,
                full = { SyncOutcome() },
                section = { CapabilityResolution.Available(SyncOutcome()) },
                guide = { error("the guide plan must not run for a switched-off guide") }
            )
        }
        return SyncCoordinator(CatalogSyncPlanRegistry(plans))
    }

    private fun guideRequest(snapshot: ProviderSnapshot) =
        ProviderGuideSyncRequest(snapshot = snapshot, force = true, now = 1L, onProgress = null)

    @Test
    fun `syncGuide returns skipped when the guide policy is DISABLED`() = runTest {
        val result = coordinatorThatFailsOnGuide()
            .syncGuide(guideRequest(xtreamSnapshot(guide = GuideSourcePolicy.DISABLED)))
        assertThat(result).isEqualTo(CapabilityResolution.Available(ProviderGuideSyncResult.SKIPPED))
        val skipped = (result as CapabilityResolution.Available).capability
        assertThat(skipped.skipped).isTrue()
        assertThat(skipped.warnings).isEmpty()
        assertThat(skipped.hasRetryableFailure).isFalse()
    }

    @Test
    fun `syncGuide returns skipped when Live is off even if the guide policy is on`() = runTest {
        for (snapshot in listOf(
            xtreamSnapshot(setOf(ProviderContentSection.LIVE)),
            stalkerSnapshot(setOf(ProviderContentSection.LIVE))
        )) {
            val result = coordinatorThatFailsOnGuide().syncGuide(guideRequest(snapshot))
            assertThat(result).isEqualTo(CapabilityResolution.Available(ProviderGuideSyncResult.SKIPPED))
        }
    }

    @Test
    fun `syncGuide still reaches the plan when nothing is disabled`() = runTest {
        var reached = false
        val plans = ProviderType.entries.map { type ->
            LambdaCatalogSyncPlan(
                providerType = type,
                full = { SyncOutcome() },
                section = { CapabilityResolution.Available(SyncOutcome()) },
                guide = {
                    reached = true
                    CapabilityResolution.Available(ProviderGuideSyncResult(emptyList(), false))
                }
            )
        }
        SyncCoordinator(CatalogSyncPlanRegistry(plans)).syncGuide(guideRequest(xtreamSnapshot()))
        assertThat(reached).isTrue()
    }

    @Test
    fun `full sync request exposes the policy of its snapshot`() {
        val request = FullProviderSyncRequest(
            snapshot = xtreamSnapshot(setOf(ProviderContentSection.SERIES)),
            force = false,
            onProgress = null,
            trackInitialLiveOnboarding = false,
            deferProviderStateUntilCatalogCommit = false,
            afterCatalogApply = {}
        )
        assertThat(request.policy.liveEnabled).isTrue()
        assertThat(request.policy.moviesEnabled).isTrue()
        assertThat(request.policy.seriesEnabled).isFalse()
    }

    // ---- repair-section table ----

    @Test
    fun `repair section gate follows the policy for every provider type`() {
        fun policy(type: ProviderType, vararg off: ProviderContentSection, layout: CatalogLayout = CatalogLayout.SPLIT) =
            LegacyProvider(
                id = 1L, name = "p", type = type, serverUrl = "https://x.invalid", catalogLayout = layout,
                disabledContentSections = off.toSet()
            ).contentPolicy()

        for (type in listOf(ProviderType.XTREAM_CODES, ProviderType.STALKER_PORTAL)) {
            val none = policy(type)
            SyncRepairSection.entries.forEach { assertThat(none.disables(it)).isFalse() }
assertThat(policy(type, ProviderContentSection.LIVE).disables(SyncRepairSection.LIVE)).isTrue()
            assertThat(policy(type, ProviderContentSection.LIVE).disables(SyncRepairSection.EPG)).isTrue()
            assertThat(policy(type, ProviderContentSection.LIVE).disables(SyncRepairSection.MOVIES)).isFalse()
            assertThat(policy(type, ProviderContentSection.MOVIES).disables(SyncRepairSection.MOVIES)).isTrue()
            assertThat(policy(type, ProviderContentSection.MOVIES).disables(SyncRepairSection.SERIES)).isFalse()
            assertThat(policy(type, ProviderContentSection.SERIES).disables(SyncRepairSection.SERIES)).isTrue()
            assertThat(policy(type, ProviderContentSection.SERIES).disables(SyncRepairSection.LIVE)).isFalse()
        }
        // A section the type cannot have is unsupported, not switched off: it keeps its error path.
        assertThat(policy(ProviderType.M3U).disables(SyncRepairSection.SERIES)).isFalse()
        assertThat(policy(ProviderType.JELLYFIN).disables(SyncRepairSection.LIVE)).isFalse()
        // One unified VOD catalogue: it is fetched while either switch is on.
        val unified = ProviderType.STALKER_PORTAL
        assertThat(policy(unified, ProviderContentSection.MOVIES, layout = CatalogLayout.UNIFIED_VOD)
            .disables(SyncRepairSection.MOVIES)).isFalse()
        assertThat(policy(unified, ProviderContentSection.MOVIES, ProviderContentSection.SERIES,
            layout = CatalogLayout.UNIFIED_VOD).disables(SyncRepairSection.MOVIES)).isTrue()
    }

    @Test
    fun `gate allows everything for an unknown provider`() = runTest {
        val gate = ProviderSectionGate { null }
        assertThat(gate.guideEnabled(1L)).isTrue()
        assertThat(gate.allows(1L, ContentType.LIVE)).isTrue()
    }

    @Test
    fun `gate resolves the policy from a loader`() = runTest {
        val gate = ProviderSectionGate { ProviderSectionGate.policyOf(xtreamSnapshot(setOf(ProviderContentSection.LIVE))) }
        assertThat(gate.guideEnabled(9L)).isFalse()
        assertThat(gate.allows(9L, ContentType.LIVE)).isFalse()
        assertThat(gate.allows(9L, ContentType.MOVIE)).isTrue()
    }

    // ---- Xtream index job state ----

    @Test
    fun `an xtream index job marked DISABLED is not run again`() {
        val store = CatalogIndexJobStore(mock(), mock(), StalkerIndexJobStore(mock()))
        assertThat(store.shouldRunSummary(
            XtreamIndexJobEntity(1L, "MOVIE", state = XTREAM_INDEX_STATE_DISABLED, lastSuccessAt = 0L)
        )).isFalse()
        assertThat(shouldRunPersistedIndexJob(
            XtreamIndexJobEntity(1L, "MOVIE", state = XTREAM_INDEX_STATE_DISABLED), 100_000L, 1_000L, 86_400_000L
        )).isFalse()
    }

    // ---- Stalker index coordinator ----

    private fun stalkerProvider(
        vararg off: ProviderContentSection,
        layout: CatalogLayout = CatalogLayout.SPLIT,
        catalogMode: StalkerCatalogMode = StalkerCatalogMode.BACKGROUND_INDEX,
        guide: GuideSourcePolicy = GuideSourcePolicy.AUTO
    ) = LegacyProvider(
        1L, "Portal", ProviderType.STALKER_PORTAL, serverUrl = "https://portal.invalid",
        catalogLayout = layout,
        stalkerCatalogMode = catalogMode,
        epgSyncMode = ProviderEpgSyncMode.BACKGROUND,
        guideSourcePolicy = guide,
        disabledContentSections = off.toSet()
    )

    private class CoordinatorProbe {
        val cancelled = mutableListOf<Long>()
        val scheduledIndex = mutableListOf<Long>()
        val scheduledEpg = mutableListOf<Long>()
        val recoveredEpg = mutableListOf<Long>()
    }

    private fun coordinator(provider: LegacyProvider, probe: CoordinatorProbe) = StalkerIndexContinuationCoordinator(
        stalkerIndexJobStore = StalkerIndexJobStore(mock<StalkerIndexJobDao>()),
        // Every enabled section has an unfetched category, so it is runnable and pending.
        loadCategories = { _, type ->
            listOf(CategoryEntity(categoryId = 10, name = "Category", type = type, providerId = 1))
        },
        loadHydration = { _, _, _ -> null },
        visibleCategories = { _, _, categories, _ -> categories },
        loadProvider = { provider },
        loadStalkerProviders = { listOf(1L) },
        deleteLegacyJobs = {},
        cancelIndex = { probe.cancelled += it },
        scheduleIndex = { id, _, _ -> probe.scheduledIndex += id },
        scheduleBackgroundEpg = { probe.scheduledEpg += it },
        guideRowCount = { 0 },
        recoverBackgroundEpg = { probe.recoveredEpg += it }
    )

    @Test
    fun `stalker coordinator never chooses a disabled section`() = runTest {
        val probe = CoordinatorProbe()
        val both = stalkerProvider()
        assertThat(coordinator(both, probe).chooseNextSection(both, mock(), null, false, 10).contentType)
            .isNotNull()

        val moviesOff = stalkerProvider(ProviderContentSection.MOVIES)
        assertThat(coordinator(moviesOff, probe).chooseNextSection(moviesOff, mock(), null, false, 10).contentType)
            .isEqualTo(ContentType.SERIES)
        assertThat(coordinator(moviesOff, probe).chooseNextSection(moviesOff, mock(), ContentType.MOVIE, false, 10).contentType)
            .isNotEqualTo(ContentType.MOVIE)

        val seriesOff = stalkerProvider(ProviderContentSection.SERIES)
        assertThat(coordinator(seriesOff, probe).chooseNextSection(seriesOff, mock(), null, false, 10).contentType)
            .isEqualTo(ContentType.MOVIE)

        val allOff = stalkerProvider(ProviderContentSection.MOVIES, ProviderContentSection.SERIES)
        val decision = coordinator(allOff, probe).chooseNextSection(allOff, mock(), null, false, 10)
        assertThat(decision.contentType).isNull()
        assertThat(decision.retryDelaySeconds).isEqualTo(0L)
        assertThat(coordinator(allOff, probe).isSectionPending(allOff, mock(), ContentType.MOVIE)).isFalse()
        assertThat(coordinator(allOff, probe).isSectionPending(allOff, mock(), ContentType.SERIES)).isFalse()
    }

    @Test
    fun `stalker unified VOD follows the movies switch`() = runTest {
        val probe = CoordinatorProbe()
        val unifiedBothOff = stalkerProvider(
            ProviderContentSection.MOVIES, ProviderContentSection.SERIES, layout = CatalogLayout.UNIFIED_VOD
        )
        assertThat(coordinator(unifiedBothOff, probe).chooseNextSection(unifiedBothOff, mock(), null, false, 10).contentType)
            .isNull()
        // Series alone is still on, so the one unified catalogue is still fetched.
        val unifiedSeriesOn = stalkerProvider(ProviderContentSection.MOVIES, layout = CatalogLayout.UNIFIED_VOD)
        assertThat(coordinator(unifiedSeriesOn, probe).chooseNextSection(unifiedSeriesOn, mock(), null, false, 10).contentType)
            .isEqualTo(ContentType.MOVIE)
    }

    @Test
    fun `startup reconciliation cancels the index chain when every VOD section is off`() = runTest {
        val probe = CoordinatorProbe()
        val provider = stalkerProvider(ProviderContentSection.MOVIES, ProviderContentSection.SERIES)
        coordinator(provider, probe).reconcileAtStartup()
        assertThat(probe.cancelled).containsExactly(1L)
        assertThat(probe.scheduledIndex).isEmpty()
        assertThat(probe.recoveredEpg).isEmpty()
    }

    @Test
    fun `startup reconciliation still schedules the index for an enabled VOD section`() = runTest {
        val probe = CoordinatorProbe()
        val provider = stalkerProvider(ProviderContentSection.MOVIES)
        coordinator(provider, probe).reconcileAtStartup()
        assertThat(probe.cancelled).isEmpty()
        assertThat(probe.scheduledIndex).containsExactly(1L)
    }

    @Test
    fun `startup guide recovery needs the guide on`() = runTest {
        val dao = mock<StalkerIndexJobDao>()
        whenever(dao.get(1L, ContentType.MOVIE.name)).thenReturn(
            com.streamvault.data.local.entity.StalkerIndexJobEntity(
                1L, ContentType.MOVIE, com.streamvault.domain.model.StalkerIndexState.QUEUED
            )
        )
        fun probeFor(provider: LegacyProvider): CoordinatorProbe {
            val probe = CoordinatorProbe()
            val c = StalkerIndexContinuationCoordinator(
                stalkerIndexJobStore = StalkerIndexJobStore(dao),
                loadCategories = { _, _ -> emptyList() }, loadHydration = { _, _, _ -> null },
                visibleCategories = { _, _, categories, _ -> categories },
                loadProvider = { provider }, loadStalkerProviders = { listOf(1L) },
                deleteLegacyJobs = {}, cancelIndex = {}, scheduleIndex = { _, _, _ -> },
                scheduleBackgroundEpg = {}, guideRowCount = { 0 },
                recoverBackgroundEpg = { probe.recoveredEpg += it }
            )
            kotlinx.coroutines.runBlocking { c.reconcileAtStartup() }
            return probe
        }
        assertThat(probeFor(stalkerProvider()).recoveredEpg).containsExactly(1L)
        assertThat(probeFor(stalkerProvider(ProviderContentSection.LIVE)).recoveredEpg).isEmpty()
        assertThat(probeFor(stalkerProvider(guide = GuideSourcePolicy.DISABLED)).recoveredEpg).isEmpty()
    }

    @Test
    fun `background guide after catalog idle is skipped when the guide is off`() {
        val probe = CoordinatorProbe()
        coordinator(stalkerProvider(), probe).scheduleEpgIfCatalogIdle(stalkerProvider())
        assertThat(probe.scheduledEpg).containsExactly(1L)

        val liveOff = CoordinatorProbe()
        coordinator(stalkerProvider(ProviderContentSection.LIVE), liveOff)
            .scheduleEpgIfCatalogIdle(stalkerProvider(ProviderContentSection.LIVE))
        assertThat(liveOff.scheduledEpg).isEmpty()

        val guideOff = CoordinatorProbe()
        coordinator(stalkerProvider(guide = GuideSourcePolicy.DISABLED), guideOff)
            .scheduleEpgIfCatalogIdle(stalkerProvider(guide = GuideSourcePolicy.DISABLED))
        assertThat(guideOff.scheduledEpg).isEmpty()
    }

    // ---- activation ----

    @Test
    fun `a provider with Live off and a committed VOD shell is activatable`() = runTest {
        val channelDao = mock<ChannelDao>()
        val categoryDao = mock<CategoryDao>()
        val metadata = mock<SyncMetadataRepository>()
        whenever(channelDao.getCount(any())).thenReturn(flowOf(0))
        whenever(categoryDao.getByProviderAndTypeSync(any(), any())).thenReturn(emptyList())
        for (type in listOf(ProviderType.XTREAM_CODES, ProviderType.STALKER_PORTAL)) {
            // No channels and no VOD rows: not activatable.
            assertThat(hasUsableLiveCatalogForActivation(1L, type, channelDao, categoryDao, metadata)).isFalse()
        }
        // Rows synced: movies counted in metadata.
        whenever(metadata.getMetadata(1L)).thenReturn(SyncMetadata(1L, movieCount = 12))
        assertThat(hasUsableLiveCatalogForActivation(1L, ProviderType.XTREAM_CODES, channelDao, categoryDao, metadata)).isTrue()
        // Shell only, on-demand VOD: MOVIE, SERIES, or the unified VOD categories.
        whenever(metadata.getMetadata(1L)).thenReturn(null)
        for (type in listOf(ContentType.MOVIE, ContentType.SERIES, ContentType.VOD)) {
            whenever(categoryDao.getByProviderAndTypeSync(any(), any())).thenReturn(emptyList())
            whenever(categoryDao.getByProviderAndTypeSync(1L, type.name))
                .thenReturn(listOf(CategoryEntity(categoryId = 1, name = "c", type = type, providerId = 1)))
            assertThat(hasUsableLiveCatalogForActivation(1L, ProviderType.STALKER_PORTAL, channelDao, categoryDao, metadata))
                .isTrue()
        }
    }

    @Test
    fun `a provider with VOD off and Live channels counts as committed`() = runTest {
        val channelDao = mock<ChannelDao>()
        val categoryDao = mock<CategoryDao>()
        val metadata = mock<SyncMetadataRepository>()
        whenever(channelDao.getCount(any())).thenReturn(flowOf(250))
        val provider = ProviderEntity(1L, "p", ProviderType.XTREAM_CODES)
        assertThat(hasCommittedCatalog(provider, channelDao, categoryDao, metadata)).isTrue()
        verify(categoryDao, never()).getByProviderAndTypeSync(any(), any())
    }
}
