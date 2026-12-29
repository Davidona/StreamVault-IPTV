package com.streamvault.feature.catalog.presentation.series

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.titleOrCode
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingMenuActions
import com.streamvault.feature.catalog.presentation.components.OnTvNowShelf
import com.streamvault.feature.catalog.presentation.components.SeriesCard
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
 * Series on a phone (upright, tablet or on its side). It reads the same state and calls the same view-model functions
 * as the television layout in `SeriesScreen`; the layout itself is the shared `VodPhoneRoot`.
 */
@Composable
internal fun SeriesScreenPhone(
    uiState: SeriesUiState,
    viewModel: SeriesViewModel,
    isIncognito: Boolean,
    onSeriesClick: (Series) -> Unit,
    onSeriesIdClick: (Long) -> Unit,
    onPlayLiveChannel: (Channel) -> Unit,
    onFeaturedPlay: (PlaybackHistory) -> Unit,
    onContinueWatchingPlay: (PlaybackHistory) -> Unit,
    onRequestContinueWatchingRemoval: (PlaybackHistory) -> Unit,
    onProtectedSeriesClick: (Series) -> Unit,
    onProtectedCategoryClick: (Category) -> Unit,
) {
    val isSeriesLocked = remember(uiState.parentalControlLevel, uiState.unlockedCategoryIds) {
        { series: Series ->
            isVodTitleLocked(
                isAdult = series.isAdult,
                isUserProtected = series.isUserProtected,
                categoryId = series.categoryId,
                parentalControlLevel = uiState.parentalControlLevel,
                unlockedCategoryIds = uiState.unlockedCategoryIds,
            )
        }
    }
    val continueCount = remember(uiState.continueWatching) {
        uiState.continueWatching.map { it.seriesId ?: it.contentId }.distinct().size
    }
    val continueSeries = uiState.libraryLensRows[SeriesLibraryLens.CONTINUE].orEmpty()
    val openContinueWatchingDetails: (PlaybackHistory) -> Unit = { history ->
        val rawSeriesId = history.seriesId ?: history.contentId
        val presentedSeries = continueSeries.firstOrNull { series ->
            series.rawSeriesIdsForNavigation().contains(rawSeriesId)
        }
        if (presentedSeries != null) {
            onSeriesClick(presentedSeries)
        } else {
            onSeriesIdClick(rawSeriesId)
        }
    }
    val state = VodPhoneState(
        contentType = ContentType.SERIES,
        itemsByCategory = uiState.seriesByCategory,
        categoryKeys = uiState.categoryKeys,
        categoryCounts = uiState.categoryCounts,
        categoryLabels = uiState.categoryLabels,
        categoryLabel = uiState::categoryLabel,
        libraryCount = uiState.libraryCount,
        traktWatchlistConnected = uiState.traktWatchlistConnected,
        traktWatchlistCount = uiState.traktWatchlistCount,
        traktTrendingCount = uiState.traktTrendingCount,
        traktPopularCount = uiState.traktPopularCount,
        showTraktTrending = uiState.showTraktTrendingSeries,
        showTraktPopular = uiState.showTraktPopularSeries,
        traktWatchlistKey = VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY,
        traktTrendingKey = VodBrowseDefaults.TRAKT_TRENDING_SERIES_CATEGORY,
        traktPopularKey = VodBrowseDefaults.TRAKT_POPULAR_SERIES_CATEGORY,
        favoriteCategoryKey = uiState.favoriteCategoryKey,
        fullLibraryCategoryKey = uiState.fullLibraryCategoryKey,
        freshItems = uiState.libraryLensRows[SeriesLibraryLens.FRESH].orEmpty(),
        topRatedItems = uiState.libraryLensRows[SeriesLibraryLens.TOP_RATED].orEmpty(),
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
        reorderItems = uiState.filteredSeries,
    )
    val actions = VodPhoneActions<Series>(
        onItemClick = onSeriesClick,
        onProtectedItemClick = onProtectedSeriesClick,
        onProtectedCategoryClick = onProtectedCategoryClick,
        onShowItemMenu = viewModel::onShowDialog,
        onContinueWatchingClick = openContinueWatchingDetails,
        continueWatchingMenu = ContinueWatchingMenuActions(
            onResume = onContinueWatchingPlay,
            onRemove = viewModel::onRemoveContinueWatching,
            onOpenDetails = openContinueWatchingDetails,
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
            viewModel.setSelectedLibrarySortBy(LibrarySortBy.UPDATED)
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
    val kind = VodPhoneKind<Series>(
        labels = VodPhoneLabels(
            title = stringResource(R.string.nav_series),
            loading = stringResource(R.string.series_loading),
            browseAll = stringResource(R.string.library_full_browse_title_series),
            categories = stringResource(R.string.series_categories_title),
            fresh = stringResource(R.string.library_lens_fresh_series),
            fullLibraryTitle = stringResource(R.string.library_full_browse_category_series),
            searchPlaceholder = stringResource(R.string.series_search_placeholder),
            noFound = stringResource(R.string.series_no_found),
            noFoundSubtitle = stringResource(R.string.series_no_found_subtitle),
            traktWatchlist = stringResource(R.string.dashboard_trakt_watchlist_series),
            traktTrending = stringResource(R.string.trakt_discovery_trending_series),
            traktPopular = stringResource(R.string.trakt_discovery_popular_series),
        ),
        recentAsUpdated = true,
        itemKey = { it.id },
        itemName = { it.name },
        posterUrl = { it.posterUrl },
        isLocked = isSeriesLocked,
        findContinueHistory = { series, history ->
            history.firstOrNull { item ->
                val historySeriesId = item.seriesId ?: item.contentId
                item.providerId == series.providerId &&
                    item.contentType in setOf(ContentType.SERIES, ContentType.SERIES_EPISODE) &&
                    (historySeriesId == series.id ||
                        historySeriesId == series.selectedVariantId ||
                        series.variants.any { variant -> variant.rawSeriesId == historySeriesId })
            }
        },
        emptySubtitle = { selected, classic ->
            stringResource(
                when (selected) {
                    VodBrowseDefaults.TRAKT_WATCHLIST_CATEGORY -> R.string.trakt_watchlist_series_no_matches
                    VodBrowseDefaults.TRAKT_TRENDING_SERIES_CATEGORY,
                    VodBrowseDefaults.TRAKT_POPULAR_SERIES_CATEGORY -> if (
                        (selected == VodBrowseDefaults.TRAKT_TRENDING_SERIES_CATEGORY && uiState.traktTrendingFailed) ||
                        (selected == VodBrowseDefaults.TRAKT_POPULAR_SERIES_CATEGORY && uiState.traktPopularFailed)
                    ) R.string.trakt_discovery_load_failed else R.string.trakt_discovery_series_no_matches
                    else -> if (classic) R.string.vod_classic_empty_category else R.string.series_no_found_subtitle
                }
            )
        },
        card = { series, locked, width, height, onClick, onLongClick ->
            SeriesCard(
                series = series,
                onClick = onClick,
                onLongClick = onLongClick,
                isLocked = locked,
                width = width,
                height = height,
            )
        },
    )

    // The hero is the title the configured featured mode chose, nothing else; a locked title never reaches it.
    val heroTitle = featuredHeroTitle(uiState.featured?.candidate?.series, isSeriesLocked)
    val heroContent: @Composable () -> Unit = {
        if (heroTitle != null) {
            SeriesPhoneHero(
                title = heroTitle,
                featured = uiState.featured,
                isLocked = isSeriesLocked,
                resolve = viewModel::resolveHeroSeries,
                onSeriesClick = onSeriesClick,
                onFeaturedPlay = { history -> viewModel.playFeaturedHistory(history, onFeaturedPlay, onSeriesIdClick) },
                onProtectedSeriesClick = onProtectedSeriesClick,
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
private fun SeriesPhoneHero(
    title: Series,
    featured: VodFeaturedSelection?,
    isLocked: (Series) -> Boolean,
    resolve: suspend (Series) -> Series,
    onSeriesClick: (Series) -> Unit,
    onFeaturedPlay: (PlaybackHistory) -> Unit,
    onProtectedSeriesClick: (Series) -> Unit,
) {
    val shown = rememberHeroDetails(title, resolve) ?: title
    val featuredModeLabel = featured?.mode?.let { stringResource(featuredModeLabelRes(it, series = true)) }
    val episode = featured?.episode
    val history = featured?.history
    // With no episode or history the primary action already opens the details.
    val hasPlayAction = episode != null || history != null
    PhoneVodHero(
        model = shown.toVodHeroModel().withCategoryName(featuredModeLabel),
        actionLabel = stringResource(
            when {
                episode != null -> R.string.featured_up_next
                history != null -> R.string.player_resume
                else -> R.string.featured_details
            }
        ),
        onActionClick = {
            when {
                isLocked(shown) -> onProtectedSeriesClick(shown)
                featured != null && episode != null && history != null -> onFeaturedPlay(
                    history.copy(
                        id = 0, contentId = episode.id, contentType = ContentType.SERIES_EPISODE,
                        seriesId = featured.candidate.id, title = episode.titleOrCode(), streamUrl = episode.streamUrl,
                        remoteContentId = null, remoteSeriesId = null,
                        resumePositionMs = episode.watchProgress, totalDurationMs = episode.durationSeconds.toLong() * 1000,
                        seasonNumber = episode.seasonNumber, episodeNumber = episode.episodeNumber,
                        watchedStatus = com.streamvault.domain.model.PlaybackWatchedStatus.IN_PROGRESS,
                    )
                )
                history != null -> onFeaturedPlay(history)
                else -> onSeriesClick(shown)
            }
        },
        secondaryActionLabel = stringResource(R.string.featured_details).takeIf { hasPlayAction },
        onSecondaryActionClick = if (hasPlayAction) {
            { if (isLocked(shown)) onProtectedSeriesClick(shown) else onSeriesClick(shown) }
        } else {
            null
        },
    )
}
