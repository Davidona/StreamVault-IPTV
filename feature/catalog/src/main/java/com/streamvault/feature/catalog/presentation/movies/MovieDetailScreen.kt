package com.streamvault.feature.catalog.presentation.movies

import com.streamvault.core.ui.design.BrowseShapes
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.remember
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.platform.LocalCastAvailable
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.api.CatalogPlatformHost
import com.streamvault.feature.catalog.api.CatalogUiEvent
import com.streamvault.feature.catalog.presentation.catalogMessageText
import com.streamvault.feature.catalog.presentation.components.ExternalRatingsStrip
import com.streamvault.feature.catalog.presentation.components.DetailActionButton
import com.streamvault.feature.catalog.presentation.components.openTrailer
import com.streamvault.feature.catalog.presentation.components.resolveTrailerUrl
import com.streamvault.feature.catalog.presentation.components.DetailBackButton
import com.streamvault.feature.catalog.presentation.components.DetailFavoriteButton
import com.streamvault.feature.catalog.presentation.components.DetailVariantButton
import com.streamvault.feature.catalog.presentation.components.DetailAlsoOnRow
import com.streamvault.feature.catalog.presentation.components.vodVersionLabels
import com.streamvault.feature.catalog.presentation.components.DetailInfoPanel
import com.streamvault.feature.catalog.presentation.components.DetailSectionHeading
import com.streamvault.feature.catalog.presentation.components.formatVodRatingLabel
import com.streamvault.feature.catalog.presentation.components.TraktWatchlistActionButton
import com.streamvault.feature.catalog.presentation.components.TraktRatingActionButton
import com.streamvault.feature.catalog.presentation.components.TraktRatingDialog
import com.streamvault.feature.catalog.presentation.components.TraktCustomListActionButton
import com.streamvault.feature.catalog.presentation.time.formatPositionMs
import com.streamvault.core.ui.design.MoreContentFadeHeight
import com.streamvault.core.ui.design.fadeToBackdropVertically
import com.streamvault.core.ui.design.rememberHeroPageFadeBackdrop
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.core.ui.components.shell.ContentMetadataStrip
import com.streamvault.core.ui.components.shell.ArtworkPillAlpha
import com.streamvault.core.ui.components.shell.KindPill
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.design.ComfortZoneScrollOnFocus
import com.streamvault.core.ui.design.ActiveRowTarget
import com.streamvault.core.ui.design.enterOnActiveItem
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusRequester
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.feature.catalog.presentation.components.DetailLoadError
import com.streamvault.core.ui.design.initialFocusTarget
import com.streamvault.core.ui.design.scrollListToTopOnFocus
import com.streamvault.domain.model.ExternalRatings
import com.streamvault.feature.catalog.presentation.vod.rememberVodPinGate
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.VodCopy
import com.streamvault.domain.model.VodMovieVariant
import com.streamvault.domain.trakt.TraktCustomListItem
import com.streamvault.domain.trakt.TraktCustomListItemIdentity
import com.streamvault.domain.trakt.TraktCustomListItemType
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.domain.model.Result
import kotlinx.coroutines.launch

