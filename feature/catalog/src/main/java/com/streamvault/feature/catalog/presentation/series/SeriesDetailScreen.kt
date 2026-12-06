package com.streamvault.feature.catalog.presentation.series

import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.ComfortZoneScrollOnFocus
import com.streamvault.core.ui.design.rememberInitialFocusModifier
import com.streamvault.core.ui.design.selectableFocusBorder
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
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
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
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.api.CatalogPlatformHost
import com.streamvault.feature.catalog.api.CatalogUiEvent
import com.streamvault.feature.catalog.presentation.catalogMessageText
import com.streamvault.feature.catalog.presentation.components.EpisodeRowCard
import com.streamvault.feature.catalog.presentation.components.DetailActionButton
import com.streamvault.feature.catalog.presentation.components.DetailBackButton
import com.streamvault.feature.catalog.presentation.components.DetailFavoriteButton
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
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.localization.episodeDisplayName
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.ExternalRatings
import com.streamvault.domain.model.Season
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodSeriesVariant
import com.streamvault.domain.model.VodVariantMetadata
import com.streamvault.domain.trakt.TraktCustomListItem
import com.streamvault.domain.trakt.TraktCustomListItemIdentity
import com.streamvault.domain.trakt.TraktCustomListItemType
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.localization.seasonDisplayName
import com.streamvault.domain.model.Result
import kotlinx.coroutines.launch

private const val EPISODE_DETAIL_PAGE_SIZE = 100

@Composable
fun SeriesDetailScreen(
    onEpisodeClick: (Episode, Series) -> Unit,
    onResumeClick: ((Episode) -> Unit)? = null,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    platformHost: CatalogPlatformHost? = null,
    viewModel: SeriesDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val series = uiState.series
    val context = LocalContext.current
    var ratingDialogOpen by remember { mutableStateOf(false) }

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

    if (uiState.isLoading) {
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
        SeriesDetailsUnavailableContent(
            message = when {
                uiState.detailsUnavailable -> stringResource(R.string.series_episodes_load_failed)
                else -> uiState.error
                    ?: uiState.errorResId?.let { stringResource(it) }
                    ?: stringResource(R.string.series_not_found)
            },
            variants = uiState.availableVariants,
            onSelectVariant = viewModel::selectSeriesVariant
        )
        return
    }

    SeriesDetailContent(
        series = series,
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
        traktLookupPending = uiState.traktLookupPending,
        // Not connected: the watchlist button reads "Connect Trakt in Settings" and opens Settings.
        onToggleTraktWatchlist = if (uiState.traktWatchlistConnected) viewModel::toggleTraktWatchlist else onOpenSettings,
        onRateOnTrakt = { ratingDialogOpen = true },
        onToggleFavorite = viewModel::toggleFavorite,
        onSelectVariant = viewModel::selectSeriesVariant,
        onSeasonSelected = viewModel::selectSeason,
        episodeVersions = uiState.episodeVersions,
        onSelectEpisodeVersion = viewModel::selectEpisodeVersion,
        onEpisodeClick = { episode -> onEpisodeClick(episode, series.sourceFor(episode)) },
        onResumeClick = onResumeClick ?: { episode -> onEpisodeClick(episode, series.sourceFor(episode)) },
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
        onCastResumeEpisode = viewModel::castResumeEpisode,
        onCastEpisode = viewModel::castEpisode,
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

@Composable
private fun SeriesDetailsUnavailableContent(
    message: String,
    variants: List<VodSeriesVariant>,
    onSelectVariant: (Long) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Canvas),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(horizontal = 32.dp)
        ) {
            Text(message, color = AppColors.Live)
            SeriesVersionSelector(
                variants = variants,
                selectedVariantId = -1L,
                onSelectVariant = onSelectVariant
            )
        }
    }
}

