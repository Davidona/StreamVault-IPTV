package com.streamvault.data.local

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.local.entity.catalogSortKey
import org.junit.Test

class CatalogSortKeyTest {

    @Test
    fun `accented and lowercase titles sort among their base letters`() {
        val sorted = listOf("Zorro", "Élite", "avatar", "Zoo", "Ångström").sortedBy(::catalogSortKey)
        assertThat(sorted).containsExactly("Ångström", "avatar", "Élite", "Zoo", "Zorro").inOrder()
    }

    @Test
    fun `key is case and diacritic insensitive`() {
        assertThat(catalogSortKey("ÉLITE")).isEqualTo(catalogSortKey("elite"))
        assertThat(catalogSortKey("Élite")).isEqualTo("elite")
    }

    @Test
    fun `non-latin scripts are kept intact`() {
        assertThat(catalogSortKey("Привет")).isEqualTo("привет")
        assertThat(catalogSortKey("映画")).isEqualTo("映画")
    }

    @Test
    fun `surrounding whitespace is ignored`() {
        assertThat(catalogSortKey("  Zorro ")).isEqualTo("zorro")
    }
}
