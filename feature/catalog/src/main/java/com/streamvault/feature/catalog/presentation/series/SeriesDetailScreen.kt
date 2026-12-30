package com.streamvault.feature.catalog.presentation.series

import androidx.annotation.StringRes
import androidx.compose.ui.res.pluralStringResource
import com.streamvault.core.ui.design.ActiveRowTarget
import com.streamvault.core.ui.components.AppFilterChip
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.ComfortZoneScrollOnFocus
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.MoreContentFadeHeight
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.design.enterOnActiveItem
import com.streamvault.core.ui.design.exitToActiveRows
import com.streamvault.core.ui.design.fadeToBackdropVertically
import com.streamvault.core.ui.design.rememberHeroPageFadeBackdrop
import com.streamvault.core.ui.design.initialFocusTarget
import com.streamvault.core.ui.design.scrollListToTopOnFocus
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Star
import androidx.compose.foundation.layout.heightIn
import com.streamvault.core.ui.design.BrowseFocusSpec
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.platform.LocalCastAvailable
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.api.CatalogPlatformHost
import com.streamvault.feature.catalog.api.CatalogUiEvent
import com.streamvault.feature.catalog.presentation.catalogMessageText
import com.streamvault.feature.catalog.presentation.components.EpisodeCard
import com.streamvault.feature.catalog.presentation.components.EpisodeCardWidth
import com.streamvault.feature.catalog.presentation.components.DetailActionButton
import com.streamvault.feature.catalog.presentation.components.DetailBackButton
import com.streamvault.feature.catalog.presentation.components.DetailFavoriteButton
import com.streamvault.feature.catalog.presentation.components.openTrailer
import com.streamvault.feature.catalog.presentation.components.resolveTrailerUrl
import com.streamvault.feature.catalog.presentation.components.SeasonUnwatchedDialog
import com.streamvault.feature.catalog.presentation.components.dialogs.ActionMenuDialog
import com.streamvault.feature.catalog.presentation.components.dialogs.ActionMenuEntry
import com.streamvault.feature.catalog.presentation.components.DetailVariantButton
import com.streamvault.feature.catalog.presentation.components.vodVersionLabels
import com.streamvault.feature.catalog.presentation.components.DetailSectionHeading
import com.streamvault.feature.catalog.presentation.components.ExternalRatingsStrip
import com.streamvault.feature.catalog.presentation.components.formatVodRatingLabel
import com.streamvault.feature.catalog.presentation.components.TraktWatchlistActionButton
import com.streamvault.feature.catalog.presentation.components.TraktRatingActionButton
import com.streamvault.feature.catalog.presentation.components.TraktRatingDialog
import com.streamvault.feature.catalog.presentation.components.TraktCustomListActionButton
import com.streamvault.feature.catalog.presentation.time.formatPositionMs
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.core.ui.components.shell.ContentMetadataStrip
import com.streamvault.core.ui.components.shell.ArtworkPillAlpha
import com.streamvault.core.ui.components.shell.KindPill
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.localization.episodeDisplayName
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.feature.catalog.presentation.components.DetailLoadError
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.ExternalRatings
import com.streamvault.feature.catalog.presentation.vod.rememberVodPinGate
import com.streamvault.domain.model.Season
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodSeriesVariant
import com.streamvault.domain.model.VodVariantMetadata
import com.streamvault.domain.trakt.TraktCustomListItem
import com.streamvault.domain.trakt.TraktCustomListItemIdentity
import com.streamvault.domain.trakt.TraktCustomListItemType
import com.streamvault.core.ui.localization.seasonDisplayName
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.VodCopy
import com.streamvault.feature.catalog.presentation.components.DetailAlsoOnRow
import kotlinx.coroutines.launch

