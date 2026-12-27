package com.streamvault.feature.catalog.presentation.movies

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.platform.LocalCastAvailable
import com.streamvault.core.ui.platform.rememberNotificationPermissionAsk
import com.streamvault.domain.model.ExternalRatings
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.VodCopy
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.components.DetailActionButton
import com.streamvault.feature.catalog.presentation.components.DetailAlsoOnRow
import com.streamvault.feature.catalog.presentation.components.openTrailer
import com.streamvault.feature.catalog.presentation.components.resolveTrailerUrl
import com.streamvault.feature.catalog.presentation.components.ExternalRatingsStrip
import com.streamvault.feature.catalog.presentation.components.MovieCard
import com.streamvault.feature.catalog.presentation.components.TraktCustomListActionButton
import com.streamvault.feature.catalog.presentation.components.TraktRatingActionButton
import com.streamvault.feature.catalog.presentation.components.TraktWatchlistActionButton
import com.streamvault.feature.catalog.presentation.components.phone.CatalogPhoneMetrics
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailBadges
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailFact
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailFacts
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailLayout
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailMessage
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailMoreButton
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailPlayButton
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailPlot
import com.streamvault.feature.catalog.presentation.components.phone.PhoneShelf
import com.streamvault.feature.catalog.presentation.components.phone.phoneDetailGutter
import com.streamvault.feature.catalog.presentation.components.watchedActionIcon
import com.streamvault.feature.catalog.presentation.time.formatPositionMs
import kotlinx.coroutines.launch

/** Loading and error states of the movie page on a phone: centred, wrapped text with a back button. */
@Composable
internal fun MovieDetailPhoneStatus(
    isLoading: Boolean,
    errorMessage: String,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    PhoneDetailMessage(
        message = if (isLoading) stringResource(R.string.movie_loading_details) else errorMessage,
        backContentDescription = stringResource(R.string.movie_detail_back),
        onBack = onBack,
        isError = !isLoading,
        extra = if (isLoading) {
            null
        } else {
            {
                DetailActionButton(
                    label = stringResource(R.string.catalog_retry),
                    onClick = onRetry,
                    primary = true,
                    icon = null,
                )
            }
        },
    )
}

/**
 * Movie detail for a phone (upright, tablet upright or on its side). Every action of the television page stays
 * reachable: Play or Resume is the one primary; Trailer, Favourite, Download and the Trakt actions are secondary
 * buttons in one row; Copy URL and Cast sit behind More.
 */
