package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktCustomList
import com.streamvault.domain.trakt.TraktCustomListItemType
import com.streamvault.domain.trakt.TraktCustomListsState
import com.streamvault.feature.catalog.presentation.customListItem
import org.junit.Test

class TraktListCategoriesTest {
    private val account = TraktAccountState(connected = true, username = "dana")
    private val lists = listOf(
        TraktCustomList(id = 30L, name = "Weekend"),
        TraktCustomList(id = 10L, name = "Classics"),
        TraktCustomList(id = 20L, name = "Weekend"),
    )

    private fun state(
        username: String? = "dana",
        connected: Boolean = true,
        loaded: Map<Long, List<com.streamvault.domain.trakt.TraktCustomListItem>> = emptyMap(),
    ) = TraktCustomListsState(
        accountUsername = username,
        connected = connected,
        lists = lists,
        listsLoadedAtMs = 1L,
        itemsByList = loaded,
        itemsLoadedAtMs = loaded.keys.associateWith { 1L },
    )

    @Test
    fun `category key round trips the list id`() {
        val key = VodBrowseDefaults.traktListCategory(42L)

        assertThat(key.value).startsWith(VodCategoryKey.RESERVED_PREFIX)
        assertThat(VodBrowseDefaults.traktListId(key)).isEqualTo(42L)
        assertThat(VodBrowseDefaults.traktListCategory(42L)).isEqualTo(key)
        assertThat(VodBrowseDefaults.traktListCategory(43L)).isNotEqualTo(key)
    }

    @Test
    fun `other keys and malformed ids do not parse as lists`() {
        assertThat(VodBrowseDefaults.traktListId(null)).isNull()
        assertThat(VodBrowseDefaults.traktListId(VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY)).isNull()
        assertThat(VodBrowseDefaults.traktListId(VodBrowseDefaults.FAVORITES_CATEGORY)).isNull()
        assertThat(VodBrowseDefaults.traktListId(VodCategoryKey.provider(42L))).isNull()
        assertThat(VodBrowseDefaults.traktListId(VodCategoryKey("${VodCategoryKey.RESERVED_PREFIX}trakt_list:abc"))).isNull()
        assertThat(VodBrowseDefaults.traktListId(VodCategoryKey("${VodCategoryKey.RESERVED_PREFIX}trakt_list:"))).isNull()
        assertThat(VodBrowseDefaults.traktListId(VodCategoryKey("${VodCategoryKey.RESERVED_PREFIX}trakt_list:0"))).isNull()
        assertThat(VodBrowseDefaults.traktListId(VodCategoryKey("${VodCategoryKey.RESERVED_PREFIX}trakt_list:-5"))).isNull()
        assertThat(VodBrowseDefaults.traktListId(VodCategoryKey("trakt_list:5"))).isNull()
    }

    @Test
    fun `movies take MOVIE entries only`() {
        val items = listOf(
            customListItem(TraktCustomListItemType.MOVIE, 1L),
            customListItem(TraktCustomListItemType.SHOW, 2L),
            customListItem(TraktCustomListItemType.SEASON, 3L, season = 1),
            customListItem(TraktCustomListItemType.EPISODE, 4L, season = 1, episode = 2),
        )

        assertThat(traktListTmdbIds(items, TraktListMedia.MOVIE)).containsExactly(1L)
    }

    @Test
    fun `series take shows and count season and episode entries as their parent show`() {
        val items = listOf(
            customListItem(TraktCustomListItemType.MOVIE, 1L),
            customListItem(TraktCustomListItemType.SHOW, 2L),
            customListItem(TraktCustomListItemType.SEASON, 3L, season = 1),
            customListItem(TraktCustomListItemType.EPISODE, 4L, season = 1, episode = 2),
        )

        assertThat(traktListTmdbIds(items, TraktListMedia.SERIES)).containsExactly(2L, 3L, 4L).inOrder()
    }

    @Test
    fun `a show listed several ways resolves once at its first position and Trakt order is kept`() {
        val items = listOf(
            customListItem(TraktCustomListItemType.EPISODE, 9L, season = 2, episode = 1),
            customListItem(TraktCustomListItemType.SHOW, 5L),
            customListItem(TraktCustomListItemType.SEASON, 9L, season = 1),
            customListItem(TraktCustomListItemType.SHOW, 9L),
            customListItem(TraktCustomListItemType.SHOW, 1L),
        )

        assertThat(traktListTmdbIds(items, TraktListMedia.SERIES)).containsExactly(9L, 5L, 1L).inOrder()
    }

    @Test
    fun `categories keep Trakt order, labels and loaded counts`() {
        val categories = traktListCategories(
            account,
            state(loaded = mapOf(10L to listOf(
                customListItem(TraktCustomListItemType.MOVIE, 1L),
                customListItem(TraktCustomListItemType.MOVIE, 2L),
                customListItem(TraktCustomListItemType.SHOW, 3L),
            ))),
            TraktListMedia.MOVIE,
        )

        assertThat(categories.map { it.id }).containsExactly(30L, 10L, 20L).inOrder()
        assertThat(categories.map { it.name }).containsExactly("Weekend", "Classics", "Weekend").inOrder()
        assertThat(categories.map { it.count }).containsExactly(0, 2, 0).inOrder()
        // Two lists that share a name stay separate through their keys.
        assertThat(categories.map { it.key }.toSet()).hasSize(3)
    }

    @Test
    fun `categories disappear when the account is disconnected`() {
        assertThat(traktListCategories(TraktAccountState(), state(), TraktListMedia.MOVIE)).isEmpty()
        assertThat(
            traktListCategories(TraktAccountState(connected = false, username = "dana"), state(), TraktListMedia.SERIES)
        ).isEmpty()
        assertThat(traktListCategories(account, state(connected = false), TraktListMedia.MOVIE)).isEmpty()
    }

    @Test
    fun `categories are hidden while lists belong to another account`() {
        assertThat(traktListCategories(account, state(username = "someone-else"), TraktListMedia.MOVIE)).isEmpty()
        assertThat(traktListCategories(account, state(username = null), TraktListMedia.MOVIE)).isEmpty()
        assertThat(traktListCategories(TraktAccountState(connected = true, username = null), state(), TraktListMedia.MOVIE)).isEmpty()
    }
}
