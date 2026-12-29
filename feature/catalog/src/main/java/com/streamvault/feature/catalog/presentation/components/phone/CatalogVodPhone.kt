package com.streamvault.feature.catalog.presentation.components.phone

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.components.AppDropdownPill
import com.streamvault.core.ui.components.AppFilterChip
import com.streamvault.core.ui.components.SearchInput
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.components.phone.PhoneSectionHeader
import com.streamvault.core.ui.components.shell.AppMessageState
import com.streamvault.core.ui.components.shell.BadgeScrimAlpha
import com.streamvault.core.ui.components.shell.LoadMoreCard
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.components.shell.OnTabReselected
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.FocusSafeLazyVerticalGrid
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.design.secondarySurfaceColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.design.selectableSurfaceColors
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isRoomyPhoneLayout
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.VodViewMode
import com.streamvault.domain.util.SearchTextNormalizer
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingCard
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingMenuActions
import com.streamvault.feature.catalog.presentation.components.ContinueWatchingRemovalDialog
import com.streamvault.feature.catalog.presentation.components.InfiniteScrollEffect
import com.streamvault.feature.catalog.presentation.components.VodBrowseOptionsDialog
import com.streamvault.feature.catalog.presentation.components.VodCategoryOption
import com.streamvault.feature.catalog.presentation.components.VodClassicCategoryOption
import com.streamvault.feature.catalog.presentation.components.continueWatchingMenuEntries
import com.streamvault.feature.catalog.presentation.components.rememberInlineLibrarySortChips
import com.streamvault.feature.catalog.presentation.components.rememberLibraryFilterChips
import com.streamvault.feature.catalog.presentation.components.rememberLibraryFilterSortDetail
import com.streamvault.feature.catalog.presentation.components.rememberLibrarySortChips
import com.streamvault.feature.catalog.presentation.vod.VodBrowseDefaults
import com.streamvault.feature.catalog.presentation.vod.VodCategoryKey
import com.streamvault.feature.catalog.presentation.vod.rememberVodCategoryNamer
import com.streamvault.feature.catalog.presentation.vod.shouldShowVodPreview
import com.streamvault.feature.catalog.presentation.vod.vodCategoryDisplayName

// Sizes of the phone Movies and Series screens. Touch targets come from CatalogPhoneMetrics.MinTouchTarget.
private val CategoryRowMinHeight = 56.dp
private val LandscapeCategoryListWidth = 200.dp
private val ClassicListMaxWidth = 560.dp
/** Single-column lists (category rows, reorder rows) stop here on a tablet and sit at the start. */
private val TabletListMaxWidth = 640.dp
private val TabletReorderThumbWidth = 56.dp
private val TabletReorderRowMinHeight = 96.dp
private val ShelfActionChevronSize = 18.dp
private val DetailChipShape = RoundedCornerShape(percent = 50)
private val StateMaxWidth = 480.dp
private val RowIconSize = 24.dp
private val OverflowDotSize = 28.dp
private val OverflowIconSize = 18.dp

/** Below the favourite star that `MovieCard` and `SeriesCard` draw in their top-end corner. */
private val CardOverflowTopOffset = 24.dp
private val ContinueOverflowInset = 4.dp
private val PinIconSize = 18.dp
private val ReorderThumbWidth = 40.dp
private val ReorderRowMinHeight = 72.dp

/** Share of the screen height the category list of the category sheet may take. */
private const val CategorySheetListFraction = 0.5f

/** Text of one Movies or Series screen. All of it already localized by the caller. */
internal class VodPhoneLabels(
    val title: String,
    val loading: String,
    val browseAll: String,
    val categories: String,
    val fresh: String,
    val fullLibraryTitle: String,
    val searchPlaceholder: String,
    val noFound: String,
    val noFoundSubtitle: String,
    val traktWatchlist: String,
    val traktTrending: String,
    val traktPopular: String,
)

/** What differs between the Movies and the Series screen; everything else is shared. */
internal class VodPhoneKind<T : Any>(
    val labels: VodPhoneLabels,
    /** Series call "recently updated" titles "Updated"; movies call them "Recent". */
    val recentAsUpdated: Boolean,
    val itemKey: (T) -> Long,
    val itemName: (T) -> String,
    val posterUrl: (T) -> String?,
    val isLocked: (T) -> Boolean,
    /** Classic mode: the Continue Watching row a long press on [T] should remove instead of opening the menu. */
    val findContinueHistory: (T, List<PlaybackHistory>) -> PlaybackHistory?,
    /** Subtitle of the "nothing found" state of a grid. */
    val emptySubtitle: @Composable (selected: VodCategoryKey?, classic: Boolean) -> String,
    val card: @Composable (
        item: T,
        isLocked: Boolean,
        width: Dp,
        height: Dp,
        onClick: () -> Unit,
        onLongClick: (() -> Unit)?,
    ) -> Unit,
)

/** The fields of `MoviesUiState` / `SeriesUiState` the phone layout reads. */
internal class VodPhoneState<T : Any>(
    val contentType: ContentType,
    val itemsByCategory: Map<VodCategoryKey, List<T>>,
    val categoryKeys: List<VodCategoryKey>,
    val categoryCounts: Map<VodCategoryKey, Int>,
    val categoryLabels: Map<VodCategoryKey, String>,
    val categoryLabel: (VodCategoryKey) -> String?,
    val libraryCount: Int,
    val traktWatchlistConnected: Boolean,
    val traktWatchlistCount: Int,
    val traktTrendingCount: Int,
    val traktPopularCount: Int,
    val showTraktTrending: Boolean,
    val showTraktPopular: Boolean,
    val traktWatchlistKey: VodCategoryKey,
    val traktTrendingKey: VodCategoryKey,
    val traktPopularKey: VodCategoryKey,
    val favoriteCategoryKey: VodCategoryKey,
    val fullLibraryCategoryKey: VodCategoryKey,
    val freshItems: List<T>,
    val topRatedItems: List<T>,
    val selectedCategory: VodCategoryKey?,
    val selectedCategoryItems: List<T>,
    val selectedCategoryLoadedCount: Int,
    val selectedCategoryTotalCount: Int,
    val canLoadMoreSelectedCategory: Boolean,
    val isLoadingSelectedCategory: Boolean,
    val isLoadingMoreSelectedCategory: Boolean,
    val selectedCategoryRawPageSize: Int,
    val searchQuery: String,
    val filterType: LibraryFilterType,
    val sortBy: LibrarySortBy,
    val vodViewMode: VodViewMode,
    val vodInfiniteScroll: Boolean,
    val continueWatching: List<PlaybackHistory>,
    /** Classic mode counts one entry per title, however many episodes of it are in progress. */
    val continueCount: Int,
    val hasProviders: Boolean,
    val hasActiveProvider: Boolean,
    val isLoading: Boolean,
    val isLoadingPreviewRows: Boolean,
    val hasMorePreviewRows: Boolean,
    val errorMessage: String?,
    val parentalControlLevel: Int,
    val unlockedCategoryIds: Set<Long>,
    val categories: List<Category>,
    val providerCategories: List<Category>,
    val pinnedCategoryIds: Set<Long>,
    val isReorderMode: Boolean,
    val reorderCategoryName: String?,
    val reorderItems: List<T>,
)

