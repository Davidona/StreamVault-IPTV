package com.streamvault.feature.live.home

import com.streamvault.domain.model.Category
import com.streamvault.domain.model.VirtualCategoryIds
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LiveFilterPillsCategoryListTest {
    private val categories = listOf(
        Category(id = VirtualCategoryIds.FAVORITES, name = "Favorites"),
        Category(id = VirtualCategoryIds.RECENT, name = "Recent"),
        Category(id = 7L, name = "Sports")
    )

    @Test
    fun `blank search keeps pill categories out of the list`() {
        assertThat(categories.forCategoryList("").map { it.id }).containsExactly(7L)
    }

    @Test
    fun `active search keeps favorites and recent`() {
        assertThat(categories.forCategoryList("fav")).isEqualTo(categories)
    }
}
