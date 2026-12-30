package com.streamvault.feature.catalog.presentation.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.ui.components.phone.PhoneBarIconAction
import com.streamvault.core.ui.components.phone.PhoneSectionHeader
import com.streamvault.core.ui.components.shell.BadgeScrimAlpha
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.components.ChannelCard
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingMenuActions
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingRemovalDialog
import com.streamvault.feature.catalog.presentation.components.MovieCard
import com.streamvault.feature.catalog.presentation.components.SeriesCard
import com.streamvault.feature.catalog.presentation.components.VodHeroModel
import com.streamvault.feature.catalog.presentation.components.LockedTile
import com.streamvault.feature.catalog.presentation.components.continueWatchingMinutesLeft
import com.streamvault.feature.catalog.presentation.components.continueWatchingTitle
import com.streamvault.feature.catalog.presentation.vod.CardLocks
import com.streamvault.feature.catalog.presentation.components.phone.CatalogPhoneMetrics
import com.streamvault.feature.catalog.presentation.components.phone.PhoneShelf
import com.streamvault.feature.catalog.presentation.components.phone.PhoneVodHero
import com.streamvault.feature.catalog.presentation.components.phone.phoneInnerGutter
import com.streamvault.feature.catalog.presentation.components.phone.phoneListEdgeBleed
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter

private val ProgressBarHeight = 4.dp
private val ShortcutWidth = 156.dp
private val ShortcutMinHeight = 76.dp
private val ShortcutDotSize = 12.dp
private val OverflowIconSize = 24.dp

/** Everything a Home shelf can do, bundled so the shelf composables stay short. */
private class PhoneHomeActions(
    val onMovieClick: (Movie) -> Unit,
    val onSeriesClick: (Series) -> Unit,
    val onContinueWatchingClick: (PlaybackHistory) -> Unit,
    val onPlaybackHistoryClick: (PlaybackHistory) -> Unit,
    val requestChannelPlay: (Channel, Boolean) -> Unit,
    val onChannelMenu: (Channel) -> Unit,
    val onDestinationRequested: (AppDestination) -> Unit,
    val continueWatchingMenu: ContinueWatchingMenuActions,
)

/**
 * Home on phones: one scrolling list with the hero, the notices and the shelves in the user's order. The television
 * keeps its own layout in `DashboardScreen`.
 */