/** The view-model calls the phone layout makes; the same ones the television layout makes. */
internal class VodPhoneActions<T : Any>(
    val onItemClick: (T) -> Unit,
    val onProtectedItemClick: (T) -> Unit,
    val onProtectedCategoryClick: (Category) -> Unit,
    val onShowItemMenu: (T) -> Unit,
    val onContinueWatchingClick: (PlaybackHistory) -> Unit,
    val continueWatchingMenu: ContinueWatchingMenuActions,
    val onRequestContinueWatchingRemoval: (PlaybackHistory) -> Unit,
    val onShowCategoryOptions: (VodCategoryKey) -> Unit,
    val onSelectCategory: (VodCategoryKey?) -> Unit,
    val onSelectFullLibraryBrowse: () -> Unit,
    val onOpenContinueWatching: () -> Unit,
    val onOpenTopRated: () -> Unit,
    val onOpenFresh: () -> Unit,
    val onLoadMore: () -> Unit,
    val onLoadMorePreviewRows: () -> Unit,
    val onSelectedFilterTypeChange: (LibraryFilterType) -> Unit,
    val onSelectedSortByChange: (LibrarySortBy) -> Unit,
    val onSearchQueryChange: (String) -> Unit,
    val onDismissReorder: () -> Unit,
    val onSaveReorder: () -> Unit,
    val onMoveReorderItemUp: (T) -> Unit,
    val onMoveReorderItemDown: (T) -> Unit,
    val onToggleCategoryPinned: (Category) -> Unit,
    val onHideCategory: (Category) -> Unit,
)

/** Everything the phone layout derives from [VodPhoneState], computed once per state change. */
private class VodPhoneModel<T : Any>(
    val categoryByKey: Map<VodCategoryKey, Category>,
    val isCategoryLocked: (Category) -> Boolean,
    val visibleCategoryKeys: List<VodCategoryKey>,
    val pinnedEntries: List<Map.Entry<VodCategoryKey, List<T>>>,
    val unpinnedEntries: List<Map.Entry<VodCategoryKey, List<T>>>,
    val categoryOptions: List<VodCategoryOption>,
    val classicOptions: List<VodClassicCategoryOption>,
    val modernTitle: String,
    val classicTitle: String,
)

/** One chip of the filter row. A chip with a [value] is a dropdown pill that names its current choice. */
private class PhoneChipSpec(
    val key: String,
    val label: String,
    val onClick: () -> Unit,
    val selected: Boolean = false,
    val icon: ImageVector? = null,
    val value: String? = null,
    /** Second line under the label, shown on a tablet only (the count the television chip shows). */
    val detail: String? = null,
)

/** Entry point of the phone layouts of Movies and Series: every state the screen can be in. */
@Composable
internal fun <T : Any> VodPhoneRoot(
    state: VodPhoneState<T>,
    actions: VodPhoneActions<T>,
    kind: VodPhoneKind<T>,
    hero: (@Composable () -> Unit)?,
    topShelf: (@Composable () -> Unit)? = null,
) {
    // The remote's Back key leaves reorder through a key handler on the television; a finger uses system Back.
    BackHandler(enabled = state.isReorderMode) { actions.onDismissReorder() }
    val error = state.errorMessage
    when {
        state.isLoading -> VodPhoneLoading(kind.labels.loading)
        error != null -> VodPhoneMessage(stringResource(R.string.home_error_load_failed), error)
        !state.hasProviders -> VodPhoneMessage(
            stringResource(R.string.home_add_first_provider),
            stringResource(R.string.home_add_first_provider_subtitle),
        )
        !state.hasActiveProvider || (
            topShelf == null && state.selectedCategory == null && state.itemsByCategory.isEmpty() &&
                state.libraryCount == 0 && state.searchQuery.isBlank() && !state.isLoadingPreviewRows
            ) -> VodPhoneMessage(
            stringResource(R.string.vod_sync_needed_title),
            stringResource(R.string.vod_sync_needed_subtitle),
        )
        topShelf == null && state.selectedCategory == null && state.searchQuery.isBlank() &&
            state.itemsByCategory.isEmpty() && !state.isLoadingPreviewRows ->
            VodPhoneMessage(kind.labels.noFound, kind.labels.noFoundSubtitle)
        state.isReorderMode && state.reorderCategoryName != null ->
            VodPhoneReorder(state, actions, kind, state.reorderCategoryName)
        else -> VodPhoneBrowse(state, actions, kind, hero, topShelf)
    }
}

