package com.streamvault.data.repository

import com.streamvault.data.local.dao.FoldedSearchDao
import com.streamvault.data.local.dao.SearchHitEntity
import com.streamvault.data.local.dao.SearchIndexFillDao
import com.streamvault.data.local.dao.VodLabelNames
import com.streamvault.data.util.containsCjk
import com.streamvault.data.util.requiresNormalizedSearch
import com.streamvault.data.util.toFoldedFtsQuery
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.util.SearchIndexText
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile

/** Ranked ids from the folded search indexes, usable once the background fill is complete. */
@Singleton
class FoldedCatalogSearch @Inject constructor(
    private val dao: FoldedSearchDao,
    private val fillDao: SearchIndexFillDao
) {
    /** False until the index is complete, then true, then the flow ends: a ready index stays ready. */
    val ready: Flow<Boolean> = fillDao.observe()
        .map { it == null }
        .distinctUntilChanged()
        .transformWhile { ready ->
            emit(ready)
            !ready
        }

    suspend fun isReady(): Boolean = fillDao.get() == null

    /** Runs [before] until the index is complete, then [after] in its place. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun <T> whenReady(before: () -> Flow<T>, after: () -> Flow<T>): Flow<T> =
        ready.flatMapLatest { if (it) after() else before() }

    fun channelIds(providerId: Long, categoryId: Long?, query: String, limit: Int): Flow<List<Long>> {
        val match = query.toFoldedFtsQuery() ?: return flowOf(emptyList())
        return dao.channelIds(providerId, categoryId, match, SearchIndexText.fold(query), limit)
    }

    fun movieIds(
        providerId: Long, categoryId: Long?, query: String, limit: Int, offset: Int = 0, includeProtected: Boolean = true
    ): Flow<List<Long>> {
        val match = query.toFoldedFtsQuery() ?: return flowOf(emptyList())
        return dao.movieIds(providerId, categoryId, match, SearchIndexText.fold(query), includeProtected, limit, offset)
    }

    fun seriesIds(
        providerId: Long, categoryId: Long?, query: String, limit: Int, offset: Int = 0, includeProtected: Boolean = true
    ): Flow<List<Long>> {
        val match = query.toFoldedFtsQuery() ?: return flowOf(emptyList())
        return dao.seriesIds(providerId, categoryId, match, SearchIndexText.fold(query), includeProtected, limit, offset)
    }

    /** Channels with the text inside a word of the name, or in the group or category name. */
    suspend fun channelIdsContaining(providerId: Long, categoryId: Long?, query: String, limit: Int): List<Long> {
        val folded = SearchIndexText.fold(query).ifEmpty { return emptyList() }
        val groups = dao.channelGroupNames(providerId)
            .flatMap { listOfNotNull(it.groupTitle, it.categoryName) }
            .distinct()
            .filter { folded in SearchIndexText.fold(it) }
            .take(MAX_GROUP_NAMES)
        return dao.channelIdsContaining(providerId, categoryId, folded, groups, limit)
    }

    /** One page of [movieIds], or of [movieFallbackIds] when no title matches at all. */
    suspend fun moviePage(
        providerId: Long, categoryId: Long?, query: String, limit: Int, offset: Int, includeProtected: Boolean,
        hasVisible: suspend (List<Long>) -> Boolean = { it.isNotEmpty() }
    ): List<Long> = firstTierWithMatches(
        limit, offset, hasVisible,
        { size, from -> movieIds(providerId, categoryId, query, size, from, includeProtected).first() },
        { size, from -> movieFallbackIds(providerId, categoryId, query, size, from, includeProtected, hasVisible) }
    )

    /** For a query without a title match: text inside a word of the title, else a genre or category name. */
    suspend fun movieFallbackIds(
        providerId: Long, categoryId: Long?, query: String, limit: Int, offset: Int = 0, includeProtected: Boolean = true,
        hasVisible: suspend (List<Long>) -> Boolean = { it.isNotEmpty() }
    ): List<Long> {
        if (!searchesBeyondTitleWords(query)) return emptyList()
        val folded = SearchIndexText.fold(query)
        return firstTierWithMatches(
            limit, offset, hasVisible,
            { size, from -> dao.movieIdsContaining(providerId, categoryId, folded, includeProtected, size, from) },
            { size, from ->
                val labels = matchingLabels(dao.movieLabelNames(providerId), folded)
                if (labels == null) emptyList()
                else dao.movieIdsLabelled(providerId, categoryId, labels, includeProtected, size, from)
            }
        )
    }

    /** One page of [seriesIds], or of [seriesFallbackIds] when no title matches at all. */
    suspend fun seriesPage(
        providerId: Long, categoryId: Long?, query: String, limit: Int, offset: Int, includeProtected: Boolean,
        hasVisible: suspend (List<Long>) -> Boolean = { it.isNotEmpty() }
    ): List<Long> = firstTierWithMatches(
        limit, offset, hasVisible,
        { size, from -> seriesIds(providerId, categoryId, query, size, from, includeProtected).first() },
        { size, from -> seriesFallbackIds(providerId, categoryId, query, size, from, includeProtected, hasVisible) }
    )

    /** For a query without a title match: text inside a word of the title, else a genre or category name. */
    suspend fun seriesFallbackIds(
        providerId: Long, categoryId: Long?, query: String, limit: Int, offset: Int = 0, includeProtected: Boolean = true,
        hasVisible: suspend (List<Long>) -> Boolean = { it.isNotEmpty() }
    ): List<Long> {
        if (!searchesBeyondTitleWords(query)) return emptyList()
        val folded = SearchIndexText.fold(query)
        return firstTierWithMatches(
            limit, offset, hasVisible,
            { size, from -> dao.seriesIdsContaining(providerId, categoryId, folded, includeProtected, size, from) },
            { size, from ->
                val labels = matchingLabels(dao.seriesLabelNames(providerId), folded)
                if (labels == null) emptyList()
                else dao.seriesIdsLabelled(providerId, categoryId, labels, includeProtected, size, from)
            }
        )
    }

    /** The rows of [ids] of one [type] with what decides whether they may be shown, in any order. */
    suspend fun hits(type: ContentType, ids: List<Long>): List<SearchHitEntity> =
        ids.chunked(ChannelSearchFallback.ID_CHUNK_SIZE).flatMap { chunk ->
            when (type) {
                ContentType.LIVE -> dao.channelHits(chunk)
                ContentType.MOVIE -> dao.movieHits(chunk)
                else -> dao.seriesHits(chunk)
            }
        }

    /**
     * True for the scripts whose movie and series searches also looked inside words, genres and categories before
     * the folded index existed. Latin searches match title words only, in the old index as in this one.
     */
    fun searchesBeyondTitleWords(query: String): Boolean =
        SearchIndexText.fold(query).isNotEmpty() && (query.containsCjk() || query.requiresNormalizedSearch())

    /** The genre and category values that contain [folded], as one argument for the query. Null when none does. */
    private fun matchingLabels(names: List<VodLabelNames>, folded: String): String? = names
        .flatMap { listOfNotNull(it.genre, it.categoryName) }
        .distinct()
        .filter { folded in SearchIndexText.fold(it) }
        .takeIf { it.isNotEmpty() }
        ?.joinToString(LABEL_SEPARATOR, prefix = LABEL_SEPARATOR, postfix = LABEL_SEPARATOR)

    /**
     * A page of the first of [tiers] that has any match, and one that can be shown: a tier read to its end with only
     * hidden matches counts as none. A page past its end is empty, not a page of the next one.
     */
    private suspend fun firstTierWithMatches(
        limit: Int, offset: Int, hasVisible: suspend (List<Long>) -> Boolean, vararg tiers: suspend (limit: Int, offset: Int) -> List<Long>
    ): List<Long> {
        for (tier in tiers) {
            val page = tier(limit, offset)
            if (page.size >= limit || hasVisible(page) || (offset > 0 && tier(1, 0).isNotEmpty())) return page
        }
        return emptyList()
    }

    private companion object {
        /** Below SQLite's 999 bound arguments; the list is bound twice. */
        const val MAX_GROUP_NAMES = 450

        /** A control character that no genre or category name has; `char(31)` in the queries. */
        const val LABEL_SEPARATOR = "\u001F"
    }
}

/** Loads [ids] in chunks that fit SQLite's argument limit and keeps their order. */
internal suspend fun <R> loadInOrder(ids: List<Long>, rowId: (R) -> Long, load: suspend (List<Long>) -> List<R>): List<R> {
    val rows = ids.chunked(ChannelSearchFallback.ID_CHUNK_SIZE).flatMap { load(it) }.associateBy(rowId)
    return ids.mapNotNull(rows::get)
}