@Composable
fun MovieDetailScreen(
    onPlay: (Movie) -> Unit,
    onOpenRelatedMovie: (Movie) -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    platformHost: CatalogPlatformHost? = null,
    viewModel: MovieDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isIncognito by viewModel.isIncognito.collectAsStateWithLifecycle()
    val movie = uiState.movie
    val context = LocalContext.current
    var ratingDialogOpen by remember { mutableStateOf(false) }
    val runWithPin = rememberVodPinGate(
        incorrectPinMessage = stringResource(R.string.movies_incorrect_pin),
        verifyPin = viewModel::verifyPin,
        explainRejectedPin = viewModel::explainRejectedPin
    )

    LaunchedEffect(viewModel, context, platformHost) {
        viewModel.uiEvents.collect { event ->
            when (event) {
                CatalogUiEvent.OpenCastRouteChooser -> platformHost?.openCastRouteChooser()
                is CatalogUiEvent.ShowMessage -> Toast.makeText(
                    context,
                    context.catalogMessageText(event.message),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // The repository's own message is not translated, so it only decides which text is shown.
    val loadErrorMessage = stringResource(
        uiState.errorResId
            ?: if (uiState.error != null) R.string.movie_detail_load_failed else R.string.movie_not_found
    )

    if (currentAppLayout().isPhone && (uiState.isLoading || movie == null)) {
        MovieDetailPhoneStatus(
            isLoading = uiState.isLoading,
            errorMessage = loadErrorMessage,
            onRetry = viewModel::retry,
            onBack = onBack
        )
        return
    }

    when {
        uiState.isLoading -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AppColors.Canvas),
                contentAlignment = Alignment.Center
            ) {
                Text(stringResource(R.string.movie_loading_details), color = AppColors.TextSecondary)
            }
        }

        movie == null -> {
            DetailLoadError(message = loadErrorMessage, onRetry = viewModel::retry, onBack = onBack)
        }

        else -> {
            MovieDetailContent(
                movie = movie,
                hasResume = uiState.hasResume,
                resumePositionMs = uiState.resumePositionMs,
                isCasting = uiState.isCasting,
                externalRatings = uiState.externalRatings,
                isLoadingExternalRatings = uiState.isLoadingExternalRatings,
                relatedContent = uiState.relatedContent,
                alsoOn = uiState.alsoOn,
                traktWatchlistConnected = uiState.traktWatchlistConnected,
                traktWatchlistLoaded = uiState.traktWatchlistLoaded,
                traktWatchlisted = uiState.traktWatchlisted,
                traktWatchlistBusy = uiState.traktWatchlistBusy,
                traktUserRating = uiState.traktUserRating,
                traktRatingBusy = uiState.traktRatingBusy,
                // Not connected: the watchlist button reads "Connect Trakt in Settings" and opens Settings.
                onToggleTraktWatchlist = if (uiState.traktWatchlistConnected) viewModel::toggleTraktWatchlist else onOpenSettings,
                onRateOnTrakt = { ratingDialogOpen = true },
                onPlay = { onPlay(movie) },
                onCopyUrl = {
                    when (val result = viewModel.resolveCopyStreamUrl()) {
                        is Result.Success -> result.data
                        is Result.Error -> null
                        Result.Loading -> null
                    }
                },
                onDownload = viewModel::downloadMovie,
                onCast = viewModel::castMovie,
                onToggleFavorite = viewModel::toggleFavorite,
                isWatched = uiState.isWatched,
                onToggleWatched = (viewModel::toggleWatched).takeUnless { isIncognito },
                onSelectVariant = { id ->
                    runWithPin({ viewModel.versionRequiresPin(id) }) { viewModel.selectMovieVariant(id) }
                },
                onRelatedClick = { related ->
                    runWithPin({ viewModel.requiresPin(related) }) { onOpenRelatedMovie(related) }
                },
                // A copy opens like any other movie: its detail page resolves the provider from the row id.
                onOpenCopy = { copy ->
                    runWithPin({ viewModel.requiresPin(copy) }) {
                        onOpenRelatedMovie(Movie(id = copy.contentId, name = movie.name, providerId = copy.providerId))
                    }
                },
                onBack = onBack,
                viewModel = viewModel
            )
            if (ratingDialogOpen) {
                TraktRatingDialog(
                    currentRating = uiState.traktUserRating,
                    busy = uiState.traktRatingBusy,
                    onDismiss = { ratingDialogOpen = false },
                    onSelect = { rating ->
                        ratingDialogOpen = false
                        viewModel.rateOnTrakt(rating)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun MovieDetailContent(
    movie: Movie,
    hasResume: Boolean,
    resumePositionMs: Long,
    isCasting: Boolean,
    externalRatings: ExternalRatings,
    isLoadingExternalRatings: Boolean,
    relatedContent: List<Movie>,
    alsoOn: List<VodCopy>,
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
    onOpenCopy: (VodCopy) -> Unit,
    onBack: () -> Unit,
    viewModel: MovieDetailViewModel
) {
    if (currentAppLayout().isPhone) {
        MovieDetailPhone(
            movie = movie,
            hasResume = hasResume,
            resumePositionMs = resumePositionMs,
            isCasting = isCasting,
            externalRatings = externalRatings,
            isLoadingExternalRatings = isLoadingExternalRatings,
            relatedContent = relatedContent,
            alsoOn = alsoOn,
            onOpenCopy = onOpenCopy,
            traktWatchlistConnected = traktWatchlistConnected,
            traktWatchlistLoaded = traktWatchlistLoaded,
            traktWatchlisted = traktWatchlisted,
            traktWatchlistBusy = traktWatchlistBusy,
            traktUserRating = traktUserRating,
            traktRatingBusy = traktRatingBusy,
            onToggleTraktWatchlist = onToggleTraktWatchlist,
            onRateOnTrakt = onRateOnTrakt,
            onPlay = onPlay,
            onCopyUrl = onCopyUrl,
            onDownload = onDownload,
            onCast = onCast,
            onToggleFavorite = onToggleFavorite,
            isWatched = isWatched,
            onToggleWatched = onToggleWatched,
            onSelectVariant = onSelectVariant,
            onRelatedClick = onRelatedClick,
            onBack = onBack
        )
        return
    }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val isTelevisionDevice = rememberIsTelevisionDevice()
    // Picking another version swaps the movie id; keying on the version group keeps focus on the chip instead of
    // sending it back to Play.
    val playButtonModifier = Modifier.initialFocusTarget(
        key = movie.logicalGroupId?.takeIf { it.isNotBlank() } ?: movie.id,
        tag = "MovieDetailScreen",
        target = "Play button"
    )
    val onDownload: () -> Unit = viewModel::downloadMovie

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Canvas)
    ) {
        val compactLayout = !isTelevisionDevice && maxWidth < 900.dp
        val heroHeight = when {
            maxWidth < 700.dp -> 240.dp
            !isTelevisionDevice && maxWidth < 900.dp -> 300.dp
            else -> 440.dp
        }
        val contentPadding = if (compactLayout) {
            PaddingValues(horizontal = 16.dp, vertical = 20.dp)
        } else {
            PaddingValues(horizontal = 56.dp, vertical = 36.dp)
        }
        val posterWidth = if (compactLayout) 148.dp else 240.dp
        // Rows grow into the screen padding so cards slide off the screen edge instead of being cut at the padding.
        val screenGutter = contentPadding.calculateLeftPadding(LayoutDirection.Ltr)

        AsyncImage(
            model = rememberCrossfadeImageModel(movie.backdropUrl ?: movie.posterUrl),
            contentDescription = movie.name,
            modifier = Modifier
                .fillMaxWidth()
                .height(heroHeight)
                .align(Alignment.TopCenter),
            contentScale = ContentScale.Crop
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(heroHeight)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, AppColors.HeroTop, AppColors.HeroBottom)
                    )
                )
        )

        val listState = rememberLazyListState()
        ComfortZoneScrollOnFocus {
            // ComfortZoneScrollOnFocus keeps the focused row far from both edges, well clear of the 32dp fade, so
            // the fade is applied directly instead of through FocusSafeLazyColumn (whose spec would replace it).
            // Painted strips, not the offscreen mask: the mask re-renders the whole page each frame (+6 ms GPU p50 on the TCL TV).
            val fadeBackdropAt = rememberHeroPageFadeBackdrop()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().fadeToBackdropVertically(listState, MoreContentFadeHeight, fadeBackdropAt),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                // The remote's Back key covers TV; the on-screen button stays for touch devices.
                if (!isTelevisionDevice) {
                    item {
                        DetailBackButton(
                            contentDescription = stringResource(R.string.movie_detail_back),
                            onClick = onBack
                        )
                    }
                }

                item {
                    Box(modifier = Modifier.scrollListToTopOnFocus(listState)) {
                        if (compactLayout) {
                            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                                MoviePoster(movie = movie, posterWidth = posterWidth)
                                MovieDetailHeroText(
                                    movie = movie,
                                    edgeGutterStart = screenGutter,
                                    edgeGutterEnd = screenGutter,
                                    hasResume = hasResume,
                                    resumePositionMs = resumePositionMs,
                                    isCasting = isCasting,
                                    externalRatings = externalRatings,
                                    isLoadingExternalRatings = isLoadingExternalRatings,
                                    onPlay = onPlay,
                                    onCopyUrl = {
                                        coroutineScope.launch {
                                            copyStreamUrlToClipboard(context, onCopyUrl())
                                        }
                                    },
                                    onDownload = onDownload,
                                    onCast = onCast,
                                    onToggleFavorite = onToggleFavorite,
                                    isWatched = isWatched,
                                    onToggleWatched = onToggleWatched,
                                    onSelectVariant = onSelectVariant,
                                    alsoOn = alsoOn,
                                    onOpenCopy = onOpenCopy,
                                    playButtonModifier = playButtonModifier,
                                    onPlayTrailer = { openTrailer(context, movie.youtubeTrailer) }
                                )
                            }
                        } else {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(28.dp),
                                verticalAlignment = Alignment.Bottom
                            ) {
                                MoviePoster(movie = movie, posterWidth = posterWidth)
                                MovieDetailHeroText(
                                    movie = movie,
                                    edgeGutterEnd = screenGutter,
                                    hasResume = hasResume,
                                    resumePositionMs = resumePositionMs,
                                    isCasting = isCasting,
                                    externalRatings = externalRatings,
                                    isLoadingExternalRatings = isLoadingExternalRatings,
                                    onPlay = onPlay,
                                    onCopyUrl = {
                                        coroutineScope.launch {
                                            copyStreamUrlToClipboard(context, onCopyUrl())
                                        }
                                    },
                                    onDownload = onDownload,
                                    onCast = onCast,
                                    onToggleFavorite = onToggleFavorite,
                                    isWatched = isWatched,
                                    onToggleWatched = onToggleWatched,
                                    onSelectVariant = onSelectVariant,
                                    alsoOn = alsoOn,
                                    onOpenCopy = onOpenCopy,
                                    playButtonModifier = playButtonModifier,
                                    onPlayTrailer = { openTrailer(context, movie.youtubeTrailer) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                if (movie.tmdbId?.let { it > 0L } == true) {
                    item {
                        // Left and Right stop at the row ends: without this, Right from the last Trakt button
                        // jumped up to Resume. The restorer sits on the inner row so the group's exit still
                        // runs for Up and Down.
                        Box(
                            modifier = Modifier
                                .focusProperties {
                                    exit = { direction ->
                                        if (direction == FocusDirection.Left || direction == FocusDirection.Right) {
                                            FocusRequester.Cancel
                                        } else {
                                            FocusRequester.Default
                                        }
                                    }
                                }
                                .focusGroup()
                        ) {
                            FocusSafeLazyRow(
                                modifier = Modifier.focusRestorer(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                edgeGutterStart = screenGutter,
                                edgeGutterEnd = screenGutter
                            ) {
                                item {
                                    TraktWatchlistActionButton(
                                        hasIdentity = true,
                                        connected = traktWatchlistConnected,
                                        loaded = traktWatchlistLoaded,
                                        watchlisted = traktWatchlisted,
                                        busy = traktWatchlistBusy,
                                        onClick = onToggleTraktWatchlist,
                                    )
                                }
                                item {
                                    TraktRatingActionButton(
                                        hasIdentity = true,
                                        connected = traktWatchlistConnected,
                                        busy = traktRatingBusy,
                                        rating = traktUserRating,
                                        onClick = onRateOnTrakt,
                                    )
                                }
                                item { TraktCustomListActionButton(movie.traktCustomListItem()) }
                            }
                        }
                    }
                }

                if (listOf(movie.director, movie.releaseDate, movie.duration, movie.genre, movie.cast)
                        .any { !it.isNullOrBlank() }) {
                    item { MovieFactGrid(movie = movie) }
                }

                if (relatedContent.isNotEmpty()) {
                    item {
                        DetailSectionHeading(stringResource(R.string.movie_detail_related))
                    }
                    item {
                        FocusSafeLazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            edgeGutterStart = screenGutter,
                            edgeGutterEnd = screenGutter
                        ) {
                            items(relatedContent, key = { it.id }) { related ->
                                TvClickableSurface(
                                    onClick = { onRelatedClick(related) },
                                    modifier = Modifier.width(120.dp)
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(2f / 3f)
                                                .clip(BrowseShapes.Artwork)
                                                .background(AppColors.SurfaceElevated)
                                        ) {
                                            AsyncImage(
                                                model = rememberCrossfadeImageModel(related.posterUrl ?: related.backdropUrl),
                                                contentDescription = related.name,
                                                modifier = Modifier.fillMaxSize(),
                                                contentScale = ContentScale.Crop
                                            )
                                        }
                                        Text(
                                            text = related.name,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = AppColors.TextPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(
                                                start = LocalAppSpacing.current.xs,
                                                end = LocalAppSpacing.current.xs,
                                                bottom = LocalAppSpacing.current.xs
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun Movie.traktCustomListItem(): TraktCustomListItem? {
    val showTmdbId = tmdbId?.takeIf { it > 0L } ?: return null
    return TraktCustomListItem(
        identity = TraktCustomListItemIdentity(TraktCustomListItemType.MOVIE, showTmdbId),
        title = name,
        year = releaseDate?.take(4)?.toIntOrNull(),
    )
}

@Composable
private fun MoviePoster(
    movie: Movie,
    posterWidth: androidx.compose.ui.unit.Dp
) {
    Box(
        modifier = Modifier
            .width(posterWidth)
            .aspectRatio(2f / 3f)
            .clip(BrowseShapes.Panel)
            .background(AppColors.SurfaceElevated)
            .border(1.dp, AppColors.Outline, BrowseShapes.Panel)
    ) {
        AsyncImage(
            model = rememberCrossfadeImageModel(movie.posterUrl ?: movie.backdropUrl),
            contentDescription = movie.name,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
        )
    }
}

@Composable
private fun MovieDetailHeroText(
    movie: Movie,
    hasResume: Boolean,
    resumePositionMs: Long,
    isCasting: Boolean,
    externalRatings: ExternalRatings,
    isLoadingExternalRatings: Boolean,
    onPlay: () -> Unit,
    onCopyUrl: () -> Unit,
    onDownload: () -> Unit,
    onCast: () -> Unit,
    onToggleFavorite: () -> Unit,
    isWatched: Boolean,
    onToggleWatched: (() -> Unit)?,
    onSelectVariant: (Long) -> Unit,
    alsoOn: List<VodCopy>,
    onOpenCopy: (VodCopy) -> Unit,
    onPlayTrailer: () -> Unit,
    modifier: Modifier = Modifier,
    playButtonModifier: Modifier = Modifier,
    edgeGutterStart: Dp = 0.dp,
    edgeGutterEnd: Dp = 0.dp
) {
    val hasTrailer = resolveTrailerUrl(movie.youtubeTrailer) != null
    val castAvailable = LocalCastAvailable.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KindPill(label = stringResource(R.string.nav_movies))
            movie.rating.takeIf { it > 0f }?.let {
                StatusPill(
                    label = formatVodRatingLabel(it),
                    containerColor = AppColors.Warning,
                    contentColor = contentOnColor(AppColors.Warning),
                    containerAlpha = ArtworkPillAlpha
                )
            }
            movie.year?.takeIf { it.isNotBlank() }?.let {
                StatusPill(label = it, containerColor = AppColors.SurfaceEmphasis)
            }
            if (isWatched) {
                StatusPill(label = stringResource(R.string.watched_status), containerColor = AppColors.SurfaceEmphasis)
            }
        }

        Text(
            text = movie.name,
            style = MaterialTheme.typography.displayMedium,
            color = AppColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        ContentMetadataStrip(
            values = listOf(
                movie.releaseDate.orEmpty(),
                movie.duration.orEmpty(),
                movie.genre.orEmpty()
            )
        )

        ExternalRatingsStrip(
            ratings = externalRatings,
            isLoading = isLoadingExternalRatings
        )

        MovieVersionSelector(
            variants = movie.variants,
            selectedVariantId = movie.selectedVariantId ?: movie.id,
            onSelectVariant = onSelectVariant,
            edgeGutterStart = edgeGutterStart,
            edgeGutterEnd = edgeGutterEnd
        )

        DetailAlsoOnRow(
            copies = alsoOn,
            onOpenCopy = onOpenCopy,
            edgeGutterStart = edgeGutterStart,
            edgeGutterEnd = edgeGutterEnd
        )

        FocusSafeLazyRow(
            modifier = Modifier.focusRestorer(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            edgeGutterStart = edgeGutterStart,
            edgeGutterEnd = edgeGutterEnd
        ) {
            item { DetailActionButton(
                label = if (hasResume) {
                    stringResource(R.string.movie_detail_resume_from, formatPositionMs(resumePositionMs))
                } else {
                    stringResource(R.string.movie_detail_play)
                },
                onClick = onPlay,
                modifier = playButtonModifier,
                primary = true
            ) }
            item { DetailActionButton(stringResource(R.string.stream_url_copy), onCopyUrl) }
            item { DetailActionButton(stringResource(R.string.download_button_label), onDownload) }
            if (castAvailable) {
                item { DetailActionButton(
                    stringResource(if (isCasting) R.string.cast_launching else R.string.cast_button_label),
                    onCast, enabled = !isCasting
                ) }
            }
            if (hasTrailer) {
                item { DetailActionButton(stringResource(R.string.movie_detail_trailer), onPlayTrailer) }
            }
            item { DetailFavoriteButton(isFavorite = movie.isFavorite, onToggle = onToggleFavorite) }
            if (onToggleWatched != null) {
                item {
                    DetailActionButton(
                        label = stringResource(if (isWatched) R.string.watched_unmark else R.string.watched_mark),
                        onClick = onToggleWatched
                    )
                }
            }
        }

        Text(
            text = movie.plot?.ifBlank { stringResource(R.string.movie_plot_fallback) }
                ?: stringResource(R.string.movie_plot_fallback),
            style = MaterialTheme.typography.bodyLarge,
            color = AppColors.TextSecondary,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun MovieVersionSelector(
    variants: List<VodMovieVariant>,
    selectedVariantId: Long,
    onSelectVariant: (Long) -> Unit,
    edgeGutterStart: Dp = 0.dp,
    edgeGutterEnd: Dp = 0.dp
) {
    if (variants.size <= 1) return
    val labels = vodVersionLabels(variants, VodMovieVariant::label, VodMovieVariant::metadata)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.movie_detail_versions),
            style = MaterialTheme.typography.titleMedium,
            color = AppColors.TextPrimary
        )
        val listState = rememberLazyListState()
        val selectedFocus = remember { FocusRequester() }
        val selectedIndex = variants.indexOfFirst { it.rawMovieId == selectedVariantId }
        FocusSafeLazyRow(
            state = listState,
            modifier = Modifier.enterOnActiveItem(
                ActiveRowTarget(selectedFocus, selectedIndex, listState).takeIf { selectedIndex >= 0 }
            ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            edgeGutterStart = edgeGutterStart,
            edgeGutterEnd = edgeGutterEnd
        ) {
            itemsIndexed(variants, key = { _, variant -> variant.rawMovieId }) { index, variant ->
                val selected = variant.rawMovieId == selectedVariantId
                DetailVariantButton(
                    label = labels[index],
                    selected = selected,
                    onClick = { onSelectVariant(variant.rawMovieId) },
                    modifier = if (selected) Modifier.focusRequester(selectedFocus) else Modifier
                )
            }
        }
    }
}

internal fun copyStreamUrlToClipboard(context: android.content.Context, url: String?) {
    if (url.isNullOrBlank()) {
        Toast.makeText(context, context.getString(R.string.stream_url_copy_failed), Toast.LENGTH_SHORT).show()
        return
    }
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
        ?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.stream_url_clip_label), url))
    Toast.makeText(context, context.getString(R.string.stream_url_copied), Toast.LENGTH_SHORT).show()
}

@Composable
private fun MovieFactGrid(movie: Movie) {
    DetailInfoPanel(spacing = 12.dp) {
        movie.director?.takeIf { it.isNotBlank() }?.let {
            MovieFactRow(label = stringResource(R.string.movie_detail_director), value = it)
        }
        movie.releaseDate?.takeIf { it.isNotBlank() }?.let {
            MovieFactRow(label = stringResource(R.string.movie_detail_release_date), value = it)
        }
        movie.duration?.takeIf { it.isNotBlank() }?.let {
            MovieFactRow(label = stringResource(R.string.movie_detail_duration), value = it)
        }
        movie.genre?.takeIf { it.isNotBlank() }?.let {
            MovieFactRow(label = stringResource(R.string.movie_detail_genre), value = it)
        }
        movie.cast?.takeIf { it.isNotBlank() }?.let {
            MovieFactRow(label = stringResource(R.string.movie_detail_cast), value = it)
        }
    }
}

@Composable
private fun MovieFactRow(
    label: String,
    value: String
) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = AppColors.TextTertiary,
            modifier = Modifier.width(130.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = AppColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
