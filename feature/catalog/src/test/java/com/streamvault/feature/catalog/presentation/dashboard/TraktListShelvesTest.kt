package com.streamvault.feature.catalog.presentation.dashboard

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktCustomList
import com.streamvault.domain.trakt.TraktCustomListItem
import com.streamvault.domain.trakt.TraktCustomListItemType
import com.streamvault.domain.trakt.TraktCustomListsState
import com.streamvault.feature.catalog.presentation.customListItem
import com.streamvault.feature.catalog.presentation.vod.TraktListMedia
import kotlinx.coroutines.test.runTest
import org.junit.Test

class TraktListShelvesTest {
    private val account = TraktAccountState(connected = true, username = "dana")

    private fun state(
        lists: List<TraktCustomList>,
        items: Map<Long, List<TraktCustomListItem>>,
        username: String? = "dana",
    ) = TraktCustomListsState(
        accountUsername = username,
        connected = true,
        lists = lists,
        listsLoadedAtMs = 1L,
        itemsByList = items,
        itemsLoadedAtMs = items.keys.associateWith { 1L },
    )

    private val catalogMovies = (1L..40L).map { Movie(id = 100 + it, name = "Movie $it", tmdbId = it) }
    private val catalogSeries = (1L..40L).map { Series(id = 200 + it, name = "Show $it", tmdbId = it) }

    private suspend fun build(state: TraktCustomListsState, acct: TraktAccountState = account) = buildTraktListShelves(
        account = acct,
        lists = state,
        loadMovies = { ids -> catalogMovies.filter { it.tmdbId in ids } },
        loadSeries = { ids -> catalogSeries.filter { it.tmdbId in ids } },
        movieLimit = 12,
        seriesLimit = 12,
    )

    @Test
    fun `a list gets a movies row and a series row only when it has matched titles`() = runTest {
        val shelves = build(
            state(
                lists = listOf(TraktCustomList(1L, "Mixed"), TraktCustomList(2L, "Only shows"), TraktCustomList(3L, "Unmatched")),
                items = mapOf(
                    1L to listOf(
                        customListItem(TraktCustomListItemType.MOVIE, 7L),
                        customListItem(TraktCustomListItemType.SHOW, 8L),
                        customListItem(TraktCustomListItemType.MOVIE, 999L),
                    ),
                    2L to listOf(customListItem(TraktCustomListItemType.EPISODE, 5L, season = 1, episode = 1)),
                    3L to listOf(customListItem(TraktCustomListItemType.MOVIE, 999L)),
                )
            )
        )

        assertThat(shelves.map { it.key }).containsExactly(
            "trakt_list_1_movie", "trakt_list_1_series", "trakt_list_2_series"
        ).inOrder()
        assertThat(shelves.map { it.title }).containsExactly("Mixed", "Mixed", "Only shows").inOrder()
        assertThat(shelves[0].movies.map { it.tmdbId }).containsExactly(7L)
        assertThat(shelves[2].series.map { it.tmdbId }).containsExactly(5L)
    }

    @Test
    fun `shelves keep Trakt order inside a row`() = runTest {
        val shelves = build(
            state(
                lists = listOf(TraktCustomList(1L, "Ranked")),
                items = mapOf(1L to listOf(3L, 1L, 2L).map { customListItem(TraktCustomListItemType.MOVIE, it) })
            )
        )

        assertThat(shelves.single().movies.map { it.tmdbId }).containsExactly(3L, 1L, 2L).inOrder()
    }

    @Test
    fun `home takes at most the first five lists and skips lists whose items are not loaded`() = runTest {
        val lists = (1L..7L).map { TraktCustomList(it, "List $it") }
        val items = (2L..7L).associateWith { id -> listOf(customListItem(TraktCustomListItemType.MOVIE, id)) }

        val shelves = build(state(lists, items))

        // List 1 is within the five but not loaded; lists 6 and 7 are beyond the limit.
        assertThat(shelves.map { it.listId }).containsExactly(2L, 3L, 4L, 5L).inOrder()
    }

    @Test
    fun `no shelves for a disconnected or mismatched account`() = runTest {
        val loaded = state(
            lists = listOf(TraktCustomList(1L, "Mine")),
            items = mapOf(1L to listOf(customListItem(TraktCustomListItemType.MOVIE, 1L)))
        )

        assertThat(build(loaded, TraktAccountState())).isEmpty()
        assertThat(build(loaded, TraktAccountState(connected = false, username = "dana"))).isEmpty()
        assertThat(build(loaded, TraktAccountState(connected = true, username = "other"))).isEmpty()
    }

    @Test
    fun `list shelves follow the enabled Trakt watchlist shelves`() {
        val shelf = DashboardTraktListShelf(1L, "Mine", TraktListMedia.MOVIE, movies = listOf(Movie(id = 1L, name = "M")))
        val empty = DashboardTraktListShelf(2L, "Empty", TraktListMedia.SERIES)

        fun visible(shelves: List<AppHomeDashboardShelf>) = resolveVisibleTraktListShelves(
            DashboardUiState(homeDashboardShelves = shelves, traktListShelves = listOf(shelf, empty))
        )

        assertThat(visible(listOf(AppHomeDashboardShelf.RECENT_MOVIES))).isEmpty()
        assertThat(visible(listOf(AppHomeDashboardShelf.TRAKT_WATCHLIST_SERIES))).containsExactly(shelf)
        assertThat(visible(listOf(AppHomeDashboardShelf.TRAKT_WATCHLIST_MOVIES))).containsExactly(shelf)
    }
}
