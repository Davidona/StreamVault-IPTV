package com.streamvault.feature.catalog.presentation

import com.streamvault.domain.trakt.TraktCustomList
import com.streamvault.domain.trakt.TraktCustomListActionResult
import com.streamvault.domain.trakt.TraktCustomListItem
import com.streamvault.domain.trakt.TraktCustomListItemIdentity
import com.streamvault.domain.trakt.TraktCustomListItemType
import com.streamvault.domain.trakt.TraktCustomListItemsRefreshResult
import com.streamvault.domain.trakt.TraktCustomListRefreshResult
import com.streamvault.domain.trakt.TraktCustomLists
import com.streamvault.domain.trakt.TraktCustomListsFailure
import com.streamvault.domain.trakt.TraktCustomListsState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** In-memory custom lists: refreshes serve [served] for the connected [username] and record every call. */
internal class FakeTraktCustomLists(
    initial: TraktCustomListsState = TraktCustomListsState(),
    private val username: String? = null,
    private val served: List<TraktCustomList> = emptyList(),
    private val servedItems: Map<Long, List<TraktCustomListItem>> = emptyMap(),
) : TraktCustomLists {
    val mutableState = MutableStateFlow(initial)
    override val state: StateFlow<TraktCustomListsState> = mutableState
    val refreshedLists = mutableListOf<Boolean>()
    val refreshedItems = mutableListOf<Long>()

    override suspend fun refreshLists(force: Boolean): TraktCustomListRefreshResult {
        refreshedLists += force
        val owner = username ?: return TraktCustomListRefreshResult.Failure(TraktCustomListsFailure.DISCONNECTED)
        mutableState.value = TraktCustomListsState(
            accountUsername = owner, connected = true, lists = served, listsLoadedAtMs = 1L,
        )
        return TraktCustomListRefreshResult.Success(served.size)
    }

    override suspend fun refreshItems(listId: Long, force: Boolean): TraktCustomListItemsRefreshResult {
        refreshedItems += listId
        val items = servedItems[listId]
            ?: return TraktCustomListItemsRefreshResult.Failure(TraktCustomListsFailure.REQUEST_FAILED)
        val current = mutableState.value
        mutableState.value = current.copy(
            itemsByList = current.itemsByList + (listId to items),
            itemsLoadedAtMs = current.itemsLoadedAtMs + (listId to 1L),
        )
        return TraktCustomListItemsRefreshResult.Success(items.size)
    }

    override suspend fun createList(name: String, description: String?) = unsupported()
    override suspend fun deleteList(listId: Long) = unsupported()
    override suspend fun reorderLists(listIds: List<Long>) = unsupported()
    override suspend fun reorderItems(listId: Long, items: List<TraktCustomListItem>) = unsupported()
    override suspend fun setItem(listId: Long, item: TraktCustomListItem, included: Boolean) = unsupported()

    private fun unsupported(): TraktCustomListActionResult =
        TraktCustomListActionResult.Failure(TraktCustomListsFailure.REQUEST_FAILED)
}

internal fun customListItem(
    type: TraktCustomListItemType,
    tmdbId: Long,
    season: Int? = null,
    episode: Int? = null,
    title: String = "Title $tmdbId",
) = TraktCustomListItem(
    identity = TraktCustomListItemIdentity(type, tmdbId, season, episode),
    title = title,
)
