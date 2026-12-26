package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VodCatalogSnapshotFlowTest {

    private val category = Category(id = 5L, name = "Action", type = ContentType.MOVIE)

    @Test
    fun `throttleLatest emits the first value immediately and conflates the rest`() = runTest {
        val source = MutableStateFlow(0)
        val seen = mutableListOf<Pair<Long, Int>>()
        val job = launch { source.throttleLatest(300).collect { seen += currentTime to it } }
        runCurrent()
        source.value = 1
        runCurrent()
        source.value = 2
        runCurrent()
        source.value = 3
        advanceTimeBy(299)
        runCurrent()
        assertThat(seen).containsExactly(0L to 0)
        advanceTimeBy(2)
        runCurrent()
        assertThat(seen).containsExactly(0L to 0, 300L to 3).inOrder()
        job.cancel()
    }

    @Test
    fun `snapshots subscribe each upstream once and keep counts live during a sync`() = runTest {
        var categorySubscriptions = 0
        var countSubscriptions = 0
        val counts = MutableStateFlow(mapOf(5L to 1))
        val snapshots = flowOf(7L).toVodCountsSnapshots(
            categories = { flow { categorySubscriptions++; emit(listOf(category)) } },
            categoryCounts = { counts.also { countSubscriptions++ } },
            libraryCount = { flowOf(10) },
            throttleMs = 300L
        )
        val seen = mutableListOf<VodCountsSnapshot>()
        val job = launch { snapshots.collect { seen += it } }
        runCurrent()
        assertThat(seen.single().providerId).isEqualTo(7L)
        assertThat(seen.single().categoryCounts).containsExactly(5L, 1)
        counts.value = mapOf(5L to 100)
        counts.value = mapOf(5L to 500)
        advanceTimeBy(301)
        runCurrent()
        assertThat(seen.last().categoryCounts).containsExactly(5L, 500)
        assertThat(seen.size).isAtMost(3)
        assertThat(categorySubscriptions).isEqualTo(1)
        assertThat(countSubscriptions).isEqualTo(1)
        job.cancel()
    }

    @Test
    fun `browse all count leaves out hidden categories and follows changes`() = runTest {
        val hidden = MutableStateFlow(setOf(5L, 99L))
        val seen = mutableListOf<Int>()
        val snapshots = flowOf(7L).toVodCountsSnapshots(
            categories = { flowOf(listOf(category)) },
            categoryCounts = { flowOf(mapOf(5L to 4, 6L to 6)) },
            libraryCount = { flowOf(10) },
            hiddenCategoryIds = { hidden },
            throttleMs = 300L
        )
        val job = launch { snapshots.collect { seen += it.libraryCount } }
        runCurrent()
        hidden.value = emptySet()
        advanceTimeBy(301)
        runCurrent()
        assertThat(seen).containsExactly(6, 10).inOrder()
        job.cancel()
    }
}
