package com.streamvault.feature.catalog.presentation.vod

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.streamvault.domain.model.LibraryFilterType
import com.streamvault.domain.util.SearchTextMatcher
import com.streamvault.feature.catalog.R
import com.streamvault.domain.model.LibrarySortBy
import com.streamvault.domain.model.ProviderType
import com.streamvault.feature.catalog.presentation.components.labelRes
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

/** The poster grid mirrors in right-to-left layouts, where the earlier neighbour is on the right. */
fun vodReorderMoveDirection(keyCode: Int, rtl: Boolean): VodReorderMoveDirection? = when (keyCode) {
    android.view.KeyEvent.KEYCODE_DPAD_UP -> VodReorderMoveDirection.EARLIER
    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> VodReorderMoveDirection.LATER
    android.view.KeyEvent.KEYCODE_DPAD_LEFT ->
        if (rtl) VodReorderMoveDirection.LATER else VodReorderMoveDirection.EARLIER
    android.view.KeyEvent.KEYCODE_DPAD_RIGHT ->
        if (rtl) VodReorderMoveDirection.EARLIER else VodReorderMoveDirection.LATER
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
    // Nothing would load again, so the titles on screen stay.
    if (selectedLibraryFilterType.value == filterType) return
    // Clear the list first: the change below can start and finish the load at once.
    uiState.update { state ->
        state.updateState(filterType, hasSelectedCategory(state))
    }
    selectedCategoryLoadLimit.value = VodBrowseDefaults.SELECTED_CATEGORY_PAGE_SIZE
    selectedLibraryFilterType.value = filterType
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
    // Nothing would load again, so the titles on screen stay.
    if (selectedLibrarySortBy.value == sortBy) return
    // Clear the list first: the change below can start and finish the load at once.
    uiState.update { state ->
        state.updateState(sortBy, hasSelectedCategory(state))
    }
    selectedCategoryLoadLimit.value = VodBrowseDefaults.SELECTED_CATEGORY_PAGE_SIZE
    selectedLibrarySortBy.value = sortBy
}

/**
 * Returns a compact summary label for the currently active filter and/or sort
 * (e.g. "Favorites \u00B7 Rating"), or null when both are at their defaults.
 * This is used to decorate the "Filter & Sort" action chip so the user can
 * tell at a glance that a non-default browse mode is in effect.
 *
 * [label] resolves a string resource id so the summary follows the app language.
 */
fun vodActiveFilterSortDetail(
    filter: LibraryFilterType,
    sort: LibrarySortBy,
    recentAsUpdated: Boolean,
    label: (Int) -> String
): String? {
    val filterLabel = filter.takeUnless { it == LibraryFilterType.ALL }
        ?.let { label(it.labelRes(recentAsUpdated)) }
    val sortLabel = sort.takeUnless { it == LibrarySortBy.LIBRARY }
        ?.let { label(it.labelRes(short = true)) }
    return listOfNotNull(filterLabel, sortLabel).joinToString(" \u00B7 ").ifEmpty { null }
}

/** The items of an in-memory category (favourites, custom groups, Trakt lists) whose [texts] contain the search. */
internal fun <T> List<T>.matchingLibrarySearch(query: String, vararg texts: (T) -> String?): List<T> {
    if (query.isBlank()) return this
    val matcher = SearchTextMatcher(query.trim())
    return filter { item -> texts.any { text -> matcher.matches(text(item)) } }
}
