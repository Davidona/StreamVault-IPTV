package com.streamvault.feature.catalog.presentation.movies

import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.streamvault.feature.catalog.presentation.components.LocalVodProviderLabels
import com.streamvault.feature.catalog.presentation.components.LocalWatchedTitles
import androidx.compose.runtime.CompositionLocalProvider
import com.streamvault.core.ui.design.BrowseColors
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.text.BasicTextField
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.streamvault.feature.catalog.presentation.components.heroEdgeBleed
import com.streamvault.core.ui.components.shell.OnTabReselected
import com.streamvault.core.ui.components.shell.LocalTopBarContentInset
import com.streamvault.core.ui.components.shell.LocalTopBarDownTarget
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.tv.material3.*
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import com.streamvault.core.ui.components.SearchInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.rememberBrowseFadeBackdrop
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import com.streamvault.feature.catalog.presentation.components.CategoryRow
import com.streamvault.feature.catalog.presentation.components.SearchIndexNotice
import com.streamvault.feature.catalog.presentation.components.PinnedRowFocusKeeper
import com.streamvault.feature.catalog.presentation.components.isVodTitleLocked
import com.streamvault.feature.catalog.presentation.components.savedItemsCountText
import com.streamvault.feature.catalog.presentation.components.featuredHeroTitle
import com.streamvault.feature.catalog.presentation.components.featuredModeLabelRes
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingMenuActions
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingRow
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingRemovalDialog
import com.streamvault.feature.catalog.presentation.components.MovieCard
import com.streamvault.feature.catalog.presentation.components.TraktRatingSummary
import com.streamvault.feature.catalog.presentation.components.SelectionChip
import com.streamvault.feature.catalog.presentation.components.SelectionChipRow
import com.streamvault.feature.catalog.presentation.components.SavedCategoryContextCard
import com.streamvault.feature.catalog.presentation.components.SavedCategoryShortcut
import com.streamvault.feature.catalog.presentation.components.SavedCategoryShortcutsRow
import com.streamvault.core.ui.design.browse.*
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.repository.SearchIndexProgress
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.util.SearchTextNormalizer
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.streamvault.feature.catalog.R
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.border
import com.streamvault.feature.catalog.presentation.components.ReorderTopBar
import com.streamvault.feature.catalog.presentation.components.dialogs.DeleteGroupDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import com.streamvault.feature.catalog.presentation.components.BrowseSearchLaunchCard
import com.streamvault.core.ui.components.shell.LoadMoreCard
import com.streamvault.feature.catalog.presentation.components.InfiniteScrollEffect
import com.streamvault.feature.catalog.api.CatalogNavigationChrome
import com.streamvault.feature.catalog.api.CatalogScaffoldContent
import com.streamvault.core.ui.components.shell.AppMessageState
import com.streamvault.feature.catalog.presentation.components.DetailActionButton
import com.streamvault.feature.catalog.presentation.components.VodEmptyLibrary
import androidx.tv.material3.Border
import com.streamvault.feature.catalog.presentation.components.dialogs.RenameGroupDialog
import com.streamvault.feature.catalog.presentation.components.VodActionChip
import com.streamvault.feature.catalog.presentation.components.VodActionChipRow
import com.streamvault.feature.catalog.presentation.components.VodCategoryOption
import com.streamvault.feature.catalog.presentation.components.VodCategoryPickerDialog
import com.streamvault.feature.catalog.presentation.components.VodBrowseOptionsDialog
import com.streamvault.feature.catalog.presentation.components.VodClassicCategoryOption
import com.streamvault.feature.catalog.presentation.components.VodClassicContentHeader
import com.streamvault.feature.catalog.presentation.components.VodClassicSplitLayout
import com.streamvault.feature.catalog.presentation.components.VodFilterRow
import com.streamvault.feature.catalog.presentation.components.VodHero
import com.streamvault.feature.catalog.presentation.components.withCategoryName
import com.streamvault.feature.catalog.presentation.components.rememberHeroDetails
import com.streamvault.feature.catalog.presentation.components.toVodHeroModel
import com.streamvault.feature.catalog.presentation.components.VodSectionHeader
import com.streamvault.core.ui.design.FocusRestoreHost
import com.streamvault.core.ui.design.FocusSafeLazyVerticalGrid
import com.streamvault.core.ui.design.focusDownTo
import com.streamvault.core.ui.design.focusMemoryItem
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.design.rememberGridToTopScroller
import com.streamvault.core.ui.design.scrollGridToTopOnFirstRowFocus
import com.streamvault.core.ui.design.scrollGridToTopOnFocus
import com.streamvault.domain.model.VodViewMode
import com.streamvault.feature.catalog.presentation.vod.HandleVodUserMessage
import com.streamvault.feature.catalog.presentation.vod.ProtectedVodPinDialog
import com.streamvault.feature.catalog.presentation.vod.VodBrowseDefaults
import com.streamvault.feature.catalog.presentation.vod.vodCategoryDisplayName
import com.streamvault.feature.catalog.presentation.vod.VodCategoryKey
import com.streamvault.feature.catalog.presentation.vod.rememberVodCategoryNamer
import com.streamvault.feature.catalog.presentation.vod.VodSelectedCategoryFocus
import com.streamvault.feature.catalog.presentation.vod.VodReorderMoveDirection
import com.streamvault.feature.catalog.presentation.vod.shouldShowVodPreview
import com.streamvault.feature.catalog.presentation.components.rememberLibraryFilterChips
import com.streamvault.feature.catalog.presentation.components.rememberLibraryFilterSortDetail
import com.streamvault.feature.catalog.presentation.components.rememberLibrarySortChips
import com.streamvault.feature.catalog.presentation.components.rememberInlineLibrarySortChips
import com.streamvault.feature.catalog.presentation.vod.vodReorderMoveDirection
import com.streamvault.core.ui.layout.currentAppLayout

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MoviesScreen(
    onMovieClick: (Movie) -> Unit,
    onPlayMovie: (Movie) -> Unit,
    onContinueWatchingPlay: (PlaybackHistory) -> Unit,
    onContinueWatchingOpenDetails: (PlaybackHistory) -> Unit,
    scaffold: CatalogScaffoldContent,
    onAddProvider: () -> Unit,
    viewModel: MoviesViewModel = hiltViewModel()
) {
    // A combined source: tiles name the provider each title comes from.
    val providerLabels by viewModel.providerLabels.collectAsStateWithLifecycle()
    // Stopped or left for another screen, such as the player: the library queries pause until it is back.
    LifecycleStartEffect(viewModel) {
        viewModel.setScreenVisible(true)
        onStopOrDispose { viewModel.setScreenVisible(false) }
    }
    CompositionLocalProvider(LocalVodProviderLabels provides providerLabels) {
        MoviesScreenBody(
            onMovieClick = { movie -> viewModel.onTitleOpened(); onMovieClick(movie) },
            onPlayMovie = { movie -> viewModel.onTitleOpened(); onPlayMovie(movie) },
            onContinueWatchingPlay = { history -> viewModel.onTitleOpened(); onContinueWatchingPlay(history) },
            onContinueWatchingOpenDetails = { history -> viewModel.onTitleOpened(); onContinueWatchingOpenDetails(history) },
            scaffold = scaffold,
            onAddProvider = onAddProvider,
            viewModel = viewModel
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MoviesScreenBody(
    onMovieClick: (Movie) -> Unit,
    onPlayMovie: (Movie) -> Unit,
    onContinueWatchingPlay: (PlaybackHistory) -> Unit,
    onContinueWatchingOpenDetails: (PlaybackHistory) -> Unit,
    scaffold: CatalogScaffoldContent,
    onAddProvider: () -> Unit,
    viewModel: MoviesViewModel
) {
    LaunchedEffect(viewModel) {
        viewModel.resetPreviewRowsForScreenEntry()
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isIncognito by viewModel.isIncognito.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val initialContentFocusRequester = remember { FocusRequester() }
    VodSelectedCategoryFocus(
        category = uiState.selectedCategory,
        contentReady = !uiState.isLoading && !uiState.isLoadingSelectedCategory && uiState.errorMessage == null,
        focusRequester = initialContentFocusRequester
    )
    var showPinDialog by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf<String?>(null) }
    var pendingMovie by remember { mutableStateOf<Movie?>(null) }
    var pendingCategory by remember { mutableStateOf<Category?>(null) }
    var pendingContinueWatchingRemoval by remember { mutableStateOf<PlaybackHistory?>(null) }
    var pendingContinueWatchingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val pinScope = rememberCoroutineScope()
    // Continue Watching plays without passing a title card, so it asks for the PIN here.
    val runWithPin: (PlaybackHistory, () -> Unit) -> Unit = { history, action ->
        pinScope.launch {
            if (viewModel.requiresPin(history)) {
                pinError = null
                pendingContinueWatchingAction = action
                showPinDialog = true
            } else {
                action()
            }
        }
    }
    val playContinueWatching: (PlaybackHistory) -> Unit = { history ->
        runWithPin(history) { onContinueWatchingPlay(history) }
    }
    val openContinueWatchingDetails: (PlaybackHistory) -> Unit = { history ->
        runWithPin(history) { onContinueWatchingOpenDetails(history) }
    }

    HandleVodUserMessage(
        userMessage = uiState.userMessage,
        snackbarHostState = snackbarHostState,
        onShown = viewModel::userMessageShown
    )

    BackHandler(enabled = uiState.selectedCategory != null && !uiState.isReorderMode) {
        viewModel.selectCategory(null)
    }

    ProtectedVodPinDialog(
        visible = showPinDialog,
        error = pinError,
        incorrectPinMessage = stringResource(R.string.movies_incorrect_pin),
        onDismissRequest = {
            showPinDialog = false
            pinError = null
            pendingMovie = null
            pendingCategory = null
            pendingContinueWatchingAction = null
        },
        onVerified = {
            showPinDialog = false
            pinError = null
            pendingMovie?.let(onMovieClick)
            pendingCategory?.let(viewModel::unlockCategory)
            pendingContinueWatchingAction?.invoke()
            pendingMovie = null
            pendingCategory = null
            pendingContinueWatchingAction = null
        },
        onErrorChange = { pinError = it },
        verifyPin = viewModel::verifyPin,
        explainRejectedPin = viewModel::explainRejectedPin
    )

    Box(modifier = Modifier.fillMaxSize()) {
        FocusRestoreHost(
            enabled = !uiState.isLoading && uiState.errorMessage == null,
            // Retried until the target composes, so a fast Back from a detail page still lands in the content.
            restoreRequester = initialContentFocusRequester
        ) {
        scaffold(
            com.streamvault.core.navigation.AppDestination.Movies,
            stringResource(R.string.nav_movies),
            null,
            CatalogNavigationChrome.TopBarOverlay,
            true,
            true,
            false
        ) {
        if (currentAppLayout().isPhone) {
            MoviesScreenPhone(
                uiState = uiState,
                viewModel = viewModel,
                isIncognito = isIncognito,
                onMovieClick = onMovieClick,
                onPlayMovie = onPlayMovie,
                onContinueWatchingPlay = playContinueWatching,
                onContinueWatchingOpenDetails = openContinueWatchingDetails,
                onRequestContinueWatchingRemoval = { pendingContinueWatchingRemoval = it },
                onProtectedMovieClick = { movie ->
                    pendingCategory = null
                    pendingMovie = movie
                    showPinDialog = true
                },
                onProtectedCategoryClick = { category ->
                    pendingMovie = null
                    pendingCategory = category
                    showPinDialog = true
                }
            )
            return@scaffold
        }
        val topInset = LocalTopBarContentInset.current
        // The floating bar's Down key needs an explicit target; it falls through when nothing carries the requester.
        val downTarget = LocalTopBarDownTarget.current
        DisposableEffect(downTarget) {
            downTarget.requester = initialContentFocusRequester
            onDispose { downTarget.requester = null }
        }
        if (uiState.isReorderMode && uiState.reorderCategory != null) {
            ReorderTopBar(
                modifier = Modifier.padding(top = topInset),
                categoryName = uiState.reorderCategory!!.oneLineLabel,
                onSave = { viewModel.saveReorder() },
                onCancel = { viewModel.exitCategoryReorderMode() },
                subtitle = stringResource(R.string.movies_reorder_subtitle)
            )
        }

        if (uiState.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator(color = BrowseColors.Brand)
                    Text(
                        text = stringResource(R.string.movies_loading),
                        color = BrowseColors.TextSecondary
                    )
                }
            }
        } else if (uiState.errorMessage != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AppMessageState(
                    title = uiState.errorMessage.orEmpty(),
                    action = {
                        DetailActionButton(
                            label = stringResource(R.string.catalog_retry),
                            onClick = viewModel::retry,
                            modifier = Modifier.focusRequester(initialContentFocusRequester),
                            primary = true,
                            icon = null
                        )
                    }
                )
            }
        } else if (!uiState.hasProviders) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AppMessageState(
                    title = stringResource(R.string.home_add_first_provider),
                    subtitle = stringResource(R.string.home_add_first_provider_subtitle),
                    action = {
                        DetailActionButton(
                            label = stringResource(R.string.settings_add_provider),
                            onClick = onAddProvider,
                            modifier = Modifier.focusRequester(initialContentFocusRequester),
                            primary = true,
                            icon = null
                        )
                    }
                )
            }
        } else if (!uiState.hasActiveProvider || (uiState.selectedCategory == null && uiState.moviesByCategory.isEmpty() && uiState.libraryCount == 0 && uiState.searchQuery.isBlank() && !uiState.isLoadingPreviewRows)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                VodEmptyLibrary(
                    sync = uiState.librarySync,
                    noTitlesTitle = stringResource(R.string.vod_no_movies_from_provider),
                    onRefresh = viewModel::refreshLibrary.takeIf { uiState.hasActiveProvider },
                    actionModifier = Modifier.focusRequester(initialContentFocusRequester)
                )
            }
        } else if (uiState.selectedCategory == null && uiState.searchQuery.isBlank() && uiState.moviesByCategory.isEmpty() && !uiState.isLoadingPreviewRows) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AppMessageState(
                    title = stringResource(R.string.movies_no_found),
                    subtitle = stringResource(R.string.movies_no_found_subtitle)
                )
            }
        } else {
            MoviesVodContent(
                uiState = uiState,
                searchIndexProgress = viewModel.searchIndexProgress,
                selectedFilterType = uiState.selectedLibraryFilterType,
                onSelectedFilterTypeChange = viewModel::setSelectedLibraryFilterType,
                selectedSortBy = uiState.selectedLibrarySortBy,
                onSelectedSortByChange = viewModel::setSelectedLibrarySortBy,
                searchQuery = uiState.searchQuery,
                onSearchQueryChange = viewModel::setSearchQuery,
                onMovieClick = onMovieClick,
                onPlayMovie = onPlayMovie,
                topInset = topInset,
                onContinueWatchingPlay = playContinueWatching,
                onRequestContinueWatchingRemoval = { pendingContinueWatchingRemoval = it },
                onContinueWatchingMenu = ContinueWatchingMenuActions(
                    onResume = playContinueWatching,
                    onRemove = viewModel::onRemoveContinueWatching,
                    onOpenDetails = openContinueWatchingDetails,
                    onMarkWatched = (viewModel::onMarkContinueWatchingWatched).takeUnless { isIncognito }
                ),
                onProtectedMovieClick = { movie ->
                    pendingCategory = null
                    pendingMovie = movie
                    showPinDialog = true
                },
                onProtectedCategoryClick = { category ->
                    pendingMovie = null
                    pendingCategory = category
                    showPinDialog = true
                },
                onShowDialog = viewModel::onShowDialog,
                onShowCategoryOptions = viewModel::showCategoryOptions,
                onSelectCategory = viewModel::selectCategory,
                onSelectFullLibraryBrowse = viewModel::selectFullLibraryBrowse,
                onOpenContinueWatching = {
                    viewModel.setSelectedLibraryFilterType(LibraryFilterType.IN_PROGRESS)
                    viewModel.setSelectedLibrarySortBy(LibrarySortBy.LIBRARY)
                    viewModel.selectFullLibraryBrowse()
                },
                onOpenTopRated = {
                    viewModel.setSelectedLibraryFilterType(LibraryFilterType.TOP_RATED)
                    viewModel.setSelectedLibrarySortBy(LibrarySortBy.RATING)
                    viewModel.selectFullLibraryBrowse()
                },
                onOpenFresh = {
                    viewModel.setSelectedLibraryFilterType(LibraryFilterType.RECENTLY_UPDATED)
                    viewModel.setSelectedLibrarySortBy(LibrarySortBy.RELEASE)
                    viewModel.selectFullLibraryBrowse()
                },
                onLoadMore = viewModel::loadMoreSelectedCategory,
                onLoadMorePreviewRows = viewModel::loadMorePreviewRows,
                onResolveHero = viewModel::resolveHeroMovie,
                onDismissReorder = viewModel::exitCategoryReorderMode,
                onMoveReorderItemUp = viewModel::moveItemUp,
                onMoveReorderItemDown = viewModel::moveItemDown,
                onToggleCategoryPinned = viewModel::toggleCategoryPinned,
                initialFocusRequester = initialContentFocusRequester
            )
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

    pendingContinueWatchingRemoval?.let { history ->
        ContinueWatchingRemovalDialog(
            history = history,
            onDismiss = { pendingContinueWatchingRemoval = null },
            onConfirm = {
                viewModel.onRemoveContinueWatching(history)
                pendingContinueWatchingRemoval = null
            }
        )
    }

    if (uiState.showDialog && uiState.selectedMovieForDialog != null) {
        val movie = uiState.selectedMovieForDialog!!
        val watchedTitles = LocalWatchedTitles.current
        com.streamvault.feature.catalog.presentation.components.dialogs.AddToGroupDialog(
            contentTitle = movie.name,
            isWatched = movie in watchedTitles.titles,
            onToggleWatched = watchedTitles.onToggleMovie?.let { toggle -> { toggle(movie) } },
            groups = uiState.categories.filter {
                it.isVirtual && it.id != VodBrowseDefaults.FAVORITES_SENTINEL_ID && it.id !in uiState.dialogForeignGroupIds
            },
            isFavorite = movie.isFavorite,
            memberOfGroups = uiState.dialogGroupMemberships,
            onDismiss = { viewModel.onDismissDialog() },
            onToggleFavorite = {
                if (movie.isFavorite) viewModel.removeFavorite(movie) else viewModel.addFavorite(movie)
            },
            onAddToGroup = { group -> viewModel.addToGroup(movie, group) },
            onRemoveFromGroup = { group -> viewModel.removeFromGroup(movie, group) },
            onCreateGroup = { name -> viewModel.createCustomGroup(name) },
            onMoveBackToLive = if (uiState.isM3uProvider) {
                { viewModel.moveM3uMovieBackToLive(movie) }
            } else null
        )
    }

    if (uiState.selectedCategoryForOptions != null) {
        val category = uiState.selectedCategoryForOptions!!
        com.streamvault.feature.catalog.presentation.components.dialogs.CategoryOptionsDialog(
            category = category,
            onDismissRequest = { viewModel.dismissCategoryOptions() },
            isPinned = category.id in uiState.pinnedCategoryIds,
            onTogglePinned = if (!category.isVirtual) {
                { viewModel.toggleCategoryPinned(category) }
            } else null,
            onHide = if (!category.isVirtual) {
                { viewModel.hideCategory(category) }
            } else null,
            onRename = if (category.isVirtual && category.id != VodBrowseDefaults.FAVORITES_SENTINEL_ID) {
                { viewModel.requestRenameGroup(category) }
            } else null,
            onDelete = if (category.isVirtual && category.id != VodBrowseDefaults.FAVORITES_SENTINEL_ID) {
                {
                    viewModel.requestDeleteGroup(category)
                }
            } else null,
            onReorderChannels = if (category.isVirtual) {
                { viewModel.enterCategoryReorderMode(category) }
            } else null
        )
    }

    if (uiState.showRenameGroupDialog && uiState.groupToRename != null) {
        RenameGroupDialog(
            initialName = uiState.groupToRename!!.name,
            errorMessage = uiState.renameGroupError,
            onDismissRequest = { viewModel.cancelRenameGroup() },
            onConfirm = { name -> viewModel.confirmRenameGroup(name) }
        )
    }

    if (uiState.showDeleteGroupDialog && uiState.groupToDelete != null) {
        DeleteGroupDialog(
            groupName = uiState.groupToDelete!!.name,
            onDismissRequest = { viewModel.cancelDeleteGroup() },
            onConfirmDelete = { viewModel.confirmDeleteGroup() }
        )
    }
}

