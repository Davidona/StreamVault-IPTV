package com.streamvault.data.repository

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class VodRepositoryInClauseChunkingTest {

    @Test
    fun `observeInChunks keeps every query under the SQLite variable limit and merges all rows`() = runTest {
        val ids = (1L..2_500L).toList()
        val chunkSizes = mutableListOf<Int>()

        val rows = observeInChunks(ids) { chunk ->
            chunkSizes += chunk.size
            flowOf(chunk.map { "row-$it" })
        }.first()

        assertThat(chunkSizes.all { it <= MAX_SQL_IN_CLAUSE_IDS }).isTrue()
        assertThat(MAX_SQL_IN_CLAUSE_IDS).isLessThan(999)
        assertThat(chunkSizes.sum()).isEqualTo(ids.size)
        assertThat(rows).hasSize(ids.size)
        assertThat(rows.toSet()).isEqualTo(ids.map { "row-$it" }.toSet())
    }

    @Test
    fun `observeInChunks returns empty list without querying for no ids`() = runTest {
        var queried = false

        val rows = observeInChunks<Long, String>(emptyList()) {
            queried = true
            flowOf(emptyList())
        }.first()

        assertThat(rows).isEmpty()
        assertThat(queried).isFalse()
    }
}
