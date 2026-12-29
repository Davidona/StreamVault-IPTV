package com.streamvault.feature.catalog.presentation.vod

import com.streamvault.feature.catalog.presentation.components.localizedName
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.components.MovieCard
import com.streamvault.core.ui.components.SearchInput
import com.streamvault.core.ui.components.shell.AppMessageState
import com.streamvault.core.ui.components.shell.LoadMoreCard
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.rememberBrowseFadeBackdrop
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.FocusSafeLazyVerticalGrid
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.shellHorizontalInset
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.VodCatalogItem
import com.streamvault.domain.model.VodViewMode
import com.streamvault.feature.catalog.api.CatalogNavigationChrome
import com.streamvault.feature.catalog.api.CatalogScaffoldContent
import com.streamvault.feature.catalog.presentation.components.InfiniteScrollEffect
import com.streamvault.feature.catalog.presentation.components.SelectionChip
import com.streamvault.feature.catalog.presentation.components.SeriesCard
import com.streamvault.feature.catalog.presentation.components.VodActionChip
import com.streamvault.feature.catalog.presentation.components.VodActionChipRow
import com.streamvault.feature.catalog.presentation.components.VodBrowseOptionsDialog
import com.streamvault.feature.catalog.presentation.components.VodCategoryOption
import com.streamvault.feature.catalog.presentation.components.VodCategoryPickerDialog
import com.streamvault.feature.catalog.presentation.components.VodSectionHeader
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingMenuActions
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingRow
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.feature.catalog.presentation.components.rememberLibraryFilterChips
import com.streamvault.feature.catalog.presentation.components.rememberLibraryFilterSortDetail
import com.streamvault.feature.catalog.presentation.components.rememberLibrarySortChips

