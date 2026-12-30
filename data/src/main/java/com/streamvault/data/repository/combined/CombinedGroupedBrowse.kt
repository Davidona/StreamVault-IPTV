package com.streamvault.data.repository.combined

import com.streamvault.data.local.dao.FavoriteDao
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.repository.VodGroupSlot
import com.streamvault.data.util.VodPresentationSettings
import com.streamvault.data.util.observeVodPresentationSettings
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LibraryBrowseQuery
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.PagedResult
import com.streamvault.domain.model.VodDuplicateConfidence
import com.streamvault.domain.model.VodDuplicateHandlingMode
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.first

/**
 * "All" of a combined source with the same title from several providers shown once (Phase 5, stage C), read from
 * [CombinedVodGroupIndex]. A grouped tile opens one provider's copy: a favourited copy's provider if there is one,
 * otherwise the highest-priority provider's. Its copy picker lists only that provider's copies; the other providers'
 * copies are offered as "Also on" on the detail page. Episodes and progress therefore always belong to one provider.
 *
 * Returns null when the page cannot be read this way (no grouping, a search, a filter or sort the index has no order
 * for, or groups not built yet); the caller then merges the providers' own pages.
 */
internal class CombinedGroupedBrowse<T>(
    private val type: ContentType,
    private val index: CombinedVodGroupIndex,
    private val preferences: PreferencesRepository,
    private val favoriteDao: FavoriteDao,
    private val fanOut: CombinedVodFanOut<T>,
    private val loadByIds: suspend (List<Long>) -> List<T>,
    private val providerOf: (T) -> Long,
    private val idOf: (T) -> Long,
    private val asFavorite: (T) -> T,
    private val present: (List<T>, VodDuplicateConfidence, VodPresentationSettings) -> T,
    /** Lists the scope's categories, so hidden combined category ids can be mapped to member categories. */
    private val listCategories: suspend (Long) -> Unit,
) {
    /**
     * Whether a browse that started at offset 0 was served from the index. Later pages follow the same choice, so a
     * build that finishes mid-scroll cannot shift the list under the user.
     */
    private val servedFromIndex = ConcurrentHashMap<LibraryBrowseQuery, Boolean>()

    fun warmUp(scopeId: Long, memberIds: List<Long>) {
        index.warmUp(CombinedVodScope.profileIdOf(scopeId) ?: return, memberIds, type)
    }

    suspend fun page(query: LibraryBrowseQuery, memberIds: List<Long>, settings: VodPresentationSettings? = null): PagedResult<T>? {
        if (!eligible(query) || memberIds.size < 2) return null
        val presentation = settings ?: preferences.observeVodPresentationSettings().first()
        if (presentation.duplicateHandlingMode == VodDuplicateHandlingMode.SHOW_ALL) return null
        val session = query.copy(offset = 0, limit = 1)
        if (query.offset > 0 && servedFromIndex[session] == false) return null

        val hiddenIds = preferences.getHiddenCategoryIds(query.providerId, type).first()
        if (hiddenIds.any { fanOut.memberCategoryOf(it) == null }) listCategories(query.providerId)
        // Hidden in the combined source, and hidden on the member provider itself.
        val hiddenKeys = hiddenIds
            .mapNotNullTo(mutableSetOf()) { id ->
                fanOut.memberCategoryOf(id)?.let { (provider, category) -> "$provider:$category" }
            }
        memberIds.forEach { memberId ->
            preferences.getHiddenCategoryIds(memberId, type).first().forEach { hiddenKeys += "$memberId:$it" }
        }
        val page = index.page(
            type,
            CombinedGroupPageRequest(
                profileId = CombinedVodScope.profileIdOf(query.providerId) ?: return null,
                providerIds = memberIds,
                hideProtected = preferences.parentalControlLevel.first() >= 3,
                sortBy = query.sortBy.name,
                hiddenCategoryKeys = hiddenKeys,
                includeLikely = presentation.duplicateHandlingMode == VodDuplicateHandlingMode.GROUPED,
                offset = query.offset,
                limit = query.limit
            )
        )
        if (query.offset == 0) servedFromIndex[session] = page != null
        page ?: return null

        val favoriteIds = favoriteDao.getAllByTypeForProviders(memberIds, type.name).first()
            .asSequence().filter { it.groupId == null }.map { it.contentId }.toSet()
        val byId = loadByIds(page.slots.flatMap(VodGroupSlot::memberIds)).associateBy(idOf)
        val priority = memberIds.withIndex().associate { (rank, id) -> id to rank }
        val items = page.slots.mapNotNull { slot ->
            val copies = slot.memberIds.mapNotNull(byId::get)
                .map { if (idOf(it) in favoriteIds) asFavorite(it) else it }
            if (copies.isEmpty()) return@mapNotNull null
            val anyFavorite = copies.any { idOf(it) in favoriteIds }
            val chosenProvider = copies
                .filter { !anyFavorite || idOf(it) in favoriteIds }
                .minBy { priority[providerOf(it)] ?: Int.MAX_VALUE }
                .let(providerOf)
            val ownCopies = copies.filter { providerOf(it) == chosenProvider }
            val tile = if (ownCopies.size > 1 && slot.confidence != null) {
                present(ownCopies, slot.confidence, presentation)
            } else ownCopies.first()
            if (anyFavorite) asFavorite(tile) else tile
        }
        return PagedResult(
            items = items,
            totalCount = page.totalCount,
            offset = query.offset,
            limit = query.limit,
            hasMoreRemote = false
        )
    }

    private fun eligible(query: LibraryBrowseQuery): Boolean =
        CombinedVodScope.isScope(query.providerId) &&
            query.categoryId == null &&
            query.searchQuery.isBlank() &&
            query.filterBy.type == LibraryFilterType.ALL &&
            query.sortBy in INDEXED_SORTS

    private companion object {
        val INDEXED_SORTS = setOf(
            LibrarySortBy.LIBRARY, LibrarySortBy.TITLE, LibrarySortBy.RELEASE, LibrarySortBy.UPDATED, LibrarySortBy.RATING
        )
    }
}
