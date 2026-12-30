package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test

class VodVisibleRowsTest {
    /** 100 titles; the first 30 are the ones to leave out. */
    private val titles = (1..100).toList()

    @Test
    fun `a shelf shortened by left-out titles is read further until it is full`() = runBlocking<Unit> {
        val limits = mutableListOf<Int>()

        val shelf = filledShelf<Int>(12, { it > 30 }) { limit -> limits += limit; flowOf(titles.take(limit)) }.first()

        assertThat(shelf).containsExactlyElementsIn(31..42).inOrder()
        assertThat(limits).containsExactly(12, 48).inOrder()
    }

    @Test
    fun `a shelf with nothing left out is read once, also when the library is small`() = runBlocking<Unit> {
        val limits = mutableListOf<Int>()

        val shelf = filledShelf<Int>(12, { true }) { limit -> limits += limit; flowOf(listOf(1, 2)) }.first()

        assertThat(shelf).containsExactly(1, 2)
        assertThat(limits).containsExactly(12)
    }

    @Test
    fun `reading stops when everything is left out`() = runBlocking<Unit> {
        val limits = mutableListOf<Int>()

        val shelf = filledShelf<Int>(12, { false }) { limit -> limits += limit; flowOf(titles.take(limit)) }.first()

        assertThat(shelf).isEmpty()
        assertThat(limits).containsExactly(12, 48, 192, 768).inOrder()
    }

    @Test
    fun `rows picked by id are filled from later ids, in their order`() = runBlocking<Unit> {
        val found = firstVisibleByIds(
            ids = listOf(9, 8, 7, 6, 5, 4).map(Int::toLong),
            limit = 2,
            idOf = { it: Long -> it },
            visible = { it < 8L }
        ) { batch -> batch.reversed() }

        assertThat(found).containsExactly(7L, 6L).inOrder()
    }
}
