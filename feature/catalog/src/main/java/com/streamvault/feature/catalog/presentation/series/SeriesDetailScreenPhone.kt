package com.streamvault.feature.catalog.presentation.series

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.components.phone.PhoneSectionHeader
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.layout.isRoomyPhoneLayout
import com.streamvault.core.ui.localization.episodeDisplayName
import com.streamvault.core.ui.localization.seasonDisplayName
import com.streamvault.core.ui.platform.LocalCastAvailable
import com.streamvault.core.ui.platform.rememberNotificationPermissionAsk
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.ExternalRatings
import com.streamvault.domain.model.Season
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodCopy
import com.streamvault.domain.model.VodSeriesVariant
import com.streamvault.domain.util.isPlaybackComplete
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.components.DetailActionButton
import com.streamvault.feature.catalog.presentation.components.DetailAlsoOnRow
import com.streamvault.feature.catalog.presentation.components.WatchedTick
import com.streamvault.feature.catalog.presentation.components.openTrailer
import com.streamvault.feature.catalog.presentation.components.watchedActionIcon
import com.streamvault.feature.catalog.presentation.components.resolveTrailerUrl
import com.streamvault.feature.catalog.presentation.components.DetailVariantButton
import com.streamvault.feature.catalog.presentation.components.ExternalRatingsStrip
import com.streamvault.feature.catalog.presentation.components.TraktCustomListActionButton
import com.streamvault.feature.catalog.presentation.components.TraktRatingActionButton
import com.streamvault.feature.catalog.presentation.components.TraktWatchlistActionButton
import com.streamvault.feature.catalog.presentation.components.phone.CatalogDetailPhoneMetrics
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailBadges
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailLayout
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailMessage
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailMoreButton
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailPlayButton
import com.streamvault.feature.catalog.presentation.components.phone.PhoneDetailPlot
import com.streamvault.feature.catalog.presentation.components.phone.phoneDetailGutter
import com.streamvault.feature.catalog.presentation.time.formatPositionMs
import kotlinx.coroutines.launch

/** Season chips that count as "on screen" when the page opens; a later season scrolls into view first. */
private const val PhoneSeasonChipsOnScreen = 3

/** Episode thumbnail, 16:9. */
private val PhoneEpisodeThumbWidth = 120.dp
private val PhoneEpisodeThumbHeight = 68.dp

/** Episode thumbnail on an upright tablet, 16:9. */
private val TabletEpisodeThumbWidth = 176.dp
private val TabletEpisodeThumbHeight = 99.dp

private const val PhoneEpisodePlotLines = 2
private const val TabletEpisodePlotLines = 3
private val PhoneEpisodeProgressHeight = 4.dp

/** Loading and error states of the series page on a phone: centred, wrapped text with a back button. */
@Composable
internal fun SeriesDetailPhoneStatus(
    isLoading: Boolean,
    errorMessage: String,
    variants: List<VodSeriesVariant>,
    onSelectVariant: (Long) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    PhoneDetailMessage(
        message = if (isLoading) stringResource(R.string.series_loading_details) else errorMessage,
        backContentDescription = stringResource(R.string.series_detail_back),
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
                if (variants.size > 1) {
                    SeriesVersionSelector(
                        variants = variants,
                        selectedVariantId = -1L,
                        onSelectVariant = onSelectVariant,
                    )
                }
            }
        },
    )
}

/**
 * Series detail for a phone (upright, upright tablet or on its side). The Play or Resume button is the one primary;
 * My list and the Trakt actions are secondary buttons in one row; Copy URL and Cast of the resume episode sit
 * behind More. Episodes are a vertical list; each row plays on tap and opens an action sheet from its overflow button.
 */
