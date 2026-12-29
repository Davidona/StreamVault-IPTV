package com.streamvault.feature.catalog.presentation.movies

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingMenuActions
import com.streamvault.feature.catalog.presentation.components.OnTvNowShelf
import com.streamvault.feature.catalog.presentation.components.MovieCard
import com.streamvault.feature.catalog.presentation.components.featuredHeroTitle
import com.streamvault.feature.catalog.presentation.components.featuredModeLabelRes
import com.streamvault.feature.catalog.presentation.components.isVodTitleLocked
import com.streamvault.feature.catalog.presentation.components.phone.PhoneVodHero
import com.streamvault.feature.catalog.presentation.components.phone.VodPhoneActions
import com.streamvault.feature.catalog.presentation.components.phone.VodPhoneKind
import com.streamvault.feature.catalog.presentation.components.phone.VodPhoneLabels
import com.streamvault.feature.catalog.presentation.components.phone.VodPhoneRoot
import com.streamvault.feature.catalog.presentation.components.phone.VodPhoneState
import com.streamvault.feature.catalog.presentation.components.rememberHeroDetails
import com.streamvault.feature.catalog.presentation.components.toVodHeroModel
import com.streamvault.feature.catalog.presentation.components.withCategoryName
import com.streamvault.feature.catalog.presentation.vod.VodBrowseDefaults
import com.streamvault.feature.catalog.presentation.vod.VodFeaturedSelection

/**
 * Movies on a phone (upright, tablet or on its side). It reads the same state and calls the same view-model functions
 * as the television layout in `MoviesScreen`; the layout itself is the shared `VodPhoneRoot`.
 */
