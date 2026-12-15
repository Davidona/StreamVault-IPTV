package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.streamvault.domain.model.CatalogLayout
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderContentPolicy
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.SyncMetadata
import com.streamvault.domain.sync.AutomaticSyncSettings
import com.streamvault.domain.sync.ProviderRefreshPlanner
import com.streamvault.domain.sync.RefreshSection
import com.streamvault.domain.sync.allows
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Planner rules behind automatic sync, and rotation of the Stalker per-channel guide window. */
class AutomaticSyncPlanningEdgeCasesTest {

    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val xtream = ProviderType.XTREAM_CODES

    private fun plan(
        type: ProviderType = xtream,
        metadata: SyncMetadata? = null,
        settings: AutomaticSyncSettings = AutomaticSyncSettings(),
        force: Boolean = false,
        epgAvailable: Boolean = true,
        unifiedVod: Boolean = false
    ) = ProviderRefreshPlanner.plan(
        contentPolicy(
            type = type,
            guide = if (epgAvailable) GuideSourcePolicy.AUTO else GuideSourcePolicy.DISABLED,
            layout = if (unifiedVod) CatalogLayout.UNIFIED_VOD else CatalogLayout.SPLIT
        ),
        metadata, settings, now, force
    )

    private fun contentPolicy(
        type: ProviderType = xtream,
        guide: GuideSourcePolicy = GuideSourcePolicy.AUTO,
        layout: CatalogLayout = CatalogLayout.SPLIT,
        disabled: Set<ProviderContentSection> = emptySet()
    ) = ProviderContentPolicy(type, layout, disabled, guide)

    private fun fresh() = SyncMetadata(
        providerId = 7L,
        lastLiveSuccess = now - hour,
        lastMovieSuccess = now - hour,
        lastSeriesSuccess = now - hour,
        lastEpgSuccess = now - hour
    )

    // ── guide availability ─────────────────────────────────────────

    @Test
    fun `guide work is available for every policy except DISABLED unless the provider guide is skipped`() {
        listOf(ProviderEpgSyncMode.UPFRONT, ProviderEpgSyncMode.BACKGROUND).forEach { mode ->
            GuideSourcePolicy.values().forEach { policy ->
                assertThat(ProviderRefreshPlanner.guideWorkAvailable(mode, contentPolicy(guide = policy)))
                    .isEqualTo(policy != GuideSourcePolicy.DISABLED)
            }
        }
    }

    @Test
    fun `skipping the provider guide keeps guide work only for policies that use external sources`() {
        fun skipWork(policy: GuideSourcePolicy) =
            ProviderRefreshPlanner.guideWorkAvailable(ProviderEpgSyncMode.SKIP, contentPolicy(guide = policy))
        assertThat(skipWork(GuideSourcePolicy.AUTO)).isTrue()
        assertThat(skipWork(GuideSourcePolicy.EXTERNAL_ONLY)).isTrue()
        assertThat(skipWork(GuideSourcePolicy.PROVIDER_ONLY)).isFalse()
        assertThat(skipWork(GuideSourcePolicy.DISABLED)).isFalse()
    }

    @Test
    fun `a disabled guide has no guide work in any mode, including background`() {
        ProviderEpgSyncMode.values().forEach { mode ->
            assertThat(ProviderRefreshPlanner.guideWorkAvailable(mode, contentPolicy(guide = GuideSourcePolicy.DISABLED))).isFalse()
        }
    }

    @Test
    fun `guide work needs Live on`() {
        val liveOff = contentPolicy(disabled = setOf(ProviderContentSection.LIVE))
        assertThat(ProviderRefreshPlanner.guideWorkAvailable(ProviderEpgSyncMode.BACKGROUND, liveOff)).isFalse()
        assertThat(ProviderRefreshPlanner.plan(liveOff, null, AutomaticSyncSettings(), now).sections)
            .containsExactly(RefreshSection.MOVIES, RefreshSection.SERIES).inOrder()
    }