@Composable
private fun VodPhoneLoading(text: String) {
    val spacing = LocalAppSpacing.current
    Box(Modifier.fillMaxSize().padding(spacing.md), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            CircularProgressIndicator(color = BrowseColors.Brand)
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = BrowseColors.TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun VodPhoneMessage(title: String, subtitle: String) {
    val spacing = LocalAppSpacing.current
    Box(Modifier.fillMaxSize().padding(spacing.md), contentAlignment = Alignment.Center) {
        AppMessageState(
            title = title,
            subtitle = subtitle,
            modifier = Modifier.widthIn(max = StateMaxWidth),
        )
    }
}

@Composable
private fun <T : Any> rememberVodPhoneModel(
    state: VodPhoneState<T>,
    actions: VodPhoneActions<T>,
    kind: VodPhoneKind<T>,
): VodPhoneModel<T> {
    val labels = kind.labels
    val allLabel = stringResource(R.string.vod_classic_all)
    val continueLabel = stringResource(R.string.vod_classic_continue_watching)
    val recentLabel = stringResource(R.string.vod_classic_recently_added)
    val favoritesName = vodCategoryDisplayName(VodBrowseDefaults.FAVORITES_CATEGORY, null)
    val namer = rememberVodCategoryNamer(state.categoryLabels, state.providerCategories, state.categories)
    val categoryByKey = remember(state.providerCategories, state.categories, state.favoriteCategoryKey, favoritesName) {
        buildMap<VodCategoryKey, Category> {
            state.providerCategories.forEach { put(VodCategoryKey.provider(it.id), it) }
            state.categories.forEach { put(VodCategoryKey.custom(it), it) }
            put(
                state.favoriteCategoryKey,
                Category(
                    id = VodBrowseDefaults.FAVORITES_SENTINEL_ID,
                    name = favoritesName,
                    type = state.contentType,
                    isVirtual = true,
                ),
            )
        }
    }
    val isCategoryLocked = remember(state.parentalControlLevel, state.unlockedCategoryIds) {
        { category: Category ->
            (category.isAdult || category.isUserProtected) &&
                state.parentalControlLevel in 1..2 &&
                kotlin.math.abs(category.id) !in state.unlockedCategoryIds
        }
    }
    val isCategoryHidden = remember(state.parentalControlLevel, state.unlockedCategoryIds) {
        { category: Category ->
            (category.isAdult || category.isUserProtected) &&
                state.parentalControlLevel >= 3 &&
                kotlin.math.abs(category.id) !in state.unlockedCategoryIds
        }
    }
    val browseKeys = remember(state.categoryKeys, state.providerCategories, state.categories, state.favoriteCategoryKey) {
        val keys = linkedSetOf<VodCategoryKey>()
        state.categoryKeys.forEach(keys::add)
        state.providerCategories.forEach { keys.add(VodCategoryKey.provider(it.id)) }
        state.categories.forEach { keys.add(VodCategoryKey.custom(it)) }
        keys.add(state.favoriteCategoryKey)
        keys.toList()
    }
    val visibleKeys = remember(browseKeys, categoryByKey, state.parentalControlLevel, state.unlockedCategoryIds) {
        browseKeys.filter { key ->
            val category = categoryByKey[key]
            category == null || !isCategoryHidden(category)
        }
    }
    val entries = remember(state.itemsByCategory, visibleKeys, state.favoriteCategoryKey) {
        val visible = visibleKeys.toSet()
        state.itemsByCategory.entries
            .filter { (key, items) -> key != state.favoriteCategoryKey && key in visible && items.isNotEmpty() }
            .toList()
    }
    val pinnedEntries = remember(entries, state.pinnedCategoryIds, categoryByKey) {
        entries.filter { (key, _) ->
            val category = categoryByKey[key]
            category != null && category.id in state.pinnedCategoryIds
        }
    }
    val unpinnedEntries = remember(entries, state.pinnedCategoryIds, categoryByKey) {
        entries.filter { (key, _) ->
            val category = categoryByKey[key]
            category == null || category.id !in state.pinnedCategoryIds
        }
    }
    val categoryOptions = remember(
        visibleKeys, state.categoryCounts, categoryByKey, namer, state.parentalControlLevel, state.unlockedCategoryIds,
        state.traktWatchlistConnected, state.traktWatchlistCount, state.traktTrendingCount, state.traktPopularCount,
        state.showTraktTrending, state.showTraktPopular, labels.traktWatchlist, labels.traktTrending, labels.traktPopular,
    ) {
        buildList {
            visibleKeys.forEach { key ->
                val matched = categoryByKey[key]
                val locked = matched?.takeIf(isCategoryLocked)
                add(
                    VodCategoryOption(
                        name = namer(key),
                        count = state.categoryCounts[key] ?: 0,
                        onClick = {
                            if (locked != null) actions.onProtectedCategoryClick(locked) else actions.onSelectCategory(key)
                        },
                        onLongClick = matched?.takeIf { locked == null }?.let { { actions.onShowCategoryOptions(key) } },
                        isLocked = locked != null,
                        key = key.value,
                    ),
                )
            }
            if (state.traktWatchlistConnected) {
                add(VodCategoryOption(labels.traktWatchlist, state.traktWatchlistCount, { actions.onSelectCategory(state.traktWatchlistKey) }))
            }
            if (state.showTraktTrending) {
                add(VodCategoryOption(labels.traktTrending, state.traktTrendingCount, { actions.onSelectCategory(state.traktTrendingKey) }))
            }
            if (state.showTraktPopular) {
                add(VodCategoryOption(labels.traktPopular, state.traktPopularCount, { actions.onSelectCategory(state.traktPopularKey) }))
            }
        }
    }

    val selected = state.selectedCategory
    val selectedKey = when {
        selected == state.traktWatchlistKey -> "trakt_watchlist"
        selected == state.traktTrendingKey -> "trakt_trending"
        selected == state.traktPopularKey -> "trakt_popular"
        selected == state.favoriteCategoryKey -> "favorites"
        selected == state.fullLibraryCategoryKey && state.filterType == LibraryFilterType.IN_PROGRESS -> "continue"
        selected == state.fullLibraryCategoryKey && state.filterType == LibraryFilterType.RECENTLY_UPDATED -> "recent"
        selected == null || selected == state.fullLibraryCategoryKey -> "all"
        else -> "category:${selected?.value}"
    }
    val isClassic = state.vodViewMode == VodViewMode.CLASSIC
    val classicOptions = remember(
        isClassic, visibleKeys, state.pinnedCategoryIds, categoryByKey, namer, state.categoryCounts, state.favoriteCategoryKey,
        selectedKey, state.continueCount, state.libraryCount, state.freshItems.size, state.parentalControlLevel,
        state.unlockedCategoryIds, state.traktWatchlistConnected, state.traktWatchlistCount, state.traktTrendingCount,
        state.traktPopularCount, state.showTraktTrending, state.showTraktPopular, labels.traktWatchlist,
        labels.traktTrending, labels.traktPopular, favoritesName, allLabel, continueLabel, recentLabel,
    ) {
        if (!isClassic) return@remember emptyList<VodClassicCategoryOption>()
        val pinnedKeys = visibleKeys.filter { key ->
            val category = categoryByKey[key]
            category != null && category.id in state.pinnedCategoryIds
        }
        val unpinnedKeys = visibleKeys.filter { key ->
            val category = categoryByKey[key]
            category == null || category.id !in state.pinnedCategoryIds
        }
        buildList {
            add(VodClassicCategoryOption("all", allLabel, state.libraryCount, selectedKey == "all", actions.onSelectFullLibraryBrowse))
            add(
                VodClassicCategoryOption(
                    "favorites", favoritesName, state.categoryCounts[state.favoriteCategoryKey] ?: 0,
                    selectedKey == "favorites", { actions.onSelectCategory(state.favoriteCategoryKey) },
                ),
            )
            if (state.traktWatchlistConnected) {
                add(
                    VodClassicCategoryOption(
                        "trakt_watchlist", labels.traktWatchlist, state.traktWatchlistCount,
                        selectedKey == "trakt_watchlist", { actions.onSelectCategory(state.traktWatchlistKey) },
                    ),
                )
            }
            if (state.showTraktTrending) {
                add(
                    VodClassicCategoryOption(
                        "trakt_trending", labels.traktTrending, state.traktTrendingCount,
                        selectedKey == "trakt_trending", { actions.onSelectCategory(state.traktTrendingKey) },
                    ),
                )
            }
            if (state.showTraktPopular) {
                add(
                    VodClassicCategoryOption(
                        "trakt_popular", labels.traktPopular, state.traktPopularCount,
                        selectedKey == "trakt_popular", { actions.onSelectCategory(state.traktPopularKey) },
                    ),
                )
            }
            add(VodClassicCategoryOption("continue", continueLabel, state.continueCount, selectedKey == "continue", actions.onOpenContinueWatching))
            add(VodClassicCategoryOption("recent", recentLabel, state.freshItems.size, selectedKey == "recent", actions.onOpenFresh))
            (pinnedKeys + unpinnedKeys)
                .filterNot { it == state.favoriteCategoryKey }
                .forEach { key ->
                    val matched = categoryByKey[key]
                    val locked = matched?.takeIf(isCategoryLocked)
                    add(
                        VodClassicCategoryOption(
                            key = "category:${key.value}",
                            label = namer(key),
                            count = state.categoryCounts[key] ?: 0,
                            isSelected = selectedKey == "category:${key.value}",
                            onClick = {
                                if (locked != null) actions.onProtectedCategoryClick(locked) else actions.onSelectCategory(key)
                            },
                            onLongClick = matched?.takeIf { locked == null }?.let { { actions.onShowCategoryOptions(key) } },
                            isLocked = locked != null,
                        ),
                    )
                }
        }
    }

    val modernTitle = when (selected) {
        state.fullLibraryCategoryKey -> labels.fullLibraryTitle
        state.traktWatchlistKey -> labels.traktWatchlist
        state.traktTrendingKey -> labels.traktTrending
        state.traktPopularKey -> labels.traktPopular
        else -> selected?.let { vodCategoryDisplayName(it, state.categoryLabel(it)) } ?: labels.title
    }
    val classicTitle = when (selectedKey) {
        "all" -> allLabel
        "continue" -> continueLabel
        "recent" -> recentLabel
        "trakt_watchlist" -> labels.traktWatchlist
        "trakt_trending" -> labels.traktTrending
        "trakt_popular" -> labels.traktPopular
        else -> selected?.let { vodCategoryDisplayName(it, state.categoryLabel(it)) } ?: allLabel
    }
    return VodPhoneModel(
        categoryByKey = categoryByKey,
        isCategoryLocked = isCategoryLocked,
        visibleCategoryKeys = visibleKeys,
        pinnedEntries = pinnedEntries,
        unpinnedEntries = unpinnedEntries,
        categoryOptions = categoryOptions,
        classicOptions = classicOptions,
        modernTitle = modernTitle,
        classicTitle = classicTitle,
    )
}

@Composable
private fun <T : Any> VodPhoneBrowse(
    state: VodPhoneState<T>,
    actions: VodPhoneActions<T>,
    kind: VodPhoneKind<T>,
    hero: (@Composable () -> Unit)?,
    topShelf: (@Composable () -> Unit)? = null,
) {
    val model = rememberVodPhoneModel(state, actions, kind)
    var showCategorySheet by rememberSaveable { mutableStateOf(false) }
    var showBrowseOptions by rememberSaveable(state.selectedCategory) { mutableStateOf(false) }

    if (showCategorySheet) {
        PhoneCategorySheet(
            options = model.categoryOptions,
            onDismiss = { showCategorySheet = false },
        )
    }
    if (showBrowseOptions) {
        VodBrowseOptionsDialog(
            title = kind.labels.title,
            filterTitle = stringResource(R.string.library_filter_title),
            filterChips = rememberLibraryFilterChips(recentAsUpdated = kind.recentAsUpdated),
            selectedFilterKey = state.filterType.name,
            onFilterSelected = { key ->
                LibraryFilterType.entries.firstOrNull { it.name == key }?.let(actions.onSelectedFilterTypeChange)
            },
            sortTitle = stringResource(R.string.library_sort_title),
            sortChips = rememberLibrarySortChips(),
            selectedSortKey = state.sortBy.name,
            onSortSelected = { key ->
                LibrarySortBy.entries.firstOrNull { it.name == key }?.let(actions.onSelectedSortByChange)
            },
            onDismiss = { showBrowseOptions = false },
        )
    }

    when {
        state.vodViewMode == VodViewMode.CLASSIC -> VodPhoneClassic(
            state, actions, kind, model,
            onOpenBrowseOptions = { showBrowseOptions = true },
        )
        shouldShowVodPreview(state.selectedCategory, state.isReorderMode) -> VodPhoneShelves(
            state, actions, kind, model, hero,
            onOpenCategorySheet = { showCategorySheet = true },
            topShelf = topShelf,
        )
        else -> VodPhoneGridPane(
            state = state,
            actions = actions,
            kind = kind,
            title = model.modernTitle,
            classic = false,
            showBackChip = true,
            onOpenCategorySheet = { showCategorySheet = true },
            onOpenBrowseOptions = { showBrowseOptions = true },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

// region Shelves

private class ShelfMenuTarget(val title: String, val category: Category, val isPinned: Boolean)

@Composable
private fun <T : Any> VodPhoneShelves(
    state: VodPhoneState<T>,
    actions: VodPhoneActions<T>,
    kind: VodPhoneKind<T>,
    model: VodPhoneModel<T>,
    hero: (@Composable () -> Unit)?,
    onOpenCategorySheet: () -> Unit,
    topShelf: (@Composable () -> Unit)? = null,
) {
    val spacing = LocalAppSpacing.current
    val labels = kind.labels
    val listState = rememberLazyListState()
    OnTabReselected { listState.animateScrollToItem(0) }
    InfiniteScrollEffect(
        listState = listState,
        enabled = state.vodInfiniteScroll,
        canLoadMore = state.hasMorePreviewRows,
        isLoading = state.isLoadingPreviewRows,
        onLoadMore = actions.onLoadMorePreviewRows,
    )
    var menuTarget by remember { mutableStateOf<ShelfMenuTarget?>(null) }
    val favoriteItems = state.itemsByCategory[state.favoriteCategoryKey].orEmpty()
    val favoritesTitle = stringResource(R.string.favorites_title)
    val continueLabel = stringResource(R.string.library_lens_continue)
    val topRatedLabel = stringResource(R.string.library_lens_top_rated)
    val groupCount = model.visibleCategoryKeys.count { key ->
        model.categoryByKey[key]?.id != VodBrowseDefaults.FAVORITES_SENTINEL_ID
    }
    val groupsDetail = pluralStringResource(R.plurals.vod_chip_groups_count, groupCount, groupCount)
    val favoritesCount = state.categoryCounts[state.favoriteCategoryKey] ?: favoriteItems.size
    val favoritesDetail = pluralStringResource(R.plurals.vod_chip_items_count, favoritesCount, favoritesCount)
    val continueDetail = pluralStringResource(
        R.plurals.vod_chip_items_count, state.continueWatching.size, state.continueWatching.size,
    )
    val topRatedDetail = pluralStringResource(
        R.plurals.vod_chip_picks_count, state.topRatedItems.size, state.topRatedItems.size,
    )
    val freshDetail = pluralStringResource(
        R.plurals.vod_chip_picks_count, state.freshItems.size, state.freshItems.size,
    )
    val chips = buildList {
        add(
            PhoneChipSpec(
                "browse_all", labels.browseAll, actions.onSelectFullLibraryBrowse,
                detail = stringResource(R.string.library_full_browse_subtitle, state.libraryCount),
            ),
        )
        add(PhoneChipSpec("categories", labels.categories, onOpenCategorySheet, detail = groupsDetail))
        if (state.traktWatchlistConnected) {
            add(PhoneChipSpec(state.traktWatchlistKey.value, labels.traktWatchlist, { actions.onSelectCategory(state.traktWatchlistKey) }))
        }
        if (state.showTraktTrending) {
            add(
                PhoneChipSpec(
                    state.traktTrendingKey.value, labels.traktTrending, { actions.onSelectCategory(state.traktTrendingKey) },
                    detail = state.traktTrendingCount.takeIf { it > 0 }?.toString(),
                ),
            )
        }
        if (state.showTraktPopular) {
            add(
                PhoneChipSpec(
                    state.traktPopularKey.value, labels.traktPopular, { actions.onSelectCategory(state.traktPopularKey) },
                    detail = state.traktPopularCount.takeIf { it > 0 }?.toString(),
                ),
            )
        }
        if (favoriteItems.isNotEmpty()) {
            add(
                PhoneChipSpec(
                    "favorites", favoritesTitle, { actions.onSelectCategory(state.favoriteCategoryKey) },
                    detail = favoritesDetail,
                ),
            )
        }
        if (state.continueWatching.isNotEmpty()) {
            add(PhoneChipSpec("resume", continueLabel, actions.onOpenContinueWatching, detail = continueDetail))
        }
        if (state.topRatedItems.isNotEmpty()) {
            add(PhoneChipSpec("top_rated", topRatedLabel, actions.onOpenTopRated, detail = topRatedDetail))
        }
        if (state.freshItems.isNotEmpty()) {
            add(PhoneChipSpec("fresh", labels.fresh, actions.onOpenFresh, detail = freshDetail))
        }
    }

    FocusSafeLazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
        fadeHeight = 0.dp,
        edgeBleed = phoneListEdgeBleed(),
    ) {
        if (hero != null) {
            item(key = "hero") { hero() }
        }
        item(key = "filters") { VodPhoneChipRow(chips) }
        if (topShelf != null) {
            item(key = "on_tv_now") { topShelf() }
        }
        if (state.continueWatching.isNotEmpty()) {
            item(key = "continue_watching") {
                VodPhoneContinueWatching(
                    items = state.continueWatching,
                    onItemClick = actions.onContinueWatchingClick,
                    menu = actions.continueWatchingMenu,
                )
            }
        }
        if (favoriteItems.isNotEmpty()) {
            item(key = "favorites_row") {
                VodPhoneShelf(
                    title = favoritesTitle,
                    items = favoriteItems,
                    itemKey = kind.itemKey,
                    isPinned = false,
                    onSeeAll = { actions.onSelectCategory(state.favoriteCategoryKey) },
                    menuLabel = null,
                    onMenu = null,
                ) { item -> VodPhoneShelfCard(kind, actions, item) }
            }
        }
        items(model.pinnedEntries, key = { it.key.value }) { entry ->
            VodPhoneCategoryShelf(state, actions, kind, model, entry, isPinned = true) { menuTarget = it }
        }
        if (state.freshItems.isNotEmpty()) {
            item(key = "fresh_row") {
                VodPhoneShelf(
                    title = labels.fresh,
                    items = state.freshItems,
                    itemKey = kind.itemKey,
                    isPinned = false,
                    onSeeAll = null,
                    menuLabel = null,
                    onMenu = null,
                ) { item -> VodPhoneShelfCard(kind, actions, item) }
            }
        }
        if (state.topRatedItems.isNotEmpty()) {
            item(key = "top_rated_row") {
                VodPhoneShelf(
                    title = topRatedLabel,
                    items = state.topRatedItems,
                    itemKey = kind.itemKey,
                    isPinned = false,
                    onSeeAll = null,
                    menuLabel = null,
                    onMenu = null,
                ) { item -> VodPhoneShelfCard(kind, actions, item) }
            }
        }
        items(model.unpinnedEntries, key = { it.key.value }) { entry ->
            VodPhoneCategoryShelf(state, actions, kind, model, entry, isPinned = false) { menuTarget = it }
        }
        if (state.isLoadingPreviewRows) {
            item(key = "preview_loading") {
                Box(Modifier.fillMaxWidth().padding(vertical = spacing.md), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = BrowseColors.Brand, modifier = Modifier.size(RowIconSize))
                }
            }
        }
        if (state.hasMorePreviewRows && !state.isLoadingPreviewRows && !state.vodInfiniteScroll &&
            (model.pinnedEntries.isNotEmpty() || model.unpinnedEntries.isNotEmpty())
        ) {
            item(key = "load_more_preview_trigger") {
                LoadMoreCard(
                    label = stringResource(
                        R.string.library_load_more,
                        model.pinnedEntries.size + model.unpinnedEntries.size,
                        model.visibleCategoryKeys.size,
                    ),
                    onClick = actions.onLoadMorePreviewRows,
                    modifier = Modifier.padding(horizontal = phoneInnerGutter(), vertical = spacing.xs),
                )
            }
        }
    }

    menuTarget?.let { target ->
        val pinLabel = stringResource(if (target.isPinned) R.string.category_options_unpin else R.string.category_options_pin)
        val hideLabel = stringResource(R.string.category_options_hide)
        AppActionSheet(
            title = target.title,
            actions = buildList {
                add(
                    AppSheetAction(
                        label = pinLabel,
                        icon = if (target.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                        onClick = { actions.onToggleCategoryPinned(target.category) },
                    ),
                )
                if (!target.category.isVirtual) {
                    add(
                        AppSheetAction(
                            label = hideLabel,
                            icon = Icons.Filled.VisibilityOff,
                            onClick = { actions.onHideCategory(target.category) },
                        ),
                    )
                }
            },
            onDismissRequest = { menuTarget = null },
        )
    }
}

@Composable
private fun <T : Any> VodPhoneCategoryShelf(
    state: VodPhoneState<T>,
    actions: VodPhoneActions<T>,
    kind: VodPhoneKind<T>,
    model: VodPhoneModel<T>,
    entry: Map.Entry<VodCategoryKey, List<T>>,
    isPinned: Boolean,
    onMenu: (ShelfMenuTarget) -> Unit,
) {
    val key = entry.key
    val matched = model.categoryByKey[key]
    val locked = matched?.takeIf(model.isCategoryLocked)
    val title = vodCategoryDisplayName(key, state.categoryLabel(key))
    VodPhoneShelf(
        title = title,
        items = entry.value,
        itemKey = kind.itemKey,
        isPinned = isPinned,
        onSeeAll = {
            if (locked != null) actions.onProtectedCategoryClick(locked) else actions.onSelectCategory(key)
        },
        menuLabel = matched?.let { stringResource(R.string.vod_phone_category_menu, title) },
        onMenu = matched?.let { category -> { onMenu(ShelfMenuTarget(title, category, isPinned)) } },
    ) { item -> VodPhoneShelfCard(kind, actions, item) }
}

@Composable
private fun <T : Any> VodPhoneShelfCard(kind: VodPhoneKind<T>, actions: VodPhoneActions<T>, item: T) {
    val locked = kind.isLocked(item)
    VodPhoneCard(
        kind = kind,
        item = item,
        width = CatalogPhoneMetrics.PosterWidth,
        height = CatalogPhoneMetrics.PosterHeight,
        isLocked = locked,
        onClick = { if (locked) actions.onProtectedItemClick(item) else actions.onItemClick(item) },
        onLongClick = { actions.onShowItemMenu(item) },
    )
}

/**
 * One shelf: a header (title, a pin icon when pinned, "See all", an options button) and a row of cards that slides
 * off both screen edges. The first card lines up with the title on the screen gutter.
 */
@Composable
private fun <T : Any> VodPhoneShelf(
    title: String,
    items: List<T>,
    itemKey: (T) -> Long,
    isPinned: Boolean,
    onSeeAll: (() -> Unit)?,
    menuLabel: String?,
    onMenu: (() -> Unit)?,
    itemContent: @Composable (T) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val inner = phoneInnerGutter()
    val shellGutter = LocalPhoneContentGutter.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = inner),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f).heightIn(min = CatalogPhoneMetrics.MinTouchTarget),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = BrowseColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                )
                if (isPinned) {
                    // The shape says "pinned", not a colour (rule 10).
                    Icon(
                        imageVector = Icons.Filled.PushPin,
                        contentDescription = stringResource(R.string.category_pinned),
                        tint = BrowseColors.TextSecondary,
                        modifier = Modifier.size(PinIconSize),
                    )
                }
            }
            if (onSeeAll != null) {
                val palette = BrowseColors.current
                // Same look as the shared section header's action: textPrimary label, trailing chevron, 48dp target.
                TvClickableSurface(
                    onClick = onSeeAll,
                    modifier = Modifier.heightIn(min = CatalogPhoneMetrics.MinTouchTarget),
                    shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color.Transparent,
                        contentColor = palette.textPrimary,
                        focusedContainerColor = palette.surfaceEmphasis,
                        focusedContentColor = palette.textPrimary,
                        pressedContainerColor = palette.surfaceEmphasis,
                        pressedContentColor = palette.textPrimary,
                    ),
                    border = selectableFocusBorder(BrowseShapes.Control),
                ) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = CatalogPhoneMetrics.MinTouchTarget)
                            .padding(horizontal = spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                    ) {
                        Text(
                            text = stringResource(R.string.category_see_all),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        // The label names the action; the chevron only signals "go further" and mirrors in RTL.
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            modifier = Modifier.size(ShelfActionChevronSize),
                        )
                    }
                }
            }
            if (onMenu != null && menuLabel != null) {
                TvIconButton(onClick = onMenu, modifier = Modifier.size(CatalogPhoneMetrics.MinTouchTarget)) {
                    Icon(imageVector = Icons.Filled.MoreVert, contentDescription = menuLabel)
                }
            }
        }
        FocusSafeLazyRow(
            contentPadding = PaddingValues(horizontal = inner),
            horizontalArrangement = Arrangement.spacedBy(spacing.cardGap),
            edgeGutterStart = shellGutter,
            edgeGutterEnd = shellGutter,
            // Cards slide off the screen edge itself, so there is nothing to fade against.
            fadeWidth = 0.dp,
        ) {
            items(items = items, key = itemKey) { item -> itemContent(item) }
        }
    }
}

