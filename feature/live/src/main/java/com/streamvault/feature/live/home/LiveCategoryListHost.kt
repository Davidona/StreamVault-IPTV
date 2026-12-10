package com.streamvault.feature.live.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.domain.model.Category

@Composable
fun LiveCategoryListHost(
    categories: List<Category>,
    categoryFocusRequesters: MutableMap<Long, FocusRequester>,
    itemContent: @Composable (category: Category, focusRequester: FocusRequester) -> Unit,
    state: LazyListState,
    modifier: Modifier = Modifier
) {
    // The rail sits on browsePanel(), a SurfaceElevated to Surface gradient, not on the page canvas, so the painted
    // edge fade uses the panel colours.
    val panelTop = BrowseColors.SurfaceElevated
    val panelBottom = BrowseColors.Surface
    val fadeBackdropAt = remember(panelTop, panelBottom) { { edgeY: Float -> if (edgeY <= 0f) panelTop else panelBottom } }
    FocusSafeLazyColumn(
        state = state,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 16.dp),
        fadeBackdropAt = fadeBackdropAt
    ) {
        items(
            items = categories,
            key = { it.id },
            contentType = { "live_category" }
        ) { category ->
            val focusRequester = categoryFocusRequesters.getOrPut(category.id) { FocusRequester() }
            itemContent(category, focusRequester)
        }
    }
}
