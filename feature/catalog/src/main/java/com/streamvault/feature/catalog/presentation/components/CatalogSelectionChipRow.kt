package com.streamvault.feature.catalog.presentation.components

import com.streamvault.core.ui.design.shellHorizontalInset
import com.streamvault.core.ui.design.LocalAppSpacing
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Color
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.streamvault.core.ui.design.ActiveRowTarget
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.enterOnActiveItem
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.browse.OnSurfaceDim
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.interaction.rememberTvInteractionSounds

data class SelectionChip(
    val key: String,
    val label: String,
    val supportingText: String? = null
)

data class ChipRowItem(
    val key: String,
    val label: String,
    val supportingText: String? = null,
    val onClick: () -> Unit
)

@Composable
fun ChipRowSection(
    chips: List<ChipRowItem>,
    selectedKey: String?,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    headerHorizontalPadding: Int = 24,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp),
    chipHorizontalPadding: Int = 16,
    supportingTextStyle: TextStyle = MaterialTheme.typography.bodySmall,
    supportingTextMaxLines: Int = Int.MAX_VALUE,
    firstItemFocusRequester: FocusRequester? = null,
    // Horizontal padding the shell puts around the screen; the row grows into it so cards slide off the screen edge.
    edgeGutter: Dp = LocalAppSpacing.current.shellHorizontalInset,
    verticalPadding: PaddingValues = PaddingValues(vertical = 6.dp)
) {
    if (chips.isEmpty()) return
    val sounds = rememberTvInteractionSounds()
    val listState = rememberLazyListState()
    // Entering the row lands on the selected chip (focus landing rule).
    val selectedIndex = chips.indexOfFirst { it.key == selectedKey }
    val selectedRequester = remember { FocusRequester() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(verticalPadding)
            .suppressParentVerticalScroll()
    ) {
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
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            edgeGutterStart = edgeGutter,
            edgeGutterEnd = edgeGutter
        ) {
            itemsIndexed(
                items = chips,
                key = { _, chip -> chip.key },
                contentType = { _, _ -> "selection_chip" }
            ) { index, chip ->
                val isSelected = chip.key == selectedKey
                var wasFocused by remember(chip.key) { mutableStateOf(false) }
                val ownRequester = remember(chip.key) { FocusRequester() }
                val focusRequester = if (isSelected) selectedRequester else ownRequester
                Surface(
                    onClick = {
                        sounds.playSelect()
                        chip.onClick()
                    },
                    modifier = Modifier
                        .then(
                            if (index == 0 && firstItemFocusRequester != null) {
                                Modifier.focusRequester(firstItemFocusRequester)
                            } else {
                                Modifier
                            }
                        )
                        .focusRequester(focusRequester)
                        .mouseClickable(
                            focusRequester = focusRequester,
                            onClick = {
                                sounds.playSelect()
                                chip.onClick()
                            }
                        )
                        .onFocusChanged {
                            if (it.isFocused && !wasFocused) {
                                sounds.playNavigate()
                            }
                            wasFocused = it.isFocused
                        }
                        .semantics(mergeDescendants = true) { selected = isSelected },
                    // Secondary control: filled at rest, no stroke. Selected keeps its fill when focused; the ring carries focus.
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (isSelected) BrowseColors.SelectedContainer else BrowseColors.ControlContainer,
                        focusedContainerColor = if (isSelected) BrowseColors.SelectedContainer else BrowseColors.SurfaceAccent,
                        contentColor = if (isSelected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary,
                        focusedContentColor = if (isSelected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
                    ),
                    shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                    border = selectableFocusBorder(BrowseShapes.Control),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = chipHorizontalPadding.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = chip.label,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        chip.supportingText?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                text = it,
                                style = supportingTextStyle,
                                color = if (isSelected || wasFocused) Color.Unspecified else BrowseColors.TextSecondary,
                                maxLines = supportingTextMaxLines,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SelectionChipRow(
    title: String,
    chips: List<SelectionChip>,
    selectedKey: String?,
    onChipSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp)
) {
    ChipRowSection(
        title = title,
        subtitle = subtitle,
        chips = chips.map { chip ->
            ChipRowItem(
                key = chip.key,
                label = chip.label,
                supportingText = chip.supportingText,
                onClick = { onChipSelected(chip.key) }
            )
        },
        selectedKey = selectedKey,
        modifier = modifier,
        contentPadding = contentPadding
    )
}