@Composable
fun SeriesDetailScreen(
    onEpisodeClick: (Episode, Series) -> Unit,
    onResumeClick: ((Episode) -> Unit)? = null,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSeriesCopy: (Series) -> Unit = {},
    platformHost: CatalogPlatformHost? = null,
    viewModel: SeriesDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isIncognito by viewModel.isIncognito.collectAsStateWithLifecycle()
    val series = uiState.series
    val context = LocalContext.current
    var ratingDialogOpen by remember { mutableStateOf(false) }
    val runWithPin = rememberVodPinGate(
        incorrectPinMessage = stringResource(R.string.series_incorrect_pin),
        verifyPin = viewModel::verifyPin,
        explainRejectedPin = viewModel::explainRejectedPin
    )

    val selectVersion: (Long) -> Unit = { id ->
        runWithPin({ viewModel.versionRequiresPin(id) }) { viewModel.selectSeriesVariant(id) }
    }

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
        when {
            uiState.detailsUnavailable -> R.string.series_episodes_load_failed
            else -> uiState.errorResId
                ?: if (uiState.error != null) R.string.series_detail_load_failed else R.string.series_not_found
        }
    )

    if (currentAppLayout().isPhone && series == null) {
        SeriesDetailPhoneStatus(
            isLoading = uiState.isLoading,
            errorMessage = loadErrorMessage,
            onRetry = viewModel::retry,
            variants = uiState.availableVariants,
            onSelectVariant = selectVersion,
            onBack = onBack
        )
        return
    }

    // Switching versions reloads the details; keeping the old page on screen keeps focus on the chip instead of
    // tearing the whole screen down for a spinner.
    if (uiState.isLoading && series == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AppColors.Canvas),
            contentAlignment = Alignment.Center
        ) {
            Text(stringResource(R.string.series_loading_details), color = AppColors.TextSecondary)
        }
        return
    }

    if (series == null) {
        DetailLoadError(message = loadErrorMessage, onRetry = viewModel::retry, onBack = onBack) {
            SeriesVersionSelector(
                variants = uiState.availableVariants,
                selectedVariantId = -1L,
                onSelectVariant = selectVersion
            )
        }
        return
    }

    SeriesDetailContent(
        series = series,
        alsoOn = uiState.alsoOn,
        // A copy opens like any other series: its detail page resolves the provider from the row id.
        onOpenCopy = { copy ->
            runWithPin({ viewModel.requiresPin(copy) }) {
                onOpenSeriesCopy(Series(id = copy.contentId, name = series.name, providerId = copy.providerId))
            }
        },
        selectedSeason = uiState.selectedSeason,
        resumeEpisode = uiState.resumeEpisode,
        unwatchedEpisodeCount = uiState.unwatchedEpisodeCount,
        isCasting = uiState.isCasting,
        externalRatings = uiState.externalRatings,
        isLoadingExternalRatings = uiState.isLoadingExternalRatings,
        traktWatchlistConnected = uiState.traktWatchlistConnected,
        traktWatchlistLoaded = uiState.traktWatchlistLoaded,
        traktWatchlisted = uiState.traktWatchlisted,
        traktWatchlistBusy = uiState.traktWatchlistBusy,
        traktUserRating = uiState.traktUserRating,
        traktRatingBusy = uiState.traktRatingBusy,
        traktTmdbId = uiState.traktResolvedTmdbId?.takeIf { uiState.traktResolvedSeriesId == series.id },
        traktLookupMessage = when {
            uiState.traktLookupPending -> R.string.trakt_show_matching
            uiState.traktUnreachable -> R.string.trakt_show_unreachable
            else -> R.string.trakt_show_not_found
        },
        // Not connected: the watchlist button reads "Connect Trakt in Settings" and opens Settings.
        onToggleTraktWatchlist = if (uiState.traktWatchlistConnected) viewModel::toggleTraktWatchlist else onOpenSettings,
        onRateOnTrakt = { ratingDialogOpen = true },
        onToggleFavorite = viewModel::toggleFavorite,
        onSelectVariant = selectVersion,
        onSeasonSelected = viewModel::selectSeason,
        episodeVersions = uiState.episodeVersions,
        onSelectEpisodeVersion = viewModel::selectEpisodeVersion,
        watchedEpisodeIds = uiState.watchedEpisodeIds,
        onSetWatched = (viewModel::setEpisodesWatched).takeUnless { isIncognito },
        onEpisodeClick = { episode ->
            runWithPin({ viewModel.episodeRequiresPin(episode) }) {
                onEpisodeClick(episode, series.sourceFor(episode))
            }
        },
        onResumeClick = { episode ->
            runWithPin({ viewModel.episodeRequiresPin(episode) }) {
                onResumeClick?.invoke(episode) ?: onEpisodeClick(episode, series.sourceFor(episode))
            }
        },
        onCopyEpisodeUrl = { episode ->
            when (val result = viewModel.resolveCopyStreamUrl(episode)) {
                is Result.Success -> result.data
                is Result.Error -> null
                Result.Loading -> null
            }
        },
        onDownloadEpisode = { episode ->
            viewModel.downloadEpisode(episode)
        },
        onCastResumeEpisode = {
            uiState.resumeEpisode?.let { episode ->
                runWithPin({ viewModel.episodeRequiresPin(episode) }) { viewModel.castEpisode(episode) }
            }
        },
        onCastEpisode = { episode ->
            runWithPin({ viewModel.episodeRequiresPin(episode) }) { viewModel.castEpisode(episode) }
        },
        onBack = onBack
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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SeriesDetailContent(
    series: Series,
    alsoOn: List<VodCopy>,
    onOpenCopy: (VodCopy) -> Unit,
    selectedSeason: Season?,
    resumeEpisode: Episode?,
    unwatchedEpisodeCount: Int,
    isCasting: Boolean,
    externalRatings: ExternalRatings,
    isLoadingExternalRatings: Boolean,
    traktWatchlistConnected: Boolean,
    traktWatchlistLoaded: Boolean,
    traktWatchlisted: Boolean,
    traktWatchlistBusy: Boolean,
    traktUserRating: Int?,
    traktRatingBusy: Boolean,
    traktTmdbId: Long?,
    @StringRes traktLookupMessage: Int,
    onToggleTraktWatchlist: () -> Unit,
    onRateOnTrakt: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSelectVariant: (Long) -> Unit,
    onSeasonSelected: (Season) -> Unit,
    episodeVersions: Map<EpisodeSlot, List<Episode>>,
    onSelectEpisodeVersion: (Episode) -> Unit,
    watchedEpisodeIds: Set<Long>,
    onSetWatched: ((List<Episode>, Boolean) -> Unit)?,
    onEpisodeClick: (Episode) -> Unit,
    onResumeClick: (Episode) -> Unit,
    onCopyEpisodeUrl: suspend (Episode) -> String?,
    onDownloadEpisode: (Episode) -> Unit,
    onCastResumeEpisode: () -> Unit,
    onCastEpisode: (Episode) -> Unit,
    onBack: () -> Unit
) {
    if (currentAppLayout().isPhone) {
        SeriesDetailPhone(
            series = series,
            alsoOn = alsoOn,
            onOpenCopy = onOpenCopy,
            selectedSeason = selectedSeason,
            resumeEpisode = resumeEpisode,
            unwatchedEpisodeCount = unwatchedEpisodeCount,
            isCasting = isCasting,
            externalRatings = externalRatings,
            isLoadingExternalRatings = isLoadingExternalRatings,
            traktWatchlistConnected = traktWatchlistConnected,
            traktWatchlistLoaded = traktWatchlistLoaded,
            traktWatchlisted = traktWatchlisted,
            traktWatchlistBusy = traktWatchlistBusy,
            traktUserRating = traktUserRating,
            traktRatingBusy = traktRatingBusy,
            traktTmdbId = traktTmdbId,
            traktLookupMessage = traktLookupMessage,
            onToggleTraktWatchlist = onToggleTraktWatchlist,
            onRateOnTrakt = onRateOnTrakt,
            onToggleFavorite = onToggleFavorite,
            onSelectVariant = onSelectVariant,
            onSeasonSelected = onSeasonSelected,
            episodeVersions = episodeVersions,
            onSelectEpisodeVersion = onSelectEpisodeVersion,
            watchedEpisodeIds = watchedEpisodeIds,
            onSetWatched = onSetWatched,
            onEpisodeClick = onEpisodeClick,
            onResumeClick = onResumeClick,
            onCopyEpisodeUrl = onCopyEpisodeUrl,
            onDownloadEpisode = onDownloadEpisode,
            onCastResumeEpisode = onCastResumeEpisode,
            onCastEpisode = onCastEpisode,
            onBack = onBack
        )
        return
    }
    val isTelevisionDevice = rememberIsTelevisionDevice()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val copyEpisodeUrl: (Episode) -> Unit = { episode ->
        coroutineScope.launch {
            copyStreamUrlToClipboard(context, onCopyEpisodeUrl(episode))
        }
    }
    val seasonWatchedAction = rememberSeasonWatchedAction(selectedSeason, watchedEpisodeIds, onSetWatched)
    // Rule 17: initial focus goes to Play/Resume, or to the first control (My list) when there is nothing to play.
    // Picking another version swaps the series id; keying on the version group keeps focus on the chip.
    val initialFocusModifier = Modifier.initialFocusTarget(
        key = series.logicalGroupId.takeIf { it.isNotBlank() } ?: series.id,
        tag = "SeriesDetailScreen",
        target = if (resumeEpisode != null) "Play button" else "My list button"
    )
    // Leaving the action row lands on the active item of the row beyond it: Down on the active season chip, Up on
    // the active version. Spatial search alone picks the nearest item instead (the first version, or a card past the
    // chips). A target exists only while it is in the visible row, so the route is off otherwise.
    val selectedChipFocus = remember { FocusRequester() }
    val selectedChipIndex = series.seasons.indexOf(selectedSeason)
    val seasonChipsState = rememberLazyListState(
        initialFirstVisibleItemIndex = if (selectedChipIndex < SeasonChipsOnScreen) 0 else selectedChipIndex
    )
    val selectedVersionFocus = remember { FocusRequester() }
    val selectedVersionIndex = series.variants.indexOfFirst { it.rawSeriesId == (series.selectedVariantId ?: series.id) }
    val versionsState = rememberLazyListState()
    val actionsExitRoute = Modifier.exitToActiveRows(
        down = ActiveRowTarget(selectedChipFocus, selectedChipIndex, seasonChipsState),
        up = ActiveRowTarget(selectedVersionFocus, selectedVersionIndex, versionsState)
            .takeIf { series.variants.size > 1 }
    )
    // A provider without a TMDB id still gets Trakt actions once the show is matched on Trakt. Disconnected users
    // keep the "Connect Trakt" entry point; a connected user whose show could not be matched sees the actions
    // disabled, with the reason below the header.
    val traktSeries = series.takeIf { it.tmdbId?.let { id -> id > 0L } == true }
        ?: traktTmdbId?.let { series.copy(tmdbId = it) }
    val traktActions: LazyListScope.() -> Unit = {
        if (traktSeries != null || !traktWatchlistConnected) {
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
            item {
                TraktCustomListActionButton(
                    item = (traktSeries ?: series).traktShowListItem(),
                    additionalItems = (traktSeries ?: series).traktNestedListItems(),
                )
            }
        } else {
            item {
                DetailActionButton(
                    label = stringResource(R.string.trakt_watchlist_add),
                    onClick = {},
                    enabled = false,
                    compact = true,
                    icon = Icons.Outlined.BookmarkBorder,
                )
            }
            item {
                DetailActionButton(
                    label = stringResource(R.string.trakt_rating_action),
                    onClick = {},
                    enabled = false,
                    compact = true,
                    icon = Icons.Filled.Star,
                )
            }
            item {
                DetailActionButton(
                    label = stringResource(R.string.trakt_custom_lists_action),
                    onClick = {},
                    enabled = false,
                    compact = true,
                )
            }
        }
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Canvas)
    ) {
        val compactLayout = !isTelevisionDevice && maxWidth < 900.dp
        val heroHeight = when {
            maxWidth < 700.dp -> 220.dp
            !isTelevisionDevice && maxWidth < 900.dp -> 280.dp
            else -> 420.dp
        }
        val contentPadding = if (compactLayout) {
            PaddingValues(horizontal = 16.dp, vertical = 20.dp)
        } else {
            PaddingValues(horizontal = 56.dp, vertical = 36.dp)
        }
        val posterWidth = if (compactLayout) 132.dp else 220.dp
        // Rows grow into the screen padding so cards slide off the screen edge instead of being cut at the padding.
        val screenGutter = contentPadding.calculateLeftPadding(LayoutDirection.Ltr)

        AsyncImage(
            model = rememberCrossfadeImageModel(series.backdropUrl ?: series.posterUrl),
            contentDescription = series.name,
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
                        colors = listOf(
                            // Light themes carry dark text up to the top edge, so a transparent start leaves it
                            // on raw artwork (1.15:1 chips, 2.35:1 title over black). Dark themes keep the fade-in.
                            if (AppColors.current.isLight) AppColors.HeroTop else Color.Transparent,
                            AppColors.HeroTop,
                            AppColors.HeroBottom
                        )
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
                            contentDescription = stringResource(R.string.series_detail_back),
                            onClick = onBack
                        )
                    }
                }

                item {
                    Box(modifier = Modifier.scrollListToTopOnFocus(listState)) {
                        if (compactLayout) {
                            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                                Box(
                                    modifier = Modifier
                                        .width(posterWidth)
                                        .aspectRatio(2f / 3f)
                                        .clip(BrowseShapes.Panel)
                                        .background(AppColors.SurfaceElevated)
                                        .border(1.dp, AppColors.Outline, BrowseShapes.Panel)
                                ) {
                                    AsyncImage(
                                        model = rememberCrossfadeImageModel(series.posterUrl ?: series.backdropUrl),
                                        contentDescription = series.name,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                }

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        KindPill(label = stringResource(R.string.nav_series))
                                        series.rating.takeIf { it > 0f }?.let {
                                            StatusPill(
                                                label = formatVodRatingLabel(it),
                                                containerColor = AppColors.Warning,
                                                contentColor = contentOnColor(AppColors.Warning),
                                                containerAlpha = ArtworkPillAlpha
                                            )
                                        }
                                        if (unwatchedEpisodeCount > 0) {
                                            StatusPill(
                                                label = pluralStringResource(R.plurals.series_unwatched_badge, unwatchedEpisodeCount, unwatchedEpisodeCount),
                                                containerColor = AppColors.SurfaceEmphasis
                                            )
                                        }
                                    }
                                    Text(
                                        text = series.name,
                                        style = MaterialTheme.typography.displayMedium,
                                        color = AppColors.TextPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    ContentMetadataStrip(
                                        values = listOf(
                                            series.releaseDate.orEmpty(),
                                            series.genre.orEmpty(),
                                            selectedSeason?.let { seasonDisplayName(it.name, it.seasonNumber) }.orEmpty()
                                        )
                                    )
                                    ExternalRatingsStrip(
                                        ratings = externalRatings,
                                        isLoading = isLoadingExternalRatings
                                    )
                                    SeriesVersionSelector(
                                        variants = series.variants,
                                        selectedVariantId = series.selectedVariantId ?: series.id,
                                        onSelectVariant = onSelectVariant,
                                        activeVariantFocus = selectedVersionFocus,
                                        listState = versionsState,
                                        edgeGutterStart = screenGutter,
                                        edgeGutterEnd = screenGutter
                                    )
                                    DetailAlsoOnRow(
                                        copies = alsoOn,
                                        onOpenCopy = onOpenCopy,
                                        edgeGutterStart = screenGutter,
                                        edgeGutterEnd = screenGutter
                                    )
                                    Text(
                                        text = series.plot ?: stringResource(R.string.series_plot_fallback),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = AppColors.TextSecondary,
                                        maxLines = 5,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    SeriesDetailActions(
                                        series = series,
                                        resumeEpisode = resumeEpisode,
                                        isCasting = isCasting,
                                        onResumeClick = onResumeClick,
                                        onCopyUrl = { resumeEpisode?.let(copyEpisodeUrl) },
                                        onCast = onCastResumeEpisode,
                                        onToggleFavorite = onToggleFavorite,
                                        seasonWatchedAction = seasonWatchedAction,
                                        initialFocusModifier = initialFocusModifier,
                                        traktActions = traktActions,
                                        modifier = actionsExitRoute,
                                        edgeGutterStart = screenGutter,
                                        edgeGutterEnd = screenGutter
                                    )
                                }
                            }
                        } else {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(24.dp),
                                verticalAlignment = Alignment.Bottom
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
                                        model = rememberCrossfadeImageModel(series.posterUrl ?: series.backdropUrl),
                                        contentDescription = series.name,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                }

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(18.dp)
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        KindPill(label = stringResource(R.string.nav_series))
                                        series.rating.takeIf { it > 0f }?.let {
                                            StatusPill(
                                                label = formatVodRatingLabel(it),
                                                containerColor = AppColors.Warning,
                                                contentColor = contentOnColor(AppColors.Warning),
                                                containerAlpha = ArtworkPillAlpha
                                            )
                                        }
                                        if (unwatchedEpisodeCount > 0) {
                                            StatusPill(
                                                label = pluralStringResource(R.plurals.series_unwatched_badge, unwatchedEpisodeCount, unwatchedEpisodeCount),
                                                containerColor = AppColors.SurfaceEmphasis
                                            )
                                        }
                                    }
                                    Text(
                                        text = series.name,
                                        style = MaterialTheme.typography.displayMedium,
                                        color = AppColors.TextPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    ContentMetadataStrip(
                                        values = listOf(
                                            series.releaseDate.orEmpty(),
                                            series.genre.orEmpty(),
                                            selectedSeason?.let { seasonDisplayName(it.name, it.seasonNumber) }.orEmpty()
                                        )
                                    )
                                    ExternalRatingsStrip(
                                        ratings = externalRatings,
                                        isLoading = isLoadingExternalRatings
                                    )
                                    SeriesVersionSelector(
                                        variants = series.variants,
                                        selectedVariantId = series.selectedVariantId ?: series.id,
                                        onSelectVariant = onSelectVariant,
                                        activeVariantFocus = selectedVersionFocus,
                                        listState = versionsState,
                                        edgeGutterEnd = screenGutter
                                    )
                                    DetailAlsoOnRow(
                                        copies = alsoOn,
                                        onOpenCopy = onOpenCopy,
                                        edgeGutterEnd = screenGutter
                                    )
                                    Text(
                                        text = series.plot ?: stringResource(R.string.series_plot_fallback),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = AppColors.TextSecondary,
                                        maxLines = 5,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    SeriesDetailActions(
                                        series = series,
                                        resumeEpisode = resumeEpisode,
                                        isCasting = isCasting,
                                        onResumeClick = onResumeClick,
                                        onCopyUrl = { resumeEpisode?.let(copyEpisodeUrl) },
                                        onCast = onCastResumeEpisode,
                                        onToggleFavorite = onToggleFavorite,
                                        seasonWatchedAction = seasonWatchedAction,
                                        initialFocusModifier = initialFocusModifier,
                                        traktActions = traktActions,
                                        modifier = actionsExitRoute,
                                        edgeGutterEnd = screenGutter
                                    )
                                }
                            }
                        }
                    }
                }

                if (traktSeries == null && traktWatchlistConnected) {
                    item {
                        // Opaque SurfaceElevated plate: the reason never sits on artwork, so TextSecondary
                        // is measured against a known surface (see SeriesDetailContrastTest).
                        Text(
                            text = stringResource(traktLookupMessage),
                            modifier = Modifier
                                .clip(BrowseShapes.Control)
                                .background(AppColors.SurfaceElevated)
                                .padding(horizontal = LocalAppSpacing.current.sm, vertical = LocalAppSpacing.current.xs),
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppColors.TextSecondary,
                        )
                    }
                }

                seasonAndEpisodeItems(
                    series = series,
                    selectedSeason = selectedSeason,
                    onSeasonSelected = onSeasonSelected,
                    onEpisodeClick = onEpisodeClick,
                    onDownloadEpisode = onDownloadEpisode,
                    onCopyEpisodeUrl = copyEpisodeUrl,
                    onCastEpisode = onCastEpisode,
                    isCasting = isCasting,
                    episodeVersions = episodeVersions,
                    onSelectEpisodeVersion = onSelectEpisodeVersion,
                    watchedEpisodeIds = watchedEpisodeIds,
                    onSetWatched = onSetWatched,
                    edgeGutter = screenGutter,
                    selectedChipFocus = selectedChipFocus,
                    seasonChipsState = seasonChipsState
                )
            }
        }
    }
}

