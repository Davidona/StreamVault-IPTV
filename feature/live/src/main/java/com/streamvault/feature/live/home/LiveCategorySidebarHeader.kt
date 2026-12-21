package com.streamvault.feature.live.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.SearchInput
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browse.OnBackground
import com.streamvault.core.ui.design.browse.OnSurface
import com.streamvault.core.ui.design.browse.TextSecondary
import com.streamvault.core.ui.design.secondarySurfaceColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.domain.util.shortSourceName
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.ActiveLiveSourceOption
import com.streamvault.feature.live.R
import com.streamvault.feature.live.presentation.components.LiveSourceSwitcher

@Composable
fun LiveCategorySidebarHeader(
    title: String,
    /** The source being watched, under the title. Null when there is only one and naming it says nothing. */
    sourceName: String? = null,
    currentSource: ActiveLiveSource?,
    sourceOptions: List<ActiveLiveSourceOption>,
    showSourceSwitcher: Boolean,
    onSourceSelected: (ActiveLiveSource) -> Unit,
    categorySearchQuery: String,
    onCategorySearchQueryChanged: (String) -> Unit,
    categorySearchFocusRequester: FocusRequester,
    categorySearchPlaceholder: String,
    noSourceLabel: String,
    selectedLabel: String,
    unavailableLabel: String,
    isReorderMode: Boolean,
    modifier: Modifier = Modifier,
    showQuickFilters: Boolean = false,
    quickFilterActive: Boolean = false,
    quickFiltersFocusRequester: FocusRequester? = null,
    onQuickFilters: () -> Unit = {},
    onSingleStream: (() -> Unit)? = null,
) {
    var sourceListOpen by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
    ) {
        val shownSourceName = sourceName?.takeIf { it.isNotBlank() && !showSourceSwitcher }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = if (shownSourceName == null) 8.dp else 2.dp, start = 4.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // With the source switcher on, the current source name stands in for the Categories title.
            if (!showSourceSwitcher) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = OnSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            // Browsing sources is its own task: the open list takes the whole row, so Quick filters steps aside.
            if (showQuickFilters && !(showSourceSwitcher && sourceListOpen)) {
                LiveQuickFiltersButton(
                    active = quickFilterActive,
                    onClick = onQuickFilters,
                    modifier = quickFiltersFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier
                )
            }
            if (showSourceSwitcher) {
                LiveSourceSwitcher(
                    currentSource = currentSource,
                    options = sourceOptions,
                    onSourceSelected = onSourceSelected,
                    expanded = sourceListOpen,
                    onExpandedChange = { sourceListOpen = it },
                    noSourceLabel = noSourceLabel,
                    selectedLabel = selectedLabel,
                    unavailableLabel = unavailableLabel,
                    modifier = Modifier.weight(1f),
                    onSingleStream = onSingleStream
                )
            }
        }
        // Its own row: beside Quick filters there is only room for half a server name.
        shownSourceName?.let {
            Text(
                text = shortSourceName(it, maxLength = 32),
                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp)
            )
        }
        SearchInput(
            value = categorySearchQuery,
            onValueChange = { if (!isReorderMode) onCategorySearchQueryChanged(it) },
            placeholder = categorySearchPlaceholder,
            focusRequester = categorySearchFocusRequester,
            modifier = Modifier.padding(bottom = 10.dp),
            enabled = !isReorderMode
        )
    }
}

/**
 * Opens the quick filters dialog. Sits in the Categories header, as before the pill row, so it costs no extra row of
 * height. An applied filter adds a check icon, not just a colour change.
 */
@Composable
private fun LiveQuickFiltersButton(
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier.height(28.dp),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = secondarySurfaceColors(),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Row(
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (active) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = OnBackground,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = stringResource(R.string.home_quick_filters_button),
                style = MaterialTheme.typography.titleSmall,
                color = OnBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