@Composable
internal fun DashboardScreenPhone(
    uiState: DashboardUiState,
    orderedSections: List<AppHomeDashboardShelf>,
    heroTarget: HomeHeroTarget?,
    listState: LazyListState,
    nowMs: Long,
    isIncognito: Boolean,
    recordingChannelIds: Set<Long>,
    scheduledChannelIds: Set<Long>,
    viewModel: DashboardViewModel,
    requestChannelPlay: (Channel, Boolean) -> Unit,
    onChannelMenu: (Channel) -> Unit,
    onDestinationRequested: (AppDestination) -> Unit,
    onAddProvider: () -> Unit,
    onMovieClick: (Movie) -> Unit,
    onPlayMovie: (Movie) -> Unit,
    onSeriesClick: (Series) -> Unit,
    onPlaybackHistoryClick: (PlaybackHistory) -> Unit,
    onOpenHistoryDetails: (PlaybackHistory) -> Unit,
    showHomeEmpty: Boolean,
    onStremioShown: (Boolean) -> Unit,
    onCustomizeHome: () -> Unit,
    stremioContent: @Composable () -> Boolean,
) {
    val spacing = LocalAppSpacing.current
    val inner = phoneInnerGutter()
    val provider = uiState.provider

    val presentedSeriesFor: (PlaybackHistory) -> Series? = { history -> uiState.continueWatchingSeries.presentedFor(history) }
    val actions = PhoneHomeActions(
        onMovieClick = onMovieClick,
        onSeriesClick = onSeriesClick,
        onContinueWatchingClick = { history ->
            presentedSeriesFor(history)?.let(onSeriesClick) ?: onPlaybackHistoryClick(history)
        },
        onPlaybackHistoryClick = onPlaybackHistoryClick,
        requestChannelPlay = requestChannelPlay,
        onChannelMenu = onChannelMenu,
        onDestinationRequested = onDestinationRequested,
        continueWatchingMenu = ContinueWatchingMenuActions(
            onResume = onPlaybackHistoryClick,
            onRemove = viewModel::onRemoveContinueWatching,
            onOpenDetails = { history ->
                presentedSeriesFor(history)?.let(onSeriesClick) ?: onOpenHistoryDetails(history)
            },
            onMarkWatched = (viewModel::onMarkContinueWatchingWatched).takeUnless { isIncognito }
        ),
    )

    FocusSafeLazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(top = if (heroTarget != null) 0.dp else spacing.xs, bottom = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
        edgeBleed = phoneListEdgeBleed(),
    ) {
        if (provider == null) {
            item(key = "empty") {
                val itemScope = this
                Column(Modifier.fillMaxWidth()) {
                    val hasStremio = stremioContent()
                    if (!hasStremio) {
                        Box(
                            modifier = with(itemScope) { Modifier.fillParentMaxHeight() }
                                .fillMaxWidth()
                                .padding(horizontal = inner),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (uiState.isLoading) {
                                // Provider not delivered yet: show progress, not "no provider".
                                CircularProgressIndicator(color = BrowseColors.Brand)
                            } else {
                                PhoneEmptyDashboard(
                                    onAddProvider = onAddProvider,
                                    onOpenSettings = { onDestinationRequested(AppDestination.Settings()) },
                                )
                            }
                        }
                    }
                }
            }
            return@FocusSafeLazyColumn
        }

        heroTarget?.let { target ->
            item(key = "hero") {
                PhoneHomeHeroItem(
                    target = target,
                    resolve = viewModel::resolveHomeHero,
                    onResume = onPlaybackHistoryClick,
                    onPlayMovie = onPlayMovie,
                    onOpenSeries = onSeriesClick,
                    onOpenMovie = onMovieClick,
                    onOpenHistoryDetails = onOpenHistoryDetails,
                )
            }
        }
        item(key = "stremio_viewing") {
            val shown = stremioContent()
            SideEffect { onStremioShown(shown) }
        }
        if (uiState.isLoading && orderedSections.isEmpty()) {
            item(key = "dashboard_loading") {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = spacing.lg),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = BrowseColors.Brand)
                }
            }
        }
        if (uiState.providerWarnings.isNotEmpty()) {
            item(key = "provider_warnings") {
                PhoneProviderWarningCard(
                    warnings = uiState.providerWarnings,
                    onOpenSettings = { onDestinationRequested(AppDestination.Settings()) },
                )
            }
        }
        uiState.updateNotice?.let { notice ->
            item(key = "update_notice") {
                PhoneUpdateCard(
                    notice = notice,
                    onOpenSettings = { onDestinationRequested(AppDestination.Settings()) },
                    onInstallUpdate = viewModel::installDownloadedUpdate,
                )
            }
        }
        if (showHomeEmpty) {
            item(key = "home_empty") {
                PhoneEmptyHomeShelves(
                    destination = uiState.emptyHomeDestination(),
                    onOpen = onDestinationRequested,
                    onCustomize = onCustomizeHome,
                )
            }
        }
        items(
            items = orderedSections,
            key = { it.storageValue },
            contentType = { it.storageValue },
        ) { section ->
            PhoneHomeShelf(
                section = section,
                uiState = uiState,
                nowMs = nowMs,
                recordingChannelIds = recordingChannelIds,
                scheduledChannelIds = scheduledChannelIds,
                actions = actions,
            )
        }
    }
}

