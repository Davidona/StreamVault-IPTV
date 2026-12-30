package com.streamvault.data.repository.combined

import com.streamvault.data.local.entity.catalogSortKey
import com.streamvault.data.util.rankSearchResults
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.CombinedCategoryIdentity
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.LibraryBrowseQuery
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.PagedResult
import com.streamvault.domain.model.VodSectionMember
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.util.concurrent.ConcurrentHashMap

/** How the fan-out reads the fields it sorts and labels by, for [com.streamvault.domain.model.Movie] or Series. */
internal class VodItemFields<T>(
    val id: (T) -> Long,
    val name: (T) -> String,
    val rating: (T) -> Float,
    /** Movies: added_at; series: last_modified. The "Library" and "Updated" order. */
    val freshness: (T) -> Long,
    /** "Release" order, the same as each member's own query. */
    val releaseOrder: Comparator<T>,
    val lastWatchedAt: (T) -> Long,
    val categoryId: (T) -> Long?,
)

/**
 * The combined-source side of the Movies and Series repositories (Phase 5 of the combined-sources plan).
 *
 * A [CombinedVodScope] id stands for the enabled members of a combined source, highest priority first. Member
 * categories are listed separately: the name is the identity "Provider › Category" (as split Live categories),
 * shown as the category name with the provider under it, and the id is [CombinedVodScope.categoryId]. Everything
 * else is read from each member through the normal single-provider path ([base] calls) and merged.
 */