private const val SeasonChipsOnScreen = 6

/** One Episodes section: heading, season chips, then the episode card row of the selected season. Internal so the D-pad map can be tested alone. */
internal fun LazyListScope.seasonAndEpisodeItems(
    series: Series,
    selectedSeason: Season?,
    onSeasonSelected: (Season) -> Unit,
    onEpisodeClick: (Episode) -> Unit,
    onDownloadEpisode: (Episode) -> Unit,
    onCopyEpisodeUrl: ((Episode) -> Unit)? = null,
    onCastEpisode: ((Episode) -> Unit)? = null,
    isCasting: Boolean = false,
    episodeVersions: Map<EpisodeSlot, List<Episode>> = emptyMap(),
    onSelectEpisodeVersion: (Episode) -> Unit = {},
    watchedEpisodeIds: Set<Long> = emptySet(),
    onSetWatched: ((List<Episode>, Boolean) -> Unit)? = null,
    edgeGutter: Dp = 0.dp,
    selectedChipFocus: FocusRequester = FocusRequester(),
    seasonChipsState: LazyListState
) {
    val hasEpisodes = series.seasons.any { season -> season.episodes.isNotEmpty() }
    if (series.seasons.isNotEmpty()) {
        // Chips and cards share one item so the gap between them is set here, not by the list's 24dp item spacing.
        item {
            Column(verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DetailSectionHeading(stringResource(R.string.series_episodes))
                    FocusSafeLazyRow(
                        state = seasonChipsState,
                        modifier = Modifier.enterOnActiveItem(
                            ActiveRowTarget(selectedChipFocus, series.seasons.indexOf(selectedSeason), seasonChipsState)
                                .takeIf { series.seasons.contains(selectedSeason) }
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        edgeGutterStart = edgeGutter,
                        edgeGutterEnd = edgeGutter
                    ) {
                        items(series.seasons, key = { it.seasonNumber }) { season ->
                            val isSelected = season == selectedSeason
                            AppFilterChip(
                                label = seasonDisplayName(season.name, season.seasonNumber),
                                selected = isSelected,
                                onClick = { onSeasonSelected(season) },
                                modifier = if (isSelected) Modifier.focusRequester(selectedChipFocus) else Modifier
                            )
                        }
                    }
                }
                if (hasEpisodes) {
                    selectedSeason?.let { season ->
                        SeasonEpisodeRow(
                            series = series,
                            season = season,
                            selectedChipFocus = selectedChipFocus,
                            seasonChipsState = seasonChipsState,
                            episodeVersions = episodeVersions,
                            onEpisodeClick = onEpisodeClick,
                            onDownloadEpisode = onDownloadEpisode,
                            onCopyEpisodeUrl = onCopyEpisodeUrl,
                            onCastEpisode = onCastEpisode,
                            isCasting = isCasting,
                            onSelectEpisodeVersion = onSelectEpisodeVersion,
                            watchedEpisodeIds = watchedEpisodeIds,
                            onSetWatched = onSetWatched,
                            edgeGutter = edgeGutter
                        )
                    }
                }
            }
        }
    }

    if (!hasEpisodes) {
        item {
            Text(
                text = stringResource(R.string.series_episodes_empty),
                color = AppColors.TextSecondary
            )
        }
    }
}

