package com.streamvault.app.tvinput

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.repository.ChannelPage
import kotlinx.coroutines.test.runTest
import org.junit.Test

class TvInputSyncPlanningTest {

    private fun provider(id: Long, name: String = "Provider $id") = LegacyProvider(
        id = id,
        name = name,
        type = ProviderType.XTREAM_CODES,
        serverUrl = "https://example$id.com",
        username = "user",
        password = "pass"
    )

    @Test
    fun diff_writesOnlyInsertedChangedAndRemovedRows() {
        val diff = TvChannelDiff(
            mapOf(
                "same" to ExistingTvChannel(id = 1L, providerData = "a"),
                "changed" to ExistingTvChannel(id = 2L, providerData = "old"),
                "removed" to ExistingTvChannel(id = 3L, providerData = "x")
            )
        )

        assertThat(diff.classify("same", "a")).isEqualTo(TvChannelSyncAction.Unchanged)
        assertThat(diff.classify("changed", "new")).isEqualTo(TvChannelSyncAction.Update(2L))
        assertThat(diff.classify("added", "b")).isEqualTo(TvChannelSyncAction.Insert)
        assertThat(diff.staleRowIds()).containsExactly(3L)
    }

    @Test
    fun diff_treatsARepeatedKeyAcrossPagesAsDuplicateNotAsANewInsert() {
        val diff = TvChannelDiff(mapOf("k" to ExistingTvChannel(id = 9L, providerData = "a")))

        assertThat(diff.classify("k", "a")).isEqualTo(TvChannelSyncAction.Unchanged)
        assertThat(diff.classify("k", "a")).isEqualTo(TvChannelSyncAction.Duplicate)
        assertThat(diff.classify("n", "b")).isEqualTo(TvChannelSyncAction.Insert)
        assertThat(diff.classify("n", "b")).isEqualTo(TvChannelSyncAction.Duplicate)
        assertThat(diff.staleRowIds()).isEmpty()
    }

    @Test
    fun paging_walksEveryPageAndKeepsGoingPastPagesEmptiedByFiltering() = runTest {
        val requested = mutableListOf<Pair<Int, Int>>()
        val seen = mutableListOf<Long>()
        // 3 raw rows per page; the second page's rows are all filtered out (locked/hidden).
        val pages = mapOf(
            0 to ChannelPage(listOf(Channel(id = 1, name = "A", providerId = 1), Channel(id = 2, name = "B", providerId = 1)), rawRowCount = 3),
            3 to ChannelPage(emptyList(), rawRowCount = 3),
            6 to ChannelPage(listOf(Channel(id = 7, name = "G", providerId = 1)), rawRowCount = 1)
        )

        forEachTvChannelPage(
            pageSize = 3,
            loadPage = { limit, offset ->
                requested += limit to offset
                pages.getValue(offset)
            }
        ) { page -> seen += page.map(Channel::id) }

        assertThat(requested).containsExactly(3 to 0, 3 to 3, 3 to 6).inOrder()
        assertThat(seen).containsExactly(1L, 2L, 7L).inOrder()
    }

    @Test
    fun paging_stopsAfterOneQueryForAnEmptyCatalogue() = runTest {
        var calls = 0
        var pagesSeen = 0
        forEachTvChannelPage(
            pageSize = 500,
            loadPage = { _, _ -> calls++; ChannelPage(emptyList(), rawRowCount = 0) }
        ) { pagesSeen++ }

        assertThat(calls).isEqualTo(1)
        assertThat(pagesSeen).isEqualTo(0)
    }

    @Test
    fun resolve_followsTheActiveProviderWithoutLoadingTheProviderList() = runTest {
        val active = provider(1)
        var listLoaded = false

        val resolved = resolveTvInputProvider(active, pickedProviderId = null) {
            listLoaded = true
            listOf(provider(2))
        }

        assertThat(resolved).isEqualTo(active)
        assertThat(listLoaded).isFalse()
    }

    @Test
    fun resolve_aPickedProviderOverridesTheActiveOne() = runTest {
        val active = provider(1)
        val picked = provider(2)

        assertThat(resolveTvInputProvider(active, 2L) { listOf(active, picked) }).isEqualTo(picked)
        assertThat(resolveTvInputProvider(null, 2L) { listOf(active, picked) }).isEqualTo(picked)
    }

    @Test
    fun resolve_ignoresAPickThatNoLongerExists() = runTest {
        val active = provider(1)
        val first = provider(3)

        assertThat(resolveTvInputProvider(active, 99L) { listOf(first, active) }).isEqualTo(active)
        assertThat(resolveTvInputProvider(null, 99L) { listOf(first, active) }).isEqualTo(first)
    }

    @Test
    fun resolve_fallsBackToTheFirstProviderWhenNothingIsActiveOrPicked() = runTest {
        val first = provider(1)

        assertThat(resolveTvInputProvider(null, null) { listOf(first, provider(2)) }).isEqualTo(first)
        assertThat(resolveTvInputProvider(null, null) { emptyList() }).isNull()
    }

    @Test
    fun select_followsTheSameOrderAsResolve() {
        val first = provider(1)
        val active = provider(2)
        val picked = provider(3)
        val all = listOf(first, active, picked)

        assertThat(selectTvInputProvider(active, null, all)).isEqualTo(active)
        assertThat(selectTvInputProvider(active, 3L, all)).isEqualTo(picked)
        assertThat(selectTvInputProvider(active, 42L, all)).isEqualTo(active)
        assertThat(selectTvInputProvider(null, 42L, all)).isEqualTo(first)
        assertThat(selectTvInputProvider(null, null, emptyList())).isNull()
    }

    @Test
    fun programCap_isNotUsedUpByProgrammesThatAreAlreadyOver() {
        val programs = (1L..10L).map {
            com.streamvault.domain.model.Program(channelId = "c", title = "$it", startTime = it * 100, endTime = it * 100 + 100)
        }

        val selected = selectTvPrograms(programs.shuffled(), now = 550L, upcomingLimit = 3)

        assertThat(selected.map { it.title }).containsExactly("1", "2", "3", "4", "5", "6", "7").inOrder()
    }
}
