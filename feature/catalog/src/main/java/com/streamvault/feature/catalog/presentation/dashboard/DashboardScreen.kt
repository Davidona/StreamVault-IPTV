package com.streamvault.feature.catalog.presentation.dashboard

import com.streamvault.core.ui.layout.isPortraitLayout

import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.vod.ProtectedVodPinDialog
import kotlinx.coroutines.launch
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.feature.catalog.presentation.components.CatalogChannelProgressTicker
import com.streamvault.feature.catalog.presentation.components.CategoryRow
import com.streamvault.feature.catalog.presentation.components.ChannelCard
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingRow
import com.streamvault.feature.catalog.presentation.components.MovieCard
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.feature.catalog.presentation.components.SeriesCard
import com.streamvault.core.ui.components.shell.AppHeroHeader
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.feature.catalog.presentation.time.LocalCatalogTimeFormat
import com.streamvault.feature.catalog.presentation.time.createCatalogDateTimeFormat
import com.streamvault.feature.catalog.api.CatalogDashboardShelfCustomizationContent
import com.streamvault.feature.catalog.api.CatalogNavigationChrome
import com.streamvault.feature.catalog.api.CatalogScaffoldContent
import com.streamvault.core.navigation.AppDestination
import com.streamvault.core.ui.design.BrowseColors.Brand as Primary
import com.streamvault.core.ui.design.BrowseColors.Focus as FocusBorder
import com.streamvault.core.ui.design.BrowseColors.SurfaceElevated as SurfaceElevated
import com.streamvault.core.ui.design.BrowseColors.SurfaceEmphasis as SurfaceHighlight
import com.streamvault.core.ui.design.BrowseColors.TextPrimary as OnBackground
import com.streamvault.core.ui.design.BrowseColors.TextPrimary as TextPrimary
import com.streamvault.core.ui.design.BrowseColors.TextTertiary as OnSurfaceDim
import com.streamvault.core.ui.design.BrowseColors.TextTertiary as TextTertiary
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Series
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvIconButton

private data class PendingProtectedChannel(
    val channel: Channel,
    val isFavorite: Boolean,
    val combinedProfileId: Long?
)

