package com.streamvault.feature.live.home

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.LiveTvQuickFilterVisibilityMode
import com.streamvault.domain.model.VirtualCategoryIds
import org.junit.Test

class LiveFilterPillsTest {
    @Test
    fun onlyFavoritesAndRecentGetTheHeaderOptionsButton() {
        assertThat(isFilterPillCategory(VirtualCategoryIds.FAVORITES)).isTrue()
        assertThat(isFilterPillCategory(VirtualCategoryIds.RECENT)).isTrue()
        assertThat(isFilterPillCategory(7L)).isFalse()
    }

    @Test
    fun quickFiltersButtonFollowsVisibilityMode() {
        assertThat(shouldShowQuickFiltersPill(LiveTvQuickFilterVisibilityMode.HIDE, listOf("Movies"))).isFalse()
        assertThat(shouldShowQuickFiltersPill(LiveTvQuickFilterVisibilityMode.SHOW_WHEN_FILTERS_AVAILABLE, emptyList())).isFalse()
        assertThat(shouldShowQuickFiltersPill(LiveTvQuickFilterVisibilityMode.SHOW_WHEN_FILTERS_AVAILABLE, listOf("Movies"))).isTrue()
        assertThat(shouldShowQuickFiltersPill(LiveTvQuickFilterVisibilityMode.ALWAYS_VISIBLE, emptyList())).isTrue()
    }
}