@Composable
fun VodScreen(
    onMovieClick: (Movie) -> Unit,
    onSeriesClick: (Series) -> Unit,
    onContinueWatchingPlay: (PlaybackHistory) -> Unit = {},
    scaffold: CatalogScaffoldContent,
    viewModel: VodViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val continueWatching by viewModel.continueWatching.collectAsStateWithLifecycle()
    val actionDialog by viewModel.actionDialog.collectAsStateWithLifecycle()
    val userMessage by viewModel.userMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(userMessage) {
        userMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.userMessageShown()
        }
    }
    BackHandler(enabled = state.selectedCategory != null || state.portalSearchActive) {
        viewModel.selectCategory(null)
    }
    // Everything this screen opens or plays goes through here.
    val runWithPin = rememberVodPinGate(
        incorrectPinMessage = stringResource(R.string.movies_incorrect_pin),
        verifyPin = viewModel::verifyPin,
        explainRejectedPin = viewModel::explainRejectedPin
    )
    val openMovie: (Movie) -> Unit = { movie ->
        runWithPin({ viewModel.requiresPin(movie) }) { onMovieClick(movie) }
    }
    val openSeries: (Series) -> Unit = { series ->
        runWithPin({ viewModel.requiresPin(series) }) { onSeriesClick(series) }
    }
    val resumeHistory: (PlaybackHistory) -> Unit = { history ->
        runWithPin({ viewModel.requiresPin(history) }) { onContinueWatchingPlay(history) }
    }
    val openCategory: (com.streamvault.domain.model.Category) -> Unit = { category ->
        runWithPin({ viewModel.requiresPin(category) }) { viewModel.openCategory(category) }
    }

    scaffold(
        com.streamvault.core.navigation.AppDestination.Vod,
        stringResource(R.string.nav_vod),
        null,
        CatalogNavigationChrome.TopBar,
        true,
        true,
        false
    ) {
        Box(Modifier.fillMaxSize()) {
            when {
                state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.movies_loading))
                }
                !state.isUnifiedProvider -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AppMessageState(
                        title = stringResource(R.string.vod_unavailable_title),
                        subtitle = stringResource(R.string.vod_unavailable_subtitle)
                    )
                }
                state.portalSearchActive -> SelectedVodCategory(
                    title = state.selectedCategory?.name ?: stringResource(R.string.search_title),
                    items = state.portalSearchItems,
                    onMovieClick = openMovie,
                    onSeriesClick = openSeries,
                    onItemLongClick = viewModel::showItemActions,
                    canLoadMore = state.canLoadMorePortalSearch,
                    isInitialLoading = state.isLoadingPortalSearch,
                    isAppending = state.isAppendingPortalSearch,
                    infiniteScroll = state.vodInfiniteScroll,
                    useTypeBadgeIcon = state.vodTypeBadgeAsIcon,
                    loadedCount = state.portalSearchItems.size,
                    totalCount = state.portalSearchTotalCount,
                    rawPageSize = state.portalSearchPageSize,
                    searchQuery = state.searchQuery,
                    selectedFilterType = state.selectedLibraryFilterType,
                    selectedSortBy = state.selectedLibrarySortBy,
                    onSearchQueryChange = viewModel::setSearchQuery,
                    onFilterTypeChange = viewModel::setSelectedLibraryFilterType,
                    onSortByChange = viewModel::setSelectedLibrarySortBy,
                    onBack = { viewModel.selectCategory(null) },
                    onLoadMore = viewModel::loadMoreSelectedCategory,
                    showBrowseOptionsEnabled = false,
                    error = state.portalSearchError
                )
                state.selectedCategory != null -> SelectedVodCategory(
                    title = state.selectedCategory!!.name,
                    items = state.selectedItems,
                    onMovieClick = openMovie,
                    onSeriesClick = openSeries,
                    onItemLongClick = viewModel::showItemActions,
                    canLoadMore = state.canLoadMoreSelectedCategory,
                    isInitialLoading = state.isLoadingSelectedCategory,
                    isIncomplete = state.isSelectedCategoryIncomplete,
                    isAppending = state.isLoadingMoreSelectedCategory,
                    infiniteScroll = state.vodInfiniteScroll,
                    useTypeBadgeIcon = state.vodTypeBadgeAsIcon,
                    loadedCount = state.selectedLoadedCount,
                    totalCount = state.selectedTotalCount,
                    rawPageSize = state.selectedRawPageSize,
                    searchQuery = state.searchQuery,
                    selectedFilterType = state.selectedLibraryFilterType,
                    selectedSortBy = state.selectedLibrarySortBy,
                    onSearchQueryChange = viewModel::setSearchQuery,
                    onFilterTypeChange = viewModel::setSelectedLibraryFilterType,
                    onSortByChange = viewModel::setSelectedLibrarySortBy,
                    onBack = { viewModel.selectCategory(null) },
                    onLoadMore = viewModel::loadMoreSelectedCategory,
                    error = null
                )
                state.rows.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AppMessageState(
                        title = stringResource(R.string.movies_no_found),
                        subtitle = stringResource(R.string.movies_no_found_subtitle)
                    )
                }
                state.viewMode == VodViewMode.CLASSIC -> VodClassicCategories(
                    state.rows,
                    openCategory,
                    viewModel::loadMoreCategories,
                    state.canLoadMoreCategories,
                    state.provider?.type == ProviderType.STALKER_PORTAL && state.vodPortalSearch,
                    state.searchQuery,
                    viewModel::setSearchQuery,
                    continueWatching,
                    resumeHistory,
                    viewModel::removeFromContinueWatching
                )
                else -> VodModernShelves(
                    state.rows,
                    openCategory,
                    openMovie,
                    openSeries,
                    viewModel::showItemActions,
                    viewModel::loadMoreCategories,
                    state.canLoadMoreCategories,
                    state.vodTypeBadgeAsIcon,
                    state.provider?.type == ProviderType.STALKER_PORTAL && state.vodPortalSearch,
                    state.searchQuery,
                    viewModel::setSearchQuery,
                    continueWatching,
                    resumeHistory,
                    viewModel::removeFromContinueWatching
                )
            }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter)
            ) { snackbarData ->
                Snackbar(
                    snackbarData = snackbarData,
                    containerColor = AppColors.SurfaceElevated,
                    contentColor = AppColors.TextPrimary
                )
            }
        }
        actionDialog?.let { dialog ->
            val watchedTitles = com.streamvault.feature.catalog.presentation.components.LocalWatchedTitles.current
            val movie = (dialog.item as? VodCatalogItem.MovieItem)?.movie
            com.streamvault.feature.catalog.presentation.components.dialogs.AddToGroupDialog(
                contentTitle = dialog.item.title,
                isWatched = movie != null && movie in watchedTitles.titles,
                onToggleWatched = movie?.let { target -> watchedTitles.onToggleMovie?.let { toggle -> { toggle(target) } } },
                groups = dialog.groups,
                isFavorite = dialog.isFavorite,
                memberOfGroups = dialog.memberOfGroups,
                onDismiss = viewModel::dismissActionDialog,
                onToggleFavorite = viewModel::toggleActionFavorite,
                onAddToGroup = viewModel::addActionItemToGroup,
                onRemoveFromGroup = viewModel::removeActionItemFromGroup,
                onCreateGroup = viewModel::createActionGroup
            )
        }
    }
}