@Composable
fun DashboardScreen(
    onDestinationRequested: (AppDestination) -> Unit,
    onAddProvider: () -> Unit,
    onRecentChannelClick: (Channel, Long?) -> Unit,
    onFavoriteChannelClick: (Channel, Long?) -> Unit,
    onMovieClick: (Movie) -> Unit,
    onSeriesClick: (Series) -> Unit,
    onPlaybackHistoryClick: (PlaybackHistory) -> Unit,
    scaffold: CatalogScaffoldContent,
    dashboardShelfCustomizationContent: CatalogDashboardShelfCustomizationContent,
    stremioContent: @Composable () -> Boolean = { false },
    viewModel: DashboardViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val recordingChannelIds by viewModel.recordingChannelIds.collectAsStateWithLifecycle()
    val scheduledChannelIds by viewModel.scheduledChannelIds.collectAsStateWithLifecycle()
    val nowMs by CatalogChannelProgressTicker.nowMs.collectAsStateWithLifecycle()
    val provider = uiState.provider
    val snackbarHostState = remember { SnackbarHostState() }
    var showHomeCustomizationDialog by remember { mutableStateOf(false) }
    val pinScope = rememberCoroutineScope()
    var pendingProtectedChannel by remember { mutableStateOf<PendingProtectedChannel?>(null) }
    var pinError by remember { mutableStateOf<String?>(null) }
    val requestChannelPlay: (Channel, Boolean) -> Unit = { channel, isFavorite ->
        val profileId = uiState.currentCombinedProfileId
        pinScope.launch {
            if (viewModel.channelRequiresPin(channel)) {
                pinError = null
                pendingProtectedChannel = PendingProtectedChannel(channel, isFavorite, profileId)
            } else if (isFavorite) {
                onFavoriteChannelClick(channel, profileId)
            } else {
                onRecentChannelClick(channel, profileId)
            }
        }
    }
    ProtectedVodPinDialog(
        visible = pendingProtectedChannel != null,
        error = pinError,
        incorrectPinMessage = stringResource(R.string.movies_incorrect_pin),
        onDismissRequest = {
            pendingProtectedChannel = null
            pinError = null
        },
        onVerified = {
            val pending = pendingProtectedChannel
            pendingProtectedChannel = null
            pinError = null
            if (pending != null) {
                if (pending.isFavorite) {
                    onFavoriteChannelClick(pending.channel, pending.combinedProfileId)
                } else {
                    onRecentChannelClick(pending.channel, pending.combinedProfileId)
                }
            }
        },
        onErrorChange = { pinError = it },
        verifyPin = viewModel::verifyPin,
        explainRejectedPin = viewModel::explainRejectedPin
    )

    LaunchedEffect(uiState.userMessage) {
        uiState.userMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.userMessageShown()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        scaffold(
            AppDestination.Home,
            stringResource(R.string.nav_home),
            provider?.name,
            CatalogNavigationChrome.TopBar,
            true,
            true,
            false
        ) {
            if (provider == null) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    val hasStremio = stremioContent()
                    if (!hasStremio) Box(Modifier.fillMaxWidth().height(380.dp)) {
                        EmptyDashboard(onAddProvider = onAddProvider,
                            onOpenSettings = { onDestinationRequested(AppDestination.Settings()) })
                    }
                }
                return@scaffold
            }
            val orderedSections = rememberDashboardSections(uiState)
            val onContinueWatchingItemClick: (PlaybackHistory) -> Unit = { history ->
                val rawSeriesId = history.seriesId ?: history.contentId
                val presentedSeries = if (
                    history.contentType == com.streamvault.domain.model.ContentType.SERIES ||
                    history.contentType == com.streamvault.domain.model.ContentType.SERIES_EPISODE
                ) {
                    uiState.continueWatchingSeries.firstOrNull { series ->
                        series.rawSeriesIdsForNavigation().contains(rawSeriesId)
                    }
                } else {
                    null
                }
                if (presentedSeries != null) {
                    onSeriesClick(presentedSeries)
                } else {
                    onPlaybackHistoryClick(history)
                }
            }

            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 28.dp)
            ) {
                item(key = "stremio_viewing") { stremioContent() }
                if (uiState.isLoading && orderedSections.isEmpty()) {
                    item(key = "dashboard_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 28.dp, bottom = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = Primary)
                        }
                    }
                }
                if (uiState.providerWarnings.isNotEmpty()) {
                    item(key = "provider_warnings") {
                        DashboardProviderWarningCard(
                            warnings = uiState.providerWarnings,
                            onOpenSettings = { onDestinationRequested(com.streamvault.core.navigation.AppDestination.Settings()) }
                        )
                    }
                }
                uiState.updateNotice?.let { updateNotice ->
                    item(key = "update_notice") {
                        DashboardUpdateCard(
                            notice = updateNotice,
                            onOpenSettings = { onDestinationRequested(AppDestination.Settings()) },
                            onInstallUpdate = viewModel::installDownloadedUpdate
                        )
                    }
                }
                items(
                    items = orderedSections,
                    key = { it.storageValue },
                    contentType = { it.storageValue }
                ) { section ->
                    when (section) {
                    AppHomeDashboardShelf.LIVE_SHORTCUTS -> DashboardShortcutRow(
                        title = stringResource(R.string.dashboard_live_shortcuts),
                        subtitle = stringResource(R.string.dashboard_live_shortcuts_subtitle),
                        shortcuts = uiState.liveShortcuts,
                        onShortcutClick = { shortcut ->
                            shortcut.categoryId?.let { categoryId ->
                                onDestinationRequested(AppDestination.LiveTv(categoryId))
                            } ?: onDestinationRequested(AppDestination.LiveTv())
                        }
                    )

                    AppHomeDashboardShelf.FAVORITE_CHANNELS -> FavoriteChannelsRow(
                        title = stringResource(R.string.dashboard_favorite_channels),
                        channels = uiState.favoriteChannels,
                        onSeeAll = { onDestinationRequested(AppDestination.LiveTv(com.streamvault.domain.model.VirtualCategoryIds.FAVORITES)) },
                        onChannelClick = { channel ->
                            requestChannelPlay(channel, true)
                        }
                    )

                    AppHomeDashboardShelf.RECENT_CHANNELS -> CategoryRow(
                        title = stringResource(R.string.dashboard_recent_channels),
                        items = uiState.recentChannels,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.LiveTv(com.streamvault.domain.model.VirtualCategoryIds.RECENT)) }
                    ) { channel ->
                        ChannelCard(
                            channel = channel,
                            nowMs = nowMs,
                            isRecording = channel.id in recordingChannelIds,
                            isScheduledRecording = channel.id in scheduledChannelIds,
                            onClick = { requestChannelPlay(channel, false) }
                        )
                    }

                    AppHomeDashboardShelf.CONTINUE_WATCHING -> ContinueWatchingRow(
                        items = uiState.continueWatching,
                        onItemClick = onContinueWatchingItemClick
                    )

                    AppHomeDashboardShelf.PINNED_CATEGORIES -> PinnedCategoriesSection(
                        pinnedMovieCategories = uiState.pinnedMovieCategories,
                        pinnedSeriesCategories = uiState.pinnedSeriesCategories,
                        onMovieClick = onMovieClick,
                        onSeriesClick = onSeriesClick
                    )

                    AppHomeDashboardShelf.RECENT_MOVIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_recent_movies),
                        items = uiState.recentMovies,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Movies) }
                    ) { movie ->
                        MovieCard(
                            movie = movie,
                            onClick = { onMovieClick(movie) }
                        )
                    }

                    AppHomeDashboardShelf.RECENT_SERIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_recent_series),
                        items = uiState.recentSeries,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Series) }
                    ) { series ->
                        SeriesCard(
                            series = series,
                            subtitle = series.releaseDate ?: stringResource(R.string.dashboard_updated_series_badge),
                            onClick = { onSeriesClick(series) }
                        )
                    }

                    AppHomeDashboardShelf.FAVORITE_MOVIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_favorite_movies),
                        items = uiState.favoriteMovies,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Movies) }
                    ) { movie ->
                        MovieCard(movie = movie, onClick = { onMovieClick(movie) })
                    }

                    AppHomeDashboardShelf.FAVORITE_SERIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_favorite_series),
                        items = uiState.favoriteSeries,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Series) }
                    ) { series ->
                        SeriesCard(
                            series = series,
                            subtitle = series.releaseDate ?: stringResource(R.string.dashboard_updated_series_badge),
                            onClick = { onSeriesClick(series) }
                        )
                    }

                    AppHomeDashboardShelf.TRAKT_WATCHLIST_MOVIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_trakt_watchlist_movies),
                        items = uiState.traktWatchlistMovies,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Movies) }
                    ) { movie ->
                        MovieCard(movie = movie, onClick = { onMovieClick(movie) })
                    }

                    AppHomeDashboardShelf.TRAKT_WATCHLIST_SERIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_trakt_watchlist_series),
                        items = uiState.traktWatchlistSeries,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Series) }
                    ) { series ->
                        SeriesCard(
                            series = series,
                            subtitle = series.releaseDate ?: stringResource(R.string.dashboard_updated_series_badge),
                            onClick = { onSeriesClick(series) }
                        )
                    }

                    AppHomeDashboardShelf.CONTINUE_WATCHING_MOVIES -> ContinueWatchingRow(
                        title = stringResource(R.string.dashboard_continue_watching_movies),
                        items = uiState.continueWatchingMovies,
                        onItemClick = onPlaybackHistoryClick
                    )

                    AppHomeDashboardShelf.CONTINUE_WATCHING_SERIES -> ContinueWatchingRow(
                        title = stringResource(R.string.dashboard_continue_watching_series),
                        items = uiState.continueWatchingSeriesItems,
                        onItemClick = onContinueWatchingItemClick
                    )

                    AppHomeDashboardShelf.TOP_RATED_MOVIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_top_rated_movies),
                        items = uiState.topRatedMovies,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Movies) }
                    ) { movie ->
                        MovieCard(movie = movie, onClick = { onMovieClick(movie) })
                    }

                    AppHomeDashboardShelf.RECOMMENDED_MOVIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_recommended_movies),
                        items = uiState.recommendedMovies,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Movies) }
                    ) { movie ->
                        MovieCard(movie = movie, onClick = { onMovieClick(movie) })
                    }
                }
            }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp)
        )
    }

    if (showHomeCustomizationDialog) {
        dashboardShelfCustomizationContent(
            uiState.homeDashboardShelves,
            { showHomeCustomizationDialog = false },
            { shelves ->
                viewModel.setHomeDashboardShelves(shelves)
                showHomeCustomizationDialog = false
            }
        )
    }
}

