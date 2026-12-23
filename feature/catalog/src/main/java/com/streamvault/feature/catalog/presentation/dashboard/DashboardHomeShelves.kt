package com.streamvault.feature.catalog.presentation.dashboard

import com.streamvault.core.navigation.AppDestination
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.contentPolicy
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart

internal fun resolveVisibleDashboardShelves(
    uiState: DashboardUiState
): List<AppHomeDashboardShelf> = AppHomeDashboardShelf
    .normalizeForStorage(uiState.homeDashboardShelves)
    .filter(uiState::hasContentFor)

internal fun DashboardUiState.hasContentFor(shelf: AppHomeDashboardShelf): Boolean = when (shelf) {
    AppHomeDashboardShelf.FAVORITE_CHANNELS -> favoriteChannels.isNotEmpty()
    AppHomeDashboardShelf.RECENT_CHANNELS -> recentChannels.isNotEmpty()
    AppHomeDashboardShelf.LIVE_SHORTCUTS -> liveShortcuts.isNotEmpty()
    AppHomeDashboardShelf.CONTINUE_WATCHING -> continueWatching.isNotEmpty()
    AppHomeDashboardShelf.PINNED_CATEGORIES -> pinnedMovieCategories.isNotEmpty() || pinnedSeriesCategories.isNotEmpty()
    AppHomeDashboardShelf.RECENT_MOVIES -> recentMovies.isNotEmpty()
    AppHomeDashboardShelf.RECENT_SERIES -> recentSeries.isNotEmpty()
    AppHomeDashboardShelf.FAVORITE_MOVIES -> favoriteMovies.isNotEmpty()
    AppHomeDashboardShelf.FAVORITE_SERIES -> favoriteSeries.isNotEmpty()
    AppHomeDashboardShelf.TRAKT_WATCHLIST_MOVIES -> traktWatchlistMovies.isNotEmpty()
    AppHomeDashboardShelf.TRAKT_WATCHLIST_SERIES -> traktWatchlistSeries.isNotEmpty()
    AppHomeDashboardShelf.CONTINUE_WATCHING_MOVIES -> continueWatchingMovies.isNotEmpty()
    AppHomeDashboardShelf.CONTINUE_WATCHING_SERIES -> continueWatchingSeriesItems.isNotEmpty()
    AppHomeDashboardShelf.TOP_RATED_MOVIES -> topRatedMovies.isNotEmpty()
    AppHomeDashboardShelf.RECOMMENDED_MOVIES -> recommendedMovies.isNotEmpty()
}

/** Starts each shelf with an empty placeholder and says when all of them have delivered their first real value. */
internal class DashboardShelfLoads {
    private val pending = AtomicInteger(0)

    val isSettled: Boolean get() = pending.get() == 0

    fun <T> track(shelf: Flow<T>, placeholder: T): Flow<T> {
        pending.incrementAndGet()
        val delivered = AtomicBoolean(false)
        return shelf
            .onEach { if (delivered.compareAndSet(false, true)) pending.decrementAndGet() }
            .onStart { emit(placeholder) }
    }
}

/** A provider is set up and loaded, but no shelf has anything to show, so Home would be blank. */
internal fun DashboardUiState.isHomeEmpty(): Boolean =
    provider != null &&
        contentSettled &&
        updateNotice == null &&
        resolveVisibleDashboardShelves(this).isEmpty() &&
        resolveVisibleTraktListShelves(this).isEmpty()

/** Where the empty Home sends the user: Live TV, or a library when the provider has Live TV turned off. */
internal fun DashboardUiState.emptyHomeDestination(): AppDestination {
    val policy = provider?.contentPolicy()
    return when {
        policy == null || currentCombinedProfileId != null || policy.allows(ContentType.LIVE) -> AppDestination.LiveTv()
        policy.allows(ContentType.MOVIE) -> AppDestination.Movies
        else -> AppDestination.Series
    }
}

/**
 * Drops what Home would show for sections the provider has turned off (Xtream and Stalker content
 * switches). Favorites and watch history are kept in storage, so they are filtered here rather than
 * deleted. Live shelves stay while a combined M3U profile is the Live TV source.
 */
internal fun DashboardUiState.withContentSwitches(): DashboardUiState {
    val policy = provider?.contentPolicy() ?: return this
    if (!policy.sectionsSwitchable) return this
    val live = policy.liveEnabled || currentCombinedProfileId != null
    val movies = policy.allows(ContentType.MOVIE)
    val series = policy.allows(ContentType.SERIES)
    fun allowed(type: ContentType) = if (type == ContentType.LIVE) live else policy.allows(type)
    return copy(
        favoriteChannels = if (live) favoriteChannels else emptyList(),
        favoriteChannelKeys = if (live) favoriteChannelKeys else emptySet(),
        recentChannels = if (live) recentChannels else emptyList(),
        liveShortcuts = if (live) liveShortcuts else emptyList(),
        continueWatching = continueWatching.filter { allowed(it.contentType) },
        continueWatchingMovies = if (movies) continueWatchingMovies else emptyList(),
        continueWatchingSeriesItems = if (series) continueWatchingSeriesItems else emptyList(),
        continueWatchingSeries = if (series) continueWatchingSeries else emptyList(),
        favoriteMovies = if (movies) favoriteMovies else emptyList(),
        favoriteSeries = if (series) favoriteSeries else emptyList(),
        traktWatchlistMovies = if (movies) traktWatchlistMovies else emptyList(),
        traktWatchlistSeries = if (series) traktWatchlistSeries else emptyList(),
        recentMovies = if (movies) recentMovies else emptyList(),
        recentSeries = if (series) recentSeries else emptyList(),
        topRatedMovies = if (movies) topRatedMovies else emptyList(),
        recommendedMovies = if (movies) recommendedMovies else emptyList(),
        pinnedMovieCategories = if (movies) pinnedMovieCategories else emptyList(),
        pinnedSeriesCategories = if (series) pinnedSeriesCategories else emptyList(),
    )
}
