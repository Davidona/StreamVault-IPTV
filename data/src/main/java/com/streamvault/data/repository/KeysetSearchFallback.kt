package com.streamvault.data.repository

import com.streamvault.domain.util.SearchTextNormalizer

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
    while (true) {
        val page = fetchCandidates(lastId, pageSize)
        if (page.isEmpty()) break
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
