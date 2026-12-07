package com.streamvault.data.local.dao

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

/**
 * SQLite before 3.32 (Android 7-10, our minSdk 25) caps bound variables at 999 per statement.
 * Any `IN (:ids)` query whose list is not provably small must be split with these helpers.
 * 900 leaves room for the other bound arguments of the same statement.
 */
const val SQL_IN_CHUNK_SIZE = 900

/** Runs [query] once per chunk of at most [SQL_IN_CHUNK_SIZE] ids and flattens the rows in chunk order. */
suspend fun <K, T> chunkedQuery(ids: List<K>, query: suspend (List<K>) -> List<T>): List<T> {
    if (ids.isEmpty()) return emptyList()
    if (ids.size <= SQL_IN_CHUNK_SIZE) return query(ids)
    val result = ArrayList<T>()
    for (chunk in ids.chunked(SQL_IN_CHUNK_SIZE)) {
        result += query(chunk)
    }
    return result
}

/** Runs a write [statement] per chunk and sums the affected row counts. Call inside the caller's transaction. */
suspend fun <K> chunkedUpdate(ids: List<K>, statement: suspend (List<K>) -> Int): Int {
    if (ids.isEmpty()) return 0
    var total = 0
    for (chunk in ids.chunked(SQL_IN_CHUNK_SIZE)) {
        total += statement(chunk)
    }
    return total
}

/** Runs a write [statement] per chunk of ids. Call inside the caller's transaction. */
suspend fun <K> chunkedExecute(ids: List<K>, statement: suspend (List<K>) -> Unit) {
    for (chunk in ids.chunked(SQL_IN_CHUNK_SIZE)) {
        statement(chunk)
    }
}

/**
 * Splits [ids] into chunks, combines the per-chunk flows and flattens them. Emits an empty list
 * without querying for no ids. SQL `ORDER BY` only holds inside one chunk, so pass [comparator]
 * when callers rely on a global order across the whole id set.
 */
fun <K, T> observeChunked(
    ids: List<K>,
    comparator: Comparator<T>? = null,
    query: (List<K>) -> Flow<List<T>>
): Flow<List<T>> {
    if (ids.isEmpty()) return flowOf(emptyList())
    val chunks = ids.chunked(SQL_IN_CHUNK_SIZE)
    if (chunks.size == 1) return query(chunks.single())
    return combine(chunks.map(query)) { parts ->
        val merged = parts.flatMap { it }
        if (comparator != null) merged.sortedWith(comparator) else merged
    }
}