@Composable
private fun VodPhoneContinueWatching(
    items: List<PlaybackHistory>,
    onItemClick: (PlaybackHistory) -> Unit,
    menu: ContinueWatchingMenuActions,
) {
    val spacing = LocalAppSpacing.current
    val inner = phoneInnerGutter()
    val shellGutter = LocalPhoneContentGutter.current
    var menuTarget by remember { mutableStateOf<PlaybackHistory?>(null) }
    var pendingRemoval by remember { mutableStateOf<PlaybackHistory?>(null) }
    Column(Modifier.fillMaxWidth()) {
        PhoneSectionHeader(
            title = stringResource(R.string.continue_watching_title),
            modifier = Modifier.padding(start = inner),
        )
        FocusSafeLazyRow(
            contentPadding = PaddingValues(horizontal = inner),
            horizontalArrangement = Arrangement.spacedBy(spacing.cardGap),
            edgeGutterStart = shellGutter,
            edgeGutterEnd = shellGutter,
            fadeWidth = 0.dp,
        ) {
            items(items = items, key = { it.id }, contentType = { it.contentType }) { history ->
                val open = { menuTarget = history }
                Box {
                    ContinueWatchingCard(
                        history = history,
                        modifier = Modifier,
                        onClick = { onItemClick(history) },
                        onLongClick = open,
                        focusRequester = remember(history.id) { androidx.compose.ui.focus.FocusRequester() },
                    )
                    PhoneOverflowButton(
                        onClick = open,
                        contentDescription = stringResource(R.string.vod_phone_item_menu, history.title),
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = ContinueOverflowInset),
                    )
                }
            }
        }
    }

    val target = menuTarget
    if (target != null) {
        val entries = continueWatchingMenuEntries(
            history = target,
            menu = menu,
            onBeforeLeaveShelf = {},
            onRequestRemoval = { pendingRemoval = target },
        )
        AppActionSheet(
            title = target.title,
            actions = entries.map { entry -> AppSheetAction(label = entry.label, onClick = entry.onClick) },
            onDismissRequest = { menuTarget = null },
        )
    }
    // Removal clears saved progress, so it keeps the confirm step even though the menu already named the action.
    pendingRemoval?.let { removal ->
        ContinueWatchingRemovalDialog(
            history = removal,
            onDismiss = { pendingRemoval = null },
            onConfirm = {
                pendingRemoval = null
                menu.onRemove(removal)
            },
        )
    }
}