@Composable
private fun DashboardHero(
    providerName: String,
    feature: DashboardFeature,
    stats: DashboardStats,
    onOpenLiveTv: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSavedLibrary: () -> Unit,
    onFeatureAction: () -> Unit
) {
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val isTelevisionDevice = rememberIsTelevisionDevice()
    val heroHeight = when {
        screenWidth < 700.dp -> 176.dp
        !isTelevisionDevice && screenWidth < 1280.dp -> 196.dp
        else -> 220.dp
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp)
    ) {
        if (!feature.artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = rememberCrossfadeImageModel(feature.artworkUrl),
                contentDescription = feature.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(heroHeight)
                    .clip(BrowseShapes.Hero)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(heroHeight)
                    .clip(BrowseShapes.Hero)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.88f),
                                Color.Black.copy(alpha = 0.72f),
                                Color.Black.copy(alpha = 0.34f)
                            )
                        )
                    )
            )
        }

        AppHeroHeader(
            eyebrow = providerName,
            title = feature.title.ifBlank { stringResource(R.string.dashboard_title) },
            subtitle = feature.summary.ifBlank { stringResource(R.string.dashboard_subtitle, providerName) },
            modifier = Modifier
                .fillMaxWidth()
                .then(if (isPortraitLayout()) Modifier else Modifier.height(heroHeight)),
            footer = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill(label = stringResource(R.string.nav_live_tv), containerColor = AppColors.BrandMuted)
                        StatusPill(label = stringResource(R.string.nav_epg), containerColor = AppColors.SurfaceEmphasis)
                        StatusPill(label = stringResource(R.string.favorites_title), containerColor = AppColors.Warning, contentColor = Color.Black)
                    }
                    DashboardStatRow(stats = stats)
                }
            },
            actions = {
                DashboardActionButton(label = stringResource(R.string.nav_live_tv), onClick = onOpenLiveTv)
                DashboardActionButton(label = stringResource(R.string.nav_epg), onClick = onOpenGuide)
                DashboardActionButton(label = stringResource(R.string.dashboard_search_library), onClick = onOpenSearch)
                DashboardActionButton(label = stringResource(R.string.favorites_title), onClick = onOpenSavedLibrary)
                if (feature.actionLabel.isNotBlank()) {
                    DashboardActionButton(
                        label = feature.actionLabel,
                        onClick = onFeatureAction
                    )
                }
            }
        )
    }
}