@Composable
private fun PhoneHomeHeroItem(
    target: HomeHeroTarget,
    resolve: suspend (HomeHeroTarget) -> VodHeroModel,
    onResume: (PlaybackHistory) -> Unit,
    onPlayMovie: (Movie) -> Unit,
    onOpenSeries: (Series) -> Unit,
    onOpenMovie: (Movie) -> Unit,
    onOpenHistoryDetails: (PlaybackHistory) -> Unit,
) {
    // Keyed by title, not by row: progress ticks on the same title must not reset the artwork to the placeholder.
    val key = target.phoneHeroKey()
    val model = remember(key) { mutableStateOf(target.placeholderModel()) }
    LaunchedEffect(key) { model.value = resolve(target) }
    val (labelRes, onClick) = when (target) {
        is HomeHeroTarget.Resume -> R.string.player_resume to { onResume(target.history) }
        is HomeHeroTarget.FreshMovie -> R.string.movie_detail_play to { onPlayMovie(target.movie) }
        is HomeHeroTarget.FreshSeries -> R.string.featured_details to { onOpenSeries(target.series) }
    }
    val onDetails: (() -> Unit)? = when (target) {
        is HomeHeroTarget.Resume -> { { target.series?.let(onOpenSeries) ?: onOpenHistoryDetails(target.history) } }
        is HomeHeroTarget.FreshMovie -> { { onOpenMovie(target.movie) } }
        is HomeHeroTarget.FreshSeries -> null
    }
    PhoneVodHero(
        model = model.value,
        actionLabel = stringResource(labelRes),
        onActionClick = onClick,
        secondaryActionLabel = onDetails?.let { stringResource(R.string.featured_details) },
        onSecondaryActionClick = onDetails,
    )
}

private fun HomeHeroTarget.phoneHeroKey(): String = when (this) {
    is HomeHeroTarget.Resume -> "resume:${history.providerId}:${history.seriesId ?: history.contentId}"
    is HomeHeroTarget.FreshMovie -> "movie:${movie.providerId}:${movie.id}"
    is HomeHeroTarget.FreshSeries -> "series:${series.providerId}:${series.id}"
}

/** A notice card on the screen gutter: opaque elevated surface, no stroke. */
@Composable
private fun PhoneNoticeCard(content: @Composable () -> Unit) {
    val spacing = LocalAppSpacing.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = phoneInnerGutter())
            .clip(BrowseShapes.Panel)
            // One step below the buttons inside it, so a secondary button still reads as a button.
            .background(BrowseColors.Surface)
            .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        content()
    }
}