// endregion

// region Chips and cards

@Composable
private fun VodPhoneChipRow(chips: List<PhoneChipSpec>, modifier: Modifier = Modifier) {
    val spacing = LocalAppSpacing.current
    val shellGutter = LocalPhoneContentGutter.current
    val roomy = isRoomyPhoneLayout()
    FocusSafeLazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = phoneInnerGutter()),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        edgeGutterStart = shellGutter,
        edgeGutterEnd = shellGutter,
        fadeWidth = 0.dp,
    ) {
        items(chips, key = { it.key }) { chip ->
            val chipModifier = Modifier.heightIn(min = CatalogPhoneMetrics.MinTouchTarget)
            if (chip.value != null) {
                AppDropdownPill(label = chip.label, value = chip.value, onClick = chip.onClick, modifier = chipModifier)
            } else if (roomy && chip.detail != null) {
                VodPhoneDetailChip(label = chip.label, detail = chip.detail, onClick = chip.onClick, modifier = chipModifier)
            } else {
                AppFilterChip(
                    label = chip.label,
                    selected = chip.selected,
                    onClick = chip.onClick,
                    modifier = chipModifier,
                    leadingIcon = chip.icon,
                )
            }
        }
    }
}

/**
 * Tablet shortcut chip with a second line (the count the television chip shows) under the label. Same container, ink
 * and pill shape as the shared filter chip, with the focus ring drawn as a border and the focus fill of the shared chip.
 */