@Composable
private fun VodModernShelves(
    rows: List<VodCategoryRow>,
    onCategoryClick: (com.streamvault.domain.model.Category) -> Unit,
    onMovieClick: (Movie) -> Unit,
    onSeriesClick: (Series) -> Unit,
    onItemLongClick: (VodCatalogItem) -> Unit,
    onLoadMore: () -> Unit,
    canLoadMore: Boolean,
    useTypeBadgeIcon: Boolean,
    portalSearchEnabled: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    continueWatching: List<PlaybackHistory>,
    onContinueWatchingClick: (PlaybackHistory) -> Unit,
    onRemoveFromContinueWatching: (PlaybackHistory) -> Unit
) {
    var showCategoryPicker by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    InfiniteScrollEffect(listState, true, canLoadMore, false, onLoadMore = onLoadMore)
    val fadeBackdropAt = rememberBrowseFadeBackdrop()
    FocusSafeLazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        fadeBackdropAt = fadeBackdropAt
    ) {
        if (portalSearchEnabled) {
            item(key = "vod_portal_search") {
                SearchInput(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = stringResource(R.string.movies_search_placeholder),
                    onSearch = {},
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
            }
        }
        item(key = "vod_actions") {
            VodActionChipRow(
                actions = listOf(
                    VodActionChip(
                        key = "categories",
                        label = stringResource(R.string.movies_categories_title),
                        detail = pluralStringResource(R.plurals.vod_chip_groups_count, rows.size, rows.size),
                        onClick = { showCategoryPicker = true }
                    )
                )
            )
        }
        if (continueWatching.isNotEmpty()) {
            item(key = "continue_watching") {
                ContinueWatchingRow(
                    items = continueWatching,
                    onItemClick = onContinueWatchingClick,
                    menu = ContinueWatchingMenuActions(
                        onResume = onContinueWatchingClick,
                        onRemove = onRemoveFromContinueWatching
                    )
                )
            }
        }
        items(rows, key = { it.category.id }) { row ->
            if (row.items.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.tv.material3.Surface(
                        onClick = { onCategoryClick(row.category) }
                    ) {
                        Text(
                            text = row.category.localizedName(),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                    FocusSafeLazyRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        edgeGutterStart = LocalAppSpacing.current.shellHorizontalInset,
                        edgeGutterEnd = LocalAppSpacing.current.shellHorizontalInset
                    ) {
                        items(row.items, key = VodCatalogItem::stableId) { item ->
                            VodItemCard(item, onMovieClick, onSeriesClick, useTypeBadgeIcon) {
                                onItemLongClick(item)
                            }
                        }
                    }
                }
            }
        }
    }
    if (showCategoryPicker) {
        VodCategoryPickerDialog(
            title = stringResource(R.string.vod_category_picker_title),
            subtitle = stringResource(R.string.vod_category_picker_subtitle),
            categories = rows.map { row ->
                VodCategoryOption(
                    name = row.category.oneLineLabel,
                    count = row.items.size,
                    onClick = { onCategoryClick(row.category) }
                )
            },
            onDismiss = { showCategoryPicker = false }
        )
    }
}

