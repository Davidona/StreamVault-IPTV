package com.streamvault.data.repository

import android.database.sqlite.SQLiteException
import com.streamvault.data.util.requiresNormalizedSearch
import com.streamvault.domain.util.SearchTextNormalizer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/**
 * Upper bound on candidate rows the normalized fallback inspects for Arabic/Greek/Cyrillic/Hebrew
 * queries. FTS (exact spelling) is the first pass over the whole catalog; this bounds the extra
 * variant-unifying pass so one keystroke cannot normalize every row of a 270k-item provider.
 */
internal const val SCRIPT_FALLBACK_MAX_SCAN_ROWS = 30_000

/** Scan budget of the normalized fallback for [query]: bounded for scripts that skip the FTS variant match, else unbounded. */
internal fun normalizedFallbackScanBudget(query: String): Int =
    if (query.requiresNormalizedSearch()) SCRIPT_FALLBACK_MAX_SCAN_ROWS else Int.MAX_VALUE

/**
 * Search for scripts whose spelling variants FTS cannot unify: the FTS rows (exact spelling, whole
 * catalog) come first and are emitted immediately, then the bounded normalized fallback adds the
 * variant matches that FTS missed. One-shot, like the fallback itself.
 */
internal fun <R> ftsThenBoundedNormalizedSearch(
    source: Flow<List<R>>,
    fallback: () -> Flow<List<R>>,
    rowId: (R) -> Long,
    onFtsError: (SQLiteException) -> Unit
): Flow<List<R>> = flow {
    val ftsRows = try {
        source.first()
    } catch (error: SQLiteException) {
        onFtsError(error)
        emptyList()
    }
    if (ftsRows.isNotEmpty()) emit(ftsRows)
    val extra = fallback().first()
    val merged = (ftsRows + extra).distinctBy(rowId)
    if (merged.size != ftsRows.size || ftsRows.isEmpty()) emit(merged)
}

/**
 * Shared keyset scan for the normalized movie/series search fallback (see [ChannelSearchFallback] for
 * the channel variant). Walks candidates in primary key order using a cheap projection, keeps the best
 * [limit] by "name, then id", and loads full rows only for those ids, preserving ranking order.
 */
internal suspend fun <C, R> keysetSearchFallback(
    query: String,
    limit: Int,
    pageSize: Int,
    candidateId: (C) -> Long,
    candidateName: (C) -> String,
    candidateTexts: (C) -> List<String?>,
    fetchCandidates: suspend (lastId: Long, limit: Int) -> List<C>,
    fetchRows: suspend (ids: List<Long>) -> List<R>,
    rowId: (R) -> Long
): List<R> {
    val foldedQuery = SearchTextNormalizer.normalize(query)
    if (foldedQuery.isBlank() || limit <= 0) return emptyList()

    val matches = sortedSetOf(compareBy<C> { candidateName(it) }.thenBy { candidateId(it) })
    var lastId = Long.MIN_VALUE
    var scanned = 0
    val scanBudget = normalizedFallbackScanBudget(query)
    while (scanned < scanBudget) {
        val page = fetchCandidates(lastId, pageSize)
        if (page.isEmpty()) break
        scanned += page.size
        page.forEach { candidate ->
            val matchesQuery = candidateTexts(candidate)
                .any { it != null && SearchTextNormalizer.normalize(it).contains(foldedQuery) }
            if (matchesQuery) {
                matches += candidate
                if (matches.size > limit) matches.remove(matches.last())
            }
        }
        lastId = candidateId(page.last())
        if (page.size < pageSize) break
    }
    if (matches.isEmpty()) return emptyList()

    val orderedIds = matches.map(candidateId)
    val rowsById = HashMap<Long, R>(orderedIds.size)
    orderedIds.chunked(ChannelSearchFallback.ID_CHUNK_SIZE).forEach { chunk ->
        fetchRows(chunk).forEach { rowsById.putIfAbsent(rowId(it), it) }
    }
    return orderedIds.mapNotNull(rowsById::get)
}