@Composable
private fun SeriesDetailContent(
    series: Series,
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
    traktLookupPending: Boolean,
    onToggleTraktWatchlist: () -> Unit,
    onRateOnTrakt: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSelectVariant: (Long) -> Unit,
    onSeasonSelected: (Season) -> Unit,
    episodeVersions: Map<EpisodeSlot, List<Episode>>,
    onSelectEpisodeVersion: (Episode) -> Unit,
    onEpisodeClick: (Episode) -> Unit,
    onResumeClick: (Episode) -> Unit,
    onCopyEpisodeUrl: suspend (Episode) -> String?,
    onDownloadEpisode: (Episode) -> Unit,
    onCastResumeEpisode: () -> Unit,
    onCastEpisode: (Episode) -> Unit,
    onBack: () -> Unit
) {
    val isTelevisionDevice = rememberIsTelevisionDevice()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val copyEpisodeUrl: (Episode) -> Unit = { episode ->
        coroutineScope.launch {
            copyStreamUrlToClipboard(context, onCopyEpisodeUrl(episode))
        }
    }
    val playButtonModifier = rememberInitialFocusModifier(
        key = series.id,
        enabled = resumeEpisode != null,
        tag = "SeriesDetailScreen",
        target = "Play button"
    )
    // Without a playable episode there is no primary CTA, so initial focus goes to the first action.
    val fallbackFocusModifier = rememberInitialFocusModifier(
        key = series.id,
        enabled = resumeEpisode == null,
        tag = "SeriesDetailScreen",
        target = "Favorite button"
    )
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
        var visibleEpisodeLimit by remember(selectedSeason?.seasonNumber) {
            mutableStateOf(EPISODE_DETAIL_PAGE_SIZE)
        }
        val visibleEpisodes = selectedSeason?.episodes.orEmpty().take(visibleEpisodeLimit)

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
                            Color.Transparent,
                            AppColors.HeroTop,
                            AppColors.HeroBottom
                        )
                    )
                )
        )

        ComfortZoneScrollOnFocus {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                item {
                    DetailBackButton(
                        contentDescription = stringResource(R.string.series_detail_back),
                        onClick = onBack
                    )
                }

                item {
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
                                    StatusPill(label = stringResource(R.string.nav_series), containerColor = AppColors.BrandMuted)
                                    series.rating.takeIf { it > 0f }?.let {
                                        StatusPill(
                                            label = formatVodRatingLabel(it),
                                            containerColor = AppColors.Warning,
                                            contentColor = Color.Black
                                        )
                                    }
                                    if (unwatchedEpisodeCount > 0) {
                                        StatusPill(
                                            label = stringResource(R.string.series_unwatched_badge, unwatchedEpisodeCount),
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
                                    onSelectVariant = onSelectVariant
                                )
                                Text(
                                    text = series.plot ?: stringResource(R.string.series_plot_fallback),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = AppColors.TextSecondary,
                                    maxLines = 5,
                                    overflow = TextOverflow.Ellipsis
                                )
                                resumeEpisode?.let { ep ->
                                    val hasProgress = ep.watchProgress > 5000L
                                    SeriesDetailActions(
                                        series = series,
                                        resumeEpisode = ep,
                                         hasProgress = hasProgress,
                                         isCasting = isCasting,
                                         onResumeClick = onResumeClick,
                                         onCopyUrl = { copyEpisodeUrl(ep) },
                                         onCast = onCastResumeEpisode,
                                         onToggleFavorite = onToggleFavorite,
                                         playButtonModifier = playButtonModifier
                                     )
                                }
                                if (resumeEpisode == null) {
                                    SeriesDetailFavoriteAction(
                                        series = series,
                                        onToggleFavorite = onToggleFavorite,
                                        modifier = fallbackFocusModifier
                                    )
                                }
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
                                    StatusPill(label = stringResource(R.string.nav_series), containerColor = AppColors.BrandMuted)
                                    series.rating.takeIf { it > 0f }?.let {
                                        StatusPill(
                                            label = formatVodRatingLabel(it),
                                            containerColor = AppColors.Warning,
                                            contentColor = Color.Black
                                        )
                                    }
                                    if (unwatchedEpisodeCount > 0) {
                                        StatusPill(
                                            label = stringResource(R.string.series_unwatched_badge, unwatchedEpisodeCount),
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
                                    onSelectVariant = onSelectVariant
                                )
                                Text(
                                    text = series.plot ?: stringResource(R.string.series_plot_fallback),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = AppColors.TextSecondary,
                                    maxLines = 5,
                                    overflow = TextOverflow.Ellipsis
                                )
                                resumeEpisode?.let { ep ->
                                    val hasProgress = ep.watchProgress > 5000L
                                    SeriesDetailActions(
                                        series = series,
                                        resumeEpisode = ep,
                                         hasProgress = hasProgress,
                                         isCasting = isCasting,
                                         onResumeClick = onResumeClick,
                                         onCopyUrl = { copyEpisodeUrl(ep) },
                                         onCast = onCastResumeEpisode,
                                         onToggleFavorite = onToggleFavorite,
                                         playButtonModifier = playButtonModifier
                                     )
                                }
                                if (resumeEpisode == null) {
                                    SeriesDetailFavoriteAction(
                                        series = series,
                                        onToggleFavorite = onToggleFavorite,
                                        modifier = fallbackFocusModifier
                                    )
                                }
                            }
                        }
                    }
                }

                val traktSeries = series.takeIf { it.tmdbId?.let { id -> id > 0L } == true }
                    ?: traktTmdbId?.let { series.copy(tmdbId = it) }
                // Disconnected users still get the "Connect Trakt" entry point; a connected user whose
                // show could not be matched sees the actions disabled, with the reason below them.
                if (traktSeries != null || !traktWatchlistConnected) {
                    item {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.chipGap),
                            verticalAlignment = Alignment.CenterVertically,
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
                            item {
                                TraktCustomListActionButton(
                                    item = (traktSeries ?: series).traktShowListItem(),
                                    additionalItems = (traktSeries ?: series).traktNestedListItems(),
                                )
                            }
                        }
                    }
                }
                else {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.chipGap),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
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
                            // Opaque SurfaceElevated plate: the reason never sits on artwork, so TextSecondary
                            // is measured against a known surface (see SeriesDetailContrastTest).
                            Text(
                                text = stringResource(
                                    if (traktLookupPending) R.string.trakt_show_matching else R.string.trakt_show_not_found
                                ),
                                modifier = Modifier
                                    .clip(BrowseShapes.Control)
                                    .background(AppColors.SurfaceElevated)
                                    .padding(horizontal = LocalAppSpacing.current.sm, vertical = LocalAppSpacing.current.xs),
                                style = MaterialTheme.typography.bodyMedium,
                                color = AppColors.TextSecondary,
                            )
                        }
                    }
                }

                if (series.seasons.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            DetailSectionHeading(stringResource(R.string.series_seasons))
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                contentPadding = PaddingValues(vertical = 2.dp)
                            ) {
                                items(series.seasons, key = { it.seasonNumber }) { season ->
                                    SeasonChip(
                                        season = season,
                                        isSelected = season == selectedSeason,
                                        onClick = { onSeasonSelected(season) }
                                    )
                                }
                            }
                        }
                    }
                }

                if (series.seasons.none { season -> season.episodes.isNotEmpty() }) {
                    item {
                        Text(
                            text = stringResource(R.string.series_episodes_empty),
                            color = AppColors.TextSecondary
                        )
                    }
                } else {
                    selectedSeason?.let { season ->
                        item {
                            DetailSectionHeading(
                                stringResource(R.string.series_episodes, season.episodes.size),
                                seasonDisplayName(season.name, season.seasonNumber)
                            )
                        }
                        val fallbackCover = series.posterUrl ?: series.backdropUrl
                        val rowKeys = episodeRowKeys(visibleEpisodes)
                        itemsIndexed(visibleEpisodes, key = { index, _ -> rowKeys[index] }) { _, episode ->
                            Column(verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)) {
                                EpisodeItem(
                                    episode = episode,
                                    fallbackImageUrl = fallbackCover,
                                    onClick = { onEpisodeClick(episode) },
                                    onCopyUrl = { copyEpisodeUrl(episode) },
                                    onDownload = { onDownloadEpisode(episode) },
                                    onCast = { onCastEpisode(episode) },
                                    isCasting = isCasting
                                )
                                episode.slot()?.let(episodeVersions::get)?.let { versions ->
                                    EpisodeVersionSelector(
                                        selected = episode,
                                        versions = versions,
                                        seriesVersions = series.variants,
                                        onSelect = onSelectEpisodeVersion
                                    )
                                }
                            }
                        }
                        if (visibleEpisodes.size < season.episodes.size) {
                            item {
                                DetailActionButton(
                                    label = stringResource(
                                        R.string.library_load_more,
                                        visibleEpisodes.size,
                                        season.episodes.size
                                    ),
                                    onClick = {
                                        visibleEpisodeLimit = (visibleEpisodeLimit + EPISODE_DETAIL_PAGE_SIZE)
                                            .coerceAtMost(season.episodes.size)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun Series.traktShowListItem(): TraktCustomListItem? {
    val showTmdbId = tmdbId?.takeIf { it > 0L } ?: return null
    return TraktCustomListItem(
        identity = TraktCustomListItemIdentity(TraktCustomListItemType.SHOW, showTmdbId),
        title = name,
        year = releaseDate?.take(4)?.toIntOrNull(),
    )
}

@Composable
private fun Series.traktNestedListItems(): List<TraktCustomListItem> {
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
private fun EpisodeVersionSelector(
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
    LazyRow(horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)) {
        itemsIndexed(versions, key = { _, episode -> episode.id }) { index, episode ->
            DetailVariantButton(
                label = labels[index],
                selected = episode.id == selected.id,
                onClick = { onSelect(episode) }
            )
        }
    }
}

@Composable
private fun SeriesVersionSelector(
    variants: List<VodSeriesVariant>,
    selectedVariantId: Long,
    onSelectVariant: (Long) -> Unit
) {
    if (variants.size <= 1) return
    val labels = vodVersionLabels(variants, VodSeriesVariant::label, VodSeriesVariant::metadata)
    Column(verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)) {
        Text(
            text = stringResource(R.string.series_detail_versions),
            style = MaterialTheme.typography.titleMedium,
            color = AppColors.TextPrimary
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)) {
            itemsIndexed(variants, key = { _, variant -> variant.rawSeriesId }) { index, variant ->
                val selected = variant.rawSeriesId == selectedVariantId
                DetailVariantButton(
                    label = labels[index],
                    selected = selected,
                    onClick = { onSelectVariant(variant.rawSeriesId) }
                )
            }
        }
    }
}

@Composable
private fun SeriesDetailActions(
    series: Series,
    resumeEpisode: Episode,
    hasProgress: Boolean,
    isCasting: Boolean,
    onResumeClick: (Episode) -> Unit,
    onCopyUrl: () -> Unit,
    onCast: () -> Unit,
    onToggleFavorite: () -> Unit,
    playButtonModifier: Modifier
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.chipGap), verticalAlignment = Alignment.CenterVertically) {
        item { DetailActionButton(
            label = if (hasProgress) {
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
            modifier = playButtonModifier,
            primary = true
        ) }
        item { DetailActionButton(stringResource(R.string.stream_url_copy), onCopyUrl) }
        item { DetailActionButton(
            stringResource(if (isCasting) R.string.cast_launching else R.string.cast_button_label),
            onCast, enabled = !isCasting
        ) }
        item { SeriesDetailFavoriteAction(series = series, onToggleFavorite = onToggleFavorite) }
    }
}

@Composable
private fun SeriesDetailFavoriteAction(
    series: Series,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier
) {
    DetailFavoriteButton(isFavorite = series.isFavorite, onToggle = onToggleFavorite, modifier = modifier)
}

@Composable
fun SeasonChip(
    season: Season,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.semantics { selected = isSelected },
        shape = ClickableSurfaceDefaults.shape(shape = BrowseShapes.Control),
        // Filled at rest, tonal when selected; a selected chip keeps its fill when focused and the ring carries focus.
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isSelected) AppColors.SelectedContainer else AppColors.ControlContainer,
            contentColor = if (isSelected) AppColors.OnSelectedContainer else AppColors.TextPrimary,
            focusedContainerColor = if (isSelected) AppColors.SelectedContainer else AppColors.SurfaceAccent,
            focusedContentColor = if (isSelected) AppColors.OnSelectedContainer else AppColors.TextPrimary
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
        // A selected chip keeps its fill when focused, so the scale (plus the ring) marks focus.
        scale = ClickableSurfaceDefaults.scale(focusedScale = BrowseFocusSpec.FocusedScale)
    ) {
        val spacing = LocalAppSpacing.current
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Selection is also shown by a check mark and weight, never by the container colour alone.
            if (isSelected) {
                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(spacing.md))
                Spacer(Modifier.width(spacing.xs))
            }
            Text(
                text = seasonDisplayName(season.name, season.seasonNumber),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
            )
        }
    }
}

