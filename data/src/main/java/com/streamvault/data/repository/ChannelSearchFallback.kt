package com.streamvault.data.repository

import com.streamvault.data.local.dao.ChannelDao
import com.streamvault.data.local.dao.ChannelSearchCandidate
import com.streamvault.data.local.entity.ChannelBrowseEntity
import com.streamvault.data.util.requiresNormalizedSearch
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.util.SearchTextNormalizer

/**
 * Normalized (accent/case folded) substring search used when the FTS index cannot answer.
 *
 * The ranking is "name, then id" over every match, so all candidates must be inspected; what we avoid is
 * the cost per candidate. The scan is a keyset walk over the primary key that reads only the matched
 * columns (no joins, no sort, no OFFSET re-skipping), and the joined presentation row is loaded only for
 * the final, limit-sized set of ids.
 */
internal object ChannelSearchFallback {
    const val PAGE_SIZE = 512
    const val ID_CHUNK_SIZE = 500

    suspend fun search(
        channelDao: ChannelDao,
        providerId: Long,
        categoryId: Long,
        query: String,
        limit: Int,
        pageSize: Int = PAGE_SIZE
    ): List<ChannelBrowseEntity> {
        val foldedQuery = SearchTextNormalizer.normalize(query)
        if (foldedQuery.isBlank() || limit <= 0) return emptyList()

        val matches = sortedSetOf(compareBy<ChannelSearchCandidate> { it.name }.thenBy { it.id })
        var lastId = Long.MIN_VALUE
        var scanned = 0
        val scanBudget = normalizedFallbackScanBudget(query)
        while (scanned < scanBudget) {
            val page = if (categoryId == ChannelRepository.ALL_CHANNELS_ID) {
                channelDao.getSearchCandidatesByProviderAfter(providerId, lastId, pageSize)
            } else {
                channelDao.getSearchCandidatesByCategoryAfter(providerId, categoryId, lastId, pageSize)
            }
            if (page.isEmpty()) break
            scanned += page.size

            page.forEach { candidate ->
                val matchesQuery = sequenceOf(candidate.name, candidate.groupTitle, candidate.categoryName)
                    .filterNotNull()
                    .any { SearchTextNormalizer.normalize(it).contains(foldedQuery) }
                if (matchesQuery) {
                    matches += candidate
                    if (matches.size > limit) matches.remove(matches.last())
                }
            }

            lastId = page.last().id
            if (page.size < pageSize) break
        }
        if (matches.isEmpty()) return emptyList()

        val orderedIds = matches.map { it.id }
        val rowsById = HashMap<Long, ChannelBrowseEntity>(orderedIds.size)
        orderedIds.chunked(ID_CHUNK_SIZE).forEach { chunk ->
            channelDao.getBrowseByIds(providerId, chunk).forEach { rowsById.putIfAbsent(it.id, it) }
        }
        return orderedIds.mapNotNull(rowsById::get)
    }
}