private fun Series.rawSeriesIdsForNavigation(): List<Long> =
    variants.map { it.rawSeriesId }.ifEmpty { listOf(selectedVariantId ?: id) }

@Composable
private fun DashboardStatRow(
    stats: DashboardStats
) {
    val statItems = listOf(
        stringResource(R.string.dashboard_stat_live, stats.liveChannelCount),
        stringResource(R.string.dashboard_stat_favorites, stats.favoriteChannelCount),
        stringResource(R.string.dashboard_stat_recent, stats.recentChannelCount),
        stringResource(R.string.dashboard_stat_resume, stats.continueWatchingCount),
        stringResource(R.string.dashboard_stat_movies, stats.movieLibraryCount),
        stringResource(R.string.dashboard_stat_series, stats.seriesLibraryCount)
    )

    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(statItems, key = { it }) { statLabel ->
            Surface(
                shape = BrowseShapes.Control,
                colors = SurfaceDefaults.colors(
                    containerColor = AppColors.Surface.copy(alpha = 0.64f)
                )
            ) {
                Text(
                    text = statLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = TextPrimary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }
    }
}

@Composable
private fun DashboardShortcutRow(
    title: String,
    subtitle: String,
    shortcuts: List<DashboardLiveShortcut>,
    onShortcutClick: (DashboardLiveShortcut) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = OnSurfaceDim
            )
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(shortcuts, key = { "${it.type}:${it.categoryId}:${it.label}" }) { shortcut ->
                DashboardShortcutCard(
                    shortcut = shortcut,
                    onClick = { onShortcutClick(shortcut) }
                )
            }
        }
    }
}