@Composable
private fun MoviesVodContent(
    uiState: MoviesUiState,
    searchIndexProgress: StateFlow<SearchIndexProgress>,
    selectedFilterType: LibraryFilterType,
    onSelectedFilterTypeChange: (LibraryFilterType) -> Unit,
    selectedSortBy: LibrarySortBy,
    onSelectedSortByChange: (LibrarySortBy) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onMovieClick: (Movie) -> Unit,
    onPlayMovie: (Movie) -> Unit,
    topInset: Dp,
    onContinueWatchingPlay: (PlaybackHistory) -> Unit,
    onRequestContinueWatchingRemoval: (PlaybackHistory) -> Unit,
    onContinueWatchingMenu: ContinueWatchingMenuActions,
    onProtectedMovieClick: (Movie) -> Unit,
    onProtectedCategoryClick: (Category) -> Unit,
    onShowDialog: (Movie) -> Unit,
    onShowCategoryOptions: (VodCategoryKey) -> Unit,
    onSelectCategory: (VodCategoryKey?) -> Unit,
    onSelectFullLibraryBrowse: () -> Unit,
    onOpenContinueWatching: () -> Unit,
    onOpenTopRated: () -> Unit,
    onOpenFresh: () -> Unit,
    onLoadMore: () -> Unit,
    onLoadMorePreviewRows: () -> Unit,
    onResolveHero: suspend (Movie) -> Movie,
    onDismissReorder: () -> Unit,
    onMoveReorderItemUp: (Movie) -> Unit,
    onMoveReorderItemDown: (Movie) -> Unit,
    onToggleCategoryPinned: (Category) -> Unit,
    initialFocusRequester: FocusRequester
) {
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val isTelevisionDevice = rememberIsTelevisionDevice()
    val favoriteCardWidth = when {
        screenWidth < 700.dp -> 136.dp
        !isTelevisionDevice && screenWidth < 900.dp -> 148.dp
        !isTelevisionDevice && screenWidth < 1280.dp -> 152.dp
        else -> 160.dp
    }
    val loadingSectionHeight = when {
        screenWidth < 700.dp -> 220.dp
        !isTelevisionDevice && screenWidth < 1280.dp -> 260.dp
        else -> 300.dp
    }
    var showCategoryPicker by remember { mutableStateOf(false) }
    val traktWatchlistLabel = stringResource(R.string.dashboard_trakt_watchlist_movies)
    val traktTrendingLabel = stringResource(R.string.trakt_discovery_trending_movies)
    val traktPopularLabel = stringResource(R.string.trakt_discovery_popular_movies)
    val favoriteMovies = uiState.moviesByCategory[uiState.favoriteCategoryKey].orEmpty()
    val freshMovies = uiState.libraryLensRows[MovieLibraryLens.FRESH].orEmpty()
    val topRatedMovies = uiState.libraryLensRows[MovieLibraryLens.TOP_RATED].orEmpty()
    val continueWatching = uiState.continueWatching
    val favoritesCategoryName = vodCategoryDisplayName(VodBrowseDefaults.FAVORITES_CATEGORY, null)
    val categoryNamer = rememberVodCategoryNamer(uiState.categoryLabels, uiState.providerCategories, uiState.categories)
    val categoryByKey = remember(uiState.providerCategories, uiState.categories, uiState.favoriteCategoryKey, favoritesCategoryName) {
        buildMap<VodCategoryKey, Category> {
            uiState.providerCategories.forEach { put(VodCategoryKey.provider(it.id), it) }
            uiState.categories.forEach { put(VodCategoryKey.custom(it), it) }
            put(
                uiState.favoriteCategoryKey,
                Category(
                    id = VodBrowseDefaults.FAVORITES_SENTINEL_ID,
                    name = favoritesCategoryName,
                    type = com.streamvault.domain.model.ContentType.MOVIE,
                    isVirtual = true
                )
            )
        }
    }
    val isCategoryLocked = remember(uiState.parentalControlLevel, uiState.unlockedCategoryIds, categoryByKey) {
        { category: Category ->
            (category.isAdult || category.isUserProtected) &&
                uiState.parentalControlLevel in 1..2 &&
                kotlin.math.abs(category.id) !in uiState.unlockedCategoryIds
        }
    }
    val isCategoryHidden = remember(uiState.parentalControlLevel, uiState.unlockedCategoryIds, categoryByKey) {
        { category: Category ->
            (category.isAdult || category.isUserProtected) &&
                uiState.parentalControlLevel >= 3 &&
                kotlin.math.abs(category.id) !in uiState.unlockedCategoryIds
        }
    }
    val isMovieLocked = remember(uiState.parentalControlLevel, uiState.unlockedCategoryIds) {
        { movie: Movie ->
            isVodTitleLocked(
                isAdult = movie.isAdult,
                isUserProtected = movie.isUserProtected,
                categoryId = movie.categoryId,
                providerId = movie.providerId,
                parentalControlLevel = uiState.parentalControlLevel,
                unlockedCategoryIds = uiState.unlockedCategoryIds
            )
        }
    }
    // The hero is the title the configured featured mode chose, nothing else; a locked title never reaches it.
    val featuredHistory = uiState.featured?.history
    val featuredMovie = featuredHeroTitle(uiState.featured?.candidate?.movie, isMovieLocked)
    val heroTitle = featuredMovie
    val hasHero = heroTitle != null
    val openProtectedCategory: (Category) -> Unit = onProtectedCategoryClick
    val browseCategoryKeys = remember(uiState.categoryKeys, uiState.providerCategories, uiState.categories, uiState.favoriteCategoryKey) {
        buildList {
            val keys = linkedSetOf<VodCategoryKey>()
            uiState.categoryKeys.forEach(keys::add)
            uiState.providerCategories.forEach { keys.add(VodCategoryKey.provider(it.id)) }
            uiState.categories.forEach { keys.add(VodCategoryKey.custom(it)) }
            keys.add(uiState.favoriteCategoryKey)
            addAll(keys)
        }
    }
    val visibleCategoryKeys = remember(browseCategoryKeys, categoryByKey, uiState.parentalControlLevel, uiState.unlockedCategoryIds) {
        browseCategoryKeys.filter { key ->
            val category = categoryByKey[key]
            category == null || !isCategoryHidden(category)
        }
    }
    val visibleCategoryKeySet = remember(visibleCategoryKeys) {
        visibleCategoryKeys.toSet()
    }
    val catEntries = remember(uiState.moviesByCategory, visibleCategoryKeySet, uiState.favoriteCategoryKey) {
        uiState.moviesByCategory.entries
            .filter { (key, items) ->
                key != uiState.favoriteCategoryKey && key in visibleCategoryKeySet && items.isNotEmpty()
            }
            .toList()
    }
    val pinnedCatEntries = remember(catEntries, uiState.pinnedCategoryIds, categoryByKey) {
        catEntries.filter { (key, _) ->
            val category = categoryByKey[key]
            category != null && category.id in uiState.pinnedCategoryIds
        }
    }
    val unpinnedCatEntries = remember(catEntries, uiState.pinnedCategoryIds, categoryByKey) {
        catEntries.filter { (key, _) ->
            val category = categoryByKey[key]
            category == null || category.id !in uiState.pinnedCategoryIds
        }
    }
    val categoryOptions = remember(
        visibleCategoryKeys,
        uiState.categoryCounts,
        categoryByKey,
        categoryNamer,
        uiState.parentalControlLevel,
        uiState.unlockedCategoryIds,
        uiState.traktWatchlistConnected,
        uiState.traktWatchlistCount,
        uiState.traktListCategories,
        uiState.traktTrendingCount,
        uiState.traktPopularCount,
        uiState.showTraktTrendingMovies,
        uiState.showTraktPopularMovies,
        traktTrendingLabel,
        traktPopularLabel,
        traktWatchlistLabel
    ) {
        buildList {
            visibleCategoryKeys.forEach { key ->
                val matchedCategory = categoryByKey[key]
                val lockedCategory = matchedCategory?.takeIf(isCategoryLocked)
                add(
                    VodCategoryOption(
                        name = categoryNamer(key),
                        count = uiState.categoryCounts[key] ?: 0,
                        onClick = {
                            if (lockedCategory != null) openProtectedCategory(lockedCategory) else onSelectCategory(key)
                        },
                        onLongClick = matchedCategory?.takeIf { lockedCategory == null }?.let {
                            { onShowCategoryOptions(key) }
                        },
                        isLocked = lockedCategory != null,
                        key = key.value
                    )
                )
            }
            if (uiState.traktWatchlistConnected) {
                add(
                    VodCategoryOption(
                        name = traktWatchlistLabel,
                        count = uiState.traktWatchlistCount,
                        onClick = { onSelectCategory(VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY) }
                    )
                )
            }
            uiState.traktListCategories.forEach { listCategory ->
                add(
                    VodCategoryOption(
                        name = listCategory.name,
                        count = listCategory.count,
                        onClick = { onSelectCategory(listCategory.key) },
                        key = listCategory.key.value
                    )
                )
            }
            if (uiState.showTraktTrendingMovies) {
                add(
                    VodCategoryOption(
                        name = traktTrendingLabel,
                        count = uiState.traktTrendingCount,
                        onClick = { onSelectCategory(VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY) }
                    )
                )
            }
            if (uiState.showTraktPopularMovies) {
                add(
                    VodCategoryOption(
                        name = traktPopularLabel,
                        count = uiState.traktPopularCount,
                        onClick = { onSelectCategory(VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY) }
                    )
                )
            }
        }
    }

    if (showCategoryPicker) {
        VodCategoryPickerDialog(
            title = stringResource(R.string.vod_category_picker_title),
            subtitle = stringResource(R.string.vod_category_picker_subtitle),
            categories = categoryOptions,
            onDismiss = { showCategoryPicker = false }
        )
    }

    if (uiState.vodViewMode == VodViewMode.CLASSIC) {
        Box(Modifier.fillMaxSize().padding(top = topInset)) {
        MoviesVodClassicContent(
            searchIndexProgress = searchIndexProgress,
            uiState = uiState,
            selectedFilterType = selectedFilterType,
            onSelectedFilterTypeChange = onSelectedFilterTypeChange,
            selectedSortBy = selectedSortBy,
            onSelectedSortByChange = onSelectedSortByChange,
            searchQuery = searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            onMovieClick = onMovieClick,
            onProtectedMovieClick = onProtectedMovieClick,
            onProtectedCategoryClick = onProtectedCategoryClick,
            onShowDialog = onShowDialog,
            onRequestContinueWatchingRemoval = onRequestContinueWatchingRemoval,
            onShowCategoryOptions = onShowCategoryOptions,
            onSelectCategory = onSelectCategory,
            onSelectFullLibraryBrowse = onSelectFullLibraryBrowse,
            onOpenContinueWatching = onOpenContinueWatching,
            onOpenFresh = onOpenFresh,
            onLoadMore = onLoadMore,
            onDismissReorder = onDismissReorder,
            onMoveReorderItemUp = onMoveReorderItemUp,
            onMoveReorderItemDown = onMoveReorderItemDown,
            initialFocusRequester = initialFocusRequester
        )
        }
        return
    }

    if (shouldShowVodPreview(uiState.selectedCategory, uiState.isReorderMode)) {
        val previewListState = androidx.compose.foundation.lazy.rememberLazyListState()
        OnTabReselected { previewListState.animateScrollToItem(0) }
        val pinKeeper = remember { PinnedRowFocusKeeper() }
        val pinnedRowKeys = remember(pinnedCatEntries) { pinnedCatEntries.map { it.key.value } }
        val unpinnedRowKeys = remember(unpinnedCatEntries) { unpinnedCatEntries.map { it.key.value } }
        pinKeeper.ScrollToToggledRow(previewListState, pinnedRowKeys, unpinnedRowKeys)
        InfiniteScrollEffect(
            listState = previewListState,
            enabled = uiState.vodInfiniteScroll,
            canLoadMore = uiState.hasMorePreviewRows,
            isLoading = uiState.isLoadingPreviewRows,
            onLoadMore = onLoadMorePreviewRows
        )
        // The page backdrop is a vertical gradient from CanvasElevated to Canvas, so a painted strip matches it and the
        // fade needs no offscreen layer over the whole screen.
        val fadeBackdropAt = rememberBrowseFadeBackdrop()
        FocusSafeLazyColumn(
            state = previewListState,
            modifier = Modifier.fillMaxSize(),
            // The hero reaches under the floating bar by itself; without one the rows start below it.
            contentPadding = PaddingValues(
                top = if (hasHero) 0.dp else (topInset - FocusOverflowPadding).coerceAtLeast(0.dp),
                bottom = 28.dp - FocusOverflowPadding
            ),
            topClearance = topInset,
            edgeBleed = if (hasHero) heroEdgeBleed() else 0.dp,
            fadeBackdropAt = fadeBackdropAt,
            content = pinKeeper.counting {
            heroTitle?.let { title ->
                item(key = "hero") {
                    val shown = rememberHeroDetails(title, onResolveHero) ?: title
                    val resume = featuredHistory
                    val featuredModeLabel = uiState.featured?.mode?.let { stringResource(featuredModeLabelRes(it, series = false)) }
                    VodHero(
                        model = shown.toVodHeroModel().withCategoryName(featuredModeLabel),
                        actionLabel = stringResource(if (resume != null) R.string.player_resume else R.string.movie_detail_play),
                        onActionClick = {
                            when {
                                isMovieLocked(shown) -> onProtectedMovieClick(shown)
                                resume != null -> onContinueWatchingPlay(resume)
                                else -> onPlayMovie(shown)
                            }
                        },
                        topInset = topInset,
                        actionModifier = Modifier.focusRequester(initialFocusRequester),
                        secondaryActionLabel = stringResource(R.string.featured_details),
                        onSecondaryActionClick = {
                            if (isMovieLocked(shown)) onProtectedMovieClick(shown) else onMovieClick(shown)
                        }
                    )
                }
            }
            item(key = "actions") {
            VodActionChipRow(
                    actions = buildList {
                        add(
                            VodActionChip(
                                key = "browse_all",
                                label = stringResource(R.string.library_full_browse_title_movies),
                                detail = pluralStringResource(R.plurals.library_full_browse_subtitle, uiState.libraryCount, uiState.libraryCount),
                                onClick = onSelectFullLibraryBrowse
                            )
                        )
                        add(
                            VodActionChip(
                                key = "categories",
                                label = stringResource(R.string.movies_categories_title),
                                detail = visibleCategoryKeys.count { key -> categoryByKey[key]?.id != VodBrowseDefaults.FAVORITES_SENTINEL_ID }.let { n -> pluralStringResource(R.plurals.vod_chip_groups_count, n, n) },
                                onClick = { showCategoryPicker = true }
                            )
                        )
                        if (uiState.traktWatchlistConnected) {
                            add(
                                VodActionChip(
                                    key = VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY.value,
                                    label = traktWatchlistLabel,
                                    onClick = { onSelectCategory(VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY) }
                                )
                            )
                        }
                        uiState.traktListCategories.forEach { listCategory ->
                            add(
                                VodActionChip(
                                    key = listCategory.key.value,
                                    label = listCategory.name,
                                    detail = listCategory.count.takeIf { it > 0 }?.toString(),
                                    onClick = { onSelectCategory(listCategory.key) }
                                )
                            )
                        }
                        if (uiState.showTraktTrendingMovies) {
                            add(
                                VodActionChip(
                                    key = VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY.value,
                                    label = traktTrendingLabel,
                                    detail = uiState.traktTrendingCount.takeIf { it > 0 }?.toString(),
                                    onClick = { onSelectCategory(VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY) }
                                )
                            )
                        }
                        if (uiState.showTraktPopularMovies) {
                            add(
                                VodActionChip(
                                    key = VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY.value,
                                    label = traktPopularLabel,
                                    detail = uiState.traktPopularCount.takeIf { it > 0 }?.toString(),
                                    onClick = { onSelectCategory(VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY) }
                                )
                            )
                        }
                        if (favoriteMovies.isNotEmpty()) {
                            add(
                                VodActionChip(
                                    key = "favorites",
                                    label = stringResource(R.string.favorites_title),
                                    detail = savedItemsCountText(uiState.categoryCounts[uiState.favoriteCategoryKey] ?: favoriteMovies.size),
                                    onClick = { onSelectCategory(uiState.favoriteCategoryKey) }
                                )
                            )
                        }
                        if (continueWatching.isNotEmpty()) {
                            add(
                                VodActionChip(
                                    key = "resume",
                                    label = stringResource(R.string.library_lens_continue),
                                    detail = pluralStringResource(R.plurals.vod_chip_items_count, continueWatching.size, continueWatching.size),
                                    onClick = onOpenContinueWatching
                                )
                            )
                        }
                        if (topRatedMovies.isNotEmpty()) {
                            add(
                                VodActionChip(
                                    key = MovieLibraryLens.TOP_RATED.name,
                                    label = stringResource(R.string.library_lens_top_rated),
                                    detail = pluralStringResource(R.plurals.vod_chip_picks_count, topRatedMovies.size, topRatedMovies.size),
                                    onClick = onOpenTopRated
                                )
                            )
                        }
                        if (freshMovies.isNotEmpty()) {
                            add(
                                VodActionChip(
                                    key = MovieLibraryLens.FRESH.name,
                                    label = stringResource(R.string.library_lens_fresh_movies),
                                    detail = pluralStringResource(R.plurals.vod_chip_picks_count, freshMovies.size, freshMovies.size),
                                    onClick = onOpenFresh
                                )
                            )
                        }
                    },
                    firstActionFocusRequester = initialFocusRequester.takeIf { !hasHero }
                )
            }
            if (continueWatching.isNotEmpty()) {
            item(key = "continue_watching") {
                ContinueWatchingRow(
                        items = continueWatching,
                        onItemClick = onContinueWatchingPlay,
                        menu = onContinueWatchingMenu
                    )
            }
            }
            if (favoriteMovies.isNotEmpty()) {
            item(key = "favorites_row") {
                CategoryRow(
                    title = stringResource(R.string.favorites_title),
                    items = favoriteMovies,
                    onSeeAll = { onSelectCategory(uiState.favoriteCategoryKey) },
                    keySelector = { it.id },
                ) { movie ->
                        val isLocked = isMovieLocked(movie)
                        MovieCard(
                            movie = movie,
                            isLocked = isLocked,
                            onClick = {
                                if (isLocked) onProtectedMovieClick(movie) else onMovieClick(movie)
                            },
                            onLongClick = { onShowDialog(movie) },
                            modifier = Modifier.width(favoriteCardWidth)
                        )
                }
            }
            }
            pinKeeper.markPinnedSectionStart()
            if (pinnedCatEntries.isNotEmpty()) {
            items(pinnedCatEntries, key = { it.key.value }) { entry ->
                val categoryKey = entry.key
                val movies = entry.value
                val matchedCategory = categoryByKey[categoryKey]
                val lockedCategory = matchedCategory?.takeIf(isCategoryLocked)
                CategoryRow(
                    title = vodCategoryDisplayName(categoryKey, uiState.categoryLabel(categoryKey)),
                    items = movies,
                    onSeeAll = {
                        if (lockedCategory != null) openProtectedCategory(lockedCategory) else onSelectCategory(categoryKey)
                    },
                    onPinToggle = matchedCategory?.let { category ->
                        {
                            pinKeeper.onToggled(categoryKey.value, nowPinned = category.id !in uiState.pinnedCategoryIds)
                            onToggleCategoryPinned(category)
                        }
                    },
                    isPinned = matchedCategory?.id in uiState.pinnedCategoryIds,
                    focusPinOnEnter = pinKeeper.shouldFocus(categoryKey.value),
                    onPinFocused = pinKeeper::consume,
                    keySelector = { it.id },
                ) { movie ->
                    val isLocked = isMovieLocked(movie)
                    MovieCard(
                        movie = movie,
                        isLocked = isLocked,
                        onClick = { if (isLocked) onProtectedMovieClick(movie) else onMovieClick(movie) },
                        onLongClick = { onShowDialog(movie) }
                    )
                }
            }
            }
            if (freshMovies.isNotEmpty()) {
            item(key = "fresh_row") {
                CategoryRow(
                    title = stringResource(R.string.library_lens_fresh_movies),
                    items = freshMovies,
                    onSeeAll = null,
                    keySelector = { it.id },
                ) { movie ->
                        val isLocked = isMovieLocked(movie)
                        MovieCard(
                            movie = movie,
                            isLocked = isLocked,
                            onClick = { if (isLocked) onProtectedMovieClick(movie) else onMovieClick(movie) },
                            onLongClick = { onShowDialog(movie) }
                        )
                }
            }
            }
            if (topRatedMovies.isNotEmpty()) {
            item(key = "top_rated_row") {
                CategoryRow(
                    title = stringResource(R.string.library_lens_top_rated),
                    items = topRatedMovies,
                    onSeeAll = null,
                    keySelector = { it.id },
                ) { movie ->
                        val isLocked = isMovieLocked(movie)
                        MovieCard(
                            movie = movie,
                            isLocked = isLocked,
                            onClick = { if (isLocked) onProtectedMovieClick(movie) else onMovieClick(movie) },
                            onLongClick = { onShowDialog(movie) }
                        )
                }
            }
            }
            pinKeeper.markUnpinnedSectionStart()
            items(unpinnedCatEntries, key = { it.key.value }) { entry ->
                val categoryKey = entry.key
                val movies = entry.value
                val matchedCategory = categoryByKey[categoryKey]
                val lockedCategory = matchedCategory?.takeIf(isCategoryLocked)
                CategoryRow(
                    title = vodCategoryDisplayName(categoryKey, uiState.categoryLabel(categoryKey)),
                    items = movies,
                    onSeeAll = {
                        if (lockedCategory != null) openProtectedCategory(lockedCategory) else onSelectCategory(categoryKey)
                    },
                    onPinToggle = matchedCategory?.let { category ->
                        {
                            pinKeeper.onToggled(categoryKey.value, nowPinned = category.id !in uiState.pinnedCategoryIds)
                            onToggleCategoryPinned(category)
                        }
                    },
                    isPinned = matchedCategory?.id in uiState.pinnedCategoryIds,
                    focusPinOnEnter = pinKeeper.shouldFocus(categoryKey.value),
                    onPinFocused = pinKeeper::consume,
                    keySelector = { it.id },
                ) { movie ->
                    val isLocked = isMovieLocked(movie)
                    MovieCard(
                        movie = movie,
                        isLocked = isLocked,
                        onClick = { if (isLocked) onProtectedMovieClick(movie) else onMovieClick(movie) },
                        onLongClick = { onShowDialog(movie) }
                    )
                }
            }
            if (uiState.isLoadingPreviewRows) {
                item(key = "preview_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = BrowseColors.Brand, modifier = Modifier.size(32.dp))
                    }
                }
            }
            if (uiState.hasMorePreviewRows && !uiState.isLoadingPreviewRows && !uiState.vodInfiniteScroll && catEntries.isNotEmpty()) {
                item(key = "load_more_preview_trigger") {
                    LoadMoreCard(
                        label = stringResource(
                            R.string.library_load_more,
                            catEntries.size,
                            visibleCategoryKeys.size
                        ),
                        onClick = onLoadMorePreviewRows,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                    )
                }
            }
        })
        return
    }

    val baseMovies = uiState.selectedCategoryItems
    val filteredGridMovies = remember(baseMovies, uiState.isReorderMode, uiState.filteredMovies) {
        if (uiState.isReorderMode) uiState.filteredMovies else baseMovies
    }
    var draggingMovie by remember { mutableStateOf<Movie?>(null) }
    BackHandler(enabled = uiState.isReorderMode) {
        draggingMovie = null
        onDismissReorder()
    }
    var showBrowseOptions by rememberSaveable(uiState.selectedCategory) { mutableStateOf(false) }
    var showSearchBar by rememberSaveable(uiState.selectedCategory) { mutableStateOf(searchQuery.isNotBlank()) }
    val initialGridMovieId = filteredGridMovies.firstOrNull()?.id

    if (showBrowseOptions) {
        VodBrowseOptionsDialog(
            title = stringResource(R.string.nav_movies),
            filterTitle = stringResource(R.string.library_filter_title),
            filterChips = rememberLibraryFilterChips(),
            selectedFilterKey = selectedFilterType.name,
            onFilterSelected = { key ->
                LibraryFilterType.entries.firstOrNull { it.name == key }?.let(onSelectedFilterTypeChange)
            },
            sortTitle = stringResource(R.string.library_sort_title),
            sortChips = rememberLibrarySortChips(),
            selectedSortKey = selectedSortBy.name,
            onSortSelected = { key ->
                LibrarySortBy.entries.firstOrNull { it.name == key }?.let(onSelectedSortByChange)
            },
            onDismiss = { showBrowseOptions = false }
        )
    }

    val modernGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    OnTabReselected { modernGridState.animateScrollToItem(0) }
    val gridToTop = rememberGridToTopScroller(modernGridState)
    InfiniteScrollEffect(
        gridState = modernGridState,
        enabled = uiState.vodInfiniteScroll && !uiState.isReorderMode,
        canLoadMore = uiState.canLoadMoreSelectedCategory,
        isLoading = uiState.isLoadingSelectedCategory || uiState.isLoadingMoreSelectedCategory,
        prefetchDistance = uiState.selectedCategoryRawPageSize.coerceAtLeast(6),
        onLoadMore = onLoadMore
    )
    val categoryTitle = when (uiState.selectedCategory) {
        uiState.fullLibraryCategoryKey -> stringResource(R.string.library_full_browse_category_movies)
        VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY -> traktWatchlistLabel
        VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY -> traktTrendingLabel
        VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY -> traktPopularLabel
        else -> uiState.selectedCategory?.let { vodCategoryDisplayName(it, uiState.categoryLabel(it)) } ?: stringResource(R.string.nav_movies)
    }
    FocusSafeLazyVerticalGrid(
        state = modernGridState,
        columns = GridCells.Adaptive(minSize = 136.dp),
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topInset),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            VodSectionHeader(title = categoryTitle, horizontalInset = 0.dp)
        }

        if (!uiState.isReorderMode) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                val inlineSortChips = rememberInlineLibrarySortChips()
                // A sort without a chip is set through the dialog, so the pill names it; chip sorts show on the chips.
                val sortInDialog = selectedSortBy.takeIf { sort -> inlineSortChips.none { it.key == sort.name } }
                VodFilterRow(
                    modifier = Modifier
                        .scrollGridToTopOnFocus(modernGridState)
                        .focusDownTo(initialFocusRequester.takeIf { showSearchBar }),
                    leadingActions = listOf(
                        VodActionChip(
                            key = "back_home",
                            label = stringResource(R.string.nav_movies),
                            onClick = { onSelectCategory(null) }
                        ),
                        VodActionChip(
                            key = "search_toggle",
                            label = stringResource(
                                if (showSearchBar) R.string.library_action_hide_search else R.string.search_title
                            ),
                            onClick = {
                                // A hidden field must not leave its query filtering the grid.
                                if (showSearchBar) onSearchQueryChange("")
                                showSearchBar = !showSearchBar
                            }
                        )
                    ),
                    sortLabel = stringResource(R.string.vod_filter_sort_label),
                    sortOptions = inlineSortChips,
                    selectedSortKey = selectedSortBy.name,
                    onSortSelected = { key ->
                        LibrarySortBy.entries.firstOrNull { it.name == key }?.let(onSelectedSortByChange)
                    },
                    categoryLabel = stringResource(R.string.vod_filter_category_label),
                    categoryName = categoryTitle,
                    onCategoryClick = { showCategoryPicker = true },
                    moreLabel = stringResource(R.string.library_action_filters_sort),
                    moreValue = rememberLibraryFilterSortDetail(selectedFilterType, sortInDialog ?: LibrarySortBy.LIBRARY).orEmpty(),
                    onMoreClick = { showBrowseOptions = true },
                    trailingActions = if (uiState.selectedCategory != uiState.fullLibraryCategoryKey) {
                        listOf(
                            VodActionChip(
                                key = uiState.fullLibraryCategoryKey.value,
                                label = stringResource(R.string.library_full_browse_title_movies),
                                onClick = onSelectFullLibraryBrowse
                            )
                        )
                    } else {
                        emptyList()
                    },
                    firstActionFocusRequester = if (
                        !showSearchBar && (uiState.isLoadingSelectedCategory || initialGridMovieId == null)
                    ) initialFocusRequester else null
                )
            }

            if (showSearchBar) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        SearchInput(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            placeholder = stringResource(R.string.movies_search_placeholder),
                            onSearch = {},
                            focusRequester = initialFocusRequester,
                            modifier = Modifier.scrollGridToTopOnFocus(modernGridState).padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                        SearchIndexNotice(
                            progress = searchIndexProgress,
                            modifier = Modifier.padding(horizontal = LocalAppSpacing.current.xxs, vertical = LocalAppSpacing.current.xs)
                        )
                    }
                }
            }
        }

        if (uiState.isLoadingSelectedCategory) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(loadingSectionHeight),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        CircularProgressIndicator(color = BrowseColors.Brand)
                        Text(
                            text = stringResource(R.string.movies_loading),
                            color = BrowseColors.TextSecondary
                        )
                    }
                }
            }
        } else if (filteredGridMovies.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(loadingSectionHeight),
                    contentAlignment = Alignment.Center
                ) {
                    AppMessageState(
                        title = stringResource(R.string.movies_no_found),
                        subtitle = stringResource(
                            when (uiState.selectedCategory) {
                                VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY -> R.string.trakt_watchlist_movies_no_matches
                                VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY,
                                VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY -> if (
                                    (uiState.selectedCategory == VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY && uiState.traktTrendingFailed) ||
                                    (uiState.selectedCategory == VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY && uiState.traktPopularFailed)
                                ) R.string.trakt_discovery_load_failed else R.string.trakt_discovery_movies_no_matches
                                else -> if (VodBrowseDefaults.traktListId(uiState.selectedCategory) != null) R.string.vod_classic_empty_category else R.string.movies_no_found_subtitle
                            }
                        )
                    )
                }
            }
        } else {
            gridItemsIndexed(filteredGridMovies, key = { _, item -> item.id }) { position, movie ->
                val isLocked = isMovieLocked(movie)
                val isDraggingThis = draggingMovie == movie
                val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                MovieCard(
                    movie = movie,
                    isLocked = isLocked,
                    isReorderMode = uiState.isReorderMode,
                    isDragging = isDraggingThis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(2f / 3f)
                        .then(
                            if (isDraggingThis) {
                                Modifier.onKeyEvent { event ->
                                    if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) {
                                        false
                                    } else {
                                        when (vodReorderMoveDirection(event.nativeKeyEvent.keyCode, isRtl)) {
                                            VodReorderMoveDirection.EARLIER -> {
                                                onMoveReorderItemUp(movie)
                                                true
                                            }
                                            VodReorderMoveDirection.LATER -> {
                                                onMoveReorderItemDown(movie)
                                                true
                                            }
                                            null -> false
                                        }
                                    }
                                }
                            } else Modifier
                        )
                        .scrollGridToTopOnFirstRowFocus(gridToTop, movie.id, position)
                        .then(if (!showSearchBar && movie.id == initialGridMovieId) Modifier.focusRequester(initialFocusRequester) else Modifier)
                        .focusMemoryItem("grid:${movie.id}"),
                    onClick = {
                        if (uiState.isReorderMode) {
                            draggingMovie = if (isDraggingThis) null else movie
                        } else if (isLocked) {
                            onProtectedMovieClick(movie)
                        } else {
                            onMovieClick(movie)
                        }
                    },
                    onLongClick = {
                        if (!uiState.isReorderMode) onShowDialog(movie)
                    }
                )
            }
        }
        if (uiState.canLoadMoreSelectedCategory && !uiState.isLoadingSelectedCategory && !uiState.isLoadingMoreSelectedCategory &&
            !uiState.vodInfiniteScroll && !uiState.isReorderMode
        ) {
            item(key = "load_next_movie_batch", span = { GridItemSpan(maxLineSpan) }) {
                LoadMoreCard(
                    label = stringResource(
                        R.string.library_load_more,
                        uiState.selectedCategoryLoadedCount,
                        uiState.selectedCategoryTotalCount
                    ),
                    onClick = onLoadMore,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        }
    }
}