@Composable
internal fun SeriesDetailPhone(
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
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val castAvailable = LocalCastAvailable.current
    // A download shows its progress in a notification, so the first one asks for the permission; it starts either way.
    val askNotifications = rememberNotificationPermissionAsk()
    var moreOpen by remember { mutableStateOf(false) }
    var sheetEpisode by remember { mutableStateOf<Episode?>(null) }
    val copyEpisodeUrl: (Episode) -> Unit = { episode ->
        scope.launch { copyStreamUrlToClipboard(context, onCopyEpisodeUrl(episode)) }
    }
    val hasTrailer = resolveTrailerUrl(series.youtubeTrailer) != null
    val playTrailer: () -> Unit = { openTrailer(context, series.youtubeTrailer) }

    // A provider without a TMDB id still gets Trakt actions once the show is matched on Trakt.
    val traktSeries = series.takeIf { it.tmdbId?.let { id -> id > 0L } == true }
        ?: traktTmdbId?.let { series.copy(tmdbId = it) }
    val selectedChipIndex = series.seasons.indexOf(selectedSeason)
    val seasonChipsState = rememberLazyListState(
        initialFirstVisibleItemIndex = if (selectedChipIndex < PhoneSeasonChipsOnScreen) 0 else selectedChipIndex
    )

    val playLabel = resumeEpisode?.let { episode ->
        if (episode.watchProgress > 5000L) {
            stringResource(
                R.string.series_detail_resume,
                episode.seasonNumber,
                episode.episodeNumber,
                formatPositionMs(episode.watchProgress)
            )
        } else {
            stringResource(R.string.series_detail_play_episode, episode.seasonNumber, episode.episodeNumber)
        }
    }
    val seasonName = selectedSeason?.let { seasonDisplayName(it.name, it.seasonNumber) }
    val metadata = listOf(series.releaseDate, series.genre, seasonName)
        .filter { !it.isNullOrBlank() }
        .joinToString("  ·  ")
    val unwatchedLabel = if (unwatchedEpisodeCount > 0) {
        pluralStringResource(R.plurals.series_unwatched_badge, unwatchedEpisodeCount, unwatchedEpisodeCount)
    } else {
        null
    }
    val plot = series.plot?.takeIf { it.isNotBlank() } ?: stringResource(R.string.series_plot_fallback)
    val favoriteLabel = stringResource(if (series.isFavorite) R.string.favorites_remove else R.string.favorites_add)
    val trailerLabel = stringResource(R.string.movie_detail_trailer)
    val copyLabel = stringResource(R.string.stream_url_copy)
    val castLabel = stringResource(if (isCasting) R.string.cast_launching else R.string.cast_button_label)
    val downloadLabel = stringResource(R.string.download_button_label)
    val kindLabel = stringResource(R.string.nav_series)
    val traktReason = if (traktSeries == null && traktWatchlistConnected) {
        stringResource(traktLookupMessage)
    } else {
        null
    }
    val episodesTitle = stringResource(R.string.series_episodes)
    val emptyEpisodes = stringResource(R.string.series_episodes_empty)
    val seasonWatchedAction = rememberSeasonWatchedAction(selectedSeason, watchedEpisodeIds, onSetWatched)

    PhoneDetailLayout(
        backdropUrl = series.backdropUrl,
        backContentDescription = stringResource(R.string.series_detail_back),
        onBack = onBack,
        posterUrl = series.posterUrl ?: series.backdropUrl,
        title = series.name,
        metadata = metadata,
        badges = {
            PhoneDetailBadges(kindLabel = kindLabel, rating = series.rating, trailingLabel = unwatchedLabel)
        },
        primaryAction = if (resumeEpisode != null && playLabel != null) {
            { PhoneDetailPlayButton(label = playLabel, onClick = { onResumeClick(resumeEpisode) }) }
        } else {
            null
        },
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
                    icon = if (series.isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                )
            }
            seasonWatchedAction?.let { action ->
                item(key = "action-season-watched") {
                    DetailActionButton(
                        label = stringResource(
                            if (action.isWatched) R.string.watched_unmark_season else R.string.watched_mark_season
                        ),
                        onClick = action.onClick,
                        icon = watchedActionIcon(action.isWatched),
                    )
                }
            }
            seriesPhoneTraktActions(
                series = series,
                traktSeries = traktSeries,
                connected = traktWatchlistConnected,
                loaded = traktWatchlistLoaded,
                watchlisted = traktWatchlisted,
                watchlistBusy = traktWatchlistBusy,
                ratingBusy = traktRatingBusy,
                rating = traktUserRating,
                onToggleWatchlist = onToggleTraktWatchlist,
                onRate = onRateOnTrakt,
            )
            if (resumeEpisode != null) {
                item(key = "action-more") { PhoneDetailMoreButton(onClick = { moreOpen = true }) }
            }
        },
        content = {
            if (series.variants.size > 1) {
                item(key = "versions") {
                    Box(modifier = Modifier.phoneDetailGutter()) {
                        SeriesVersionSelector(
                            variants = series.variants,
                            selectedVariantId = series.selectedVariantId ?: series.id,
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
            if (isLoadingExternalRatings || externalRatings.hasAnyValue()) {
                item(key = "ratings") {
                    ExternalRatingsStrip(
                        ratings = externalRatings,
                        isLoading = isLoadingExternalRatings,
                        modifier = Modifier.phoneDetailGutter(),
                    )
                }
            }
            if (traktReason != null) {
                item(key = "trakt-reason") {
                    val spacing = LocalAppSpacing.current
                    // Opaque SurfaceElevated plate, as on the television page.
                    Text(
                        text = traktReason,
                        modifier = Modifier
                            .phoneDetailGutter()
                            .clip(BrowseShapes.Control)
                            .background(AppColors.SurfaceElevated)
                            .padding(horizontal = spacing.sm, vertical = spacing.xs),
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppColors.TextSecondary,
                    )
                }
            }
            seriesPhoneEpisodeSection(
                series = series,
                selectedSeason = selectedSeason,
                seasonChipsState = seasonChipsState,
                episodesTitle = episodesTitle,
                emptyEpisodes = emptyEpisodes,
                episodeVersions = episodeVersions,
                onSeasonSelected = onSeasonSelected,
                onSelectEpisodeVersion = onSelectEpisodeVersion,
                onEpisodeClick = onEpisodeClick,
                onEpisodeMore = { sheetEpisode = it },
                watchedEpisodeIds = watchedEpisodeIds,
            )
        },
    )

    if (moreOpen && resumeEpisode != null) {
        val actions = buildList {
            add(
                AppSheetAction(
                    label = copyLabel,
                    icon = Icons.Filled.ContentCopy,
                    onClick = { copyEpisodeUrl(resumeEpisode) },
                )
            )
            if (castAvailable) {
                add(
                    AppSheetAction(
                        label = castLabel,
                        icon = Icons.Filled.Cast,
                        enabled = !isCasting,
                        onClick = onCastResumeEpisode,
                    )
                )
            }
        }
        AppActionSheet(
            title = series.name,
            actions = actions,
            onDismissRequest = { moreOpen = false },
        )
    }

    sheetEpisode?.let { episode ->
        val isWatched = episode.id in watchedEpisodeIds
        val watchedEntries = onSetWatched?.let { episodeWatchedEntries(series, episode, watchedEpisodeIds, it) }.orEmpty()
        val actions = buildList {
            watchedEntries.forEachIndexed { index, entry ->
                add(
                    AppSheetAction(
                        label = entry.label,
                        icon = if (index == 0) watchedActionIcon(isWatched) else Icons.Filled.DoneAll,
                        onClick = entry.onClick,
                    )
                )
            }
            add(
                AppSheetAction(
                    label = downloadLabel,
                    icon = Icons.Filled.Download,
                    onClick = { askNotifications { onDownloadEpisode(episode) } },
                )
            )
            add(
                AppSheetAction(
                    label = copyLabel,
                    icon = Icons.Filled.ContentCopy,
                    onClick = { copyEpisodeUrl(episode) },
                )
            )
            if (castAvailable) {
                add(
                    AppSheetAction(
                        label = castLabel,
                        icon = Icons.Filled.Cast,
                        enabled = !isCasting,
                        onClick = { onCastEpisode(episode) },
                    )
                )
            }
        }
        AppActionSheet(
            title = episodeDisplayName(episode.title, episode.episodeNumber),
            subtitle = stringResource(R.string.label_episode_full, episode.episodeNumber),
            actions = actions,
            onDismissRequest = { sheetEpisode = null },
        )
    }
}

private fun ExternalRatings.hasAnyValue(): Boolean =
    imdb.available || rottenTomatoes.available || metacritic.available || tmdb.available

/** Trakt actions of the action row: the same three buttons as the television page, or the disabled stand-ins. */
private fun LazyListScope.seriesPhoneTraktActions(
    series: Series,
    traktSeries: Series?,
    connected: Boolean,
    loaded: Boolean,
    watchlisted: Boolean,
    watchlistBusy: Boolean,
    ratingBusy: Boolean,
    rating: Int?,
    onToggleWatchlist: () -> Unit,
    onRate: () -> Unit,
) {
    if (traktSeries != null || !connected) {
        item(key = "action-trakt-watchlist") {
            TraktWatchlistActionButton(
                hasIdentity = true,
                connected = connected,
                loaded = loaded,
                watchlisted = watchlisted,
                busy = watchlistBusy,
                onClick = onToggleWatchlist,
            )
        }
        item(key = "action-trakt-rating") {
            TraktRatingActionButton(
                hasIdentity = true,
                connected = connected,
                busy = ratingBusy,
                rating = rating,
                onClick = onRate,
            )
        }
        item(key = "action-trakt-lists") {
            TraktCustomListActionButton(
                item = (traktSeries ?: series).traktShowListItem(),
                additionalItems = (traktSeries ?: series).traktNestedListItems(),
            )
        }
    } else {
        item(key = "action-trakt-watchlist") {
            DetailActionButton(
                label = stringResource(R.string.trakt_watchlist_add),
                onClick = {},
                enabled = false,
                compact = true,
                icon = Icons.Outlined.BookmarkBorder,
            )
        }
        item(key = "action-trakt-rating") {
            DetailActionButton(
                label = stringResource(R.string.trakt_rating_action),
                onClick = {},
                enabled = false,
                compact = true,
                icon = Icons.Filled.Star,
            )
        }
        item(key = "action-trakt-lists") {
            DetailActionButton(
                label = stringResource(R.string.trakt_custom_lists_action),
                onClick = {},
                enabled = false,
                compact = true,
            )
        }
    }
}

/** Heading, season chips and the vertical episode list of the selected season. */
private fun LazyListScope.seriesPhoneEpisodeSection(
    series: Series,
    selectedSeason: Season?,
    seasonChipsState: androidx.compose.foundation.lazy.LazyListState,
    episodesTitle: String,
    emptyEpisodes: String,
    episodeVersions: Map<EpisodeSlot, List<Episode>>,
    onSeasonSelected: (Season) -> Unit,
    onSelectEpisodeVersion: (Episode) -> Unit,
    onEpisodeClick: (Episode) -> Unit,
    onEpisodeMore: (Episode) -> Unit,
    watchedEpisodeIds: Set<Long>,
) {
    val hasEpisodes = series.seasons.any { season -> season.episodes.isNotEmpty() }
    if (series.seasons.isNotEmpty()) {
        item(key = "episodes-heading") {
            PhoneSectionHeader(title = episodesTitle, modifier = Modifier.phoneDetailGutter())
        }
        item(key = "season-chips") {
            FocusSafeLazyRow(
                state = seasonChipsState,
                contentPadding = PaddingValues(horizontal = LocalAppSpacing.current.screenGutter),
                horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs),
                verticalAlignment = Alignment.CenterVertically,
                fadeWidth = 0.dp,
            ) {
                items(series.seasons, key = { it.seasonNumber }) { season ->
                    DetailVariantButton(
                        label = seasonDisplayName(season.name, season.seasonNumber),
                        selected = season == selectedSeason,
                        onClick = { onSeasonSelected(season) },
                    )
                }
            }
        }
        if (hasEpisodes && selectedSeason != null) {
            val fallbackCover = series.backdropUrl ?: series.posterUrl
            // Grouped versions share a slot; ungrouped duplicates get a row suffix so the keys stay unique.
            val rowKeys = episodeRowKeys(selectedSeason.episodes)
            itemsIndexed(selectedSeason.episodes, key = { index, _ -> "episode/${rowKeys[index]}" }) { _, episode ->
                val versions = episode.slot()?.let(episodeVersions::get)
                Column(
                    modifier = Modifier.phoneDetailGutter(),
                    verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs),
                ) {
                    PhoneEpisodeRow(
                        episode = episode,
                        fallbackImageUrl = fallbackCover,
                        isWatched = episode.id in watchedEpisodeIds,
                        onClick = { onEpisodeClick(episode) },
                        onMore = { onEpisodeMore(episode) },
                    )
                    versions?.let { episodeVersionList ->
                        EpisodeVersionSelector(
                            selected = episode,
                            versions = episodeVersionList,
                            seriesVersions = series.variants,
                            onSelect = onSelectEpisodeVersion,
                        )
                    }
                }
            }
        }
    }
    if (!hasEpisodes) {
        item(key = "episodes-empty") {
            Text(
                text = emptyEpisodes,
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextSecondary,
                modifier = Modifier.phoneDetailGutter(),
            )
        }
    }
}