@Composable
private fun SeasonEpisodeRow(
    series: Series,
    season: Season,
    selectedChipFocus: FocusRequester,
    seasonChipsState: LazyListState,
    episodeVersions: Map<EpisodeSlot, List<Episode>>,
    onEpisodeClick: (Episode) -> Unit,
    onDownloadEpisode: (Episode) -> Unit,
    onCopyEpisodeUrl: ((Episode) -> Unit)?,
    onCastEpisode: ((Episode) -> Unit)?,
    isCasting: Boolean,
    onSelectEpisodeVersion: (Episode) -> Unit,
    watchedEpisodeIds: Set<Long>,
    onSetWatched: ((List<Episode>, Boolean) -> Unit)?,
    edgeGutter: Dp
) {
    var menuEpisode by remember { mutableStateOf<Episode?>(null) }
    val fallbackCover = series.backdropUrl ?: series.posterUrl
    val castEpisode = onCastEpisode.takeIf { LocalCastAvailable.current }
    FocusSafeLazyRow(
        // Up leaves for the active season chip; spatial search alone skips chips that are not above the card.
        modifier = Modifier
            .exitToActiveRows(
                down = null,
                up = ActiveRowTarget(selectedChipFocus, series.seasons.indexOf(season), seasonChipsState)
            )
            .focusRestorer(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        // Headroom for the focused card's scale and ring; the chips' own padding supplies the rest of the gap.
        contentPadding = PaddingValues(vertical = LocalAppSpacing.current.xs),
        edgeGutterStart = edgeGutter,
        edgeGutterEnd = edgeGutter
    ) {
        // Grouped versions share a slot; ungrouped duplicates get a row suffix so the keys stay unique.
        val rowKeys = episodeRowKeys(season.episodes)
        itemsIndexed(season.episodes, key = { index, _ -> rowKeys[index] }) { _, episode ->
            // The column bounds the version selector: its LazyRow would crash with infinite width
            // inside this horizontal row.
            Column(
                modifier = Modifier.width(EpisodeCardWidth),
                verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)
            ) {
                val versions = episode.slot()?.let(episodeVersions::get)
                val isWatched = episode.id in watchedEpisodeIds
                EpisodeCard(
                    episode = episode,
                    isWatched = isWatched,
                    onToggleWatched = onSetWatched?.let { set -> { set(listOf(episode), !isWatched) } },
                    onLongClick = onSetWatched?.let { { menuEpisode = episode } },
                    fallbackImageUrl = fallbackCover,
                    hasVersionRowBelow = versions != null,
                    onClick = { onEpisodeClick(episode) },
                    onDownload = { onDownloadEpisode(episode) },
                    onCopyUrl = onCopyEpisodeUrl?.let { copy -> { copy(episode) } },
                    onCast = castEpisode?.let { cast -> { cast(episode) } },
                    isCasting = isCasting
                )
                versions?.let { episodeVersionList ->
                    EpisodeVersionSelector(
                        selected = episode,
                        versions = episodeVersionList,
                        seriesVersions = series.variants,
                        onSelect = onSelectEpisodeVersion
                    )
                }
            }
        }
    }
    val episode = menuEpisode
    if (episode != null && onSetWatched != null) {
        ActionMenuDialog(
            title = episodeDisplayName(episode.title, episode.episodeNumber),
            entries = episodeWatchedEntries(series, episode, watchedEpisodeIds, onSetWatched),
            onDismissRequest = { menuEpisode = null }
        )
    }
}