@Composable
private fun DashboardShortcutCard(
    shortcut: DashboardLiveShortcut,
    onClick: () -> Unit
) {
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val isTelevisionDevice = rememberIsTelevisionDevice()
    val cardWidth = when {
        screenWidth < 700.dp -> 148.dp
        !isTelevisionDevice && screenWidth < 1280.dp -> 160.dp
        else -> 170.dp
    }
    val accentColor = when (shortcut.type) {
        DashboardShortcutType.FAVORITES -> Color(0xFFFFC857)
        DashboardShortcutType.RECENT -> Color(0xFF4FD1C5)
        DashboardShortcutType.LAST_GROUP -> Color(0xFF60A5FA)
        DashboardShortcutType.CUSTOM_GROUP -> Primary
    }

    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier
            .width(cardWidth)
            .height(76.dp),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = SurfaceElevated,
            focusedContainerColor = SurfaceHighlight
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.28f)),
                shape = BrowseShapes.Control
            ),
            focusedBorder = Border(
                border = BorderStroke(2.dp, FocusBorder),
                shape = BrowseShapes.Control
            )
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(BrowseShapes.Control)
                        .background(accentColor)
                )
                Text(
                    text = shortcut.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = shortcut.detail,
                style = MaterialTheme.typography.bodySmall,
                color = OnSurfaceDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DashboardActionButton(
    label: String,
    onClick: () -> Unit
) {
    TvButton(
        onClick = onClick,
        colors = ButtonDefaults.colors(
            containerColor = Primary.copy(alpha = 0.18f),
            focusedContainerColor = Primary.copy(alpha = 0.32f),
            contentColor = TextPrimary
        )
    ) {
        Text(text = label)
    }
}

@Composable
private fun DashboardProviderHealthCard(
    providerName: String,
    health: DashboardProviderHealth,
    onOpenDiagnostics: () -> Unit
) {
    val appTimeFormat = LocalCatalogTimeFormat.current
    val dateTimeFormat = remember(appTimeFormat) { appTimeFormat.createCatalogDateTimeFormat() }
    val syncLabel = if (health.lastSyncedAt <= 0L) {
        stringResource(R.string.dashboard_provider_no_sync)
    } else {
        stringResource(
            R.string.dashboard_provider_synced_at,
            dateTimeFormat.format(Date(health.lastSyncedAt))
        )
    }
    val expiryLabel = health.expirationDate?.let {
        val format = remember(it) { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }
        stringResource(R.string.dashboard_provider_expires_at, format.format(Date(it)))
    } ?: stringResource(R.string.dashboard_provider_no_expiry)
    val statusLabel = when (health.status) {
        com.streamvault.domain.model.ProviderStatus.ACTIVE -> stringResource(R.string.settings_status_active)
        com.streamvault.domain.model.ProviderStatus.PARTIAL -> stringResource(R.string.settings_status_partial)
        com.streamvault.domain.model.ProviderStatus.ERROR -> stringResource(R.string.settings_status_error)
        com.streamvault.domain.model.ProviderStatus.EXPIRED -> stringResource(R.string.settings_status_expired)
        com.streamvault.domain.model.ProviderStatus.DISABLED -> stringResource(R.string.settings_status_disabled)
        com.streamvault.domain.model.ProviderStatus.UNKNOWN -> stringResource(R.string.settings_status_unknown)
    }
    val sourceLabel = when (health.type) {
        com.streamvault.domain.model.ProviderType.XTREAM_CODES -> stringResource(R.string.dashboard_provider_xtream)
        com.streamvault.domain.model.ProviderType.M3U -> stringResource(R.string.dashboard_provider_m3u)
        com.streamvault.domain.model.ProviderType.STALKER_PORTAL -> stringResource(R.string.dashboard_provider_stalker)
        com.streamvault.domain.model.ProviderType.JELLYFIN -> stringResource(R.string.dashboard_provider_jellyfin)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 48.dp, vertical = 4.dp),
        shape = BrowseShapes.Panel,
        colors = SurfaceDefaults.colors(containerColor = SurfaceHighlight)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = stringResource(R.string.dashboard_provider_health_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                Text(
                    text = providerName,
                    style = MaterialTheme.typography.bodyLarge,
                    color = OnSurfaceDim
                )
                Text(
                    text = "$syncLabel | $expiryLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceDim
                )
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    DashboardHealthPill(
                        label = statusLabel,
                        value = stringResource(R.string.dashboard_provider_status)
                    )
                }
                item {
                    DashboardHealthPill(
                        label = sourceLabel,
                        value = stringResource(R.string.dashboard_provider_source)
                    )
                }
                item {
                    DashboardHealthPill(
                        label = health.maxConnections.toString(),
                        value = stringResource(R.string.dashboard_provider_connections)
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 0.dp),
            horizontalArrangement = Arrangement.End
        ) {
            DashboardActionButton(
                label = stringResource(R.string.dashboard_warning_review),
                onClick = onOpenDiagnostics
            )
        }
    }
}