@Composable
internal fun MoviesScreenPhone(
    uiState: MoviesUiState,
    viewModel: MoviesViewModel,
    isIncognito: Boolean,
    onMovieClick: (Movie) -> Unit,
    onPlayMovie: (Movie) -> Unit,
    onPlayLiveChannel: (Channel) -> Unit,
    onContinueWatchingPlay: (PlaybackHistory) -> Unit,
    onContinueWatchingOpenDetails: (PlaybackHistory) -> Unit,
    onRequestContinueWatchingRemoval: (PlaybackHistory) -> Unit,
    onProtectedMovieClick: (Movie) -> Unit,
    onProtectedCategoryClick: (Category) -> Unit,
) {
    val isMovieLocked = remember(uiState.parentalControlLevel, uiState.unlockedCategoryIds) {
        { movie: Movie ->
            isVodTitleLocked(
                isAdult = movie.isAdult,
                isUserProtected = movie.isUserProtected,
                categoryId = movie.categoryId,
                parentalControlLevel = uiState.parentalControlLevel,
                unlockedCategoryIds = uiState.unlockedCategoryIds,
            )
        }
    }
    val continueCount = remember(uiState.continueWatching) {
        uiState.continueWatching.map { it.contentId }.distinct().size
    }
    val state = VodPhoneState(
        contentType = ContentType.MOVIE,
        itemsByCategory = uiState.moviesByCategory,
        categoryKeys = uiState.categoryKeys,
        categoryCounts = uiState.categoryCounts,
        categoryLabels = uiState.categoryLabels,
        categoryLabel = uiState::categoryLabel,
        libraryCount = uiState.libraryCount,
        traktWatchlistConnected = uiState.traktWatchlistConnected,
        traktWatchlistCount = uiState.traktWatchlistCount,
        traktTrendingCount = uiState.traktTrendingCount,
        traktPopularCount = uiState.traktPopularCount,
        showTraktTrending = uiState.showTraktTrendingMovies,
        showTraktPopular = uiState.showTraktPopularMovies,
        traktWatchlistKey = VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY,
        traktTrendingKey = VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY,
        traktPopularKey = VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY,
        favoriteCategoryKey = uiState.favoriteCategoryKey,
        fullLibraryCategoryKey = uiState.fullLibraryCategoryKey,
        freshItems = uiState.libraryLensRows[MovieLibraryLens.FRESH].orEmpty(),
        topRatedItems = uiState.libraryLensRows[MovieLibraryLens.TOP_RATED].orEmpty(),
        selectedCategory = uiState.selectedCategory,
        selectedCategoryItems = uiState.selectedCategoryItems,
        selectedCategoryLoadedCount = uiState.selectedCategoryLoadedCount,
        selectedCategoryTotalCount = uiState.selectedCategoryTotalCount,
        canLoadMoreSelectedCategory = uiState.canLoadMoreSelectedCategory,
        isLoadingSelectedCategory = uiState.isLoadingSelectedCategory,
        isLoadingMoreSelectedCategory = uiState.isLoadingMoreSelectedCategory,
        selectedCategoryRawPageSize = uiState.selectedCategoryRawPageSize,
        searchQuery = uiState.searchQuery,
        filterType = uiState.selectedLibraryFilterType,
        sortBy = uiState.selectedLibrarySortBy,
        vodViewMode = uiState.vodViewMode,
        vodInfiniteScroll = uiState.vodInfiniteScroll,
        continueWatching = uiState.continueWatching,
        continueCount = continueCount,
        hasProviders = uiState.hasProviders,
        hasActiveProvider = uiState.hasActiveProvider,
        isLoading = uiState.isLoading,
        isLoadingPreviewRows = uiState.isLoadingPreviewRows,
        hasMorePreviewRows = uiState.hasMorePreviewRows,
        errorMessage = uiState.errorMessage,
        parentalControlLevel = uiState.parentalControlLevel,
        unlockedCategoryIds = uiState.unlockedCategoryIds,
        categories = uiState.categories,
        providerCategories = uiState.providerCategories,
        pinnedCategoryIds = uiState.pinnedCategoryIds,
        isReorderMode = uiState.isReorderMode,
        reorderCategoryName = uiState.reorderCategory?.oneLineLabel,
        reorderItems = uiState.filteredMovies,
    )
    val actions = VodPhoneActions<Movie>(
        onItemClick = onMovieClick,
        onProtectedItemClick = onProtectedMovieClick,
        onProtectedCategoryClick = onProtectedCategoryClick,
        onShowItemMenu = viewModel::onShowDialog,
        onContinueWatchingClick = onContinueWatchingPlay,
        continueWatchingMenu = ContinueWatchingMenuActions(
            onResume = onContinueWatchingPlay,
            onRemove = viewModel::onRemoveContinueWatching,
            onOpenDetails = onContinueWatchingOpenDetails,
            onMarkWatched = (viewModel::onMarkContinueWatchingWatched).takeUnless { isIncognito },
        ),
        onRequestContinueWatchingRemoval = onRequestContinueWatchingRemoval,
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
        onSelectedFilterTypeChange = viewModel::setSelectedLibraryFilterType,
        onSelectedSortByChange = viewModel::setSelectedLibrarySortBy,
        onSearchQueryChange = viewModel::setSearchQuery,
        onDismissReorder = viewModel::exitCategoryReorderMode,
        onSaveReorder = viewModel::saveReorder,
        onMoveReorderItemUp = viewModel::moveItemUp,
        onMoveReorderItemDown = viewModel::moveItemDown,
        onToggleCategoryPinned = viewModel::toggleCategoryPinned,
        onHideCategory = viewModel::hideCategory,
    )
    val kind = VodPhoneKind<Movie>(
        labels = VodPhoneLabels(
            title = stringResource(R.string.nav_movies),
            loading = stringResource(R.string.movies_loading),
            browseAll = stringResource(R.string.library_full_browse_title_movies),
            categories = stringResource(R.string.movies_categories_title),
            fresh = stringResource(R.string.library_lens_fresh_movies),
            fullLibraryTitle = stringResource(R.string.library_full_browse_category_movies),
            searchPlaceholder = stringResource(R.string.movies_search_placeholder),
            noFound = stringResource(R.string.movies_no_found),
            noFoundSubtitle = stringResource(R.string.movies_no_found_subtitle),
            traktWatchlist = stringResource(R.string.dashboard_trakt_watchlist_movies),
            traktTrending = stringResource(R.string.trakt_discovery_trending_movies),
            traktPopular = stringResource(R.string.trakt_discovery_popular_movies),
        ),
        recentAsUpdated = false,
        itemKey = { it.id },
        itemName = { it.name },
        posterUrl = { it.posterUrl },
        isLocked = isMovieLocked,
        findContinueHistory = { movie, history ->
            history.firstOrNull { item ->
                item.providerId == movie.providerId &&
                    item.contentType == ContentType.MOVIE &&
                    (item.contentId == movie.id ||
                        item.contentId == movie.selectedVariantId ||
                        movie.variants.any { variant -> variant.rawMovieId == item.contentId })
            }
        },
        emptySubtitle = { selected, classic ->
            stringResource(
                when (selected) {
                    VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY -> R.string.trakt_watchlist_movies_no_matches
                    VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY,
                    VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY -> if (
                        (selected == VodBrowseDefaults.TRAKT_TRENDING_MOVIES_CATEGORY && uiState.traktTrendingFailed) ||
                        (selected == VodBrowseDefaults.TRAKT_POPULAR_MOVIES_CATEGORY && uiState.traktPopularFailed)
                    ) R.string.trakt_discovery_load_failed else R.string.trakt_discovery_movies_no_matches
                    else -> if (classic) R.string.vod_classic_empty_category else R.string.movies_no_found_subtitle
                }
            )
        },
        card = { movie, locked, width, height, onClick, onLongClick ->
            MovieCard(
                movie = movie,
                onClick = onClick,
                onLongClick = onLongClick,
                isLocked = locked,
                width = width,
                height = height,
            )
        },
    )

    // The hero is the title the configured featured mode chose, nothing else; a locked title never reaches it.
    val heroTitle = featuredHeroTitle(uiState.featured?.candidate?.movie, isMovieLocked)
    val heroContent: @Composable () -> Unit = {
        if (heroTitle != null) {
            MoviesPhoneHero(
                title = heroTitle,
                featured = uiState.featured,
                isLocked = isMovieLocked,
                resolve = viewModel::resolveHeroMovie,
                onMovieClick = onMovieClick,
                onPlayMovie = onPlayMovie,
                onContinueWatchingPlay = onContinueWatchingPlay,
                onProtectedMovieClick = onProtectedMovieClick,
            )
        }
    }

    VodPhoneRoot(
        state = state,
        actions = actions,
        kind = kind,
        hero = heroContent.takeIf { heroTitle != null },
        topShelf = if (uiState.onTvNow.isNotEmpty()) {
            { OnTvNowShelf(items = uiState.onTvNow, onChannelClick = onPlayLiveChannel) }
        } else {
            null
        },
    )
}