/** The watched actions of one episode: the television menu and the phone sheet show the same ones. */
@Composable
internal fun episodeWatchedEntries(
    series: Series,
    episode: Episode,
    watchedEpisodeIds: Set<Long>,
    onSetWatched: (List<Episode>, Boolean) -> Unit
): List<ActionMenuEntry> {
    val isWatched = episode.id in watchedEpisodeIds
    val toggleLabel = stringResource(if (isWatched) R.string.watched_unmark else R.string.watched_mark)
    val upToHereLabel = stringResource(R.string.watched_mark_up_to_here)
    return buildList {
        add(ActionMenuEntry(toggleLabel) { onSetWatched(listOf(episode), !isWatched) })
        val upToHere = episodesUpTo(series, episode)
        // Not when it would do nothing, or only what the first entry does.
        if (upToHere.any { it.id != episode.id && it.id !in watchedEpisodeIds }) {
            add(ActionMenuEntry(upToHereLabel) { onSetWatched(upToHere, true) })
        }
    }
}

/** What the season button does: mark the season, or ask before unmarking a season that is watched already. */
internal class SeasonWatchedAction(val isWatched: Boolean, val onClick: () -> Unit)

@Composable
internal fun rememberSeasonWatchedAction(
    season: Season?,
    watchedEpisodeIds: Set<Long>,
    onSetWatched: ((List<Episode>, Boolean) -> Unit)?
): SeasonWatchedAction? {
    var confirming by remember(season?.seasonNumber) { mutableStateOf(false) }
    if (season == null || season.episodes.isEmpty() || onSetWatched == null) return null
    if (confirming) {
        SeasonUnwatchedDialog(
            seasonName = seasonDisplayName(season.name, season.seasonNumber),
            onDismiss = { confirming = false },
            onConfirm = {
                confirming = false
                onSetWatched(season.episodes, false)
            }
        )
    }
    val isWatched = season.episodes.all { it.id in watchedEpisodeIds }
    return SeasonWatchedAction(isWatched) {
        if (isWatched) confirming = true else onSetWatched(season.episodes, true)
    }
}

