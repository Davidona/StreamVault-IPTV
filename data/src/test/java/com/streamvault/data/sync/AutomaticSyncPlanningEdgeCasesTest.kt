package com.streamvault.data.sync

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderEpgSyncMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.SyncMetadata
import com.streamvault.domain.sync.AutomaticSyncSettings
import com.streamvault.domain.sync.ProviderRefreshPlanner
import com.streamvault.domain.sync.RefreshSection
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
    ) = ProviderRefreshPlanner.plan(type, metadata, settings, now, force, epgAvailable, unifiedVod)

    private fun fresh() = SyncMetadata(
        providerId = 7L,
        lastLiveSuccess = now - hour,
        lastMovieSuccess = now - hour,
        lastSeriesSuccess = now - hour,
        lastEpgSuccess = now - hour
    )

    // ── guide availability ─────────────────────────────────────────

    @Test
    fun `guide work is available for every policy unless the provider guide is skipped`() {
        listOf(ProviderEpgSyncMode.UPFRONT, ProviderEpgSyncMode.BACKGROUND).forEach { mode ->
            GuideSourcePolicy.values().forEach { policy ->
                assertThat(ProviderRefreshPlanner.guideWorkAvailable(mode, policy)).isTrue()
            }
        }
    }

    @Test
    fun `skipping the provider guide keeps guide work only for policies that use external sources`() {
        assertThat(ProviderRefreshPlanner.guideWorkAvailable(ProviderEpgSyncMode.SKIP, GuideSourcePolicy.AUTO)).isTrue()
        assertThat(ProviderRefreshPlanner.guideWorkAvailable(ProviderEpgSyncMode.SKIP, GuideSourcePolicy.EXTERNAL_ONLY)).isTrue()
        assertThat(ProviderRefreshPlanner.guideWorkAvailable(ProviderEpgSyncMode.SKIP, GuideSourcePolicy.PROVIDER_ONLY)).isFalse()
        assertThat(ProviderRefreshPlanner.guideWorkAvailable(ProviderEpgSyncMode.SKIP, GuideSourcePolicy.DISABLED)).isFalse()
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