@Composable
private fun DashboardHealthPill(
    label: String,
    value: String
) {
    Surface(
        shape = BrowseShapes.Panel,
        colors = SurfaceDefaults.colors(containerColor = Color.White.copy(alpha = 0.08f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                color = OnSurfaceDim
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = TextPrimary
            )
        }
    }
}

@Composable
private fun DashboardProviderWarningCard(
    warnings: List<String>,
    onOpenSettings: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 48.dp, vertical = 6.dp),
        shape = BrowseShapes.Panel,
        colors = SurfaceDefaults.colors(containerColor = SurfaceElevated)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.dashboard_warning_title),
                style = MaterialTheme.typography.titleMedium,
                color = Primary
            )
            Text(
                text = warnings.take(3).joinToString(" | "),
                style = MaterialTheme.typography.bodyMedium,
                color = OnSurfaceDim
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DashboardActionButton(
                    label = stringResource(R.string.dashboard_warning_review),
                    onClick = onOpenSettings
                )
            }
        }
    }
}

@Composable
private fun DashboardUpdateCard(
    notice: DashboardUpdateNotice,
    onOpenSettings: () -> Unit,
    onInstallUpdate: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 48.dp, vertical = 6.dp),
        shape = BrowseShapes.Panel,
        colors = SurfaceDefaults.colors(containerColor = Primary.copy(alpha = 0.16f)),
        border = Border(BorderStroke(1.dp, Primary.copy(alpha = 0.45f)))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.dashboard_update_title, notice.latestVersionName),
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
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
                color = OnSurfaceDim
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DashboardActionButton(
                    label = stringResource(
                        if (notice.installPermissionRequired) {
                            R.string.dashboard_update_allow_installs
                        } else if (notice.installReady) {
                            R.string.dashboard_update_open_installer
                        } else {
                            R.string.dashboard_update_open_settings
                        }
                    ),
                    onClick = {
                        if (notice.installReady || notice.installPermissionRequired) {
                            onInstallUpdate()
                        } else {
                            onOpenSettings()
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun EmptyDashboard(
    onAddProvider: () -> Unit,
    onOpenSettings: () -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        val isTelevisionDevice = rememberIsTelevisionDevice()
        val contentModifier = if (maxWidth < 900.dp) {
            Modifier.fillMaxWidth(0.9f)
        } else if (!isTelevisionDevice && maxWidth < 1280.dp) {
            Modifier.fillMaxWidth(0.76f)
        } else {
            Modifier.width(720.dp)
        }

        Surface(
            shape = BrowseShapes.Hero,
            colors = SurfaceDefaults.colors(
                containerColor = SurfaceHighlight
            )
        ) {
            Column(
                modifier = contentModifier
                    .padding(horizontal = 32.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.Start
            ) {
                Text(
                    text = stringResource(R.string.dashboard_empty_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = OnBackground
                )
                Text(
                    text = stringResource(R.string.dashboard_empty_body),
                    style = MaterialTheme.typography.titleMedium,
                    color = OnSurfaceDim
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton(onClick = onAddProvider) {
                        Text(stringResource(R.string.settings_add_provider))
                    }
                    TvButton(
                        onClick = onOpenSettings,
                        colors = ButtonDefaults.colors(
                            containerColor = SurfaceElevated,
                            focusedContainerColor = Primary.copy(alpha = 0.24f),
                            contentColor = TextPrimary
                        )
                    ) {
                        Text(stringResource(R.string.nav_settings))
                    }
                }
            }
        }
    }
}

@Composable
private fun PinnedCategoriesSection(
    pinnedMovieCategories: Map<String, List<Movie>>,
    pinnedSeriesCategories: Map<String, List<Series>>,
    onMovieClick: (Movie) -> Unit,
    onSeriesClick: (Series) -> Unit
) {
    Column {
        pinnedMovieCategories.forEach { (categoryName, movies) ->
            if (movies.isNotEmpty()) {
                CategoryRow(
                    title = categoryName,
                    items = movies,
                    keySelector = { it.id }
                ) { movie ->
                    MovieCard(
                        movie = movie,
                        isLocked = false,
                        onClick = { onMovieClick(movie) },
                        onLongClick = {}
                    )
                }
            }
        }
        pinnedSeriesCategories.forEach { (categoryName, seriesList) ->
            if (seriesList.isNotEmpty()) {
                CategoryRow(
                    title = categoryName,
                    items = seriesList,
                    keySelector = { it.id }
                ) { series ->
                    SeriesCard(
                        series = series,
                        isLocked = false,
                        onClick = { onSeriesClick(series) },
                        onLongClick = {}
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberDashboardSections(
    uiState: DashboardUiState
): List<AppHomeDashboardShelf> {
    return remember(
        uiState.homeDashboardShelves,
        uiState.liveShortcuts,
        uiState.favoriteChannels,
        uiState.recentChannels,
        uiState.continueWatching,
        uiState.continueWatchingMovies,
        uiState.continueWatchingSeriesItems,
        uiState.favoriteMovies,
        uiState.favoriteSeries,
        uiState.traktWatchlistMovies,
        uiState.traktWatchlistSeries,
        uiState.recentMovies,
        uiState.recentSeries,
        uiState.topRatedMovies,
        uiState.recommendedMovies,
        uiState.pinnedMovieCategories,
        uiState.pinnedSeriesCategories
    ) {
        resolveVisibleDashboardShelves(uiState)
    }
}

@Composable
private fun FavoriteChannelsRow(
    title: String,
    channels: List<Channel>,
    onSeeAll: () -> Unit,
    onChannelClick: (Channel) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
            TvClickableSurface(
                onClick = onSeeAll,
                shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Primary.copy(alpha = 0.12f),
                    focusedContainerColor = Primary.copy(alpha = 0.22f),
                    contentColor = TextTertiary
                )
            ) {
                Text(
                    text = stringResource(R.string.category_see_all),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(channels, key = { it.id }) { channel ->
                FavoriteChannelLogoCard(
                    channel = channel,
                    onClick = { onChannelClick(channel) }
                )
            }
        }
    }
}

@Composable
private fun FavoriteChannelLogoCard(
    channel: Channel,
    onClick: () -> Unit
) {
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.width(86.dp),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Panel),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = SurfaceElevated,
            focusedContainerColor = SurfaceHighlight
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(2.dp, FocusBorder),
                shape = BrowseShapes.Panel
            )
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(BrowseShapes.Control)
            ) {
                ChannelLogoBadge(
                    channelName = channel.name,
                    logoUrl = channel.logoUrl,
                    shape = BrowseShapes.Control,
                    backgroundColor = AppColors.SurfaceEmphasis,
                    contentPadding = PaddingValues(8.dp),
                    textStyle = MaterialTheme.typography.labelLarge,
                    textColor = TextPrimary,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Text(
                text = channel.name,
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

