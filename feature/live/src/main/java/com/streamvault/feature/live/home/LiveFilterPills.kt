package com.streamvault.feature.live.home

import com.streamvault.domain.model.LiveTvQuickFilterVisibilityMode
import com.streamvault.domain.model.VirtualCategoryIds

/**
 * Favourites and Recent: rows of the category list whose options also open from the channel header's Options
 * button, since long-pressing the list row is easy to miss.
 */
internal fun isFilterPillCategory(categoryId: Long): Boolean =
    categoryId == VirtualCategoryIds.FAVORITES || categoryId == VirtualCategoryIds.RECENT

/** Whether the Categories header shows the Quick filters button. */
internal fun shouldShowQuickFiltersPill(
    mode: LiveTvQuickFilterVisibilityMode,
    savedFilters: List<String>
): Boolean = when (mode) {
    LiveTvQuickFilterVisibilityMode.HIDE -> false
    LiveTvQuickFilterVisibilityMode.SHOW_WHEN_FILTERS_AVAILABLE -> savedFilters.isNotEmpty()
    LiveTvQuickFilterVisibilityMode.ALWAYS_VISIBLE -> true
}