@Composable
private fun VodPhoneDetailChip(label: String, detail: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier,
        interactionSource = interactionSource,
        shape = ClickableSurfaceDefaults.shape(DetailChipShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = palette.controlContainer,
            contentColor = palette.textPrimary,
            focusedContainerColor = palette.focus,
            focusedContentColor = palette.onFocus,
            pressedContainerColor = palette.focus,
            pressedContentColor = palette.onFocus,
        ),
        border = selectableFocusBorder(DetailChipShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Column(
            modifier = Modifier
                .heightIn(min = CatalogPhoneMetrics.MinTouchTarget)
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                // Secondary ink at rest; on the focus fill it takes the focus ink so the contrast holds.
                color = if (focused || pressed) palette.onFocus else palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The shared card at [width] x [height] with a visible way into its long-press menu: a 48dp button over a scrim dot,
 * under the favourite star the card draws in its corner.
 */
@Composable
private fun <T : Any> VodPhoneCard(
    kind: VodPhoneKind<T>,
    item: T,
    width: Dp,
    height: Dp,
    isLocked: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(modifier.size(width, height)) {
        kind.card(item, isLocked, width, height, onClick, onLongClick)
        if (onLongClick != null && !isLocked) {
            PhoneOverflowButton(
                onClick = onLongClick,
                contentDescription = stringResource(R.string.vod_phone_item_menu, kind.itemName(item)),
                modifier = Modifier.align(Alignment.TopEnd).padding(top = CardOverflowTopOffset),
            )
        }
    }
}

/** A 48dp "more" button for content over artwork: white glyph on a black scrim of 55% or more (rules 2 and 9). */
@Composable
private fun PhoneOverflowButton(onClick: () -> Unit, contentDescription: String, modifier: Modifier = Modifier) {
    TvIconButton(onClick = onClick, modifier = modifier.size(CatalogPhoneMetrics.MinTouchTarget)) {
        Box(
            modifier = Modifier
                .size(OverflowDotSize)
                .background(Color.Black.copy(alpha = BadgeScrimAlpha), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.MoreVert,
                contentDescription = contentDescription,
                tint = Color.White,
                modifier = Modifier.size(OverflowIconSize),
            )
        }
    }
}

// endregion

// region Grid

@Composable
private fun <T : Any> VodPhoneGridPane(
    state: VodPhoneState<T>,
    actions: VodPhoneActions<T>,
    kind: VodPhoneKind<T>,
    title: String,
    classic: Boolean,
    showBackChip: Boolean,
    onOpenCategorySheet: () -> Unit,
    onOpenBrowseOptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val inner = phoneInnerGutter()
    val labels = kind.labels
    var showSearchBar by rememberSaveable(state.selectedCategory) { mutableStateOf(state.searchQuery.isNotBlank()) }
    val items = state.selectedCategoryItems
    val gridState = rememberLazyGridState()
    LaunchedEffect(state.selectedCategory) { gridState.scrollToItem(0) }
    OnTabReselected { gridState.animateScrollToItem(0) }
    InfiniteScrollEffect(
        gridState = gridState,
        enabled = state.vodInfiniteScroll,
        canLoadMore = state.canLoadMoreSelectedCategory,
        isLoading = state.isLoadingSelectedCategory || state.isLoadingMoreSelectedCategory,
        prefetchDistance = state.selectedCategoryRawPageSize.coerceAtLeast(6),
        onLoadMore = actions.onLoadMore,
    )

    val inlineSortChips = rememberInlineLibrarySortChips()
    // A sort without a chip is set through the dialog, so the pill names it; chip sorts show on the chips.
    val sortInDialog = state.sortBy.takeIf { sort -> inlineSortChips.none { it.key == sort.name } }
    val filterSortDetail = rememberLibraryFilterSortDetail(
        state.filterType,
        if (classic) state.sortBy else (sortInDialog ?: LibrarySortBy.LIBRARY),
        recentAsUpdated = kind.recentAsUpdated,
    ).orEmpty()
    val searchLabel = stringResource(if (showSearchBar) R.string.library_action_hide_search else R.string.search_title)
    val categoryLabel = stringResource(R.string.vod_filter_category_label)
    val filtersLabel = stringResource(R.string.library_action_filters_sort)
    val chips = buildList {
        if (showBackChip) {
            add(
                PhoneChipSpec(
                    key = "back_home",
                    label = labels.title,
                    onClick = { actions.onSelectCategory(null) },
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                ),
            )
        }
        add(
            PhoneChipSpec(
                key = "search_toggle",
                label = searchLabel,
                onClick = {
                    // A hidden field must not leave its query filtering the grid.
                    if (showSearchBar) actions.onSearchQueryChange("")
                    showSearchBar = !showSearchBar
                },
                icon = Icons.Filled.Search,
            ),
        )
        if (!classic) {
            add(PhoneChipSpec("category", categoryLabel, onOpenCategorySheet, value = title))
            inlineSortChips.forEach { option ->
                add(
                    PhoneChipSpec(
                        key = "sort_${option.key}",
                        label = option.label,
                        onClick = {
                            LibrarySortBy.entries.firstOrNull { it.name == option.key }?.let(actions.onSelectedSortByChange)
                        },
                        selected = option.key == state.sortBy.name,
                    ),
                )
            }
        }
        add(
            PhoneChipSpec(
                key = "more",
                label = filtersLabel,
                onClick = onOpenBrowseOptions,
                value = filterSortDetail,
            ),
        )
        if (!classic && state.selectedCategory != state.fullLibraryCategoryKey) {
            add(PhoneChipSpec(state.fullLibraryCategoryKey.value, labels.browseAll, actions.onSelectFullLibraryBrowse))
        }
    }

    Column(modifier = modifier) {
        val shownCount = if (state.canLoadMoreSelectedCategory && state.selectedCategoryTotalCount > items.size) {
            state.selectedCategoryTotalCount
        } else {
            items.size
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = inner, end = inner, top = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = BrowseColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).semantics { heading() },
            )
            Text(
                text = stringResource(R.string.vod_classic_results_count, shownCount),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Clip,
            )
        }
        VodPhoneChipRow(chips)
        if (showSearchBar) {
            SearchInput(
                value = state.searchQuery,
                onValueChange = actions.onSearchQueryChange,
                placeholder = labels.searchPlaceholder,
                onSearch = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = inner)
                    .heightIn(min = CatalogPhoneMetrics.MinTouchTarget),
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val spec = phonePosterGridSpec(maxWidth - inner * 2, gap = spacing.cardGap, minCell = CatalogPhoneMetrics.PosterGridMinCell)
            FocusSafeLazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(spec.columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = inner, end = inner, top = spacing.xs, bottom = spacing.lg),
                horizontalArrangement = Arrangement.spacedBy(spacing.cardGap),
                verticalArrangement = Arrangement.spacedBy(spacing.cardGap),
                fadeHeight = 0.dp,
            ) {
                if (state.isLoadingSelectedCategory) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(vertical = spacing.xl), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(spacing.md),
                            ) {
                                CircularProgressIndicator(color = BrowseColors.Brand)
                                Text(
                                    text = labels.loading,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = BrowseColors.TextSecondary,
                                    textAlign = TextAlign.Center,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                } else if (items.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(vertical = spacing.xl), contentAlignment = Alignment.Center) {
                            AppMessageState(
                                title = labels.noFound,
                                subtitle = kind.emptySubtitle(state.selectedCategory, classic),
                                modifier = Modifier.widthIn(max = StateMaxWidth),
                            )
                        }
                    }
                } else {
                    gridItems(items, key = { kind.itemKey(it) }) { item ->
                        val locked = kind.isLocked(item)
                        VodPhoneCard(
                            kind = kind,
                            item = item,
                            width = spec.cardWidth,
                            height = spec.cardHeight,
                            isLocked = locked,
                            onClick = { if (locked) actions.onProtectedItemClick(item) else actions.onItemClick(item) },
                            onLongClick = {
                                // Classic mode removes an in-progress title from Continue Watching instead.
                                val history = if (classic && state.filterType == LibraryFilterType.IN_PROGRESS) {
                                    kind.findContinueHistory(item, state.continueWatching)
                                } else {
                                    null
                                }
                                if (history != null) actions.onRequestContinueWatchingRemoval(history) else actions.onShowItemMenu(item)
                            },
                        )
                    }
                }
                if (state.canLoadMoreSelectedCategory && !state.isLoadingSelectedCategory &&
                    !state.isLoadingMoreSelectedCategory && !state.vodInfiniteScroll
                ) {
                    item(key = "load_next_batch", span = { GridItemSpan(maxLineSpan) }) {
                        LoadMoreCard(
                            label = stringResource(
                                R.string.library_load_more,
                                state.selectedCategoryLoadedCount,
                                state.selectedCategoryTotalCount,
                            ),
                            onClick = actions.onLoadMore,
                            modifier = Modifier.padding(vertical = spacing.xs),
                        )
                    }
                }
            }
        }
    }
}

