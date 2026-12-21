package com.streamvault.feature.live.presentation.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CombinedCategory
import com.streamvault.domain.model.CombinedCategoryBinding
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.repository.ChannelRepository
import org.junit.Test

class LiveGuideCategorySelectionTest {
    private val allChannels = Category(
        id = ChannelRepository.ALL_CHANNELS_ID,
        name = "All channels",
        isVirtual = true
    )
    private val favorites = Category(
        id = VirtualCategoryIds.FAVORITES,
        name = "Favorites",
        isVirtual = true,
        count = 0
    )
    private val general = Category(id = 10L, name = "General")
    private val protected = Category(id = 20L, name = "Protected", isAdult = true)

    @Test
    fun `empty favorite startup falls back to all channels`() {
        assertThat(
            resolveLiveGuideCategorySelection(
                requestedCategoryId = VirtualCategoryIds.FAVORITES,
                categories = listOf(allChannels, favorites, general),
                parentalControlLevel = 0,
                unlockedCategoryIds = emptySet(),
                fallbackFromEmptyFavorites = true
            )
        ).isEqualTo(ChannelRepository.ALL_CHANNELS_ID)
    }

    @Test
    fun `protected selection falls back to accessible category`() {
        assertThat(
            resolveLiveGuideCategorySelection(
                requestedCategoryId = protected.id,
                categories = listOf(allChannels, general, protected),
                parentalControlLevel = 2,
                unlockedCategoryIds = emptySet()
            )
        ).isEqualTo(ChannelRepository.ALL_CHANNELS_ID)
    }

    @Test
    fun `explicitly unlocked protected selection is retained`() {
        assertThat(
            resolveLiveGuideCategorySelection(
                requestedCategoryId = protected.id,
                categories = listOf(allChannels, general, protected),
                parentalControlLevel = 2,
                unlockedCategoryIds = setOf(protected.id)
            )
        ).isEqualTo(protected.id)
    }

    private fun combined(id: Long, vararg bindings: Pair<Long, Long>) = CombinedCategory(
        category = Category(id = id, name = "Combined $id", isAdult = true),
        bindings = bindings.map { (providerId, categoryId) ->
            CombinedCategoryBinding(providerId = providerId, providerName = "P$providerId", categoryId = categoryId)
        }
    )

    @Test
    fun `combined category is unlocked only when every member provider is unlocked`() {
        val adult = combined(-100L, 1L to 7L, 2L to 9L)
        val other = combined(-101L, 1L to 8L)
        val categories = listOf(adult, other)

        assertThat(resolveUnlockedCombinedCategoryIds(categories, emptyMap())).isEmpty()
        assertThat(resolveUnlockedCombinedCategoryIds(categories, mapOf(1L to setOf(7L)))).isEmpty()
        assertThat(resolveUnlockedCombinedCategoryIds(categories, mapOf(1L to setOf(7L), 2L to setOf(9L))))
            .containsExactly(-100L)
    }

    @Test
    fun `unlocked combined category is selectable instead of falling back`() {
        val adult = combined(-100L, 1L to 7L, 2L to 9L)
        val categories = listOf(allChannels, adult.category, general)
        val unlocked = resolveUnlockedCombinedCategoryIds(listOf(adult), mapOf(1L to setOf(7L), 2L to setOf(9L)))

        assertThat(
            resolveLiveGuideCategorySelection(-100L, categories, parentalControlLevel = 2, unlockedCategoryIds = unlocked)
        ).isEqualTo(-100L)
        assertThat(
            resolveLiveGuideCategorySelection(-100L, categories, parentalControlLevel = 2, unlockedCategoryIds = emptySet())
        ).isNotEqualTo(-100L)
    }

    @Test
    fun `combined category without bindings is never unlocked`() {
        assertThat(resolveUnlockedCombinedCategoryIds(listOf(combined(-102L)), mapOf(1L to setOf(1L)))).isEmpty()
    }
}
