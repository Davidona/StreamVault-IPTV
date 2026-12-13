package com.streamvault.feature.catalog.presentation.dashboard

import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktCustomListsState
import com.streamvault.feature.catalog.presentation.vod.TraktListMedia
import com.streamvault.feature.catalog.presentation.vod.traktCustomListsBelongToAccount
import com.streamvault.feature.catalog.presentation.vod.traktListTmdbIds

/** Home shows at most this many of the account's custom lists, in Trakt order. */
internal const val HOME_TRAKT_LIST_LIMIT = 5

/** One Home row: the library titles of a single custom list for one media kind, titled with the list name. */
data class DashboardTraktListShelf(
    val listId: Long,
    val title: String,
    val media: TraktListMedia,
    val movies: List<Movie> = emptyList(),
    val series: List<Series> = emptyList(),
) {
    val key: String get() = "trakt_list_${listId}_${media.name.lowercase()}"
    val isEmpty: Boolean get() = movies.isEmpty() && series.isEmpty()
}

/** List shelves ride along with the Trakt watchlist shelves: they show once either of those is enabled. */
internal fun traktListShelvesEnabled(shelves: List<AppHomeDashboardShelf>): Boolean =
    AppHomeDashboardShelf.TRAKT_WATCHLIST_MOVIES in shelves ||
        AppHomeDashboardShelf.TRAKT_WATCHLIST_SERIES in shelves

internal fun resolveVisibleTraktListShelves(uiState: DashboardUiState): List<DashboardTraktListShelf> =
    if (traktListShelvesEnabled(uiState.homeDashboardShelves)) {
        uiState.traktListShelves.filterNot { it.isEmpty }
    } else {
        emptyList()
    }

/**
 * Builds the Home rows for the first [HOME_TRAKT_LIST_LIMIT] custom lists whose items are loaded. Titles are
 * matched by TMDb id exactly like the watchlist shelves and keep Trakt order; empty rows are dropped.
 */
internal suspend fun buildTraktListShelves(
    account: TraktAccountState,
    lists: TraktCustomListsState,
    loadMovies: suspend (List<Long>) -> List<Movie>,
    loadSeries: suspend (List<Long>) -> List<Series>,
    movieLimit: Int,
    seriesLimit: Int,
): List<DashboardTraktListShelf> {
    if (!traktCustomListsBelongToAccount(account, lists)) return emptyList()
    return buildList {
        for (list in lists.lists.take(HOME_TRAKT_LIST_LIMIT)) {
            if (!lists.itemsLoaded(list.id)) continue
            val items = lists.itemsByList[list.id].orEmpty()
            val movieIds = traktListTmdbIds(items, TraktListMedia.MOVIE)
            if (movieIds.isNotEmpty()) {
                val movies = orderedDiscoveryItems(
                    tmdbIds = movieIds,
                    catalogItems = loadMovies(movieIds),
                    tmdbIdOf = Movie::tmdbId,
                    idOf = Movie::id,
                    limit = movieLimit
                )
                if (movies.isNotEmpty()) {
                    add(DashboardTraktListShelf(list.id, list.name, TraktListMedia.MOVIE, movies = movies))
                }
            }
            val seriesIds = traktListTmdbIds(items, TraktListMedia.SERIES)
            if (seriesIds.isNotEmpty()) {
                val series = orderedDiscoveryItems(
                    tmdbIds = seriesIds,
                    catalogItems = loadSeries(seriesIds),
                    tmdbIdOf = Series::tmdbId,
                    idOf = Series::id,
                    limit = seriesLimit
                )
                if (series.isNotEmpty()) {
                    add(DashboardTraktListShelf(list.id, list.name, TraktListMedia.SERIES, series = series))
                }
            }
        }
    }
}
