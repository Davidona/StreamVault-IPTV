package com.streamvault.domain.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchQueryRulesTest {
    @Test
    fun `blank queries are never searchable`() {
        assertFalse(SearchQueryRules.isSearchable(""))
        assertFalse(SearchQueryRules.isSearchable("   "))
    }

    @Test
    fun `single latin character is below the minimum`() {
        assertFalse(SearchQueryRules.isSearchable("a"))
        assertFalse(SearchQueryRules.isSearchable(" a "))
        assertTrue(SearchQueryRules.isSearchable("ab"))
    }

    @Test
    fun `single cjk character is searchable`() {
        assertTrue(SearchQueryRules.isSearchable("漢"))
        assertTrue(SearchQueryRules.isSearchable("あ"))
        assertTrue(SearchQueryRules.isSearchable("カ"))
        assertTrue(SearchQueryRules.isSearchable("한"))
    }

    @Test
    fun `single cyrillic or digit character is not exempt`() {
        assertFalse(SearchQueryRules.isSearchable("ж"))
        assertFalse(SearchQueryRules.isSearchable("7"))
    }

    @Test
    fun `custom minimum length is honoured`() {
        assertFalse(SearchQueryRules.isSearchable("ab", minLength = 3))
        assertTrue(SearchQueryRules.isSearchable("abc", minLength = 3))
    }
}
