package com.streamvault.feature.live.presentation.components

import androidx.compose.ui.graphics.Color
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.LocalAppTypeTokens
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.tv.material3.Icon
import androidx.compose.foundation.layout.padding
import com.streamvault.core.ui.design.ActiveRowTarget
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.enterOnActiveItem
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.interaction.rememberTvInteractionSounds
import com.streamvault.core.ui.design.browse.OnSurfaceDim

data class LiveSelectionChip(
    val key: String,
    val label: String,
    val supportingText: String? = null
)

data class LiveChipRowItem(
    val key: String,
    val label: String,
    val supportingText: String? = null,
    val count: Int? = null,
    val focusRequester: FocusRequester? = null,
    val onFocused: () -> Unit = {},
    val onLongClick: (() -> Unit)? = null,
    val onClick: () -> Unit
)

@Composable
fun LiveSelectionChipRow(
    title: String,
    chips: List<LiveSelectionChip>,
    selectedKey: String?,
    onChipSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp),
    showSelectedCheck: Boolean = false
) {
    LiveChipRowSection(
        title = title,
        subtitle = subtitle,
        selectedKey = selectedKey,
        chips = chips.map { chip ->
            LiveChipRowItem(
                key = chip.key,
                label = chip.label,
                supportingText = chip.supportingText,
                onClick = { onChipSelected(chip.key) }
            )
        },
        modifier = modifier,
        contentPadding = contentPadding,
        showSelectedCheck = showSelectedCheck
    )
}

@Composable
fun LiveChipRowSection(
    chips: List<LiveChipRowItem>,
    selectedKey: String?,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    headerHorizontalPadding: Int = 24,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp),
    chipHorizontalPadding: Int = 16,
    supportingTextStyle: TextStyle = MaterialTheme.typography.bodySmall,
    supportingTextMaxLines: Int = Int.MAX_VALUE,
    showSelectedCheck: Boolean = false
) {
    if (chips.isEmpty()) return
    val sounds = rememberTvInteractionSounds()
    val listState = rememberLazyListState()
    // The selected chip's requester, so entering the row can land on it (focus landing rule).
    val selectedIndex = chips.indexOfFirst { it.key == selectedKey }
    val selectedFallbackRequester = remember { FocusRequester() }
    val selectedRequester = chips.getOrNull(selectedIndex)?.focusRequester ?: selectedFallbackRequester
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = OnSurfaceDim,
                modifier = Modifier.padding(horizontal = headerHorizontalPadding.dp)
            )
        }
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = OnSurfaceDim,
                modifier = Modifier.padding(horizontal = headerHorizontalPadding.dp, vertical = 2.dp)
            )
        }
        FocusSafeLazyRow(
            state = listState,
            modifier = Modifier.enterOnActiveItem(
                ActiveRowTarget(selectedRequester, selectedIndex, listState).takeIf { selectedIndex >= 0 }
            ),
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(items = chips, key = { it.key }, contentType = { "live_selection_chip" }) { chip ->
                val selected = chip.key == selectedKey
                var wasFocused by remember(chip.key) { mutableStateOf(false) }
                val ownRequester = remember(chip.key) { FocusRequester() }
                val requester = chip.focusRequester ?: if (selected) selectedFallbackRequester else ownRequester
                Surface(
                    onClick = { sounds.playSelect(); chip.onClick() },
                    onLongClick = chip.onLongClick,
                    modifier = Modifier
                        .focusRequester(requester)
                        .mouseClickable(focusRequester = requester, onClick = { sounds.playSelect(); chip.onClick() })
                        .onFocusChanged {
                            if (it.isFocused && !wasFocused) {
                                sounds.playNavigate()
                                chip.onFocused()
                            }
                            wasFocused = it.isFocused
                        },
                    // Secondary control: filled at rest, no stroke. Selected keeps its fill when focused; the ring carries focus.
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.ControlContainer,
                        focusedContainerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceAccent,
                        contentColor = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary,
                        focusedContentColor = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
                    ),
                    shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                    border = selectableFocusBorder(BrowseShapes.Control),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = chipHorizontalPadding.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (showSelectedCheck && selected) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    modifier = Modifier.padding(end = LocalAppSpacing.current.xs).size(16.dp)
                                )
                            }
                            Text(text = chip.label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            chip.count?.let { count ->
                                Text(
                                    text = count.toString(),
                                    style = LocalAppTypeTokens.current.labelNumeric,
                                    modifier = Modifier.padding(start = LocalAppSpacing.current.sm)
                                )
                            }
                        }
                        chip.supportingText?.takeIf { it.isNotBlank() }?.let {
                            Text(text = it, style = supportingTextStyle, color = if (selected || wasFocused) Color.Unspecified else BrowseColors.TextSecondary, maxLines = supportingTextMaxLines, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
