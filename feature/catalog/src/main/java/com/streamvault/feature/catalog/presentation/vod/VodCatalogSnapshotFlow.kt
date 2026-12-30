package com.streamvault.feature.catalog.presentation.vod

import com.streamvault.domain.model.Category
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transform

/** Categories plus per-category and library counts for one provider, shared by all browse pipelines. */
internal data class VodCountsSnapshot(
    val providerId: Long,
    val categories: List<Category>,
    val categoryCounts: Map<Long, Int>,
    val libraryCount: Int
)

/** Window used to coalesce count updates while a sync is inserting batches. */
internal const val VOD_CATALOG_SNAPSHOT_THROTTLE_MS = 300L

/**
 * Leading + trailing throttle: the first value passes immediately, later values arriving inside the
 * window are conflated to the latest and emitted when the window closes.
 */
internal fun <T> Flow<T>.throttleLatest(windowMs: Long): Flow<T> =
    conflate().transform { value ->
        emit(value)
        delay(windowMs)
    }

@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<Long>.toVodCountsSnapshots(
    categories: (Long) -> Flow<List<Category>>,
    categoryCounts: (Long) -> Flow<Map<Long, Int>>,
    libraryCount: (Long) -> Flow<Int>,
    /** Titles of these categories are left out of the library count, as "Browse all" leaves them out. */
    hiddenCategoryIds: (Long) -> Flow<Set<Long>> = { flowOf(emptySet()) },
    throttleMs: Long = VOD_CATALOG_SNAPSHOT_THROTTLE_MS
): Flow<VodCountsSnapshot> = flatMapLatest { providerId ->
    combine(
        categories(providerId),
        categoryCounts(providerId),
        libraryCount(providerId),
        hiddenCategoryIds(providerId)
    ) { cats, counts, library, hidden ->
        val visible = (library - hidden.sumOf { counts[it] ?: 0 }).coerceAtLeast(0)
        VodCountsSnapshot(providerId, cats, counts, visible)
    }.throttleLatest(throttleMs)
}
