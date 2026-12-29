package com.streamvault.domain.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.SyncMetadata
import org.junit.Test

class ProviderRefreshPlannerTest {
    private val now = 10 * 86_400_000L
    private val policy = AutomaticSyncSettings()
    private val fresh = SyncMetadata(7L, lastLiveSuccess = now, lastMovieSuccess = now, lastSeriesSuccess = now, lastEpgSuccess = now)

    private fun content(
        type: ProviderType,
        guide: GuideSourcePolicy = GuideSourcePolicy.AUTO,
        layout: CatalogLayout = CatalogLayout.SPLIT,
        disabled: Set<ProviderContentSection> = emptySet()
    ) = ProviderContentPolicy(type, layout, disabled, guide)

    @Test fun `defaults use daily catalog and six hour guide freshness`() {
        val metadata = fresh.copy(lastLiveSuccess = now - 7 * 3_600_000L, lastEpgSuccess = now - 7 * 3_600_000L)
        assertThat(ProviderRefreshPlanner.plan(content(ProviderType.XTREAM_CODES), metadata, policy, now).sections).containsExactly(RefreshSection.EPG)
    }

    @Test fun `failed attempts do not postpone a due refresh`() {
        val metadata = fresh.copy(lastLiveSuccess = now - 25 * 3_600_000L, lastLiveSync = now)
        assertThat(ProviderRefreshPlanner.plan(content(ProviderType.STALKER_PORTAL), metadata, policy, now).sections).containsExactly(RefreshSection.LIVE)
    }

    @Test fun `skip guide mode keeps guide work only when external sources may apply`() {
        val skip = ProviderEpgSyncMode.SKIP
        val policies = GuideSourcePolicy.entries
        assertThat(policies.filter { ProviderRefreshPlanner.guideWorkAvailable(skip, content(ProviderType.XTREAM_CODES, it)) })
            .containsExactly(GuideSourcePolicy.AUTO, GuideSourcePolicy.EXTERNAL_ONLY)
        // Background and upfront follow the guide switch only: DISABLED has no guide work (it used to report true).
        for (mode in listOf(ProviderEpgSyncMode.BACKGROUND, ProviderEpgSyncMode.UPFRONT)) for (policy in policies) {
            assertThat(ProviderRefreshPlanner.guideWorkAvailable(mode, content(ProviderType.XTREAM_CODES, policy)))
                .isEqualTo(policy != GuideSourcePolicy.DISABLED)
        }
    }

    @Test fun `M3U plans exactly as before the content switches, whatever disabled set or guide policy is stored`() {
        val skip = ProviderEpgSyncMode.SKIP
        for (guide in GuideSourcePolicy.entries) {
            val m3u = content(ProviderType.M3U, guide, disabled = ProviderContentSection.entries.toSet())
            // The old rule: only SKIP limits the guide, and then only for the provider-only policies.
            assertThat(ProviderRefreshPlanner.guideWorkAvailable(skip, m3u))
                .isEqualTo(guide == GuideSourcePolicy.AUTO || guide == GuideSourcePolicy.EXTERNAL_ONLY)
            for (mode in listOf(ProviderEpgSyncMode.BACKGROUND, ProviderEpgSyncMode.UPFRONT)) {
                assertThat(ProviderRefreshPlanner.guideWorkAvailable(mode, m3u)).isTrue()
            }
        }
        val disabledGuide = content(ProviderType.M3U, GuideSourcePolicy.DISABLED, disabled = ProviderContentSection.entries.toSet())
        assertThat(ProviderRefreshPlanner.plan(disabledGuide, null, policy, now, epgSyncMode = ProviderEpgSyncMode.BACKGROUND).sections)
            .containsExactly(RefreshSection.LIVE, RefreshSection.MOVIES, RefreshSection.EPG).inOrder()
    }

    @Test fun `background mode with a disabled guide has no guide work and plans no EPG`() {
        val disabledGuide = content(ProviderType.XTREAM_CODES, GuideSourcePolicy.DISABLED)
        assertThat(ProviderRefreshPlanner.guideWorkAvailable(ProviderEpgSyncMode.BACKGROUND, disabledGuide)).isFalse()
        assertThat(ProviderRefreshPlanner.plan(disabledGuide, null, policy, now, epgSyncMode = ProviderEpgSyncMode.BACKGROUND).sections)
            .containsExactly(RefreshSection.LIVE, RefreshSection.MOVIES, RefreshSection.SERIES).inOrder()
    }

    @Test fun `sections the provider switched off are never planned, even when forced or enabled in the automatic settings`() {
        val liveOff = content(ProviderType.XTREAM_CODES, disabled = setOf(ProviderContentSection.LIVE))
        assertThat(ProviderRefreshPlanner.plan(liveOff, null, policy, now, force = true).sections)
            .containsExactly(RefreshSection.MOVIES, RefreshSection.SERIES).inOrder()
        val vodOff = content(ProviderType.STALKER_PORTAL, layout = CatalogLayout.UNIFIED_VOD,
            disabled = setOf(ProviderContentSection.MOVIES, ProviderContentSection.SERIES))
        assertThat(ProviderRefreshPlanner.plan(vodOff, null, policy, now).sections)
            .containsExactly(RefreshSection.LIVE, RefreshSection.EPG).inOrder()
        val unifiedMoviesOnly = content(ProviderType.STALKER_PORTAL, layout = CatalogLayout.UNIFIED_VOD,
            disabled = setOf(ProviderContentSection.MOVIES))
        // One unified catalogue: it stays on while either VOD section is on.
        assertThat(ProviderRefreshPlanner.plan(unifiedMoviesOnly, null, policy, now).sections).contains(RefreshSection.MOVIES)
    }