@Composable
internal fun MovieDetailPhone(
    movie: Movie,
    hasResume: Boolean,
    resumePositionMs: Long,
    isCasting: Boolean,
    externalRatings: ExternalRatings,
    isLoadingExternalRatings: Boolean,
    relatedContent: List<Movie>,
    alsoOn: List<VodCopy>,
    onOpenCopy: (VodCopy) -> Unit,
    traktWatchlistConnected: Boolean,
    traktWatchlistLoaded: Boolean,
    traktWatchlisted: Boolean,
    traktWatchlistBusy: Boolean,
    traktUserRating: Int?,
    traktRatingBusy: Boolean,
    onToggleTraktWatchlist: () -> Unit,
    onRateOnTrakt: () -> Unit,
    onPlay: () -> Unit,
    onCopyUrl: suspend () -> String?,
    onDownload: () -> Unit,
    onCast: () -> Unit,
    onToggleFavorite: () -> Unit,
    isWatched: Boolean,
    onToggleWatched: (() -> Unit)?,
    onSelectVariant: (Long) -> Unit,
    onRelatedClick: (Movie) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val castAvailable = LocalCastAvailable.current
    // A download shows its progress in a notification, so the first one asks for the permission; it starts either way.
    val askNotifications = rememberNotificationPermissionAsk()
    var moreOpen by remember { mutableStateOf(false) }

    val hasTrailer = resolveTrailerUrl(movie.youtubeTrailer) != null
    val copyUrl: () -> Unit = {
        scope.launch { copyStreamUrlToClipboard(context, onCopyUrl()) }
    }
    val playTrailer: () -> Unit = { openTrailer(context, movie.youtubeTrailer) }

    val playLabel = if (hasResume) {
        stringResource(R.string.movie_detail_resume_from, formatPositionMs(resumePositionMs))
    } else {
        stringResource(R.string.movie_detail_play)
    }
    val metadata = listOf(movie.releaseDate?.takeIf { it.isNotBlank() } ?: movie.year, movie.duration, movie.genre)
        .filter { !it.isNullOrBlank() }
        .joinToString("  ·  ")
    val plot = movie.plot?.takeIf { it.isNotBlank() } ?: stringResource(R.string.movie_plot_fallback)
    val favoriteLabel = stringResource(if (movie.isFavorite) R.string.favorites_remove else R.string.favorites_add)
    val trailerLabel = stringResource(R.string.movie_detail_trailer)
    val downloadLabel = stringResource(R.string.download_button_label)
    val copyLabel = stringResource(R.string.stream_url_copy)
    val castLabel = stringResource(if (isCasting) R.string.cast_launching else R.string.cast_button_label)
    val kindLabel = stringResource(R.string.nav_movies)
    val watchedLabel = if (isWatched) stringResource(R.string.watched_status) else null
    val relatedTitle = stringResource(R.string.movie_detail_related)
    val facts = listOfNotNull(
        movie.director?.takeIf { it.isNotBlank() }?.let { PhoneDetailFact(stringResource(R.string.movie_detail_director), it) },
        movie.releaseDate?.takeIf { it.isNotBlank() }?.let { PhoneDetailFact(stringResource(R.string.movie_detail_release_date), it) },
        movie.duration?.takeIf { it.isNotBlank() }?.let { PhoneDetailFact(stringResource(R.string.movie_detail_duration), it) },
        movie.genre?.takeIf { it.isNotBlank() }?.let { PhoneDetailFact(stringResource(R.string.movie_detail_genre), it) },
        movie.cast?.takeIf { it.isNotBlank() }?.let { PhoneDetailFact(stringResource(R.string.movie_detail_cast), it) },
    )
    val hasRatings = isLoadingExternalRatings || externalRatings.imdb.available ||
        externalRatings.rottenTomatoes.available || externalRatings.metacritic.available ||
        externalRatings.tmdb.available
    val hasTraktIdentity = movie.tmdbId?.let { it > 0L } == true

    PhoneDetailLayout(
        backdropUrl = movie.backdropUrl,
        backContentDescription = stringResource(R.string.movie_detail_back),
        onBack = onBack,
        posterUrl = movie.posterUrl ?: movie.backdropUrl,
        title = movie.name,
        metadata = metadata,
        badges = { PhoneDetailBadges(kindLabel = kindLabel, rating = movie.rating, trailingLabel = watchedLabel) },
        primaryAction = { PhoneDetailPlayButton(label = playLabel, onClick = onPlay) },
        secondaryActions = {
            if (hasTrailer) {
                item(key = "action-trailer") {
                    DetailActionButton(label = trailerLabel, onClick = playTrailer, icon = Icons.Filled.Movie)
                }
            }
            item(key = "action-favorite") {
                DetailActionButton(
                    label = favoriteLabel,
                    onClick = onToggleFavorite,
                    icon = if (movie.isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                )
            }
            if (onToggleWatched != null) {
                item(key = "action-watched") {
                    DetailActionButton(
                        label = stringResource(if (isWatched) R.string.watched_unmark else R.string.watched_mark),
                        onClick = onToggleWatched,
                        icon = watchedActionIcon(isWatched),
                    )
                }
            }
            item(key = "action-download") {
                DetailActionButton(
                    label = downloadLabel,
                    onClick = { askNotifications(onDownload) },
                    icon = Icons.Filled.Download,
                )
            }
            if (hasTraktIdentity) {
                item(key = "action-trakt-watchlist") {
                    TraktWatchlistActionButton(
                        hasIdentity = true,
                        connected = traktWatchlistConnected,
                        loaded = traktWatchlistLoaded,
                        watchlisted = traktWatchlisted,
                        busy = traktWatchlistBusy,
                        onClick = onToggleTraktWatchlist,
                    )
                }
                item(key = "action-trakt-rating") {
                    TraktRatingActionButton(
                        hasIdentity = true,
                        connected = traktWatchlistConnected,
                        busy = traktRatingBusy,
                        rating = traktUserRating,
                        onClick = onRateOnTrakt,
                    )
                }
                item(key = "action-trakt-lists") { TraktCustomListActionButton(movie.traktCustomListItem()) }
            }
            item(key = "action-more") { PhoneDetailMoreButton(onClick = { moreOpen = true }) }
        },
        content = {
            movieDetailPhoneContent(
                movie = movie,
                plot = plot,
                facts = facts,
                hasRatings = hasRatings,
                externalRatings = externalRatings,
                isLoadingExternalRatings = isLoadingExternalRatings,
                relatedContent = relatedContent,
                relatedTitle = relatedTitle,
                alsoOn = alsoOn,
                onOpenCopy = onOpenCopy,
                onSelectVariant = onSelectVariant,
                onRelatedClick = onRelatedClick,
            )
        },
    )

    if (moreOpen) {
        val actions = buildList {
            add(AppSheetAction(label = copyLabel, icon = Icons.Filled.ContentCopy, onClick = copyUrl))
            if (castAvailable) {
                add(
                    AppSheetAction(
                        label = castLabel,
                        icon = Icons.Filled.Cast,
                        enabled = !isCasting,
                        onClick = onCast,
                    )
                )
            }
        }
        AppActionSheet(
            title = movie.name,
            actions = actions,
            onDismissRequest = { moreOpen = false },
        )
    }
}

private fun LazyListScope.movieDetailPhoneContent(
    movie: Movie,
    plot: String,
    facts: List<PhoneDetailFact>,
    hasRatings: Boolean,
    externalRatings: ExternalRatings,
    isLoadingExternalRatings: Boolean,
    relatedContent: List<Movie>,
    relatedTitle: String,
    alsoOn: List<VodCopy>,
    onOpenCopy: (VodCopy) -> Unit,
    onSelectVariant: (Long) -> Unit,
    onRelatedClick: (Movie) -> Unit,
) {
    if (movie.variants.size > 1) {
        item(key = "versions") {
            Box(modifier = Modifier.phoneDetailGutter()) {
                MovieVersionSelector(
                    variants = movie.variants,
                    selectedVariantId = movie.selectedVariantId ?: movie.id,
                    onSelectVariant = onSelectVariant,
                    edgeGutterStart = LocalAppSpacing.current.screenGutter,
                    edgeGutterEnd = LocalAppSpacing.current.screenGutter,
                )
            }
        }
    }
    if (alsoOn.isNotEmpty()) {
        item(key = "also-on") {
            DetailAlsoOnRow(
                copies = alsoOn,
                onOpenCopy = onOpenCopy,
                modifier = Modifier.phoneDetailGutter(),
                edgeGutterStart = LocalAppSpacing.current.screenGutter,
                edgeGutterEnd = LocalAppSpacing.current.screenGutter,
            )
        }
    }
    item(key = "plot") { PhoneDetailPlot(text = plot, modifier = Modifier.phoneDetailGutter()) }
    if (hasRatings) {
        item(key = "ratings") {
            ExternalRatingsStrip(
                ratings = externalRatings,
                isLoading = isLoadingExternalRatings,
                modifier = Modifier.phoneDetailGutter(),
            )
        }
    }
    if (facts.isNotEmpty()) {
        item(key = "facts") { PhoneDetailFacts(facts = facts, modifier = Modifier.phoneDetailGutter()) }
    }
    if (relatedContent.isNotEmpty()) {
        item(key = "related") {
            PhoneShelf(
                title = relatedTitle,
                items = relatedContent,
                key = { it.id },
            ) { related ->
                MovieCard(
                    movie = related,
                    onClick = { onRelatedClick(related) },
                    width = CatalogPhoneMetrics.PosterWidth,
                    height = CatalogPhoneMetrics.PosterHeight,
                )
            }
        }
    }
}
