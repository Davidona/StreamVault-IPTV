package com.streamvault.feature.catalog.presentation.vod

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.feature.catalog.R
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.ProviderType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

inline fun <State> selectVodCategory(
    categoryKey: VodCategoryKey?,
    selectedCategoryLoadLimit: MutableStateFlow<Int>,
    selectedLibraryFilterType: StateFlow<LibraryFilterType>,
    selectedLibrarySortBy: StateFlow<LibrarySortBy>,
    uiState: MutableStateFlow<State>,
    crossinline updateState: State.(
        selectedCategory: VodCategoryKey?,
        filterType: LibraryFilterType,
        sortBy: LibrarySortBy,
        isLoadingSelectedCategory: Boolean
    ) -> State
) {
    selectedCategoryLoadLimit.value = VodBrowseDefaults.SELECTED_CATEGORY_PAGE_SIZE
    uiState.update { state ->
        state.updateState(
            categoryKey,
            selectedLibraryFilterType.value,
            selectedLibrarySortBy.value,
            categoryKey != null
        )
    }
}

fun incrementVodSelectedCategoryLoadLimit(
    canLoadMore: Boolean,
    selectedCategoryLoadLimit: MutableStateFlow<Int>
) {
    if (!canLoadMore) return
    selectedCategoryLoadLimit.update { it + VodBrowseDefaults.SELECTED_CATEGORY_PAGE_SIZE }
}

/**
 * Modern VOD preview shelves are the browse surface only when no category is
 * selected. Reorder mode is a distinct grid surface even when it was entered
 * from the preview's category picker.
 */
fun shouldShowVodPreview(selectedCategory: VodCategoryKey?, isReorderMode: Boolean): Boolean =
    selectedCategory == null && !isReorderMode

/** Keeps a provider-wide Stalker bucket when it is the only available category. */
fun <T> keepNonProviderWideCategoriesOrAll(
    categories: List<T>,
    isProviderWide: (T) -> Boolean
): List<T> {
    val nonProviderWide = categories.filterNot(isProviderWide)
    return if (nonProviderWide.isNotEmpty()) nonProviderWide else categories
}

fun isPortalVodSearchQuery(
    providerType: ProviderType?,
    enabled: Boolean,
    query: String
): Boolean = enabled && providerType == ProviderType.STALKER_PORTAL && query.trim().length >= 2

fun portalVodSearchBelongsToProvider(snapshotProviderId: Long?, activeProviderId: Long?): Boolean =
    snapshotProviderId != null && snapshotProviderId == activeProviderId

enum class VodReorderMoveDirection {
    EARLIER,
    LATER
}

fun vodReorderMoveDirection(keyCode: Int): VodReorderMoveDirection? = when (keyCode) {
    android.view.KeyEvent.KEYCODE_DPAD_UP,
    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> VodReorderMoveDirection.EARLIER
    android.view.KeyEvent.KEYCODE_DPAD_DOWN,
    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> VodReorderMoveDirection.LATER
    else -> null
}

inline fun <State> setVodSearchQuery(
    query: String,
    searchQuery: MutableStateFlow<String>,
    uiState: MutableStateFlow<State>,
    crossinline updateState: State.(String) -> State
) {
    searchQuery.value = query
    uiState.update { state -> state.updateState(query) }
}

inline fun <State> setVodLibraryFilterType(
    filterType: LibraryFilterType,
    selectedLibraryFilterType: MutableStateFlow<LibraryFilterType>,
    selectedCategoryLoadLimit: MutableStateFlow<Int>,
    uiState: MutableStateFlow<State>,
    crossinline hasSelectedCategory: (State) -> Boolean,
    crossinline updateState: State.(
        filterType: LibraryFilterType,
        isLoadingSelectedCategory: Boolean
    ) -> State
) {
    selectedLibraryFilterType.value = filterType
    selectedCategoryLoadLimit.value = VodBrowseDefaults.SELECTED_CATEGORY_PAGE_SIZE
    uiState.update { state ->
        state.updateState(filterType, hasSelectedCategory(state))
    }
}

inline fun <State> setVodLibrarySortBy(
    sortBy: LibrarySortBy,
    selectedLibrarySortBy: MutableStateFlow<LibrarySortBy>,
    selectedCategoryLoadLimit: MutableStateFlow<Int>,
    uiState: MutableStateFlow<State>,
    crossinline hasSelectedCategory: (State) -> Boolean,
    crossinline updateState: State.(
        sortBy: LibrarySortBy,
        isLoadingSelectedCategory: Boolean
    ) -> State
) {
    selectedLibrarySortBy.value = sortBy
    selectedCategoryLoadLimit.value = VodBrowseDefaults.SELECTED_CATEGORY_PAGE_SIZE
    uiState.update { state ->
        state.updateState(sortBy, hasSelectedCategory(state))
    }
}

/**
 * Joins already-localized filter and sort labels into the compact summary shown on the
 * "Filter & Sort" action chip. Returns null when both labels are absent (defaults).
 */
fun joinVodFilterSortDetail(filterLabel: String?, sortLabel: String?): String? =
    listOfNotNull(filterLabel, sortLabel).joinToString(" · ").ifEmpty { null }

@androidx.annotation.StringRes
fun vodSortOptionLabelRes(sort: LibrarySortBy): Int = when (sort) {
    LibrarySortBy.LIBRARY -> R.string.library_sort_option_library
    LibrarySortBy.TITLE -> R.string.library_sort_option_title
    LibrarySortBy.RELEASE -> R.string.library_sort_option_newest
    LibrarySortBy.UPDATED -> R.string.library_sort_option_recently_updated
    LibrarySortBy.RATING -> R.string.library_sort_option_rating
    LibrarySortBy.WATCH_COUNT -> R.string.library_sort_option_recent_activity
}

@Composable
fun vodActiveFilterSortDetail(filter: LibraryFilterType, sort: LibrarySortBy): String? {
    val filterLabel = when (filter) {
        LibraryFilterType.ALL -> null
        LibraryFilterType.FAVORITES -> stringResource(R.string.library_filter_option_favorites)
        LibraryFilterType.IN_PROGRESS -> stringResource(R.string.library_filter_option_resume)
        LibraryFilterType.UNWATCHED -> stringResource(R.string.library_filter_option_unwatched)
        LibraryFilterType.RECENTLY_UPDATED -> stringResource(R.string.library_filter_option_recent)
        LibraryFilterType.TOP_RATED -> stringResource(R.string.library_filter_option_top_rated)
    }
    val sortLabel = when (sort) {
        LibrarySortBy.LIBRARY -> null
        LibrarySortBy.UPDATED -> stringResource(R.string.library_filter_option_updated)
        else -> stringResource(vodSortOptionLabelRes(sort))
    }
    return joinVodFilterSortDetail(filterLabel, sortLabel)
}
