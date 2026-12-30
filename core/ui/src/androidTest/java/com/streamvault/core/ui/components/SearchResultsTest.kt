package com.streamvault.core.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test

class SearchResultsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun blankQueryShowsAllAndEachListIsPreparedOnce() {
        var items by mutableStateOf(listOf("one", "two"))
        var query by mutableStateOf("")
        var prepared = 0
        var shown = emptyList<String>()
        compose.setContent {
            shown = rememberSearchResults(items, query) { list ->
                prepared++
                { text -> list.filter { text in it } }
            }
        }
        compose.runOnIdle { assertThat(shown).containsExactly("one", "two").inOrder() }

        query = "tw"
        compose.waitUntil(5_000) { shown == listOf("two") }
        query = "o"
        compose.waitUntil(5_000) { shown == listOf("one", "two") }
        query = "on"
        compose.waitUntil(5_000) { shown == listOf("one") }
        assertThat(prepared).isEqualTo(1)

        items = listOf("only", "two")
        compose.waitUntil(5_000) { shown == listOf("only") }
        assertThat(prepared).isEqualTo(2)

        query = " "
        compose.runOnIdle { assertThat(shown).containsExactly("only", "two").inOrder() }
    }
}
