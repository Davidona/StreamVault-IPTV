package com.streamvault.feature.catalog.presentation.vod

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/** How many times its own size a shelf may read before it is left short. */
private const val MAX_SHELF_READ_FACTOR = 64

/**
 * The first [size] rows of [source] that [keep] allows. [source] takes a row limit; while left-out titles leave the
 * shelf short it is read again with a larger one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> filledShelf(
    size: Int,
    keep: (T) -> Boolean,
    limit: Int = size,
    source: (limit: Int) -> Flow<List<T>>
): Flow<List<T>> = source(limit).flatMapLatest { rows ->
    val kept = rows.filter(keep)
    if (kept.size >= size || kept.size == rows.size || limit >= size * MAX_SHELF_READ_FACTOR) {
        flowOf(kept.take(size))
    } else {
        filledShelf(size, keep, limit * 4, source)
    }
}

/** The first [limit] titles of [ids], in that order, that are [visible]; [load] reads one batch of them. */
internal suspend fun <T> firstVisibleByIds(
    ids: List<Long>,
    limit: Int,
    idOf: (T) -> Long,
    visible: (T) -> Boolean,
    load: suspend (List<Long>) -> List<T>
): List<T> {
    val found = mutableListOf<T>()
    for (batch in ids.chunked(limit)) {
        val rows = load(batch).filter(visible).associateBy(idOf)
        found += batch.mapNotNull(rows::get)
        if (found.size >= limit) break
    }
    return found.take(limit)
}
