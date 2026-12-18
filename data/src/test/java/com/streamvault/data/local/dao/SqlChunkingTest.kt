package com.streamvault.data.local.dao

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SqlChunkingTest {

    @Test
    fun `chunk size leaves room under the 999 variable limit`() {
        assertThat(SQL_IN_CHUNK_SIZE).isEqualTo(900)
    }

    @Test
    fun `chunkedQuery with no ids does not query`() = runTest {
        var calls = 0
        val rows = chunkedQuery(emptyList<Long>()) { calls++; listOf(it.size) }
        assertThat(rows).isEmpty()
        assertThat(calls).isEqualTo(0)
    }

    @Test
    fun `chunkedQuery splits at the chunk boundary and flattens in order`() = runTest {
        for ((count, expectedChunks) in listOf(1 to 1, 900 to 1, 901 to 2, 2_500 to 3)) {
            val ids = (1L..count.toLong()).toList()
            val sizes = mutableListOf<Int>()
            val rows = chunkedQuery(ids) { chunk -> sizes += chunk.size; chunk.map { it * 2 } }
            assertThat(sizes).hasSize(expectedChunks)
            assertThat(sizes.all { it <= SQL_IN_CHUNK_SIZE }).isTrue()
            assertThat(sizes.sum()).isEqualTo(count)
            assertThat(rows).isEqualTo(ids.map { it * 2 })
        }
    }

    @Test
    fun `chunkedUpdate sums affected rows and chunkedExecute covers every id`() = runTest {
        val ids = (1L..2_000L).toList()
        val seen = mutableListOf<Long>()
        val total = chunkedUpdate(ids) { chunk -> assertThat(chunk.size).isAtMost(900); seen += chunk; chunk.size }
        assertThat(total).isEqualTo(2_000)
        assertThat(seen).isEqualTo(ids)
        assertThat(chunkedUpdate(emptyList<Long>()) { 5 }).isEqualTo(0)

        val executed = mutableListOf<Int>()
        chunkedExecute(ids) { executed += it.size }
        assertThat(executed).containsExactly(900, 900, 200).inOrder()
        chunkedExecute(emptyList<Long>()) { error("must not run") }
    }

    @Test
    fun `observeChunked with no ids emits empty without querying`() = runTest {
        var calls = 0
        val rows = observeChunked<Long, String>(emptyList()) { calls++; flowOf(emptyList()) }.first()
        assertThat(rows).isEmpty()
        assertThat(calls).isEqualTo(0)
    }

    @Test
    fun `observeChunked merges every chunk for 1 900 901 and 2500 ids`() = runTest {
        for (count in listOf(1, 900, 901, 2_500)) {
            val ids = (1L..count.toLong()).toList()
            val sizes = mutableListOf<Int>()
            val rows = observeChunked(ids) { chunk -> sizes += chunk.size; flowOf(chunk.map { "row-$it" }) }.first()
            assertThat(sizes.all { it <= SQL_IN_CHUNK_SIZE }).isTrue()
            assertThat(sizes.sum()).isEqualTo(count)
            assertThat(rows).isEqualTo(ids.map { "row-$it" })
        }
    }

    @Test
    fun `observeChunked re-emits merged rows when one chunk flow updates`() = runTest(UnconfinedTestDispatcher()) {
        val ids = (1L..1_000L).toList() // two chunks: 900 + 100
        val chunkFlows = listOf(MutableStateFlow(listOf("a")), MutableStateFlow(listOf("b")))
        var index = 0
        val emissions = mutableListOf<List<String>>()
        val job = launch {
            observeChunked(ids) { chunkFlows[index++] }.collect { emissions += it }
        }

        assertThat(emissions.last()).containsExactly("a", "b").inOrder()
        chunkFlows[1].value = listOf("b2", "c")
        assertThat(emissions.last()).containsExactly("a", "b2", "c").inOrder()
        chunkFlows[0].value = emptyList()
        assertThat(emissions.last()).containsExactly("b2", "c").inOrder()
        job.cancel()
    }

    @Test
    fun `observeChunked applies the comparator across chunks`() = runTest {
        val ids = (1L..1_000L).toList()
        val rows = observeChunked(ids, comparator = compareBy<Long> { it }) { chunk ->
            flowOf(chunk.sortedDescending())
        }.first()
        assertThat(rows).isEqualTo(ids)
    }
}