// endregion

// region Classic

@Composable
private fun <T : Any> VodPhoneClassic(
    state: VodPhoneState<T>,
    actions: VodPhoneActions<T>,
    kind: VodPhoneKind<T>,
    model: VodPhoneModel<T>,
    onOpenBrowseOptions: () -> Unit,
) {
    val landscape = currentAppLayout() == AppLayout.PhoneLandscape
    var categoryQuery by rememberSaveable { mutableStateOf("") }
    val options = remember(model.classicOptions, categoryQuery) {
        val query = SearchTextNormalizer.normalize(categoryQuery.trim())
        if (query.isBlank()) {
            model.classicOptions
        } else {
            model.classicOptions.filter { SearchTextNormalizer.normalize(it.label).contains(query) }
        }
    }
    val selected = state.selectedCategory
    when {
        // Nothing chosen yet (also after Back from a grid): the category list takes the screen.
        selected == null -> VodPhoneCategoryList(
            options = options,
            query = categoryQuery,
            onQueryChange = { categoryQuery = it },
            modifier = Modifier.fillMaxHeight().widthIn(max = if (isRoomyPhoneLayout()) TabletListMaxWidth else ClassicListMaxWidth),
        )
        landscape -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs)) {
            VodPhoneCategoryList(
                options = options,
                query = categoryQuery,
                onQueryChange = { categoryQuery = it },
                modifier = Modifier.width(LandscapeCategoryListWidth).fillMaxHeight(),
            )
            VodPhoneGridPane(
                state = state,
                actions = actions,
                kind = kind,
                title = model.classicTitle,
                classic = true,
                showBackChip = false,
                onOpenCategorySheet = {},
                onOpenBrowseOptions = onOpenBrowseOptions,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        else -> VodPhoneGridPane(
            state = state,
            actions = actions,
            kind = kind,
            title = model.classicTitle,
            classic = true,
            showBackChip = true,
            onOpenCategorySheet = {},
            onOpenBrowseOptions = onOpenBrowseOptions,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun VodPhoneCategoryList(
    options: List<VodClassicCategoryOption>,
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val inner = phoneInnerGutter()
    val listState = rememberLazyListState()
    OnTabReselected { listState.animateScrollToItem(0) }
    // Opens on the chosen category, so a long list does not start at the top of a different part.
    val selectedIndex = options.indexOfFirst { it.isSelected }
    LaunchedEffect(selectedIndex >= 0) {
        if (selectedIndex > 0) listState.scrollToItem(selectedIndex)
    }
    Column(modifier) {
        SearchInput(
            value = query,
            onValueChange = onQueryChange,
            placeholder = stringResource(R.string.vod_classic_category_search),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = inner, vertical = spacing.xs)
                .heightIn(min = CatalogPhoneMetrics.MinTouchTarget),
        )
        FocusSafeLazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = inner, end = inner, bottom = spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
            fadeHeight = 0.dp,
        ) {
            items(options, key = { it.key }) { option ->
                PhoneCategoryRow(
                    label = option.label,
                    count = option.count,
                    isSelected = option.isSelected,
                    isLocked = option.isLocked,
                    onClick = option.onClick,
                    onMenu = option.onLongClick,
                )
            }
        }
    }
}

@Composable
private fun PhoneCategoryRow(
    label: String,
    count: Int,
    isSelected: Boolean,
    isLocked: Boolean,
    onClick: () -> Unit,
    onMenu: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TvClickableSurface(
            onClick = onClick,
            modifier = Modifier.weight(1f).heightIn(min = CategoryRowMinHeight),
            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
            colors = if (isSelected) selectableSurfaceColors(selected = true) else secondarySurfaceColors(),
            border = selectableFocusBorder(BrowseShapes.Control),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = CategoryRowMinHeight)
                    .padding(horizontal = spacing.md, vertical = spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                if (isSelected) {
                    // The check backs up the tonal fill, so the chosen row never relies on colour alone.
                    Icon(imageVector = Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(RowIconSize))
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isLocked) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = stringResource(R.string.home_locked_short),
                        modifier = Modifier.size(RowIconSize),
                    )
                }
                if (count > 0) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                    )
                }
            }
        }
        if (onMenu != null) {
            TvIconButton(onClick = onMenu, modifier = Modifier.size(CatalogPhoneMetrics.MinTouchTarget)) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.vod_phone_category_menu, label),
                )
            }
        }
    }
}