@Composable
private fun MoviesPhoneHero(
    title: Movie,
    featured: VodFeaturedSelection?,
    isLocked: (Movie) -> Boolean,
    resolve: suspend (Movie) -> Movie,
    onMovieClick: (Movie) -> Unit,
    onPlayMovie: (Movie) -> Unit,
    onContinueWatchingPlay: (PlaybackHistory) -> Unit,
    onProtectedMovieClick: (Movie) -> Unit,
) {
    val shown = rememberHeroDetails(title, resolve) ?: title
    val resume = featured?.history
    val featuredModeLabel = featured?.mode?.let { stringResource(featuredModeLabelRes(it, series = false)) }
    PhoneVodHero(
        model = shown.toVodHeroModel().withCategoryName(featuredModeLabel),
        actionLabel = stringResource(if (resume != null) R.string.player_resume else R.string.movie_detail_play),
        onActionClick = {
            when {
                isLocked(shown) -> onProtectedMovieClick(shown)
                resume != null -> onContinueWatchingPlay(resume)
                else -> onPlayMovie(shown)
            }
        },
        secondaryActionLabel = stringResource(R.string.featured_details),
        onSecondaryActionClick = {
            if (isLocked(shown)) onProtectedMovieClick(shown) else onMovieClick(shown)
        },
    )
}
