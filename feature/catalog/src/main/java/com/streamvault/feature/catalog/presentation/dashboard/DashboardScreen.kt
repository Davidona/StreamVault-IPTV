package com.streamvault.feature.catalog.presentation.dashboard

import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.MoreContentFadeHeight
import com.streamvault.core.ui.design.ProvideClearOfFadeBringIntoView
import com.streamvault.core.ui.design.fadeWhenMoreContentVertically
import com.streamvault.core.ui.design.rememberBrowseFadeBackdrop
import com.streamvault.core.ui.design.shellHorizontalInset
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.FocusSafeLazyRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.flow.first
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamvault.feature.catalog.presentation.vod.CardLocks
import com.streamvault.feature.catalog.presentation.components.LockedTile
import com.streamvault.feature.catalog.presentation.components.heroEdgeBleed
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
import com.streamvault.feature.catalog.presentation.vod.TraktListMedia
import com.streamvault.feature.catalog.presentation.components.HeroTrailingGap
import com.streamvault.feature.catalog.presentation.components.RowHeaderTopPadding
import com.streamvault.feature.catalog.presentation.components.RowEndCard
import com.streamvault.feature.catalog.presentation.components.seeAllOnMenuKey
import com.streamvault.feature.catalog.presentation.components.ChannelCard
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingMenuActions
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingRow
import com.streamvault.feature.catalog.presentation.components.dialogs.ActionMenuDialog
import com.streamvault.feature.catalog.presentation.components.dialogs.ActionMenuEntry
import com.streamvault.feature.catalog.presentation.components.MovieCard
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.feature.catalog.presentation.components.SeriesCard
import com.streamvault.core.ui.components.AppDialogButton
import com.streamvault.core.ui.components.shell.OnTabReselected
import com.streamvault.core.ui.components.shell.AppMessageState
import com.streamvault.core.ui.components.shell.LocalTopBarContentInset
import com.streamvault.core.ui.components.shell.LocalTopBarDownTarget
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.components.shell.AppSectionHeader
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout

private val ContinueWatchingShelves = setOf(
    AppHomeDashboardShelf.CONTINUE_WATCHING,
    AppHomeDashboardShelf.CONTINUE_WATCHING_MOVIES,
    AppHomeDashboardShelf.CONTINUE_WATCHING_SERIES
)

