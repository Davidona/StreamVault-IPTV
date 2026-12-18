package com.streamvault.feature.catalog.presentation.dashboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Series
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.components.VodHero
import com.streamvault.feature.catalog.presentation.components.VodHeroModel
import com.streamvault.feature.catalog.presentation.components.toVodHeroModel

/** What the Home hero promotes. Resume wins over a fresh pick so the primary action is always the next thing to watch. */
internal sealed interface HomeHeroTarget {
    data class Resume(val history: PlaybackHistory, val series: Series?) : HomeHeroTarget
    data class FreshMovie(val movie: Movie) : HomeHeroTarget
    data class FreshSeries(val series: Series) : HomeHeroTarget
}

// Home shows no lock state, so an adult or protected title is never promoted: its backdrop and plot would sit
// unlocked above the shelves. The hero also only promotes from shelves the user left visible in Home shelves.
internal fun pickHomeHero(
    continueWatching: List<PlaybackHistory>,
    recentMovies: List<Movie>,
    recentSeries: List<Series>,
    visibleShelves: Set<AppHomeDashboardShelf> = AppHomeDashboardShelf.entries.toSet(),
    blockedMovieIds: Set<Long> = emptySet(),
    seriesFor: (PlaybackHistory) -> Series?
): HomeHeroTarget? {
    if (AppHomeDashboardShelf.CONTINUE_WATCHING in visibleShelves) {
        val resume = continueWatching.firstOrNull { history ->
            history.isHeroSafe(seriesFor(history), blockedMovieIds)
        }
        if (resume != null) return HomeHeroTarget.Resume(resume, seriesFor(resume))
    }
    if (AppHomeDashboardShelf.RECENT_MOVIES in visibleShelves) {
        recentMovies.firstOrNull { !it.isAdult && !it.isUserProtected }?.let { return HomeHeroTarget.FreshMovie(it) }
    }
    if (AppHomeDashboardShelf.RECENT_SERIES in visibleShelves) {
        recentSeries.firstOrNull { !it.isAdult && !it.isUserProtected }?.let { return HomeHeroTarget.FreshSeries(it) }
    }
    return null
}

// A series row whose series is unknown cannot be checked, so it is not promoted either.
private fun PlaybackHistory.isHeroSafe(series: Series?, blockedMovieIds: Set<Long>): Boolean = when (contentType) {
    ContentType.LIVE -> false
    ContentType.MOVIE, ContentType.VOD -> contentId !in blockedMovieIds
    ContentType.SERIES, ContentType.SERIES_EPISODE -> series != null && !series.isAdult && !series.isUserProtected
}

/** What the hero shows before the details resolve, built from rows already in memory. */
internal fun HomeHeroTarget.placeholderModel(): VodHeroModel = when (this) {
    is HomeHeroTarget.FreshMovie -> movie.toVodHeroModel()
    is HomeHeroTarget.FreshSeries -> series.toVodHeroModel()
    is HomeHeroTarget.Resume -> series?.toVodHeroModel() ?: VodHeroModel(
        title = history.title,
        kicker = "",
        metadata = emptyList(),
        plot = "",
        posterUrl = history.posterUrl?.takeIf { it.isNotBlank() },
        backdropUrl = null
    )
}

@Composable
internal fun HomeHeroItem(
    target: HomeHeroTarget,
    resolve: suspend (HomeHeroTarget) -> VodHeroModel,
    topInset: Dp,
    actionModifier: Modifier,
    onResume: (PlaybackHistory) -> Unit,
    onPlayMovie: (Movie) -> Unit,
    onOpenSeries: (Series) -> Unit,
    onOpenMovie: (Movie) -> Unit,
    onOpenHistoryDetails: (PlaybackHistory) -> Unit
) {
    // Keyed by title, not by row: progress ticks on the same title must not reset the artwork to the placeholder.
    val model = remember(target.titleKey) { mutableStateOf(target.placeholderModel()) }
    LaunchedEffect(target.titleKey) { model.value = resolve(target) }
    val (labelRes, onClick) = when (target) {
        is HomeHeroTarget.Resume -> R.string.player_resume to { onResume(target.history) }
        is HomeHeroTarget.FreshMovie -> R.string.movie_detail_play to { onPlayMovie(target.movie) }
        is HomeHeroTarget.FreshSeries -> R.string.featured_details to { onOpenSeries(target.series) }
    }
    // A fresh series already opens its details as the primary action, so only the other targets add the second button.
    val onDetails: (() -> Unit)? = when (target) {
        is HomeHeroTarget.Resume -> { { target.series?.let(onOpenSeries) ?: onOpenHistoryDetails(target.history) } }
        is HomeHeroTarget.FreshMovie -> { { onOpenMovie(target.movie) } }
        is HomeHeroTarget.FreshSeries -> null
    }
    VodHero(
        model = model.value,
        actionLabel = stringResource(labelRes),
        onActionClick = onClick,
        topInset = topInset,
        actionModifier = actionModifier,
        secondaryActionLabel = onDetails?.let { stringResource(R.string.featured_details) },
        onSecondaryActionClick = onDetails
    )
}

private val HomeHeroTarget.titleKey: String
    get() = when (this) {
        is HomeHeroTarget.Resume -> "resume:${history.providerId}:${history.seriesId ?: history.contentId}"
        is HomeHeroTarget.FreshMovie -> "movie:${movie.providerId}:${movie.id}"
        is HomeHeroTarget.FreshSeries -> "series:${series.providerId}:${series.id}"
    }
