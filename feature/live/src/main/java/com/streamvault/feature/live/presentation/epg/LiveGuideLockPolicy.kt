package com.streamvault.feature.live.presentation.epg

import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import kotlin.math.abs

fun isLiveGuideCategoryLocked(category: Category, parentalControlLevel: Int): Boolean =
    parentalControlLevel in 1..2 && (category.isAdult || category.isUserProtected)

fun isLiveGuideCategoryAccessible(
    category: Category,
    parentalControlLevel: Int,
    unlockedCategoryIds: Set<Long>
): Boolean {
    if (!category.isAdult && !category.isUserProtected) {
        return true
    }
    return AdultContentVisibilityPolicy.showInAggregatedSurfaces(parentalControlLevel) ||
        category.id in unlockedCategoryIds
}

fun isLiveGuideChannelLocked(
    channel: Channel,
    categoriesById: Map<Long, Category>,
    parentalControlLevel: Int,
    unlockedCategoryIds: Set<Long> = emptySet()
): Boolean {
    if (parentalControlLevel !in 1..2) {
        return false
    }
    // Unlocking a category opens its channels, as on Live home.
    if (channel.categoryId?.let { abs(it) in unlockedCategoryIds } == true) {
        return false
    }
    val categoryLocked = channel.categoryId
        ?.let(categoriesById::get)
        ?.let { category -> category.isAdult || category.isUserProtected }
        ?: false
    return channel.isAdult || channel.isUserProtected || categoryLocked
}
