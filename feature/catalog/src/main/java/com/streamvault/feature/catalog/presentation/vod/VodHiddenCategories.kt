package com.streamvault.feature.catalog.presentation.vod

import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * The hidden categories of the source a Movies or Series screen browses. A combined source hides its own
 * (combined ids) and whatever each member provider hides, mapped to combined ids too.
 */
internal fun PreferencesRepository.observeHiddenVodCategoryIds(
    sourceId: Long,
    memberProviderIds: List<Long>,
    type: ContentType
): Flow<Set<Long>> {
    val own = getHiddenCategoryIds(sourceId, type)
    if (!CombinedVodScope.isScope(sourceId)) return own
    val members = memberProviderIds.map { providerId ->
        getHiddenCategoryIds(providerId, type).map { ids ->
            ids.mapTo(mutableSetOf()) { CombinedVodScope.categoryId(providerId, it) }
        }
    }
    return combine(listOf(own) + members) { sets -> sets.flatMapTo(mutableSetOf<Long>()) { it } }
}

/**
 * Whether a title of [providerId] is in a hidden category. Titles keep their provider's own category id, while a
 * combined source hides combined ids.
 */
internal fun isInHiddenCategory(providerId: Long, categoryId: Long?, hiddenCategoryIds: Set<Long>): Boolean =
    categoryId != null && (
        categoryId in hiddenCategoryIds ||
            CombinedVodScope.categoryId(providerId, categoryId) in hiddenCategoryIds
        )
