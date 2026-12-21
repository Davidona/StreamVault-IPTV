package com.streamvault.feature.live.home

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.repository.ChannelRepository
import org.junit.Test

class FallbackLiveCategoryTest {
    private fun favorites(count: Int) = Category(id = VirtualCategoryIds.FAVORITES, name = "Favorites", count = count)
    private val recent = Category(id = VirtualCategoryIds.RECENT, name = "Recent", count = 3)
    private val all = Category(id = ChannelRepository.ALL_CHANNELS_ID, name = "All", count = 40)
    private val emptyGroup = Category(id = 5L, name = "Empty", count = 0)
    private val sports = Category(id = 7L, name = "Sports", count = 12)

    @Test
    fun `favorites with channels is the first choice`() {
        assertThat(fallbackLiveCategory(listOf(favorites(2), recent, all, sports))?.id)
            .isEqualTo(VirtualCategoryIds.FAVORITES)
    }

    @Test
    fun `empty favorites falls back to all channels`() {
        assertThat(fallbackLiveCategory(listOf(favorites(0), recent, all, sports))?.id)
            .isEqualTo(ChannelRepository.ALL_CHANNELS_ID)
    }

    @Test
    fun `without all channels the first category with channels wins, skipping recent`() {
        assertThat(fallbackLiveCategory(listOf(favorites(0), recent, emptyGroup, sports))?.id).isEqualTo(7L)
    }

    @Test
    fun `nothing has channels keeps the first category`() {
        assertThat(fallbackLiveCategory(listOf(favorites(0), emptyGroup))?.id).isEqualTo(VirtualCategoryIds.FAVORITES)
        assertThat(fallbackLiveCategory(emptyList())).isNull()
    }
}