    @Test
    fun `plan never returns a section the content policy disallows and is unchanged when nothing is disabled`() {
        val sectionSets = listOf(
            emptySet(),
            setOf(ProviderContentSection.LIVE),
            setOf(ProviderContentSection.MOVIES),
            setOf(ProviderContentSection.SERIES),
            setOf(ProviderContentSection.LIVE, ProviderContentSection.MOVIES),
            ProviderContentSection.values().toSet()
        )
        val settingsVariants = listOf(
            AutomaticSyncSettings(),
            AutomaticSyncSettings(live = false),
            AutomaticSyncSettings(movies = false, epg = false),
            AutomaticSyncSettings(series = false)
        )
        for (type in ProviderType.values()) for (layout in listOf(CatalogLayout.SPLIT, CatalogLayout.UNIFIED_VOD)) {
            for (guide in listOf(GuideSourcePolicy.AUTO, GuideSourcePolicy.DISABLED, GuideSourcePolicy.EXTERNAL_ONLY, GuideSourcePolicy.PROVIDER_ONLY)) for (mode in ProviderEpgSyncMode.values()) {
                for (settings in settingsVariants) for (disabled in sectionSets) {
                    val content = contentPolicy(type, guide, layout, disabled)
                    val actual = ProviderRefreshPlanner.plan(content, null, settings, now, epgSyncMode = mode).sections
                    val label = "$type $layout $guide $mode $settings $disabled"
                    actual.forEach { assertWithMessage(label).that(content.allows(it)).isTrue() }
                    // M3U and Jellyfin ignore the disabled set, so the pre-policy rules hold for any set.
                    val switchable = type == ProviderType.XTREAM_CODES || type == ProviderType.STALKER_PORTAL
                    if (disabled.isEmpty() || !switchable) {
                        // The pre-policy rules, written out.
                        val expected = buildList {
                            if (settings.live && type != ProviderType.JELLYFIN) add(RefreshSection.LIVE)
                            if (settings.movies) add(RefreshSection.MOVIES)
                            if (settings.series && type != ProviderType.M3U && layout != CatalogLayout.UNIFIED_VOD) add(RefreshSection.SERIES)
                            val guideWork = mode != ProviderEpgSyncMode.SKIP || guide == GuideSourcePolicy.AUTO || guide == GuideSourcePolicy.EXTERNAL_ONLY
                            // Only Xtream and Stalker turn the guide off with the DISABLED policy; M3U keeps its own guide rules.
                            if (settings.epg && type != ProviderType.JELLYFIN && (guide != GuideSourcePolicy.DISABLED || type == ProviderType.M3U) && guideWork) add(RefreshSection.EPG)
                        }
                        assertWithMessage(label).that(actual).containsExactlyElementsIn(expected).inOrder()
                    }
                }
            }
        }
    }

    // ── plan ───────────────────────────────────────────────────────

    @Test
    fun `a provider that never synced is due in every section right now`() {
        val plan = plan()

        assertThat(plan.sections).containsExactly(
            RefreshSection.LIVE, RefreshSection.MOVIES, RefreshSection.SERIES, RefreshSection.EPG
        ).inOrder()
        assertThat(plan.nextDueAt).isEqualTo(now)
    }

    @Test
    fun `freshly synced sections are not due and report the earliest next due time`() {
        val plan = plan(metadata = fresh())

        assertThat(plan.sections).isEmpty()
        // The guide interval (6 h) is shorter than the catalog interval (24 h).
        assertThat(plan.nextDueAt).isEqualTo(now - hour + 6 * hour)
    }

    @Test
    fun `a section becomes due exactly at its interval`() {
        val atBoundary = fresh().copy(lastEpgSuccess = now - 6 * hour)
        val justBefore = fresh().copy(lastEpgSuccess = now - 6 * hour + 1)

        assertThat(plan(metadata = atBoundary).sections).containsExactly(RefreshSection.EPG)
        assertThat(plan(metadata = justBefore).sections).isEmpty()
        assertThat(plan(metadata = justBefore).nextDueAt).isEqualTo(now + 1)
    }

    @Test
    fun `a success time in the future is treated as never synced`() {
        val skewed = fresh().copy(lastLiveSuccess = now + 10 * hour)

        val plan = plan(metadata = skewed)

        assertThat(plan.sections).containsExactly(RefreshSection.LIVE)
        assertThat(plan.nextDueAt).isEqualTo(now)
    }

    @Test
    fun `disabled settings plan nothing unless forced`() {
        val disabled = AutomaticSyncSettings(enabled = false)

        assertThat(plan(settings = disabled).sections).isEmpty()
        assertThat(plan(settings = disabled).nextDueAt).isNull()
        assertThat(plan(settings = disabled, force = true).sections).hasSize(4)
    }

    @Test
    fun `force includes fresh sections`() {
        assertThat(plan(metadata = fresh(), force = true).sections).hasSize(4)
    }

    @Test
    fun `unavailable guide leaves the guide section out of the plan and the next due time`() {
        val metadata = fresh().copy(lastEpgSuccess = 0L)

        val plan = plan(metadata = metadata, epgAvailable = false)

        assertThat(plan.sections).isEmpty()
        assertThat(plan.nextDueAt).isEqualTo(now - hour + 24 * hour)
    }

