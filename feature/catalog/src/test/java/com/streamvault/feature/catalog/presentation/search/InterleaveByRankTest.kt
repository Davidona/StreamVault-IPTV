package com.streamvault.feature.catalog.presentation.search

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class InterleaveByRankTest {
    @Test
    fun largeFirstProviderDoesNotHideTheOthers() {
        val a = (1..10).map { "a$it" }
        val b = listOf("b1", "b2")

        assertThat(interleaveByRank(listOf(a, b), limit = 5))
            .containsExactly("a1", "b1", "a2", "b2", "a3").inOrder()
    }

    @Test
    fun singleProviderKeepsItsOrderUpToTheLimit() {
        assertThat(interleaveByRank(listOf(listOf(1, 2, 3)), limit = 2)).containsExactly(1, 2).inOrder()
    }

    @Test
    fun emptyAndExhaustedListsAreSkipped() {
        assertThat(interleaveByRank(listOf(emptyList(), listOf("b1"), listOf("c1", "c2")), limit = 10))
            .containsExactly("b1", "c1", "c2").inOrder()
    }
}
