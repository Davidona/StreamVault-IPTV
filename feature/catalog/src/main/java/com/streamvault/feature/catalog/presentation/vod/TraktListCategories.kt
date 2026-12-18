package com.streamvault.feature.catalog.presentation.vod

import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktCustomListItem
import com.streamvault.domain.trakt.TraktCustomListItemType
import com.streamvault.domain.trakt.TraktCustomListsState

/** Which kind of library title a browse screen resolves Trakt list entries to. */
enum class TraktListMedia { MOVIE, SERIES }

/** A connected-account custom list offered as a virtual browse category. */
data class TraktListCategory(
    val id: Long,
    val name: String,
    /** Entries of this media kind once the list's items were loaded, 0 before. */
    val count: Int,
) {
    val key: VodCategoryKey get() = VodBrowseDefaults.traktListCategory(id)
}

/** True only while the connected account is the one the custom lists state was loaded for. */
fun traktCustomListsBelongToAccount(account: TraktAccountState, lists: TraktCustomListsState): Boolean =
    account.connected && account.username != null && account.username == lists.accountUsername && lists.connected

/** Entries that count as a title of [media]; season and episode entries stand for their parent show. */
fun TraktCustomListItem.matches(media: TraktListMedia): Boolean = when (media) {
    TraktListMedia.MOVIE -> identity.type == TraktCustomListItemType.MOVIE
    TraktListMedia.SERIES -> identity.type == TraktCustomListItemType.SHOW ||
        identity.type == TraktCustomListItemType.SEASON ||
        identity.type == TraktCustomListItemType.EPISODE
}

/** TMDb ids of [items] for [media] in Trakt order, without duplicates. */
fun traktListTmdbIds(items: List<TraktCustomListItem>, media: TraktListMedia): List<Long> =
    items.asSequence().filter { it.matches(media) }.map { it.identity.tmdbId }.distinct().toList()

/** Category entries for the account's lists in Trakt order; empty when disconnected or mismatched. */
fun traktListCategories(
    account: TraktAccountState,
    lists: TraktCustomListsState,
    media: TraktListMedia,
): List<TraktListCategory> {
    if (!traktCustomListsBelongToAccount(account, lists)) return emptyList()
    return lists.lists.map { list ->
        TraktListCategory(
            id = list.id,
            name = list.name,
            count = if (lists.itemsLoaded(list.id)) {
                traktListTmdbIds(lists.itemsByList[list.id].orEmpty(), media).size
            } else {
                0
            },
        )
    }
}