@Composable
private fun MoviesVodClassicContent(
    searchIndexProgress: StateFlow<SearchIndexProgress>,
    uiState: MoviesUiState,
    selectedFilterType: LibraryFilterType,
    onSelectedFilterTypeChange: (LibraryFilterType) -> Unit,
    selectedSortBy: LibrarySortBy,
    onSelectedSortByChange: (LibrarySortBy) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onMovieClick: (Movie) -> Unit,
    onProtectedMovieClick: (Movie) -> Unit,
    onProtectedCategoryClick: (Category) -> Unit,
    onShowDialog: (Movie) -> Unit,
    onRequestContinueWatchingRemoval: (PlaybackHistory) -> Unit,
    onShowCategoryOptions: (VodCategoryKey) -> Unit,
    onSelectCategory: (VodCategoryKey?) -> Unit,
    onSelectFullLibraryBrowse: () -> Unit,
    onOpenContinueWatching: () -> Unit,
    onOpenFresh: () -> Unit,
    onLoadMore: () -> Unit,
    onDismissReorder: () -> Unit,
    onMoveReorderItemUp: (Movie) -> Unit,
    onMoveReorderItemDown: (Movie) -> Unit,
    initialFocusRequester: FocusRequester
) {
    val allLabel = stringResource(R.string.vod_classic_all)
    val continueLabel = stringResource(R.string.vod_classic_continue_watching)
    val recentLabel = stringResource(R.string.vod_classic_recently_added)
    val traktWatchlistLabel = stringResource(R.string.dashboard_trakt_watchlist_movies)
    val traktTrendingLabel = stringResource(R.string.trakt_discovery_trending_movies)
    val traktPopularLabel = stringResource(R.string.trakt_discovery_popular_movies)
    val favoritesCategoryName = vodCategoryDisplayName(VodBrowseDefaults.FAVORITES_CATEGORY, null)
    val categoryNamer = rememberVodCategoryNamer(uiState.categoryLabels, uiState.providerCategories, uiState.categories)
    val categoryByKey = remember(uiState.providerCategories, uiState.categories, uiState.favoriteCategoryKey, favoritesCategoryName) {
        buildMap<VodCategoryKey, Category> {
            uiState.providerCategories.forEach { put(VodCategoryKey.provider(it.id), it) }
            uiState.categories.forEach { put(VodCategoryKey.custom(it), it) }
            put(
                uiState.favoriteCategoryKey,
                Category(
                    id = VodBrowseDefaults.FAVORITES_SENTINEL_ID,
                    name = favoritesCategoryName,
                    type = com.streamvault.domain.model.ContentType.MOVIE,
                    isVirtual = true
                )
            )
        }
    }
    val isCategoryLocked = remember(uiState.parentalControlLevel, uiState.unlockedCategoryIds, categoryByKey) {
        { category: Category ->
            (category.isAdult || category.isUserProtected) &&
                uiState.parentalControlLevel in 1..2 &&
                kotlin.math.abs(category.id) !in uiState.unlockedCategoryIds
        }
    }
    val isCategoryHidden = remember(uiState.parentalControlLevel, uiState.unlockedCategoryIds, categoryByKey) {
        { category: Category ->
            (category.isAdult || category.isUserProtected) &&
                uiState.parentalControlLevel >= 3 &&
                kotlin.math.abs(category.id) !in uiState.unlockedCategoryIds
        }
    }
    val isMovieLocked = remember(uiState.parentalControlLevel, uiState.unlockedCategoryIds) {
        { movie: Movie ->
            isVodTitleLocked(
                isAdult = movie.isAdult,
                isUserProtected = movie.isUserProtected,
                categoryId = movie.categoryId,
                providerId = movie.providerId,
                parentalControlLevel = uiState.parentalControlLevel,
                unlockedCategoryIds = uiState.unlockedCategoryIds
            )
        }
    }
    val openProtectedCategory: (Category) -> Unit = onProtectedCategoryClick
    val browseCategoryKeys = remember(uiState.categoryKeys, uiState.providerCategories, uiState.categories, uiState.favoriteCategoryKey) {
        buildList {
            val keys = linkedSetOf<VodCategoryKey>()
            uiState.categoryKeys.forEach(keys::add)
            uiState.providerCategories.forEach { keys.add(VodCategoryKey.provider(it.id)) }
            uiState.categories.forEach { keys.add(VodCategoryKey.custom(it)) }
            keys.add(uiState.favoriteCategoryKey)
            addAll(keys)
        }
    }
    val visibleCategoryKeys = remember(browseCategoryKeys, categoryByKey, uiState.parentalControlLevel, uiState.unlockedCategoryIds) {
        browseCategoryKeys.filter { key ->
            val category = categoryByKey[key]
            category == null || !isCategoryHidden(category)
        }
    }
    var categoryQuery by rememberSaveable { mutableStateOf("") }
    var showBrowseOptions by rememberSaveable(uiState.selectedCategory) { mutableStateOf(false) }
    var showSearchBar by rememberSaveable(uiState.selectedCategory) { mutableStateOf(searchQuery.isNotBlank()) }
    val baseMovies = uiState.selectedCategoryItems
    val filteredGridMovies = remember(baseMovies, uiState.isReorderMode, uiState.filteredMovies) {
        if (uiState.isReorderMode) uiState.filteredMovies else baseMovies
    }
    var draggingMovie by remember { mutableStateOf<Movie?>(null) }
    BackHandler(enabled = uiState.isReorderMode) {
        draggingMovie = null
        onDismissReorder()
    }
    val initialGridMovieId = filteredGridMovies.firstOrNull()?.id

    LaunchedEffect(uiState.vodViewMode, uiState.selectedCategory, uiState.isReorderMode) {
        if (uiState.vodViewMode == VodViewMode.CLASSIC && uiState.selectedCategory == null && !uiState.isReorderMode) {
            onSelectCategory(uiState.favoriteCategoryKey)
        }
    }

    if (showBrowseOptions) {
        VodBrowseOptionsDialog(
            title = stringResource(R.string.nav_movies),
            filterTitle = stringResource(R.string.library_filter_title),
            filterChips = rememberLibraryFilterChips(),
            selectedFilterKey = selectedFilterType.name,
            onFilterSelected = { key ->
                LibraryFilterType.entries.firstOrNull { it.name == key }?.let(onSelectedFilterTypeChange)
            },
            sortTitle = stringResource(R.string.library_sort_title),
            sortChips = rememberLibrarySortChips(),
            selectedSortKey = selectedSortBy.name,
            onSortSelected = { key ->
                LibrarySortBy.entries.firstOrNull { it.name == key }?.let(onSelectedSortByChange)
            },
            onDismiss = { showBrowseOptions = false }
        )
    }

    val selectedKey = when {
        uiState.selectedCategory == VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY -> "trakt_watchlist"
        uiState.selectedCategory == VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY -> "trakt_trending"
        uiState.selectedCategory == VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY -> "trakt_popular"
        uiState.selectedCategory == uiState.favoriteCategoryKey -> "favorites"
        uiState.selectedCategory == uiState.fullLibraryCategoryKey && selectedFilterType == LibraryFilterType.IN_PROGRESS -> "continue"
        uiState.selectedCategory == uiState.fullLibraryCategoryKey && selectedFilterType == LibraryFilterType.RECENTLY_UPDATED -> "recent"
        uiState.selectedCategory == null || uiState.selectedCategory == uiState.fullLibraryCategoryKey -> "all"
        else -> "category:${uiState.selectedCategory?.value}"
    }
    val continueCount = remember(uiState.continueWatching) {
        uiState.continueWatching.map { it.contentId }.distinct().size
    }
    val recentCount = uiState.libraryLensRows[MovieLibraryLens.FRESH]?.size ?: 0
        val pinnedCategoryKeys = remember(visibleCategoryKeys, uiState.pinnedCategoryIds, categoryByKey) {
            visibleCategoryKeys.filter { name ->
                val category = categoryByKey[name]
                category != null && category.id in uiState.pinnedCategoryIds
            }
        }
        val unpinnedCategoryKeys = remember(visibleCategoryKeys, uiState.pinnedCategoryIds, categoryByKey) {
            visibleCategoryKeys.filter { name ->
                val category = categoryByKey[name]
                category == null || category.id !in uiState.pinnedCategoryIds
            }
        }
        val favoritesCategoryLabel = favoritesCategoryName
        val railOptions = remember(
            favoritesCategoryLabel,
            visibleCategoryKeys,
            pinnedCategoryKeys,
            unpinnedCategoryKeys,
            categoryNamer,
            uiState.categoryCounts,
            uiState.favoriteCategoryKey,
            uiState.selectedCategory,
            selectedFilterType,
            categoryQuery,
            continueCount,
            recentCount,
            uiState.libraryCount,
            uiState.unlockedCategoryIds,
            uiState.parentalControlLevel,
            uiState.traktWatchlistConnected,
            uiState.traktWatchlistCount,
            uiState.traktListCategories,
            uiState.traktTrendingCount,
            uiState.traktPopularCount,
            uiState.showTraktTrendingMovies,
            uiState.showTraktPopularMovies,
            traktTrendingLabel,
            traktPopularLabel,
            traktWatchlistLabel
        ) {
            val normalizedCategoryQuery = SearchTextNormalizer.normalize(categoryQuery.trim())
            buildList {
                add(
                    VodClassicCategoryOption(
                        key = "all",
                        label = allLabel,
                        count = uiState.libraryCount,
                        isSelected = selectedKey == "all",
                        onClick = onSelectFullLibraryBrowse
                    )
                )
                add(
                    VodClassicCategoryOption(
                        key = "favorites",
                        label = favoritesCategoryLabel,
                        count = uiState.categoryCounts[uiState.favoriteCategoryKey] ?: 0,
                        isSelected = selectedKey == "favorites",
                        onClick = { onSelectCategory(uiState.favoriteCategoryKey) }
                    )
                )
                if (uiState.traktWatchlistConnected) {
                    add(
                        VodClassicCategoryOption(
                            key = "trakt_watchlist",
                            label = traktWatchlistLabel,
                            count = uiState.traktWatchlistCount,
                            isSelected = selectedKey == "trakt_watchlist",
                            onClick = { onSelectCategory(VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY) }
                        )
                    )
                }
                uiState.traktListCategories.forEach { listCategory ->
                    add(
                        VodClassicCategoryOption(
                            key = "category:${listCategory.key.value}",
                            label = listCategory.name,
                            count = listCategory.count,
                            isSelected = selectedKey == "category:${listCategory.key.value}",
                            onClick = { onSelectCategory(listCategory.key) }
                        )
                    )
                }
                if (uiState.showTraktTrendingMovies) {
                    add(
                        VodClassicCategoryOption(
                            key = "trakt_trending",
                            label = traktTrendingLabel,
                            count = uiState.traktTrendingCount,
                            isSelected = selectedKey == "trakt_trending",
                            onClick = { onSelectCategory(VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY) }
                        )
                    )
                }
                if (uiState.showTraktPopularMovies) {
                    add(
                        VodClassicCategoryOption(
                            key = "trakt_popular",
                            label = traktPopularLabel,
                            count = uiState.traktPopularCount,
                            isSelected = selectedKey == "trakt_popular",
                            onClick = { onSelectCategory(VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY) }
                        )
                    )
                }
                add(
                    VodClassicCategoryOption(
                        key = "continue",
                        label = continueLabel,
                        count = continueCount,
                        isSelected = selectedKey == "continue",
                        onClick = onOpenContinueWatching
                    )
                )
                add(
                    VodClassicCategoryOption(
                        key = "recent",
                        label = recentLabel,
                        count = recentCount,
                        isSelected = selectedKey == "recent",
                        onClick = onOpenFresh
                    )
                )
                (pinnedCategoryKeys + unpinnedCategoryKeys)
                    .filterNot { it == uiState.favoriteCategoryKey }
                    .forEach { key ->
                        val matchedCategory = categoryByKey[key]
                        val lockedCategory = matchedCategory?.takeIf(isCategoryLocked)
                        add(
                            VodClassicCategoryOption(
                                key = "category:${key.value}",
                                label = categoryNamer(key),
                                count = uiState.categoryCounts[key] ?: 0,
                                isSelected = selectedKey == "category:${key.value}",
                                onClick = {
                                    if (lockedCategory != null) openProtectedCategory(lockedCategory) else onSelectCategory(key)
                                },
                                onLongClick = matchedCategory?.takeIf { lockedCategory == null }?.let { { onShowCategoryOptions(key) } },
                                isLocked = lockedCategory != null
                            )
                        )
                    }
            }.filter { option ->
                normalizedCategoryQuery.isBlank() ||
                    SearchTextNormalizer.normalize(option.label).contains(normalizedCategoryQuery)
            }
        }

    VodClassicSplitLayout(
        railTitle = stringResource(R.string.nav_movies),
        railSearchValue = categoryQuery,
        onRailSearchValueChange = { categoryQuery = it },
        railSearchPlaceholder = stringResource(R.string.vod_classic_category_search),
        categories = railOptions
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            val hasActiveFilterSortClassic = selectedFilterType != LibraryFilterType.ALL || selectedSortBy != LibrarySortBy.LIBRARY
            VodClassicContentHeader(
                modifier = Modifier.focusDownTo(initialFocusRequester.takeIf { showSearchBar }),
                title = when {
                    selectedKey == "all" -> allLabel
                    selectedKey == "continue" -> continueLabel
                    selectedKey == "recent" -> recentLabel
                    selectedKey == "trakt_watchlist" -> traktWatchlistLabel
                    selectedKey == "trakt_trending" -> traktTrendingLabel
                    selectedKey == "trakt_popular" -> traktPopularLabel
                    else -> uiState.selectedCategory?.let { vodCategoryDisplayName(it, uiState.categoryLabel(it)) } ?: allLabel
                },
                subtitle = pluralStringResource(
                    R.plurals.vod_chip_items_count,
                    filteredGridMovies.size,
                    filteredGridMovies.size
                ),
                actions = buildList {
                    add(
                        VodActionChip(
                            key = "search_toggle",
                            label = stringResource(
                                if (showSearchBar) R.string.library_action_hide_search else R.string.search_title
                            ),
                            onClick = {
                                // A hidden field must not leave its query filtering the grid.
                                if (showSearchBar) onSearchQueryChange("")
                                showSearchBar = !showSearchBar
                            }
                        )
                    )
                    add(
                        VodActionChip(
                            key = "browse_options",
                            label = stringResource(R.string.library_action_filters_sort),
                            detail = rememberLibraryFilterSortDetail(selectedFilterType, selectedSortBy),
                            onClick = { showBrowseOptions = true }
                        )
                    )
                },
                selectedActionKey = if (hasActiveFilterSortClassic) "browse_options" else null,
                firstActionFocusRequester = if (
                    !showSearchBar && (uiState.isLoadingSelectedCategory || initialGridMovieId == null)
                ) initialFocusRequester else null
            )

            if (showSearchBar) {
                SearchInput(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = stringResource(R.string.movies_search_placeholder),
                    onSearch = {},
                    focusRequester = initialFocusRequester,
                    modifier = Modifier.fillMaxWidth()
                )
                SearchIndexNotice(progress = searchIndexProgress)
            }

            val classicGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            OnTabReselected { classicGridState.animateScrollToItem(0) }
            InfiniteScrollEffect(
                gridState = classicGridState,
                enabled = uiState.vodInfiniteScroll && !uiState.isReorderMode,
                canLoadMore = uiState.canLoadMoreSelectedCategory,
                isLoading = uiState.isLoadingSelectedCategory || uiState.isLoadingMoreSelectedCategory,
                prefetchDistance = uiState.selectedCategoryRawPageSize.coerceAtLeast(6),
                onLoadMore = onLoadMore
            )
            FocusSafeLazyVerticalGrid(
                state = classicGridState,
                columns = GridCells.Adaptive(minSize = 100.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                // The grid adds no ring room of its own, so the padding leaves it.
                contentPadding = PaddingValues(start = FocusOverflowPadding, top = FocusOverflowPadding, end = FocusOverflowPadding, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (uiState.isLoadingSelectedCategory) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(320.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = BrowseColors.Brand)
                        }
                    }
                } else if (filteredGridMovies.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        AppMessageState(
                            title = stringResource(R.string.movies_no_found),
                            subtitle = stringResource(
                                when (uiState.selectedCategory) {
                                    VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY -> R.string.trakt_watchlist_movies_no_matches
                                    VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY,
                                    VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY -> if (
                                        (uiState.selectedCategory == VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY && uiState.traktTrendingFailed) ||
                                        (uiState.selectedCategory == VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY && uiState.traktPopularFailed)
                                    ) R.string.trakt_discovery_load_failed else R.string.trakt_discovery_movies_no_matches
                                    else -> R.string.vod_classic_empty_category
                                }
                            )
                        )
                    }
                } else {
                    gridItems(filteredGridMovies, key = { it.id }) { movie ->
                        val isLocked = isMovieLocked(movie)
                        val isDraggingThis = draggingMovie == movie
                        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                        MovieCard(
                            movie = movie,
                            isLocked = isLocked,
                            isReorderMode = uiState.isReorderMode,
                            isDragging = isDraggingThis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(2f / 3f)
                            .then(
                                if (isDraggingThis) {
                                    Modifier.onKeyEvent { event ->
                                        if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) {
                                            false
                                        } else {
                                            when (vodReorderMoveDirection(event.nativeKeyEvent.keyCode, isRtl)) {
                                                VodReorderMoveDirection.EARLIER -> {
                                                    onMoveReorderItemUp(movie)
                                                    true
                                                }
                                                VodReorderMoveDirection.LATER -> {
                                                    onMoveReorderItemDown(movie)
                                                    true
                                                }
                                                null -> false
                                            }
                                        }
                                    }
                                } else Modifier
                            )
                            .then(if (!showSearchBar && movie.id == initialGridMovieId) Modifier.focusRequester(initialFocusRequester) else Modifier)
                            .focusMemoryItem("grid:${movie.id}"),
                            onClick = {
                                if (uiState.isReorderMode) {
                                    draggingMovie = if (isDraggingThis) null else movie
                                } else if (isLocked) {
                                    onProtectedMovieClick(movie)
                                } else {
                                    onMovieClick(movie)
                                }
                            },
                            onLongClick = {
                                if (!uiState.isReorderMode) {
                                    val history = if (selectedFilterType == LibraryFilterType.IN_PROGRESS) {
                                        uiState.continueWatching.firstOrNull { item ->
                                            item.providerId == movie.providerId &&
                                                item.contentType == ContentType.MOVIE &&
                                                (item.contentId == movie.id ||
                                                    item.contentId == movie.selectedVariantId ||
                                                    movie.variants.any { variant -> variant.rawMovieId == item.contentId })
                                        }
                                    } else null
                                    if (history != null) onRequestContinueWatchingRemoval(history)
                                    else onShowDialog(movie)
                                }
                            }
                        )
                    }
                }
                if (uiState.canLoadMoreSelectedCategory && !uiState.isLoadingSelectedCategory && !uiState.isLoadingMoreSelectedCategory &&
                    !uiState.vodInfiniteScroll && !uiState.isReorderMode
                ) {
                    item(key = "load_next_movie_batch_classic", span = { GridItemSpan(maxLineSpan) }) {
                        LoadMoreCard(
                            label = stringResource(
                                R.string.library_load_more,
                                uiState.selectedCategoryLoadedCount,
                                uiState.selectedCategoryTotalCount
                            ),
                            onClick = onLoadMore,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun movieLibraryLensLabel(lens: MovieLibraryLens): String =
    when (lens) {
        MovieLibraryLens.FAVORITES -> stringResource(R.string.library_lens_favorites)
        MovieLibraryLens.CONTINUE -> stringResource(R.string.library_lens_continue)
        MovieLibraryLens.TOP_RATED -> stringResource(R.string.library_lens_top_rated)
        MovieLibraryLens.FRESH -> stringResource(R.string.library_lens_fresh_movies)
    }