@Composable
fun EpisodeItem(
    episode: Episode,
    fallbackImageUrl: String? = null,
    onClick: () -> Unit,
    onCopyUrl: () -> Unit,
    onDownload: () -> Unit,
    onCast: () -> Unit,
    isCasting: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TvClickableSurface(
            onClick = onClick,
            shape = ClickableSurfaceDefaults.shape(shape = BrowseShapes.Panel),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = AppColors.SurfaceElevated,
                focusedContainerColor = AppColors.SurfaceEmphasis
            ),
            border = selectableFocusBorder(BrowseShapes.Panel),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            modifier = Modifier.weight(1f)
        ) {
            EpisodeRowCard(
                episode = episode,
                fallbackImageUrl = fallbackImageUrl,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Column(
            modifier = Modifier.width(140.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            DetailActionButton(stringResource(R.string.download_button_label), onDownload,
                modifier = Modifier.fillMaxWidth(), compact = true)
            DetailActionButton(stringResource(R.string.stream_url_copy), onCopyUrl,
                modifier = Modifier.fillMaxWidth(), compact = true)
            DetailActionButton(
                stringResource(if (isCasting) R.string.cast_launching else R.string.cast_button_label),
                onCast, modifier = Modifier.fillMaxWidth(), enabled = !isCasting, compact = true)
        }
    }
}

private fun copyStreamUrlToClipboard(context: android.content.Context, url: String?) {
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
