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
 * The [items] a search box shows: all of them for a blank [query], else what the search finds. The search runs off the
 * main thread, and the rows shown before stay until it is done.
 *
 * [createSearch] runs once per list, so it can keep prepared names between key presses. Pass as [key] anything else the
 * searched names depend on, such as the resources of a localized name.
 */
@Composable
fun <T> rememberSearchResults(
    items: List<T>,
    query: String,
    key: Any? = null,
    createSearch: (List<T>) -> (String) -> List<T>
): List<T> {
    val search = remember(items, key) { createSearch(items) }
    var found by remember { mutableStateOf<List<T>?>(null) }
    LaunchedEffect(search, query) {
        found = if (query.isBlank()) null else withContext(Dispatchers.Default) { search(query) }
    }
    return if (query.isBlank()) items else found ?: items
}