    @Test fun `jellyfin fresh catalog is not fetched every check`() {
        val plan = ProviderRefreshPlanner.plan(content(ProviderType.JELLYFIN, GuideSourcePolicy.DISABLED), fresh, policy, now)
        assertThat(plan.sections).isEmpty()
        assertThat(plan.nextDueAt).isEqualTo(now + 24 * 3_600_000L)
    }

    @Test fun `jellyfin exposes movies and series only`() {
        assertThat(ProviderRefreshPlanner.plan(content(ProviderType.JELLYFIN, GuideSourcePolicy.DISABLED), null, policy, now).sections)
            .containsExactly(RefreshSection.MOVIES, RefreshSection.SERIES).inOrder()
    }

    @Test fun `M3U has no independent series fetch`() {
        assertThat(ProviderRefreshPlanner.plan(content(ProviderType.M3U), null, policy, now).sections)
            .containsExactly(RefreshSection.LIVE, RefreshSection.MOVIES, RefreshSection.EPG).inOrder()
    }

    @Test fun `section selection and disabled guide are respected`() {
        val plan = ProviderRefreshPlanner.plan(content(ProviderType.XTREAM_CODES, GuideSourcePolicy.DISABLED), null, policy.copy(movies = false, series = false), now)
        assertThat(plan.sections).containsExactly(RefreshSection.LIVE)
    }

    @Test fun `custom intervals can refresh before the former fixed TTL`() {
        val plan = ProviderRefreshPlanner.plan(content(ProviderType.M3U), fresh.copy(lastLiveSuccess = now - 2 * 3_600_000L), policy.copy(catalogHours = 1), now)
        assertThat(plan.sections).containsExactly(RefreshSection.LIVE)
    }

    @Test fun `minutes interval allows fifteen and thirty minute M3U refresh`() {
        val halfHour = policy.withCatalogIntervalMinutes(30)
        val metadata = fresh.copy(lastLiveSuccess = now - 31 * 60_000L)
        assertThat(ProviderRefreshPlanner.plan(content(ProviderType.M3U), metadata, halfHour, now).sections)
            .containsExactly(RefreshSection.LIVE)
        assertThat(ProviderRefreshPlanner.plan(content(ProviderType.M3U), fresh.copy(lastLiveSuccess = now - 16 * 60_000L), halfHour, now).sections)
            .isEmpty()

        val quarterHour = policy.withCatalogIntervalMinutes(15)
        assertThat(ProviderRefreshPlanner.plan(content(ProviderType.M3U), fresh.copy(lastLiveSuccess = now - 16 * 60_000L), quarterHour, now).sections)
            .containsExactly(RefreshSection.LIVE)
        assertThat(halfHour.effectiveCatalogMinutes).isEqualTo(30)
        assertThat(halfHour.normalized().effectiveCatalogMinutes).isEqualTo(30)
    }

    @Test fun `manual refresh ignores automatic disable and freshness`() {
        assertThat(ProviderRefreshPlanner.plan(content(ProviderType.JELLYFIN, GuideSourcePolicy.DISABLED), fresh, policy.copy(enabled = false), now, force = true).sections)
            .containsExactly(RefreshSection.MOVIES, RefreshSection.SERIES)
    }

    @Test fun `global disable cannot be bypassed by provider override`() {
        val config = AutomaticSyncConfiguration(policy.copy(enabled = false), mapOf(7L to policy))
        assertThat(config.forProvider(7L).enabled).isFalse()
        assertThat(ProviderRefreshPlanner.plan(content(ProviderType.M3U), null, config.forProvider(7L), now).nextDueAt).isNull()
    }

    @Test fun `future timestamps are recovered as due work`() {
        assertThat(ProviderRefreshPlanner.plan(content(ProviderType.M3U), fresh.copy(lastLiveSuccess = now + 1), policy, now).sections)
            .containsExactly(RefreshSection.LIVE)
    }

    @Test fun `unified Stalker VOD does not request split series`() {
        assertThat(ProviderRefreshPlanner.plan(content(ProviderType.STALKER_PORTAL, layout = CatalogLayout.UNIFIED_VOD), null, policy, now).sections)
            .containsExactly(RefreshSection.LIVE, RefreshSection.MOVIES, RefreshSection.EPG)
    }

    @Test fun `local windows support midnight boundaries`() {
        val overnight = policy.copy(windowStartHour = 22, windowEndHour = 6)
        assertThat(overnight.allowsHour(23)).isTrue()
        assertThat(overnight.allowsHour(0)).isTrue()
        assertThat(overnight.allowsHour(6)).isFalse()
        assertThat(overnight.allowsHour(12)).isFalse()
        assertThat(policy.allowsHour(12)).isTrue()
    }

    @Test fun `multiple players keep work deferred until the last owner stops`() {
        val first = Any(); val second = Any()
        try {
            AutomaticSyncActivity.started(first); AutomaticSyncActivity.started(second)
            AutomaticSyncActivity.stopped(first)
            assertThat(AutomaticSyncActivity.hasPlayback).isTrue()
            AutomaticSyncActivity.stopped(second)
            assertThat(AutomaticSyncActivity.hasPlayback).isFalse()
        } finally { AutomaticSyncActivity.stopped(first); AutomaticSyncActivity.stopped(second) }
    }
}