@Composable
private fun PhoneProviderWarningCard(warnings: List<String>, onOpenSettings: () -> Unit) {
    PhoneNoticeCard {
        Text(
            text = stringResource(R.string.dashboard_warning_title),
            style = MaterialTheme.typography.titleMedium,
            color = BrowseColors.TextPrimary,
        )
        Text(
            text = warnings.take(3).joinToString(" | "),
            style = MaterialTheme.typography.bodyMedium,
            color = BrowseColors.TextSecondary,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
        )
        TvSecondaryButton(
            onClick = onOpenSettings,
            modifier = Modifier.widthIn(max = CatalogPhoneMetrics.HeroActionsMaxWidth),
            minHeight = CatalogPhoneMetrics.MinTouchTarget,
        ) {
            Text(
                text = stringResource(R.string.dashboard_warning_review),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PhoneUpdateCard(
    notice: DashboardUpdateNotice,
    onOpenSettings: () -> Unit,
    onInstallUpdate: () -> Unit,
) {
    PhoneNoticeCard {
        Text(
            text = stringResource(R.string.dashboard_update_title, notice.latestVersionName),
            style = MaterialTheme.typography.titleMedium,
            color = BrowseColors.TextPrimary,
        )
        Text(
            text = stringResource(
                if (notice.installPermissionRequired) {
                    R.string.dashboard_update_install_permission_required
                } else if (notice.installReady) {
                    R.string.dashboard_update_install_ready
                } else {
                    R.string.dashboard_update_available
                }
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = BrowseColors.TextSecondary,
        )
        // The single primary on Home: an update is the one action that needs a decision.
        TvButton(
            onClick = {
                if (notice.installReady || notice.installPermissionRequired) onInstallUpdate() else onOpenSettings()
            },
            modifier = Modifier
                .widthIn(max = CatalogPhoneMetrics.HeroActionsMaxWidth)
                .fillMaxWidth()
                .heightIn(min = CatalogPhoneMetrics.MinTouchTarget),
            colors = browsePrimaryButtonColors(),
        ) {
            Text(
                text = stringResource(
                    if (notice.installPermissionRequired) {
                        R.string.dashboard_update_allow_installs
                    } else if (notice.installReady) {
                        R.string.dashboard_update_open_installer
                    } else {
                        R.string.dashboard_update_open_settings
                    }
                ),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PhoneEmptyHomeShelves(
    destination: AppDestination,
    onOpen: (AppDestination) -> Unit,
    onCustomize: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = phoneInnerGutter(), vertical = spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(
            text = stringResource(R.string.dashboard_home_empty_title),
            style = MaterialTheme.typography.titleLarge,
            color = BrowseColors.TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(R.string.dashboard_home_empty_body),
            style = MaterialTheme.typography.bodyLarge,
            color = BrowseColors.TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        TvButton(
            onClick = { onOpen(destination) },
            modifier = Modifier
                .padding(top = spacing.xs)
                .widthIn(max = CatalogPhoneMetrics.HeroActionsMaxWidth)
                .fillMaxWidth()
                .heightIn(min = CatalogPhoneMetrics.MinTouchTarget),
            colors = browsePrimaryButtonColors(),
        ) {
            Text(
                text = stringResource(destination.emptyHomeLabel()),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TvSecondaryButton(
            onClick = onCustomize,
            modifier = Modifier.widthIn(max = CatalogPhoneMetrics.HeroActionsMaxWidth).fillMaxWidth(),
            minHeight = CatalogPhoneMetrics.MinTouchTarget,
        ) {
            Text(
                text = stringResource(R.string.dashboard_home_customize),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PhoneEmptyDashboard(onAddProvider: () -> Unit, onOpenSettings: () -> Unit) {
    val spacing = LocalAppSpacing.current
    Column(
        modifier = Modifier.widthIn(max = CatalogPhoneMetrics.HeroActionsMaxWidth + spacing.xl).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(
            text = stringResource(R.string.dashboard_empty_title),
            style = MaterialTheme.typography.titleLarge,
            color = BrowseColors.TextPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(R.string.dashboard_empty_body),
            style = MaterialTheme.typography.bodyLarge,
            color = BrowseColors.TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        TvButton(
            onClick = onAddProvider,
            modifier = Modifier
                .padding(top = spacing.xs)
                .widthIn(max = CatalogPhoneMetrics.HeroActionsMaxWidth)
                .fillMaxWidth()
                .heightIn(min = CatalogPhoneMetrics.MinTouchTarget),
            colors = browsePrimaryButtonColors(),
        ) {
            Text(
                text = stringResource(R.string.settings_add_provider),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TvSecondaryButton(
            onClick = onOpenSettings,
            modifier = Modifier.widthIn(max = CatalogPhoneMetrics.HeroActionsMaxWidth).fillMaxWidth(),
            minHeight = CatalogPhoneMetrics.MinTouchTarget,
        ) {
            Text(
                text = stringResource(R.string.nav_settings),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PhoneHomeShelf(
    section: AppHomeDashboardShelf,
    uiState: DashboardUiState,
    nowMs: Long,
    recordingChannelIds: Set<Long>,
    scheduledChannelIds: Set<Long>,
    actions: PhoneHomeActions,
) {
    val openLive: (Long) -> Unit = { categoryId -> actions.onDestinationRequested(AppDestination.LiveTv(categoryId)) }
    when (section) {
        AppHomeDashboardShelf.LIVE_SHORTCUTS -> PhoneShortcutShelf(
            title = stringResource(R.string.dashboard_live_shortcuts),
            shortcuts = uiState.liveShortcuts,
            onShortcutClick = { shortcut ->
                shortcut.categoryId?.let(openLive) ?: actions.onDestinationRequested(AppDestination.LiveTv())
            },
        )

        AppHomeDashboardShelf.FAVORITE_CHANNELS -> PhoneShelf(
            title = stringResource(R.string.dashboard_favorite_channels),
            items = uiState.favoriteChannels,
            key = { it.id },
            onSeeAll = { openLive(VirtualCategoryIds.FAVORITES) },
        ) { channel ->
            PhoneChannelTile(channel = channel, isLocked = uiState.cardLocks.isLocked(channel), onClick = { actions.requestChannelPlay(channel, true) })
        }

        AppHomeDashboardShelf.RECENT_CHANNELS -> PhoneShelf(
            title = stringResource(R.string.dashboard_recent_channels),
            items = uiState.recentChannels,
            key = { it.id },
            onSeeAll = { openLive(VirtualCategoryIds.RECENT) },
        ) { channel ->
            Box {
                ChannelCard(
                    channel = channel,
                    nowMs = nowMs,
                    isLocked = uiState.cardLocks.isLocked(channel),
                    isRecording = channel.id in recordingChannelIds,
                    isScheduledRecording = channel.id in scheduledChannelIds,
                    onClick = { actions.requestChannelPlay(channel, false) },
                    onLongClick = { actions.onChannelMenu(channel) },
                )
                // Long press is not discoverable under touch, so the menu also has a visible button. It takes the
                // top start corner: the card puts its LIVE, catch-up and recording badges at the top end.
                PhoneBarIconAction(
                    icon = Icons.Filled.MoreVert,
                    label = stringResource(com.streamvault.core.ui.R.string.navigation_more),
                    onClick = { actions.onChannelMenu(channel) },
                    modifier = Modifier.align(Alignment.TopStart),
                )
            }
        }

        AppHomeDashboardShelf.CONTINUE_WATCHING -> PhoneContinueWatchingShelf(
            title = stringResource(R.string.continue_watching_title),
            items = uiState.continueWatching,
            onItemClick = actions.onContinueWatchingClick,
            menu = actions.continueWatchingMenu,
            isLocked = uiState.cardLocks::isLocked,
        )

        AppHomeDashboardShelf.CONTINUE_WATCHING_MOVIES -> PhoneContinueWatchingShelf(
            title = stringResource(R.string.dashboard_continue_watching_movies),
            items = uiState.continueWatchingMovies,
            onItemClick = actions.onPlaybackHistoryClick,
            menu = actions.continueWatchingMenu,
            isLocked = uiState.cardLocks::isLocked,
        )

        AppHomeDashboardShelf.CONTINUE_WATCHING_SERIES -> PhoneContinueWatchingShelf(
            title = stringResource(R.string.dashboard_continue_watching_series),
            items = uiState.continueWatchingSeriesItems,
            onItemClick = actions.onContinueWatchingClick,
            menu = actions.continueWatchingMenu,
            isLocked = uiState.cardLocks::isLocked,
        )

        AppHomeDashboardShelf.PINNED_CATEGORIES -> Column(verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)) {
            uiState.pinnedMovieCategories.forEach { (categoryId, categoryName, movies) ->
                if (movies.isNotEmpty()) key("movies", categoryId) {
                    PhoneMovieShelf(categoryName, movies, null, uiState.cardLocks, actions)
                }
            }
            uiState.pinnedSeriesCategories.forEach { (categoryId, categoryName, seriesList) ->
                if (seriesList.isNotEmpty()) key("series", categoryId) {
                    PhoneSeriesShelf(categoryName, seriesList, null, uiState.cardLocks, actions)
                }
            }
        }

        AppHomeDashboardShelf.RECENT_MOVIES -> PhoneMovieShelf(
            stringResource(R.string.dashboard_recent_movies), uiState.recentMovies, AppDestination.Movies, uiState.cardLocks, actions
        )

        AppHomeDashboardShelf.RECENT_SERIES -> PhoneSeriesShelf(
            stringResource(R.string.dashboard_recent_series), uiState.recentSeries, AppDestination.Series, uiState.cardLocks, actions
        )

        AppHomeDashboardShelf.FAVORITE_MOVIES -> PhoneMovieShelf(
            stringResource(R.string.dashboard_favorite_movies), uiState.favoriteMovies, AppDestination.Movies, uiState.cardLocks, actions
        )

        AppHomeDashboardShelf.FAVORITE_SERIES -> PhoneSeriesShelf(
            stringResource(R.string.dashboard_favorite_series), uiState.favoriteSeries, AppDestination.Series, uiState.cardLocks, actions
        )

        AppHomeDashboardShelf.TRAKT_WATCHLIST_MOVIES -> PhoneMovieShelf(
            stringResource(R.string.dashboard_trakt_watchlist_movies), uiState.traktWatchlistMovies, AppDestination.Movies, uiState.cardLocks, actions
        )

        AppHomeDashboardShelf.TRAKT_WATCHLIST_SERIES -> PhoneSeriesShelf(
            stringResource(R.string.dashboard_trakt_watchlist_series), uiState.traktWatchlistSeries, AppDestination.Series, uiState.cardLocks, actions
        )

        AppHomeDashboardShelf.TOP_RATED_MOVIES -> PhoneMovieShelf(
            stringResource(R.string.dashboard_top_rated_movies), uiState.topRatedMovies, AppDestination.Movies, uiState.cardLocks, actions
        )

        AppHomeDashboardShelf.RECOMMENDED_MOVIES -> PhoneMovieShelf(
            stringResource(R.string.dashboard_recommended_movies), uiState.recommendedMovies, AppDestination.Movies, uiState.cardLocks, actions
        )
    }
}

@Composable
private fun PhoneMovieShelf(
    title: String,
    movies: List<Movie>,
    seeAll: AppDestination?,
    locks: CardLocks,
    actions: PhoneHomeActions,
) {
    PhoneShelf(
        title = title,
        items = movies,
        key = { it.id },
        onSeeAll = seeAll?.let { destination -> { actions.onDestinationRequested(destination) } },
    ) { movie ->
        MovieCard(
            movie = movie,
            isLocked = locks.isLocked(movie),
            onClick = { actions.onMovieClick(movie) },
            width = CatalogPhoneMetrics.PosterWidth,
            height = CatalogPhoneMetrics.PosterHeight,
        )
    }
}

@Composable
private fun PhoneSeriesShelf(
    title: String,
    seriesList: List<Series>,
    seeAll: AppDestination?,
    locks: CardLocks,
    actions: PhoneHomeActions,
) {
    PhoneShelf(
        title = title,
        items = seriesList,
        key = { it.id },
        onSeeAll = seeAll?.let { destination -> { actions.onDestinationRequested(destination) } },
    ) { series ->
        SeriesCard(
            series = series,
            isLocked = locks.isLocked(series),
            subtitle = series.releaseDate ?: stringResource(R.string.dashboard_updated_series_badge),
            onClick = { actions.onSeriesClick(series) },
            width = CatalogPhoneMetrics.PosterWidth,
            height = CatalogPhoneMetrics.PosterHeight,
        )
    }
}

/** Favourite channel: logo tile with the name under it (two lines at most). */
@Composable
private fun PhoneChannelTile(channel: Channel, isLocked: Boolean, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.width(CatalogPhoneMetrics.ChannelTileSize + spacing.xs * 2),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Panel),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (isLocked) LockedTile(
                Modifier.size(CatalogPhoneMetrics.ChannelTileSize).clip(BrowseShapes.Control)
            ) else ChannelLogoBadge(
                channelName = channel.name,
                logoUrl = channel.logoUrl,
                modifier = Modifier.size(CatalogPhoneMetrics.ChannelTileSize),
                shape = BrowseShapes.Control,
                backgroundColor = BrowseColors.SurfaceEmphasis,
                contentPadding = PaddingValues(spacing.xs),
                textStyle = MaterialTheme.typography.labelLarge,
                textColor = BrowseColors.TextPrimary,
            )
            Text(
                text = if (isLocked) stringResource(R.string.card_locked_channel) else channel.name,
                style = MaterialTheme.typography.labelMedium,
                color = BrowseColors.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PhoneShortcutShelf(
    title: String,
    shortcuts: List<DashboardLiveShortcut>,
    onShortcutClick: (DashboardLiveShortcut) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val inner = phoneInnerGutter()
    val shellGutter = LocalPhoneContentGutter.current
    Column(Modifier.fillMaxWidth()) {
        PhoneSectionHeader(title = title, modifier = Modifier.padding(start = inner))
        FocusSafeLazyRow(
            contentPadding = PaddingValues(horizontal = inner),
            horizontalArrangement = Arrangement.spacedBy(spacing.cardGap),
            edgeGutterStart = shellGutter,
            edgeGutterEnd = shellGutter,
            fadeWidth = 0.dp,
        ) {
            items(shortcuts, key = { "${it.type}:${it.categoryId}:${it.label}" }) { shortcut ->
                PhoneShortcutTile(shortcut = shortcut, onClick = { onShortcutClick(shortcut) })
            }
        }
    }
}

@Composable
private fun PhoneShortcutTile(shortcut: DashboardLiveShortcut, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    // The label names the shortcut; the dot is only a decoration, so no state rides on colour alone.
    val accent = when (shortcut.type) {
        DashboardShortcutType.FAVORITES -> BrowseColors.Warning
        DashboardShortcutType.RECENT -> BrowseColors.Success
        DashboardShortcutType.LAST_GROUP -> BrowseColors.Info
        DashboardShortcutType.CUSTOM_GROUP -> BrowseColors.Brand
    }
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.width(ShortcutWidth).heightIn(min = ShortcutMinHeight),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                Box(Modifier.size(ShortcutDotSize).clip(BrowseShapes.Control).background(accent))
                Text(
                    text = shortcut.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = BrowseColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = shortcut.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Continue Watching shelf: landscape cards with a visible overflow button that opens the same entries the TV's
 * long-press menu offers, as a bottom sheet. Removal keeps its confirm step.
 */
@Composable
private fun PhoneContinueWatchingShelf(
    title: String,
    items: List<PlaybackHistory>,
    onItemClick: (PlaybackHistory) -> Unit,
    menu: ContinueWatchingMenuActions,
    isLocked: (PlaybackHistory) -> Boolean,
) {
    if (items.isEmpty()) return
    var menuTarget by remember { mutableStateOf<PlaybackHistory?>(null) }
    var pendingRemoval by remember { mutableStateOf<PlaybackHistory?>(null) }

    PhoneShelf(title = title, items = items, key = { it.id }) { history ->
        PhoneContinueWatchingCard(
            history = history,
            isLocked = isLocked(history),
            onClick = { onItemClick(history) },
            onMenu = { menuTarget = history },
        )
    }

    val target = menuTarget
    if (target != null) {
        val isSeries = target.contentType == ContentType.SERIES || target.contentType == ContentType.SERIES_EPISODE
        val resumeLabel = stringResource(R.string.continue_watching_menu_resume)
        val detailsLabel = stringResource(R.string.continue_watching_menu_open_details)
        val watchedLabel = stringResource(
            if (isSeries) R.string.continue_watching_menu_mark_episode_watched else R.string.continue_watching_menu_mark_watched
        )
        val removeLabel = stringResource(R.string.continue_watching_menu_remove)
        val sheetActions = buildList {
            add(AppSheetAction(label = resumeLabel, icon = Icons.Filled.PlayArrow, onClick = { menu.onResume(target) }))
            menu.onOpenDetails?.let { openDetails ->
                add(AppSheetAction(label = detailsLabel, icon = Icons.Filled.Info, onClick = { openDetails(target) }))
            }
            menu.onMarkWatched?.let { markWatched ->
                add(AppSheetAction(label = watchedLabel, icon = Icons.Filled.Check, onClick = { markWatched(target) }))
            }
            add(
                AppSheetAction(
                    label = removeLabel,
                    icon = Icons.Filled.Delete,
                    destructive = true,
                    onClick = { pendingRemoval = target },
                )
            )
        }
        AppActionSheet(
            title = continueWatchingTitle(target, isLocked(target)),
            actions = sheetActions,
            onDismissRequest = { menuTarget = null },
        )
    }

    val removal = pendingRemoval
    if (removal != null) {
        ContinueWatchingRemovalDialog(
            history = removal,
            title = continueWatchingTitle(removal, isLocked(removal)),
            onDismiss = { pendingRemoval = null },
            onConfirm = {
                pendingRemoval = null
                menu.onRemove(removal)
            },
        )
    }
}

@Composable
private fun PhoneContinueWatchingCard(
    history: PlaybackHistory,
    isLocked: Boolean,
    onClick: () -> Unit,
    onMenu: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val progress = if (history.totalDurationMs > 0) {
        (history.resumePositionMs.toFloat() / history.totalDurationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val minutesLeft = continueWatchingMinutesLeft(history)
    val menuSize = CatalogPhoneMetrics.MinTouchTarget
    Box(Modifier.width(CatalogPhoneMetrics.WideCardWidth)) {
        TvClickableSurface(
            onClick = onClick,
            onLongClick = onMenu,
            modifier = Modifier.fillMaxWidth(),
            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Panel),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(CatalogPhoneMetrics.WideCardHeight)
                        .background(BrowseColors.SurfaceEmphasis),
                    contentAlignment = Alignment.Center,
                ) {
                    // Fallback always visible; covered by the image on a successful load.
                    if (isLocked) LockedTile(Modifier.fillMaxSize()) else Text(
                        text = phoneKindLabel(history),
                        style = MaterialTheme.typography.titleLarge,
                        color = BrowseColors.TextSecondary,
                    )
                    if (!isLocked && !history.posterUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = rememberCrossfadeImageModel(history.posterUrl),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                    // Rules 2 and 9: white ink on a black scrim of at least 55%, limited to the chip.
                    if (minutesLeft != null && !isLocked) {
                        Text(
                            text = phoneTimeLeftLabel(minutesLeft),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = spacing.xs, bottom = spacing.sm)
                                .background(Color.Black.copy(alpha = BadgeScrimAlpha), RoundedCornerShape(spacing.xxs))
                                .padding(horizontal = spacing.xs, vertical = spacing.xxs),
                        )
                    }
                    if (progress > 0f && !isLocked) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .height(ProgressBarHeight),
                            color = Color.White,
                            trackColor = Color.Black.copy(alpha = BadgeScrimAlpha),
                            drawStopIndicator = {},
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = menuSize)
                        .padding(start = spacing.xs, end = menuSize, top = spacing.xxs, bottom = spacing.xxs),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = continueWatchingTitle(history, isLocked),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = BrowseColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = phoneMetaLabel(history),
                        style = MaterialTheme.typography.bodyMedium,
                        color = BrowseColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        PhoneBarIconAction(
            icon = Icons.Filled.MoreVert,
            label = stringResource(com.streamvault.core.ui.R.string.navigation_more),
            onClick = onMenu,
            modifier = Modifier.align(Alignment.BottomEnd),
        )
    }
}

@Composable
private fun phoneKindLabel(history: PlaybackHistory): String = when (history.contentType) {
    ContentType.LIVE -> stringResource(R.string.card_live_badge)
    ContentType.MOVIE, ContentType.VOD -> stringResource(R.string.nav_vod)
    ContentType.SERIES, ContentType.SERIES_EPISODE -> stringResource(R.string.nav_series)
}

@Composable
private fun phoneMetaLabel(history: PlaybackHistory): String {
    val season = history.seasonNumber
    val episode = history.episodeNumber
    return when {
        history.contentType == ContentType.SERIES_EPISODE && season != null && episode != null ->
            stringResource(R.string.continue_watching_season_episode, season, episode)
        history.contentType == ContentType.MOVIE || history.contentType == ContentType.VOD ->
            stringResource(R.string.continue_watching_kind_movie)
        history.contentType == ContentType.LIVE -> stringResource(R.string.card_live_badge)
        else -> stringResource(R.string.nav_series)
    }
}

private const val MinutesPerHour = 60

@Composable
private fun phoneTimeLeftLabel(minutesLeft: Int): String {
    val hours = minutesLeft / MinutesPerHour
    val minutes = minutesLeft % MinutesPerHour
    return when {
        hours == 0 -> stringResource(R.string.continue_watching_time_left_m, minutes)
        minutes == 0 -> stringResource(R.string.continue_watching_time_left_h, hours)
        else -> stringResource(R.string.continue_watching_time_left_hm, hours, minutes)
    }
}