internal fun Series.traktShowListItem(): TraktCustomListItem? {
    val showTmdbId = tmdbId?.takeIf { it > 0L } ?: return null
    return TraktCustomListItem(
        identity = TraktCustomListItemIdentity(TraktCustomListItemType.SHOW, showTmdbId),
        title = name,
        year = releaseDate?.take(4)?.toIntOrNull(),
    )
}

@Composable
internal fun Series.traktNestedListItems(): List<TraktCustomListItem> {
    val showTmdbId = tmdbId?.takeIf { it > 0L } ?: return emptyList()
    val items = mutableListOf<TraktCustomListItem>()
    seasons.forEach { season ->
        items += TraktCustomListItem(
            identity = TraktCustomListItemIdentity(
                type = TraktCustomListItemType.SEASON,
                tmdbId = showTmdbId,
                seasonNumber = season.seasonNumber,
            ),
            title = "$name · ${seasonDisplayName(season.name, season.seasonNumber)}",
        )
        season.episodes.forEach { episode ->
            if (episode.episodeNumber > 0) {
                val episodeNumber = stringResource(
                    R.string.continue_watching_season_episode,
                    episode.seasonNumber,
                    episode.episodeNumber,
                )
                items += TraktCustomListItem(
                    identity = TraktCustomListItemIdentity(
                        type = TraktCustomListItemType.EPISODE,
                        tmdbId = showTmdbId,
                        seasonNumber = episode.seasonNumber,
                        episodeNumber = episode.episodeNumber,
                    ),
                    title = "$name · $episodeNumber · ${episodeDisplayName(episode.title, episode.episodeNumber)}",
                )
            }
        }
    }
    return items
}