@Composable
fun DashboardScreen(
    onDestinationRequested: (AppDestination) -> Unit,
    onAddProvider: () -> Unit,
    onRecentChannelClick: (Channel, Long?) -> Unit,
    onFavoriteChannelClick: (Channel, Long?) -> Unit,
    onMovieClick: (Movie) -> Unit,
    onPlayMovie: (Movie) -> Unit,
    onSeriesClick: (Series) -> Unit,
    onPlaybackHistoryClick: (PlaybackHistory) -> Unit,
    onOpenHistoryDetails: (PlaybackHistory) -> Unit,
    scaffold: CatalogScaffoldContent,
    dashboardShelfCustomizationContent: CatalogDashboardShelfCustomizationContent,
    stremioContent: @Composable () -> Boolean = { false },
    viewModel: DashboardViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isIncognito by viewModel.isIncognito.collectAsStateWithLifecycle()
    val recordingChannelIds by viewModel.recordingChannelIds.collectAsStateWithLifecycle()
    val scheduledChannelIds by viewModel.scheduledChannelIds.collectAsStateWithLifecycle()
    val nowMs by CatalogChannelProgressTicker.nowMs.collectAsStateWithLifecycle()
    val provider = uiState.provider
    val snackbarHostState = remember { SnackbarHostState() }
    var showHomeCustomizationDialog by remember { mutableStateOf(false) }
    val pinScope = rememberCoroutineScope()
    var pendingPinAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pinError by remember { mutableStateOf<String?>(null) }
    // Where Home asks for the PIN: runs [action] at once, or after the PIN when [requiresPin] says so.
    val runWithPin: (suspend () -> Boolean, () -> Unit) -> Unit = { requiresPin, action ->
        pinScope.launch {
            if (requiresPin()) {
                pinError = null
                pendingPinAction = action
            } else {
                action()
            }
        }
    }
    val requestChannelPlay: (Channel, Boolean) -> Unit = { channel, isFavorite ->
        val profileId = uiState.currentCombinedProfileId
        runWithPin({ viewModel.channelRequiresPin(channel) }) {
            if (isFavorite) {
                onFavoriteChannelClick(channel, profileId)
            } else {
                onRecentChannelClick(channel, profileId)
            }
        }
    }
    val openMovie: (Movie) -> Unit = { movie ->
        runWithPin({ viewModel.requiresPin(movie) }) { onMovieClick(movie) }
    }
    val playMovie: (Movie) -> Unit = { movie ->
        runWithPin({ viewModel.requiresPin(movie) }) { onPlayMovie(movie) }
    }
    val openSeries: (Series) -> Unit = { series ->
        runWithPin({ viewModel.requiresPin(series) }) { onSeriesClick(series) }
    }
    val playHistory: (PlaybackHistory) -> Unit = { history ->
        runWithPin({ viewModel.requiresPin(history) }) { onPlaybackHistoryClick(history) }
    }
    val openHistoryDetails: (PlaybackHistory) -> Unit = { history ->
        runWithPin({ viewModel.requiresPin(history) }) { onOpenHistoryDetails(history) }
    }
    ProtectedVodPinDialog(
        visible = pendingPinAction != null,
        error = pinError,
        incorrectPinMessage = stringResource(R.string.movies_incorrect_pin),
        onDismissRequest = {
            pendingPinAction = null
            pinError = null
        },
        onVerified = {
            val action = pendingPinAction
            pendingPinAction = null
            pinError = null
            action?.invoke()
        },
        onErrorChange = { pinError = it },
        verifyPin = viewModel::verifyPin,
        explainRejectedPin = viewModel::explainRejectedPin
    )

    var channelMenuTarget by remember { mutableStateOf<Channel?>(null) }
    val recentChannelRequesters = remember { HashMap<Long, FocusRequester>() }
    var recentRemovalHandoff by remember { mutableStateOf<Pair<Long, Long?>?>(null) }
    val initialFocusRequester = remember { FocusRequester() }
    var initialTargetPlaced by remember { mutableStateOf(false) }
    val initialFocusModifier = remember {
        Modifier
            .focusRequester(initialFocusRequester)
            .onGloballyPositioned { initialTargetPlaced = true }
    }

    val orderedSections = rememberDashboardSections(uiState)
    val traktListShelves = remember(uiState.traktListShelves, uiState.homeDashboardShelves) {
        resolveVisibleTraktListShelves(uiState)
    }
    // The update notice owns the screen's one primary button, so the hero steps aside while it shows.
    val heroTarget = remember(
        uiState.continueWatching,
        uiState.continueWatchingSeries,
        uiState.continueWatchingBlockedMovieIds,
        uiState.recentMovies,
        uiState.recentSeries,
        uiState.updateNotice,
        orderedSections
    ) {
        if (uiState.updateNotice != null) {
            null
        } else {
            pickHomeHero(
                continueWatching = uiState.continueWatching,
                recentMovies = uiState.recentMovies,
                recentSeries = uiState.recentSeries,
                visibleShelves = orderedSections.toSet(),
                blockedMovieIds = uiState.continueWatchingBlockedMovieIds
            ) { history ->
                uiState.continueWatchingSeries.presentedFor(history)
            }
        }
    }
    // Rule 17: the update notice's primary button, else the first Continue Watching card, else the first
    // Recent Channels card. One requester serves one node, so a shelf only takes the role without a notice.
    val noticeHoldsInitialFocus = uiState.updateNotice != null
    val initialFocusShelf = if (noticeHoldsInitialFocus || heroTarget != null) {
        null
    } else {
        orderedSections.firstOrNull { it in ContinueWatchingShelves }
            ?: AppHomeDashboardShelf.RECENT_CHANNELS.takeIf { it in orderedSections }
    }
    // The Stremio shelf is composed inside the list, so it reports back whether it drew anything.
    var stremioShown by remember { mutableStateOf(false) }
    val showHomeEmpty = !stremioShown && heroTarget == null && uiState.isHomeEmpty()
    // Without a notice or one of those shelves no node carries the requester, so there is nothing to wait for.
    // While content loads a shelf may still arrive.
    val hasInitialTarget = provider != null &&
        (noticeHoldsInitialFocus || heroTarget != null || initialFocusShelf != null || showHomeEmpty || uiState.isLoading)
    var initialFocusRequested by remember { mutableStateOf(false) }

    // One shot per screen entry: wait until the target card is placed, or the list scrolls to an unfinished rect.
    LaunchedEffect(hasInitialTarget) {
        if (!hasInitialTarget || initialFocusRequested) return@LaunchedEffect
        snapshotFlow { initialTargetPlaced }.first { it }
        initialFocusRequested = true
        initialFocusRequester.requestFocusSafely(tag = "DashboardScreen", target = "Home initial card")
    }

    // The hero arrives after the shelves and is inserted above them, which leaves the list scrolled past it. With
    // keys the initial focus request above scrolls the hero back into view. Under touch nothing takes focus, so the
    // list is put at the top here, unless the user has already scrolled further down.
    val homeListState = rememberLazyListState()
    val inputModeManager = LocalInputModeManager.current
    val touchLayout = currentAppLayout() != AppLayout.Tv
    val isPhoneLayout = currentAppLayout().isPhone
    val hasHero = heroTarget != null
    // The hero is inserted above the shelves after the first layout. With a remote, focus landing on its button
    // scrolls it into view. Under a finger nothing takes focus, so the list is put at its top here. Never on TV.
    LaunchedEffect(hasHero) {
        if (touchLayout && hasHero && inputModeManager.inputMode == InputMode.Touch &&
            homeListState.firstVisibleItemIndex <= 1
        ) {
            homeListState.scrollToItem(0)
        }
    }

    LaunchedEffect(uiState.recentChannels) {
        recentChannelRequesters.keys.retainAll(uiState.recentChannels.mapTo(HashSet()) { it.id })
        val (removedId, neighborId) = recentRemovalHandoff ?: return@LaunchedEffect
        if (uiState.recentChannels.any { it.id == removedId }) return@LaunchedEffect
        recentRemovalHandoff = null
        // The menu window is still leaving; wait a frame so focus is not taken back from the card.
        withFrameNanos { }
        // The neighbour may have scrolled out of the lazy row, leaving a requester with no attached node.
        neighborId?.let {
            recentChannelRequesters[it]?.requestFocusSafely(tag = "DashboardScreen", target = "Neighbour recent channel")
        }
    }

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
            CatalogNavigationChrome.TopBarOverlay,
            true,
            true,
            false
        ) {
            // Phone shell only: tapping the Home tab again returns to the top. Nothing provides the signal on TV.
            OnTabReselected { homeListState.animateScrollToItem(0) }
            if (isPhoneLayout) {
                DashboardScreenPhone(
                    uiState = uiState,
                    orderedSections = orderedSections,
                    heroTarget = heroTarget,
                    listState = homeListState,
                    nowMs = nowMs,
                    isIncognito = isIncognito,
                    recordingChannelIds = recordingChannelIds,
                    scheduledChannelIds = scheduledChannelIds,
                    viewModel = viewModel,
                    requestChannelPlay = requestChannelPlay,
                    onChannelMenu = { channel -> channelMenuTarget = channel },
                    onDestinationRequested = onDestinationRequested,
                    onAddProvider = onAddProvider,
                    onMovieClick = openMovie,
                    onPlayMovie = playMovie,
                    onSeriesClick = openSeries,
                    onPlaybackHistoryClick = playHistory,
                    onOpenHistoryDetails = openHistoryDetails,
                    showHomeEmpty = showHomeEmpty,
                    onStremioShown = { stremioShown = it },
                    onCustomizeHome = { showHomeCustomizationDialog = true },
                    stremioContent = stremioContent
                )
                return@scaffold
            }
            val downTarget = LocalTopBarDownTarget.current
            DisposableEffect(downTarget, hasInitialTarget) {
                // Without a target node the requester would be empty, and default focus search already works.
                downTarget.requester = initialFocusRequester.takeIf { hasInitialTarget }
                onDispose { downTarget.requester = null }
            }
            if (provider == null) {
                val emptyScroll = rememberScrollState()
                ProvideClearOfFadeBringIntoView(MoreContentFadeHeight) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(top = LocalTopBarContentInset.current)
                        .fadeWhenMoreContentVertically(emptyScroll, MoreContentFadeHeight)
                        .verticalScroll(emptyScroll)
                ) {
                    val hasStremio = stremioContent()
                    if (!hasStremio) Box(Modifier.fillMaxWidth().height(380.dp)) {
                        if (uiState.isLoading) {
                            // The provider has not arrived yet (a background refresh can delay it): say nothing
                            // about missing providers until loading is over. No CTA, so the top bar keeps focus.
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = Primary)
                            }
                        } else {
                            EmptyDashboard(onAddProvider = onAddProvider,
                                onOpenSettings = { onDestinationRequested(AppDestination.Settings()) })
                        }
                    }
                }
                }
                return@scaffold
            }
            val locks = uiState.cardLocks
            val presentedSeriesFor: (PlaybackHistory) -> Series? = { history -> uiState.continueWatchingSeries.presentedFor(history) }
            val onContinueWatchingItemClick: (PlaybackHistory) -> Unit = { history ->
                presentedSeriesFor(history)?.let(openSeries) ?: playHistory(history)
            }
            val continueWatchingMenu = ContinueWatchingMenuActions(
                onResume = playHistory,
                onRemove = viewModel::onRemoveContinueWatching,
                onOpenDetails = { history ->
                    presentedSeriesFor(history)?.let(openSeries) ?: openHistoryDetails(history)
                },
                onMarkWatched = (viewModel::onMarkContinueWatchingWatched).takeUnless { isIncognito }
            )

            // Rows scroll under the floating top bar, so a focused row is kept below it, not only below the fade.
            val fadeBackdropAt = rememberBrowseFadeBackdrop()
            FocusSafeLazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = homeListState,
                // The hero reaches under the floating bar by itself; without one the rows start below it.
                contentPadding = PaddingValues(
                    // The portrait layout has no floating bar, so its inset is 0 and the difference would be negative.
                    top = if (heroTarget != null) 0.dp
                    else (LocalTopBarContentInset.current - FocusOverflowPadding).coerceAtLeast(0.dp),
                    bottom = 28.dp - FocusOverflowPadding
                ),
                topClearance = LocalTopBarContentInset.current,
                edgeBleed = if (heroTarget != null) heroEdgeBleed() else 0.dp,
                fadeBackdropAt = fadeBackdropAt
            ) {
                heroTarget?.let { target ->
                    item(key = "hero") {
                        // Every shelf header carries RowHeaderTopPadding; the hero gives back the excess over the
                        // gap a chip row keeps, so whichever shelf comes first sits as close as the chips do.
                        Box(Modifier.trimBottom(RowHeaderTopPadding - HeroTrailingGap)) {
                            HomeHeroItem(
                                target = target,
                                resolve = viewModel::resolveHomeHero,
                                topInset = LocalTopBarContentInset.current,
                                actionModifier = initialFocusModifier,
                                onResume = playHistory,
                                onPlayMovie = playMovie,
                                onOpenSeries = openSeries,
                                onOpenMovie = openMovie,
                                onOpenHistoryDetails = openHistoryDetails
                            )
                        }
                    }
                }
                item(key = "stremio_viewing") {
                    val shown = stremioContent()
                    SideEffect { stremioShown = shown }
                }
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
                            primaryButtonModifier = initialFocusModifier,
                            onOpenSettings = { onDestinationRequested(AppDestination.Settings()) },
                            onInstallUpdate = viewModel::installDownloadedUpdate
                        )
                    }
                }
                if (showHomeEmpty) {
                    item(key = "home_empty") {
                        EmptyHomeShelves(
                            destination = uiState.emptyHomeDestination(),
                            primaryButtonModifier = initialFocusModifier,
                            onOpen = onDestinationRequested,
                            onCustomize = { showHomeCustomizationDialog = true }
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
                        isLocked = locks::isLocked,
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
                            isLocked = locks.isLocked(channel),
                            isRecording = channel.id in recordingChannelIds,
                            isScheduledRecording = channel.id in scheduledChannelIds,
                            onClick = { requestChannelPlay(channel, false) },
                            onLongClick = { channelMenuTarget = channel },
                            modifier = if (
                                initialFocusShelf == AppHomeDashboardShelf.RECENT_CHANNELS &&
                                channel.id == uiState.recentChannels.firstOrNull()?.id
                            ) initialFocusModifier else Modifier,
                            focusRequester = remember(channel.id) {
                                recentChannelRequesters.getOrPut(channel.id) { FocusRequester() }
                            }
                        )
                    }

                    AppHomeDashboardShelf.CONTINUE_WATCHING -> ContinueWatchingRow(
                        items = uiState.continueWatching,
                        onItemClick = onContinueWatchingItemClick,
                        menu = continueWatchingMenu,
                        isLocked = locks::isLocked,
                        initialFocusModifier = initialFocusModifier.takeIf { initialFocusShelf == section } ?: Modifier
                    )

                    AppHomeDashboardShelf.PINNED_CATEGORIES -> PinnedCategoriesSection(
                        pinnedMovieCategories = uiState.pinnedMovieCategories,
                        pinnedSeriesCategories = uiState.pinnedSeriesCategories,
                        locks = locks,
                        onMovieClick = openMovie,
                        onSeriesClick = openSeries
                    )

                    AppHomeDashboardShelf.RECENT_MOVIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_recent_movies),
                        items = uiState.recentMovies,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Movies) }
                    ) { movie ->
                        MovieCard(
                            movie = movie,
                            isLocked = locks.isLocked(movie),
                            onClick = { openMovie(movie) }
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
                            isLocked = locks.isLocked(series),
                            subtitle = series.releaseDate ?: stringResource(R.string.dashboard_updated_series_badge),
                            onClick = { openSeries(series) }
                        )
                    }

                    AppHomeDashboardShelf.FAVORITE_MOVIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_favorite_movies),
                        items = uiState.favoriteMovies,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Movies) }
                    ) { movie ->
                        MovieCard(movie = movie, onClick = { openMovie(movie) }, isLocked = locks.isLocked(movie))
                    }

                    AppHomeDashboardShelf.FAVORITE_SERIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_favorite_series),
                        items = uiState.favoriteSeries,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Series) }
                    ) { series ->
                        SeriesCard(
                            series = series,
                            isLocked = locks.isLocked(series),
                            subtitle = series.releaseDate ?: stringResource(R.string.dashboard_updated_series_badge),
                            onClick = { openSeries(series) }
                        )
                    }

                    AppHomeDashboardShelf.TRAKT_WATCHLIST_MOVIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_trakt_watchlist_movies),
                        items = uiState.traktWatchlistMovies,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Movies) }
                    ) { movie ->
                        MovieCard(movie = movie, onClick = { openMovie(movie) }, isLocked = locks.isLocked(movie))
                    }

                    AppHomeDashboardShelf.TRAKT_WATCHLIST_SERIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_trakt_watchlist_series),
                        items = uiState.traktWatchlistSeries,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Series) }
                    ) { series ->
                        SeriesCard(
                            series = series,
                            isLocked = locks.isLocked(series),
                            subtitle = series.releaseDate ?: stringResource(R.string.dashboard_updated_series_badge),
                            onClick = { openSeries(series) }
                        )
                    }

                    AppHomeDashboardShelf.CONTINUE_WATCHING_MOVIES -> ContinueWatchingRow(
                        title = stringResource(R.string.dashboard_continue_watching_movies),
                        items = uiState.continueWatchingMovies,
                        onItemClick = playHistory,
                        menu = continueWatchingMenu,
                        isLocked = locks::isLocked,
                        initialFocusModifier = initialFocusModifier.takeIf { initialFocusShelf == section } ?: Modifier
                    )

                    AppHomeDashboardShelf.CONTINUE_WATCHING_SERIES -> ContinueWatchingRow(
                        title = stringResource(R.string.dashboard_continue_watching_series),
                        items = uiState.continueWatchingSeriesItems,
                        onItemClick = onContinueWatchingItemClick,
                        menu = continueWatchingMenu,
                        isLocked = locks::isLocked,
                        initialFocusModifier = initialFocusModifier.takeIf { initialFocusShelf == section } ?: Modifier
                    )

                    AppHomeDashboardShelf.TOP_RATED_MOVIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_top_rated_movies),
                        items = uiState.topRatedMovies,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Movies) }
                    ) { movie ->
                        MovieCard(movie = movie, onClick = { openMovie(movie) }, isLocked = locks.isLocked(movie))
                    }

                    AppHomeDashboardShelf.RECOMMENDED_MOVIES -> CategoryRow(
                        title = stringResource(R.string.dashboard_recommended_movies),
                        items = uiState.recommendedMovies,
                        keySelector = { it.id },
                        onSeeAll = { onDestinationRequested(AppDestination.Movies) }
                    ) { movie ->
                        MovieCard(movie = movie, onClick = { openMovie(movie) }, isLocked = locks.isLocked(movie))
                    }
                }
            }
                items(
                    items = traktListShelves,
                    key = { it.key },
                    contentType = { "trakt_list_shelf" }
                ) { shelf ->
                    when (shelf.media) {
                        TraktListMedia.MOVIE -> CategoryRow(
                            title = shelf.title,
                            items = shelf.movies,
                            keySelector = { it.id },
                            onSeeAll = { onDestinationRequested(AppDestination.Movies) }
                        ) { movie ->
                            MovieCard(movie = movie, onClick = { openMovie(movie) }, isLocked = locks.isLocked(movie))
                        }

                        TraktListMedia.SERIES -> CategoryRow(
                            title = shelf.title,
                            items = shelf.series,
                            keySelector = { it.id },
                            onSeeAll = { onDestinationRequested(AppDestination.Series) }
                        ) { series ->
                            SeriesCard(
                                series = series,
                                isLocked = locks.isLocked(series),
                                subtitle = series.releaseDate ?: stringResource(R.string.dashboard_updated_series_badge),
                                onClick = { openSeries(series) }
                            )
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

    channelMenuTarget?.let { channel ->
        val openLabel = stringResource(R.string.channel_menu_open)
        // The favorites shelf holds only a few channels, so ask the whole favorites list.
        val favoriteIds = favoriteRowIds(channel, uiState.favoriteChannelKeys)
        val isFavorite = favoriteIds.isNotEmpty()
        val favoriteLabel = stringResource(
            if (isFavorite) R.string.add_group_remove_favorites else R.string.add_group_add_favorites
        )
        val removeLabel = stringResource(R.string.channel_options_remove_from_recent)
        ActionMenuDialog(
            title = if (uiState.cardLocks.isLocked(channel)) stringResource(R.string.card_locked_channel) else channel.name,
            entries = listOf(
                ActionMenuEntry(openLabel) { requestChannelPlay(channel, false) },
                ActionMenuEntry(favoriteLabel) { viewModel.onToggleChannelFavorite(channel, favoriteIds) },
                ActionMenuEntry(removeLabel) {
                    val recent = uiState.recentChannels
                    val index = recent.indexOfFirst { it.id == channel.id }
                    val neighbor = recent.getOrNull(index + 1) ?: recent.getOrNull(index - 1)
                    recentRemovalHandoff = channel.id to neighbor?.id
                    viewModel.onRemoveRecentChannel(channel)
                }
            ),
            onDismissRequest = { channelMenuTarget = null }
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

internal fun List<Series>.presentedFor(history: PlaybackHistory): Series? {
    val rawSeriesId = history.seriesId ?: history.contentId
    val isSeriesHistory = history.contentType == com.streamvault.domain.model.ContentType.SERIES ||
        history.contentType == com.streamvault.domain.model.ContentType.SERIES_EPISODE
    return if (isSeriesHistory) firstOrNull { it.rawSeriesIdsForNavigation().contains(rawSeriesId) } else null
}

private fun Series.rawSeriesIdsForNavigation(): List<Long> =
    variants.map { it.rawSeriesId }.ifEmpty { listOf(selectedVariantId ?: id) }

/** Reports a height [amount] shorter and draws unchanged, so the next item starts earlier and overlaps the tail of this one. */
private fun Modifier.trimBottom(amount: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val trimmed = amount.roundToPx().coerceIn(0, placeable.height)
    layout(placeable.width, placeable.height - trimmed) { placeable.place(0, 0) }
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
            .padding(top = RowHeaderTopPadding - 6.dp)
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

        FocusSafeLazyRow(
            contentPadding = PaddingValues(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            edgeGutterStart = LocalAppSpacing.current.shellHorizontalInset,
            edgeGutterEnd = LocalAppSpacing.current.shellHorizontalInset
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
        DashboardShortcutType.FAVORITES -> AppColors.Warning
        DashboardShortcutType.RECENT -> AppColors.Success
        DashboardShortcutType.LAST_GROUP -> AppColors.Info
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
        // No resting stroke (rule 14): the dot and label identify the card, the ring is the focus state only.
        border = ClickableSurfaceDefaults.border(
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
                color = TextPrimary
            )
            Text(
                text = warnings.take(3).joinToString(" | "),
                style = MaterialTheme.typography.bodyMedium,
                color = OnSurfaceDim
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppDialogButton(
                    text = stringResource(R.string.dashboard_warning_review),
                    onClick = onOpenSettings,
                    primary = false
                )
            }
        }
    }
}

@Composable
private fun DashboardUpdateCard(
    notice: DashboardUpdateNotice,
    onOpenSettings: () -> Unit,
    onInstallUpdate: () -> Unit,
    modifier: Modifier = Modifier,
    primaryButtonModifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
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
                // The single primary on Home: an update is the one action that needs a decision.
                AppDialogButton(
                    primary = true,
                    modifier = primaryButtonModifier,
                    text = stringResource(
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
    val addProviderFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // The button is composed in this same pass, so one frame is enough for it to be attached.
        withFrameNanos { }
        addProviderFocus.requestFocusSafely(tag = "DashboardScreen", target = "Add provider")
    }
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

        AppMessageState(
            title = stringResource(R.string.dashboard_empty_title),
            subtitle = stringResource(R.string.dashboard_empty_body),
            modifier = contentModifier,
            titleStyle = MaterialTheme.typography.headlineMedium,
            subtitleStyle = MaterialTheme.typography.titleMedium,
            action = {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppDialogButton(
                        text = stringResource(R.string.settings_add_provider),
                        onClick = onAddProvider,
                        primary = true,
                        focusRequester = addProviderFocus
                    )
                    AppDialogButton(
                        text = stringResource(R.string.nav_settings),
                        onClick = onOpenSettings,
                        primary = false
                    )
                }
            }
        )
    }
}

/** Shown when the provider is set up but no shelf has content yet, or every shelf was removed. */
@Composable
private fun EmptyHomeShelves(
    destination: AppDestination,
    primaryButtonModifier: Modifier,
    onOpen: (AppDestination) -> Unit,
    onCustomize: () -> Unit
) {
    AppMessageState(
        title = stringResource(R.string.dashboard_home_empty_title),
        subtitle = stringResource(R.string.dashboard_home_empty_body),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LocalAppSpacing.current.shellHorizontalInset, vertical = LocalAppSpacing.current.lg),
        action = {
            Row(horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.sm)) {
                AppDialogButton(
                    text = stringResource(destination.emptyHomeLabel()),
                    onClick = { onOpen(destination) },
                    primary = true,
                    modifier = primaryButtonModifier
                )
                AppDialogButton(
                    text = stringResource(R.string.dashboard_home_customize),
                    onClick = onCustomize,
                    primary = false
                )
            }
        }
    )
}

internal fun AppDestination.emptyHomeLabel(): Int = when (this) {
    AppDestination.Movies -> R.string.dashboard_open_movies
    AppDestination.Series -> R.string.dashboard_open_series
    else -> R.string.dashboard_open_live_tv
}

@Composable
private fun PinnedCategoriesSection(
    pinnedMovieCategories: List<DashboardPinnedShelf<Movie>>,
    pinnedSeriesCategories: List<DashboardPinnedShelf<Series>>,
    locks: CardLocks,
    onMovieClick: (Movie) -> Unit,
    onSeriesClick: (Series) -> Unit
) {
    Column {
        pinnedMovieCategories.forEach { (categoryId, categoryName, movies) ->
            if (movies.isNotEmpty()) key("movies", categoryId) {
                CategoryRow(
                    title = categoryName,
                    items = movies,
                    keySelector = { it.id }
                ) { movie ->
                    MovieCard(
                        movie = movie,
                        isLocked = locks.isLocked(movie),
                        onClick = { onMovieClick(movie) },
                        onLongClick = {}
                    )
                }
            }
        }
        pinnedSeriesCategories.forEach { (categoryId, categoryName, seriesList) ->
            if (seriesList.isNotEmpty()) key("series", categoryId) {
                CategoryRow(
                    title = categoryName,
                    items = seriesList,
                    keySelector = { it.id }
                ) { series ->
                    SeriesCard(
                        series = series,
                        isLocked = locks.isLocked(series),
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
    isLocked: (Channel) -> Boolean,
    onSeeAll: () -> Unit,
    onChannelClick: (Channel) -> Unit
) {
    var firstCardSize by remember { mutableStateOf<IntSize?>(null) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .seeAllOnMenuKey(onSeeAll)
    ) {
        AppSectionHeader(
            title = title,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = RowHeaderTopPadding, bottom = 8.dp)
        )

        FocusSafeLazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            edgeGutterStart = LocalAppSpacing.current.shellHorizontalInset,
            edgeGutterEnd = LocalAppSpacing.current.shellHorizontalInset
        ) {
            itemsIndexed(channels, key = { _, channel -> channel.id }) { index, channel ->
                FavoriteChannelLogoCard(
                    channel = channel,
                    isLocked = isLocked(channel),
                    onClick = { onChannelClick(channel) },
                    modifier = if (index == 0) Modifier.onSizeChanged { firstCardSize = it } else Modifier
                )
            }
            item(key = "see_all") {
                RowEndCard(onSeeAll = onSeeAll, onPinToggle = null, matchSize = firstCardSize)
            }
        }
    }
}

@Composable
private fun FavoriteChannelLogoCard(
    channel: Channel,
    isLocked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier.width(86.dp),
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
                if (isLocked) LockedTile(Modifier.fillMaxSize()) else ChannelLogoBadge(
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
                text = if (isLocked) stringResource(R.string.card_locked_channel) else channel.name,
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