// endregion

// region Category sheet

/**
 * The category picker as a phone sheet: a search field and one 56dp row per category with its count, each with a
 * visible way into the category options a long press opens on the television.
 */
@Composable
private fun PhoneCategorySheet(options: List<VodCategoryOption>, onDismiss: () -> Unit) {
    val spacing = LocalAppSpacing.current
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(options, query) {
        val folded = SearchTextNormalizer.normalize(query.trim())
        if (folded.isBlank()) options else options.filter { SearchTextNormalizer.normalize(it.name).contains(folded) }
    }
    val listHeight = (LocalConfiguration.current.screenHeightDp * CategorySheetListFraction).dp
    val roomy = isRoomyPhoneLayout()
    PremiumDialog(
        title = stringResource(R.string.vod_category_picker_title),
        subtitle = stringResource(R.string.vod_category_picker_subtitle),
        onDismissRequest = onDismiss,
        content = {
            SearchInput(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.vod_category_picker_search_placeholder),
                modifier = Modifier.fillMaxWidth().heightIn(min = CatalogPhoneMetrics.MinTouchTarget),
            )
            if (filtered.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = spacing.md), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.vod_category_picker_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = BrowseColors.TextSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                FocusSafeLazyColumn(
                    modifier = Modifier
                        .then(if (roomy) Modifier.widthIn(max = TabletListMaxWidth) else Modifier)
                        .fillMaxWidth()
                        .height(listHeight),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                    fadeHeight = 0.dp,
                ) {
                    items(filtered, key = { it.key }) { option ->
                        PhoneCategoryRow(
                            label = option.name,
                            count = option.count,
                            isSelected = false,
                            isLocked = option.isLocked,
                            onClick = {
                                option.onClick()
                                onDismiss()
                            },
                            onMenu = option.onLongClick?.let { menu ->
                                {
                                    menu()
                                    onDismiss()
                                }
                            },
                        )
                    }
                }
            }
        },
        footer = {
            PremiumDialogFooterButton(label = stringResource(R.string.category_options_cancel), onClick = onDismiss)
        },
    )
}

// endregion

// region Reorder

/**
 * Reordering by touch: one row per title with "move earlier" and "move later" buttons, Save Order as the one primary
 * and Cancel as its secondary. Drag and drop is not offered, because the view model only moves one title one place.
 */
@Composable
private fun <T : Any> VodPhoneReorder(
    state: VodPhoneState<T>,
    actions: VodPhoneActions<T>,
    kind: VodPhoneKind<T>,
    categoryName: String,
) {
    val spacing = LocalAppSpacing.current
    val inner = phoneInnerGutter()
    val roomy = isRoomyPhoneLayout()
    val thumbWidth = if (roomy) TabletReorderThumbWidth else ReorderThumbWidth
    val rowMinHeight = if (roomy) TabletReorderRowMinHeight else ReorderRowMinHeight
    val items = state.reorderItems
    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = inner, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Text(
                text = stringResource(R.string.label_reordering, categoryName),
                style = MaterialTheme.typography.titleLarge,
                color = BrowseColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.vod_phone_reorder_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
            )
            Row(
                modifier = Modifier.widthIn(max = CatalogPhoneMetrics.HeroActionsMaxWidth).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                TvSecondaryButton(
                    onClick = actions.onDismissReorder,
                    modifier = Modifier.weight(1f).heightIn(min = CatalogPhoneMetrics.MinTouchTarget),
                    minHeight = CatalogPhoneMetrics.MinTouchTarget,
                ) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TvButton(
                    onClick = actions.onSaveReorder,
                    modifier = Modifier.weight(1f).heightIn(min = CatalogPhoneMetrics.MinTouchTarget),
                    colors = browsePrimaryButtonColors(),
                ) {
                    Text(
                        text = stringResource(R.string.action_save_order),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        FocusSafeLazyColumn(
            modifier = Modifier.weight(1f).then(if (roomy) Modifier.widthIn(max = TabletListMaxWidth) else Modifier).fillMaxWidth(),
            contentPadding = PaddingValues(start = inner, end = inner, bottom = spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
            fadeHeight = 0.dp,
        ) {
            itemsIndexed(items, key = { _, item -> kind.itemKey(item) }) { index, item ->
                val name = kind.itemName(item)
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = rowMinHeight),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    val poster = kind.posterUrl(item)
                    Box(
                        modifier = Modifier
                            .size(thumbWidth, thumbWidth * CatalogPhoneMetrics.PosterAspect)
                            .clip(BrowseShapes.Artwork)
                            .background(BrowseColors.SurfaceElevated),
                    ) {
                        if (!poster.isNullOrBlank()) {
                            AsyncImage(
                                model = rememberCrossfadeImageModel(poster),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyLarge,
                        color = BrowseColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TvIconButton(
                        onClick = { actions.onMoveReorderItemUp(item) },
                        enabled = index > 0,
                        modifier = Modifier.size(CatalogPhoneMetrics.MinTouchTarget),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.favorites_move_up),
                        )
                    }
                    TvIconButton(
                        onClick = { actions.onMoveReorderItemDown(item) },
                        enabled = index < items.lastIndex,
                        modifier = Modifier.size(CatalogPhoneMetrics.MinTouchTarget),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.favorites_move_down),
                        )
                    }
                }
            }
        }
    }
}

// endregion