private fun Series.sourceFor(episode: Episode): Series {
    if (id == episode.seriesId) return this
    val source = variants.firstOrNull { it.rawSeriesId == episode.seriesId } ?: return this
    return copy(id = source.rawSeriesId, seriesId = source.seriesId, providerSeriesId = source.providerSeriesId)
}

@Composable
internal fun EpisodeVersionSelector(
    selected: Episode,
    versions: List<Episode>,
    seriesVersions: List<VodSeriesVariant>,
    onSelect: (Episode) -> Unit
) {
    val sources = seriesVersions.associateBy { it.rawSeriesId }
    val labels = vodVersionLabels(
        versions,
        technicalLabel = { sources[it.seriesId]?.label.orEmpty() },
        metadata = { sources[it.seriesId]?.metadata ?: VodVariantMetadata() }
    )
    val listState = rememberLazyListState()
    val selectedFocus = remember { FocusRequester() }
    val selectedIndex = versions.indexOfFirst { it.id == selected.id }
    FocusSafeLazyRow(
        state = listState,
        modifier = Modifier.enterOnActiveItem(
            ActiveRowTarget(selectedFocus, selectedIndex, listState).takeIf { selectedIndex >= 0 }
        ),
        horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)
    ) {
        itemsIndexed(versions, key = { _, episode -> episode.id }) { index, episode ->
            val isSelected = episode.id == selected.id
            DetailVariantButton(
                label = labels[index],
                selected = isSelected,
                onClick = { onSelect(episode) },
                modifier = if (isSelected) Modifier.focusRequester(selectedFocus) else Modifier
            )
        }
    }
}

