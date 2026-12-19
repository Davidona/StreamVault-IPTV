package com.streamvault.feature.live.home

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Category
import com.streamvault.domain.repository.ChannelRepository
import org.junit.Test

class LivePhoneShortcutCategoriesTest {

    private val favorites = Category(id = -1L, name = "Favorites", isVirtual = true)
    private val recent = Category(id = -2L, name = "Recent", isVirtual = true)
    private val all = Category(id = ChannelRepository.ALL_CHANNELS_ID, name = "All Channels")
    private val pinnedSports = Category(id = 10L, name = "Sports")
    private val news = Category(id = 11L, name = "News")
    private val movies = Category(id = 12L, name = "Movies")

    @Test
    fun `keeps personal entries and pins in sidebar order and drops other provider categories`() {
        val result = livePhoneShortcutCategories(
            categories = listOf(favorites, recent, all, pinnedSports, news, movies),
            pinnedCategoryIds = setOf(pinnedSports.id),
        )

        assertThat(result).containsExactly(favorites, recent, all, pinnedSports).inOrder()
    }

    @Test
    fun `a thousand provider categories add no chips`() {
        val provider = (1L..1000L).map { Category(id = it, name = "Group $it") }

        val result = livePhoneShortcutCategories(listOf(favorites, all) + provider, pinnedCategoryIds = emptySet())

        assertThat(result).containsExactly(favorites, all).inOrder()
    }
}