@Composable
private fun VodClassicCategories(
    rows: List<VodCategoryRow>,
    onCategoryClick: (com.streamvault.domain.model.Category) -> Unit,
    onLoadMore: () -> Unit,
    canLoadMore: Boolean,
    portalSearchEnabled: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    continueWatching: List<PlaybackHistory>,
    onContinueWatchingClick: (PlaybackHistory) -> Unit,
    onRemoveFromContinueWatching: (PlaybackHistory) -> Unit
) {
    var showCategoryPicker by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    InfiniteScrollEffect(listState, true, canLoadMore, false, onLoadMore = onLoadMore)
    val fadeBackdropAt = rememberBrowseFadeBackdrop()
    FocusSafeLazyColumn(state = listState, modifier = Modifier.fillMaxSize(), fadeBackdropAt = fadeBackdropAt) {
        if (portalSearchEnabled) {
            item(key = "vod_portal_search") {
                SearchInput(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = stringResource(R.string.movies_search_placeholder),
                    onSearch = {},
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }
        }
        item(key = "vod_classic_actions") {
            VodActionChipRow(
                actions = listOf(
                    VodActionChip(
                        key = "categories",
                        label = stringResource(R.string.movies_categories_title),
                        detail = pluralStringResource(R.plurals.vod_chip_groups_count, rows.size, rows.size),
                        onClick = { showCategoryPicker = true }
                    )
                )
            )
        }
        if (continueWatching.isNotEmpty()) {
            item(key = "continue_watching") {
                ContinueWatchingRow(
                    items = continueWatching,
                    onItemClick = onContinueWatchingClick,
                    menu = ContinueWatchingMenuActions(
                        onResume = onContinueWatchingClick,
                        onRemove = onRemoveFromContinueWatching
                    )
                )
            }
        }
        items(rows, key = { it.category.id }) { row ->
            androidx.tv.material3.Surface(
                onClick = { onCategoryClick(row.category) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
            ) {
                Text(
                    text = row.category.localizedName(),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(18.dp)
                )
            }
        }
    }
    if (showCategoryPicker) {
        VodCategoryPickerDialog(
            title = stringResource(R.string.vod_category_picker_title),
            subtitle = stringResource(R.string.vod_category_picker_subtitle),
            categories = rows.map { row ->
                VodCategoryOption(row.category.oneLineLabel, row.items.size, { onCategoryClick(row.category) })
            },
            onDismiss = { showCategoryPicker = false }
        )
    }
}

@Composable
private fun SelectedVodCategory(
    title: String,
    items: List<VodCatalogItem>,
    onMovieClick: (Movie) -> Unit,
    onSeriesClick: (Series) -> Unit,
    onItemLongClick: (VodCatalogItem) -> Unit,
    canLoadMore: Boolean,
    isInitialLoading: Boolean,
    isAppending: Boolean,
    isIncomplete: Boolean = false,
    infiniteScroll: Boolean,
    useTypeBadgeIcon: Boolean,
    loadedCount: Int,
    totalCount: Int,
    rawPageSize: Int,
    searchQuery: String,
    selectedFilterType: LibraryFilterType,
    selectedSortBy: LibrarySortBy,
    onSearchQueryChange: (String) -> Unit,
    onFilterTypeChange: (LibraryFilterType) -> Unit,
    onSortByChange: (LibrarySortBy) -> Unit,
    onBack: () -> Unit,
    onLoadMore: () -> Unit,
    showBrowseOptionsEnabled: Boolean = true,
    error: String? = null
) {
    var showSearchBar by rememberSaveable(title) { mutableStateOf(searchQuery.isNotBlank()) }
    var showBrowseOptions by rememberSaveable(title) { mutableStateOf(false) }
    if (showBrowseOptions) {
        VodBrowseOptionsDialog(
            title = title,
            filterTitle = stringResource(R.string.library_filter_title),
            filterChips = rememberLibraryFilterChips(),
            selectedFilterKey = selectedFilterType.name,
            onFilterSelected = { key ->
                LibraryFilterType.entries.firstOrNull { it.name == key }?.let(onFilterTypeChange)
            },
            sortTitle = stringResource(R.string.library_sort_title),
            sortChips = rememberLibrarySortChips(),
            selectedSortKey = selectedSortBy.name,
            onSortSelected = { key ->
                LibrarySortBy.entries.firstOrNull { it.name == key }?.let(onSortByChange)
            },
            onDismiss = { showBrowseOptions = false }
        )
    }
    val gridState = rememberLazyGridState()
    InfiniteScrollEffect(
        gridState = gridState,
        enabled = infiniteScroll,
        canLoadMore = canLoadMore,
        isLoading = isInitialLoading || isAppending,
        prefetchDistance = rawPageSize.coerceAtLeast(6),
        onLoadMore = onLoadMore
    )
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        VodSectionHeader(title = title)
        VodActionChipRow(
            actions = listOf(
                VodActionChip("back", stringResource(R.string.nav_vod), onClick = onBack),
                VodActionChip(
                    "search",
                    stringResource(if (showSearchBar) R.string.library_action_hide_search else R.string.search_title),
                    onClick = { showSearchBar = !showSearchBar }
                ),
                VodActionChip(
                    "browse_options",
                    stringResource(R.string.library_action_filters_sort),
                    detail = rememberLibraryFilterSortDetail(selectedFilterType, selectedSortBy),
                    onClick = { showBrowseOptions = true }
                ).takeIf { showBrowseOptionsEnabled }
            ).filterNotNull(),
            selectedKey = "browse_options".takeIf {
                showBrowseOptionsEnabled &&
                    (selectedFilterType != LibraryFilterType.ALL || selectedSortBy != LibrarySortBy.LIBRARY)
            }
        )
        if (showSearchBar) {
            SearchInput(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = stringResource(R.string.movies_search_placeholder),
                onSearch = {},
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
        FocusSafeLazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(136.dp),
            modifier = Modifier.fillMaxSize(),
            // The grid adds no ring room of its own, so the padding leaves it.
            contentPadding = PaddingValues(FocusOverflowPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isInitialLoading) {
                item(key = "vod_category_loading", span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else {
                if (isIncomplete) {
                    item(key = "vod_category_incomplete", span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = stringResource(R.string.vod_category_still_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppColors.TextSecondary
                        )
                    }
                }
                if (error != null) {
                    item(key = "vod_search_error", span = { GridItemSpan(maxLineSpan) }) {
                        AppMessageState(
                            title = stringResource(R.string.search_title),
                            subtitle = stringResource(R.string.search_error_subtitle)
                        )
                    }
                }
                items(items, key = VodCatalogItem::stableId) { item ->
                    VodItemCard(item, onMovieClick, onSeriesClick, useTypeBadgeIcon) {
                        onItemLongClick(item)
                    }
                }
            }
            if (canLoadMore && !infiniteScroll && !isInitialLoading && !isAppending) {
                item(key = "load_next_vod_page", span = { GridItemSpan(maxLineSpan) }) {
                    LoadMoreCard(
                        label = stringResource(R.string.library_load_more, loadedCount, totalCount),
                        onClick = onLoadMore,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun VodItemCard(
    item: VodCatalogItem,
    onMovieClick: (Movie) -> Unit,
    onSeriesClick: (Series) -> Unit,
    useTypeBadgeIcon: Boolean,
    onLongClick: () -> Unit
) {
    when (item) {
        is VodCatalogItem.MovieItem -> MovieCard(
            movie = item.movie,
            onClick = { onMovieClick(item.movie) },
            onLongClick = onLongClick,
            isLocked = item.movie.isUserProtected,
            showTypeBadge = true,
            useTypeBadgeIcon = useTypeBadgeIcon
        )
        is VodCatalogItem.SeriesItem -> SeriesCard(
            series = item.series,
            onClick = { onSeriesClick(item.series) },
            onLongClick = onLongClick,
            isLocked = item.series.isUserProtected,
            showTypeBadge = true,
            useTypeBadgeIcon = useTypeBadgeIcon
        )
    }
}