internal class CombinedVodFanOut<T>(
    private val profiles: () -> Flow<List<CombinedM3uProfile>>,
    private val providers: () -> Flow<List<LegacyProvider>>,
    private val fields: VodItemFields<T>,
) {
    /** Combined category id to (member provider id, member category id), filled as categories are listed. */
    private val bindings = ConcurrentHashMap<Long, Pair<Long, Long>>()

    fun members(scopeId: Long): Flow<List<VodSectionMember>> {
        val profileId = CombinedVodScope.profileIdOf(scopeId) ?: return flowOf(emptyList())
        return combine(profiles(), providers()) { profiles, providers ->
            val byId = providers.associateBy(LegacyProvider::id)
            profiles.firstOrNull { it.id == profileId }
                ?.members.orEmpty()
                .filter { it.enabled }
                .sortedBy { it.priority }
                .mapNotNull { member -> byId[member.providerId]?.let { VodSectionMember(it.id, it.name, it.type) } }
        }.distinctUntilChanged()
    }

    /** Applies [block] to every member's flow and combines the results in member order. */
    private fun <R> perMember(scopeId: Long, block: (VodSectionMember) -> Flow<R>): Flow<List<Pair<VodSectionMember, R>>> =
        members(scopeId).flatMapLatest { members ->
            if (members.isEmpty()) flowOf(emptyList())
            else combine(members.map { member -> block(member).map { member to it } }) { it.toList() }
        }

    fun categories(scopeId: Long, base: (Long) -> Flow<List<Category>>): Flow<List<Category>> =
        perMember(scopeId) { member -> base(member.providerId) }.map { perMember ->
            perMember.flatMap { (member, categories) ->
                categories.filterNot { it.isVirtual }.map { category -> toCombined(member, category) }
            }
        }

    private fun toCombined(member: VodSectionMember, category: Category): Category {
        val id = CombinedVodScope.categoryId(member.providerId, category.id)
        bindings[id] = member.providerId to category.id
        val ownName = category.displayName ?: category.name
        return category.copy(
            id = id,
            roomId = id,
            // Identity, as split Live categories; lists show displayName with the provider under it.
            name = CombinedCategoryIdentity.effectiveName(
                mergeLiveCategories = false,
                providerName = member.providerName,
                categoryName = ownName
            ),
            displayName = ownName,
            providerLabel = member.providerName
        )
    }

    /** The member (provider id, category id) behind a combined category id, if its categories were listed. */
    fun memberCategoryOf(categoryId: Long): Pair<Long, Long>? = bindings[categoryId]

    /** The member category behind [categoryId], or null when it is not a category of this scope. */
    suspend fun resolveCategory(scopeId: Long, categoryId: Long, base: (Long) -> Flow<List<Category>>): Pair<Long, Long>? {
        if (!CombinedVodScope.isCategory(categoryId)) return null
        val memberIds = members(scopeId).first().map { it.providerId }.toSet()
        val known = bindings[categoryId] ?: run {
            categories(scopeId, base).first()
            bindings[categoryId]
        }
        return known?.takeIf { it.first in memberIds }
    }

    fun categoryCounts(scopeId: Long, base: (Long) -> Flow<Map<Long, Int>>): Flow<Map<Long, Int>> =
        perMember(scopeId) { member -> base(member.providerId) }.map { perMember ->
            buildMap {
                perMember.forEach { (member, counts) ->
                    counts.forEach { (categoryId, count) ->
                        put(CombinedVodScope.categoryId(member.providerId, categoryId), count)
                    }
                }
            }
        }

    fun sum(scopeId: Long, base: (Long) -> Flow<Int>): Flow<Int> =
        perMember(scopeId) { member -> base(member.providerId) }.map { perMember -> perMember.sumOf { it.second } }

    /** Every member's items, highest-priority member first. */
    fun concat(scopeId: Long, base: (Long) -> Flow<List<T>>): Flow<List<T>> =
        perMember(scopeId) { member -> base(member.providerId) }.map { perMember -> perMember.flatMap { it.second } }

    /** One item from each member in turn, highest priority first, so no member crowds out the others. */
    fun roundRobin(scopeId: Long, limit: Int, base: (Long) -> Flow<List<T>>): Flow<List<T>> =
        perMember(scopeId) { member -> base(member.providerId) }.map { perMember ->
            val lists = perMember.map { it.second }
            buildList {
                var index = 0
                while (size < limit && lists.any { index < it.size }) {
                    lists.forEach { list -> if (index < list.size && size < limit) add(list[index]) }
                    index++
                }
            }
        }

    /** The best [limit] items across members by [comparator]. */
    fun top(scopeId: Long, limit: Int, comparator: Comparator<T>, base: (Long) -> Flow<List<T>>): Flow<List<T>> =
        concat(scopeId, base).map { items -> items.sortedWith(comparator).take(limit) }

    /** [base] per member with the member's own category ids taken out of [combinedCategoryIds]. */
    fun <R> withMemberCategories(
        scopeId: Long,
        combinedCategoryIds: Collection<Long>,
        categories: (Long) -> Flow<List<Category>>,
        base: (providerId: Long, memberCategoryIds: List<Long>) -> Flow<R>,
    ): Flow<List<Pair<Long, R>>> = flow {
        val resolved = combinedCategoryIds.mapNotNull { id -> resolveCategory(scopeId, id, categories) }
        val byMember = resolved.groupBy({ it.first }, { it.second })
        emit(byMember)
    }.flatMapLatest { byMember ->
        perMember(scopeId) { member -> base(member.providerId, byMember[member.providerId].orEmpty()) }
            .map { perMember -> perMember.map { (member, value) -> member.providerId to value } }
    }

    fun previewRows(
        scopeId: Long,
        combinedCategoryIds: List<Long>,
        categories: (Long) -> Flow<List<Category>>,
        base: (providerId: Long, memberCategoryIds: List<Long>) -> Flow<Map<Long?, List<T>>>,
    ): Flow<Map<Long?, List<T>>> =
        withMemberCategories(scopeId, combinedCategoryIds, categories) { providerId, memberIds ->
            if (memberIds.isEmpty()) flowOf(emptyMap()) else base(providerId, memberIds)
        }.map { perMember ->
            buildMap {
                perMember.forEach { (providerId, rows) ->
                    rows.forEach { (categoryId, items) ->
                        if (categoryId != null) put(CombinedVodScope.categoryId(providerId, categoryId), items)
                    }
                }
            }
        }

    /**
     * One page of a combined browse. A category belongs to one member, so its page comes from that member. "All"
     * takes each member's first `offset + limit` items (the single-provider path already reads that many) and merges
     * them in the sort's own order.
     */
    suspend fun browse(
        query: LibraryBrowseQuery,
        categories: (Long) -> Flow<List<Category>>,
        base: (LibraryBrowseQuery) -> Flow<PagedResult<T>>,
        /** Combined category ids hidden in this source; each member's page and count leave its own out. */
        hiddenCombinedIds: Set<Long> = emptySet(),
        /** For items that do not carry their own watch time. */
        lastWatchedAt: (T) -> Long = fields.lastWatchedAt,
    ): PagedResult<T> {
        val scopeId = query.providerId
        val categoryId = query.categoryId
        if (categoryId != null) {
            val (providerId, memberCategoryId) = resolveCategory(scopeId, categoryId, categories)
                ?: return PagedResult(emptyList(), 0, query.offset, query.limit)
            return base(query.copy(providerId = providerId, categoryId = memberCategoryId)).first()
        }
        val members = members(scopeId).first()
        if (members.isEmpty()) return PagedResult(emptyList(), 0, query.offset, query.limit)
        val window = query.offset + query.limit
        // A hidden id is only known once its category was listed.
        if (hiddenCombinedIds.any { memberCategoryOf(it) == null }) categories(scopeId, categories).first()
        val pages = coroutineScope {
            members.map { member ->
                val memberQuery = query.copy(
                    providerId = member.providerId,
                    offset = 0,
                    limit = window,
                    excludedCategoryIds = hiddenFor(scopeId, hiddenCombinedIds, member.providerId)
                )
                async { base(memberQuery).first() }
            }.awaitAll()
        }
        val merged = merge(query, pages.flatMap { it.items }, lastWatchedAt)
        return PagedResult(
            items = merged.drop(query.offset).take(query.limit),
            totalCount = pages.sumOf { it.totalCount },
            offset = query.offset,
            limit = query.limit,
            hasMoreRemote = pages.any { it.hasMoreRemote }
        )
    }

    /** Merges member results in the order each member's query used. */
    private fun merge(query: LibraryBrowseQuery, items: List<T>, lastWatchedAt: (T) -> Long): List<T> {
        if (query.searchQuery.isNotBlank() && query.sortBy == LibrarySortBy.LIBRARY) {
            return items.rankSearchResults(query.searchQuery, fields.name)
        }
        return items.sortedWith(comparatorFor(query.sortBy, query.filterBy.type, lastWatchedAt))
    }

    /** The order of a member's own query, see VodLibraryQuery: the chosen sort first, the filter only for "Library". */
    fun comparatorFor(
        sortBy: LibrarySortBy,
        filter: LibraryFilterType = LibraryFilterType.ALL,
        lastWatchedAt: (T) -> Long = fields.lastWatchedAt,
    ): Comparator<T> {
        val tieBreak = compareBy(fields.name).thenBy(fields.id)
        // As the sort_name column.
        val byTitle = compareBy<T> { catalogSortKey(fields.name(it)) }.thenBy(fields.id)
        val byFreshness = compareByDescending(fields.freshness).then(tieBreak)
        val byRating = compareByDescending(fields.rating).then(tieBreak)
        return when (sortBy) {
            LibrarySortBy.LIBRARY -> when (filter) {
                LibraryFilterType.TOP_RATED -> byRating
                LibraryFilterType.ALL, LibraryFilterType.RECENTLY_UPDATED -> byFreshness
                else -> byTitle
            }
            LibrarySortBy.TITLE -> byTitle
            LibrarySortBy.RELEASE -> fields.releaseOrder.then(tieBreak)
            LibrarySortBy.UPDATED -> byFreshness
            LibrarySortBy.RATING -> byRating
            LibrarySortBy.WATCH_COUNT -> compareByDescending(lastWatchedAt).then(tieBreak)
        }
    }

    /** [hiddenCombinedIds] as each member's own hidden category ids. */
    fun hiddenFor(scopeId: Long, hiddenCombinedIds: Set<Long>, providerId: Long): Set<Long> =
        hiddenCombinedIds.mapNotNull { id -> bindings[id]?.takeIf { it.first == providerId }?.second }.toSet()
}