/**
 * One episode as a row: 120 by 68dp thumbnail with the watch progress along its foot, episode number with duration,
 * the title, and a 48dp overflow button. A tap on the row plays; the overflow opens the action sheet.
 */
@Composable
private fun PhoneEpisodeRow(
    episode: Episode,
    fallbackImageUrl: String?,
    isWatched: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val roomy = isRoomyPhoneLayout()
    val name = episodeDisplayName(episode.title, episode.episodeNumber)
    val durationMs = episode.durationSeconds.toLong() * 1000L
    val showProgress = !isWatched && episode.watchProgress > 5000L && durationMs > 0L &&
        !isPlaybackComplete(episode.watchProgress, durationMs)
    val imageUrl = episode.coverUrl.takeIf { !it.isNullOrBlank() } ?: fallbackImageUrl
    val numberAndDuration = listOf(
        stringResource(R.string.label_episode_full, episode.episodeNumber),
        episode.duration.orEmpty(),
    ).filter { it.isNotBlank() }.joinToString("  ·  ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BrowseShapes.Panel)
            .background(AppColors.SurfaceElevated),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvClickableSurface(
            onClick = onClick,
            modifier = Modifier.weight(1f),
            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Panel),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = AppColors.TextPrimary,
                focusedContainerColor = AppColors.SurfaceEmphasis,
                focusedContentColor = AppColors.TextPrimary,
            ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(
                            width = if (roomy) TabletEpisodeThumbWidth else PhoneEpisodeThumbWidth,
                            height = if (roomy) TabletEpisodeThumbHeight else PhoneEpisodeThumbHeight,
                        )
                        .clip(BrowseShapes.Artwork)
                        .background(AppColors.SurfaceAccent),
                ) {
                    if (imageUrl != null) {
                        AsyncImage(
                            model = rememberCrossfadeImageModel(imageUrl),
                            contentDescription = null,
                            modifier = Modifier.matchParentSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                    if (isWatched) {
                        WatchedTick(
                            contentDescription = stringResource(R.string.watched_status),
                            modifier = Modifier.align(Alignment.TopEnd).padding(spacing.xxs),
                        )
                    }
                    if (showProgress) {
                        LinearProgressIndicator(
                            progress = { (episode.watchProgress.toFloat() / durationMs).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(PhoneEpisodeProgressHeight),
                            color = AppColors.Brand,
                            trackColor = AppColors.SurfaceEmphasis,
                            drawStopIndicator = {},
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    Text(
                        text = numberAndDuration,
                        style = MaterialTheme.typography.labelMedium,
                        color = AppColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleSmall,
                        color = AppColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!episode.plot.isNullOrBlank()) {
                        Text(
                            text = episode.plot.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = AppColors.TextSecondary,
                            maxLines = if (roomy) TabletEpisodePlotLines else PhoneEpisodePlotLines,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        TvIconButton(
            onClick = onMore,
            modifier = Modifier.size(CatalogDetailPhoneMetrics.MinTouchTarget),
        ) {
            Icon(
                imageVector = Icons.Filled.MoreVert,
                contentDescription = stringResource(R.string.series_episode_more_cd, name),
            )
        }
    }
}