@Composable
internal fun SeriesVersionSelector(
    variants: List<VodSeriesVariant>,
    selectedVariantId: Long,
    onSelectVariant: (Long) -> Unit,
    activeVariantFocus: FocusRequester = FocusRequester(),
    listState: LazyListState = rememberLazyListState(),
    edgeGutterStart: Dp = 0.dp,
    edgeGutterEnd: Dp = 0.dp
) {
    if (variants.size <= 1) return
    val labels = vodVersionLabels(variants, VodSeriesVariant::label, VodSeriesVariant::metadata)
    Column(verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)) {
        Text(
            text = stringResource(R.string.series_detail_versions),
            style = MaterialTheme.typography.titleMedium,
            color = AppColors.TextPrimary
        )
        FocusSafeLazyRow(
            state = listState,
            modifier = Modifier.enterOnActiveItem(
                ActiveRowTarget(activeVariantFocus, variants.indexOfFirst { it.rawSeriesId == selectedVariantId }, listState)
                    .takeIf { variants.any { it.rawSeriesId == selectedVariantId } }
            ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            edgeGutterStart = edgeGutterStart,
            edgeGutterEnd = edgeGutterEnd
        ) {
            itemsIndexed(variants, key = { _, variant -> variant.rawSeriesId }) { index, variant ->
                val selected = variant.rawSeriesId == selectedVariantId
                DetailVariantButton(
                    label = labels[index],
                    selected = selected,
                    onClick = { onSelectVariant(variant.rawSeriesId) },
                    modifier = if (selected) Modifier.focusRequester(activeVariantFocus) else Modifier
                )
            }
        }
    }
}

/** Primary Play/Resume, secondary Copy URL, Cast, Trailer and My list, then secondary Trakt actions. */
@Composable
private fun SeriesDetailActions(
    series: Series,
    resumeEpisode: Episode?,
    isCasting: Boolean,
    onResumeClick: (Episode) -> Unit,
    onCopyUrl: () -> Unit,
    onCast: () -> Unit,
    onToggleFavorite: () -> Unit,
    seasonWatchedAction: SeasonWatchedAction?,
    traktActions: LazyListScope.() -> Unit,
    modifier: Modifier = Modifier,
    initialFocusModifier: Modifier = Modifier,
    edgeGutterStart: Dp = 0.dp,
    edgeGutterEnd: Dp = 0.dp
) {
    val castAvailable = LocalCastAvailable.current
    val context = LocalContext.current
    val hasTrailer = resolveTrailerUrl(series.youtubeTrailer) != null
    FocusSafeLazyRow(
        modifier = modifier.focusRestorer(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        edgeGutterStart = edgeGutterStart,
        edgeGutterEnd = edgeGutterEnd
    ) {
        // Keyed: marking the last episode takes the first buttons away, and focus must stay on the button pressed.
        if (resumeEpisode != null) {
            item(key = "play") {
                DetailActionButton(
                    label = if (resumeEpisode.watchProgress > 5000L) {
                        stringResource(
                            R.string.series_detail_resume,
                            resumeEpisode.seasonNumber,
                            resumeEpisode.episodeNumber,
                            formatPositionMs(resumeEpisode.watchProgress)
                        )
                    } else {
                        stringResource(
                            R.string.series_detail_play_episode,
                            resumeEpisode.seasonNumber,
                            resumeEpisode.episodeNumber
                        )
                    },
                    onClick = { onResumeClick(resumeEpisode) },
                    modifier = initialFocusModifier,
                    primary = true
                )
            }
            item(key = "copy") { DetailActionButton(stringResource(R.string.stream_url_copy), onCopyUrl) }
            if (castAvailable) {
                item(key = "cast") {
                    DetailActionButton(
                        stringResource(if (isCasting) R.string.cast_launching else R.string.cast_button_label),
                        onCast, enabled = !isCasting
                    )
                }
            }
        }
        if (hasTrailer) {
            item(key = "trailer") {
                DetailActionButton(stringResource(R.string.movie_detail_trailer), { openTrailer(context, series.youtubeTrailer) })
            }
        }
        item(key = "favorite") {
            DetailFavoriteButton(
                isFavorite = series.isFavorite,
                onToggle = onToggleFavorite,
                modifier = if (resumeEpisode == null) initialFocusModifier else Modifier
            )
        }
        seasonWatchedAction?.let { action ->
            item(key = "season-watched") {
                DetailActionButton(
                    label = stringResource(
                        if (action.isWatched) R.string.watched_unmark_season else R.string.watched_mark_season
                    ),
                    onClick = action.onClick
                )
            }
        }
        traktActions()
    }
}

internal fun copyStreamUrlToClipboard(context: android.content.Context, url: String?) {
    if (url.isNullOrBlank()) {
        Toast.makeText(context, context.getString(R.string.stream_url_copy_failed), Toast.LENGTH_SHORT).show()
        return
    }
    context.getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.stream_url_clip_label), url))
    Toast.makeText(context, context.getString(R.string.stream_url_copied), Toast.LENGTH_SHORT).show()
}


/**
 * Stable, unique LazyColumn keys for episode rows. The slot key (season/episode number) is kept for the
 * first row of each slot so focus/scroll state survives version switches; repeats of the same slot (two
 * languages, parts, re-uploads) or of the same id get a disambiguating suffix instead of crashing with
 * "Key was already used".
 */
internal fun episodeRowKeys(episodes: List<Episode>): List<String> {
    val used = HashSet<String>()
    return episodes.map { episode ->
        val base = episode.slot()?.let { "episode/${it.seasonNumber}/${it.episodeNumber}" } ?: "row/${episode.id}"
        var key = base
        if (!used.add(key)) {
            key = "$base/row/${episode.id}"
            var n = 1
            while (!used.add(key)) key = "$base/row/${episode.id}/${n++}"
        }
        key
    }
}
