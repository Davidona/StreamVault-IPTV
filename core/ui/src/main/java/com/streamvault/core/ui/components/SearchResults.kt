package com.streamvault.core.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What a search box shows. While [isSearching] is true, [items] are not the answer to the current search yet, so
 * nothing may act on all of them at once.
 */
class SearchResults<T>(val items: List<T>, val isSearching: Boolean)

/** The rows a finished [search] found for [query]. */
internal class FoundItems<T>(val search: Any, val query: String, val items: List<T>)

/** All [items] for a blank [query], else the last rows found, else all of them until the first search is done. */
internal fun <T> searchResults(items: List<T>, search: Any, query: String, found: FoundItems<T>?): SearchResults<T> =
    if (query.isBlank()) {
        SearchResults(items, isSearching = false)
    } else {
        SearchResults(found?.items ?: items, isSearching = found == null || found.search !== search || found.query != query)
    }

/**
 * The [items] a search box shows: all of them for a blank [query], else what the search finds. The search runs off the
 * main thread, and the rows shown before stay until it is done; use [rememberSearch] where that matters.
 *
 * [createSearch] runs once per list, so it can keep prepared names between key presses. Pass as [key] anything else the
 * searched names depend on, such as the resources of a localized name.
 */
@Composable
fun <T> rememberSearchResults(
    items: List<T>,
    query: String,
    key: Any? = null,
    createSearch: (List<T>) -> suspend (String) -> List<T>
): List<T> = rememberSearch(items, query, key, createSearch).items

/** [rememberSearchResults] that also tells when its rows are not those of the current search yet. */
@Composable
fun <T> rememberSearch(
    items: List<T>,
    query: String,
    key: Any? = null,
    createSearch: (List<T>) -> suspend (String) -> List<T>
): SearchResults<T> {
    val search = remember(items, key) { createSearch(items) }
    var found by remember { mutableStateOf<FoundItems<T>?>(null) }
    LaunchedEffect(search, query) {
        found = if (query.isBlank()) null else FoundItems(search, query, withContext(Dispatchers.Default) { search(query) })
    }
    return searchResults(items, search, query, found)
}