    @Test
    fun `provider types skip the sections they do not have`() {
        assertThat(plan(type = ProviderType.M3U).sections)
            .containsExactly(RefreshSection.LIVE, RefreshSection.MOVIES, RefreshSection.EPG).inOrder()
        assertThat(plan(type = ProviderType.JELLYFIN).sections)
            .containsExactly(RefreshSection.MOVIES, RefreshSection.SERIES).inOrder()
        assertThat(plan(unifiedVod = true).sections)
            .containsExactly(RefreshSection.LIVE, RefreshSection.MOVIES, RefreshSection.EPG).inOrder()
    }

    @Test
    fun `sections switched off in the settings are not planned`() {
        val settings = AutomaticSyncSettings(live = false, series = false, epg = false)

        assertThat(plan(settings = settings).sections).containsExactly(RefreshSection.MOVIES)
    }

    @Test
    fun `intervals are clamped to one hour to one week`() {
        val tooShort = AutomaticSyncSettings(catalogHours = 0, epgHours = -5)
        val tooLong = AutomaticSyncSettings(catalogHours = 10_000, epgHours = 10_000)
        val synced = fresh().copy(
            lastLiveSuccess = now - 2 * hour,
            lastMovieSuccess = now,
            lastSeriesSuccess = now,
            lastEpgSuccess = now - 2 * hour
        )

        assertThat(plan(metadata = synced, settings = tooShort).sections)
            .containsExactly(RefreshSection.LIVE, RefreshSection.EPG).inOrder()
        assertThat(plan(metadata = synced, settings = tooLong).sections).isEmpty()
        assertThat(plan(metadata = synced, settings = tooLong).nextDueAt).isEqualTo(now - 2 * hour + 168 * hour)
    }

    // ── guide window cursor ────────────────────────────────────────

    @Test
    fun `a single window always completes the cycle`() {
        val cursor = StalkerGuideWindowCursor()

        repeat(3) {
            val window = cursor.next(providerId = 7L, windowCount = 1, now = 0L)
            assertThat(window.index).isEqualTo(0)
            assertThat(window.completesCycle).isTrue()
        }
    }

    @Test
    fun `a window count of zero or less is rejected`() {
        val cursor = StalkerGuideWindowCursor()

        assertThat(runCatching { cursor.next(7L, 0, 0L) }.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(runCatching { cursor.next(7L, -2, 0L) }.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `a clock before the epoch still seeds a valid window`() {
        val cursor = StalkerGuideWindowCursor()

        val first = cursor.next(providerId = 7L, windowCount = 5, now = -3L * hour)

        assertThat(first.index).isEqualTo(2)
        assertThat(cursor.next(providerId = 7L, windowCount = 5, now = 0L).index).isEqualTo(3)
    }

    @Test
    fun `growing lineup keeps rotating inside the new range`() {
        val cursor = StalkerGuideWindowCursor()
        cursor.next(providerId = 7L, windowCount = 2, now = 0L)

        val indexes = (1..6).map { cursor.next(providerId = 7L, windowCount = 4, now = 0L).index }

        assertThat(indexes.all { it in 0..3 }).isTrue()
        assertThat(indexes.toSet()).containsExactly(0, 1, 2, 3)
    }

    @Test
    fun `concurrent callers share one rotation without losing or repeating a step`() {
        val cursor = StalkerGuideWindowCursor()
        val threads = 8
        val callsPerThread = 100
        val windowCount = 7
        val indexCounts = Array(windowCount) { AtomicInteger() }
        val cycles = AtomicInteger()
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val executor = Executors.newFixedThreadPool(threads)

        repeat(threads) {
            executor.execute {
                start.await()
                repeat(callsPerThread) {
                    val window = cursor.next(providerId = 7L, windowCount = windowCount, now = 0L)
                    indexCounts[window.index].incrementAndGet()
                    if (window.completesCycle) cycles.incrementAndGet()
                }
                done.countDown()
            }
        }
        start.countDown()
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue()
        executor.shutdownNow()

        val total = threads * callsPerThread
        assertThat(indexCounts.sumOf { it.get() }).isEqualTo(total)
        assertThat(cycles.get()).isEqualTo(total / windowCount)
        val counts = indexCounts.map { it.get() }
        assertThat(counts.maxOrNull()!! - counts.minOrNull()!!).isAtMost(1)
    }
}
