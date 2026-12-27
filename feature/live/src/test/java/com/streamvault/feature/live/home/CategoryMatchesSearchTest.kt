package com.streamvault.feature.live.home

import android.content.res.Resources
import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.R
import com.streamvault.domain.model.Category
import com.streamvault.domain.repository.ChannelRepository
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

class CategoryMatchesSearchTest {

    @Test
    fun `empty query matches every category`() {
        assertThat(categoryMatchesSearch("", "Sports", "Sports")).isTrue()
    }

    @Test
    fun `matches the stored name ignoring case`() {
        assertThat(categoryMatchesSearch("spor", "Sports HD", "Sports HD")).isTrue()
    }

    @Test
    fun `matches the shown name when it differs from the stored one`() {
        assertThat(categoryMatchesSearch("favor", "__fav__", "Favorites")).isTrue()
        assertThat(categoryMatchesSearch("المفضلة", "Favorites", "المفضلة")).isTrue()
        assertThat(categoryMatchesSearch("Kategorie 5", "Category 5", "Kategorie 5")).isTrue()
    }

    @Test
    fun `a category is found by its display name`() {
        val category = Category(id = 5L, name = "Category 5", displayName = "Kids")

        assertThat(category.matchesSearch("kid", mock<Resources>())).isTrue()
        assertThat(category.matchesSearch("categ", mock<Resources>())).isTrue()
        assertThat(category.matchesSearch("news", mock<Resources>())).isFalse()
    }

    @Test
    fun `a built-in category is found by its translated name`() {
        val resources = mock<Resources> {
            on { getString(R.string.category_name_all_channels) } doReturn "Alle Kanäle"
        }
        val category = Category(id = ChannelRepository.ALL_CHANNELS_ID, name = "All Channels")

        assertThat(category.matchesSearch("kanäle", resources)).isTrue()
    }

    @Test
    fun `does not match when neither name contains the query`() {
        assertThat(categoryMatchesSearch("news", "Sports HD", "Sports HD")).isFalse()
    }

    @Test
    fun `spelling variants match in either name`() {
        assertThat(categoryMatchesSearch("المفضله", "Favorites", "المفضلة")).isTrue()
        assertThat(categoryMatchesSearch("رياضه", "الرياضة", "Sports")).isTrue()
        assertThat(categoryMatchesSearch("الزمالك", "الأهلي", "الأهلي")).isFalse()
        assertThat(categoryMatchesSearch("\u0640", "الأهلي", "Sports")).isFalse()
    }
}
