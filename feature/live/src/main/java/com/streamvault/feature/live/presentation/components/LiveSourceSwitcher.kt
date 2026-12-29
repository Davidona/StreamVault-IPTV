package com.streamvault.feature.live.presentation.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.initialFocusTarget
import com.streamvault.core.ui.design.browse.OnBackground
import com.streamvault.core.ui.design.browse.OnSurfaceDim
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.core.ui.design.browse.TextSecondary
import com.streamvault.core.ui.design.secondarySurfaceColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.design.selectableSurfaceColors
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.ActiveLiveSourceOption
import com.streamvault.domain.model.ProviderType
import com.streamvault.feature.live.R

/**
 * The Live TV source picker: a control naming the current source, and the list of sources below it while [expanded].
 *
 * The list sits in normal layout flow under the control and takes the full width it is given, so the caller decides
 * what else shares the row: the Categories header hides its other controls while the list is open. Opening moves
 * focus to the current source; picking a source, Back, or moving focus out of the list closes it and focus returns
 * to the control.
 */
@Composable
fun LiveSourceSwitcher(
    currentSource: ActiveLiveSource?,
    options: List<ActiveLiveSourceOption>,
    onSourceSelected: (ActiveLiveSource) -> Unit,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    noSourceLabel: String = stringResource(R.string.playlist_no_provider),
    selectedLabel: String = stringResource(R.string.label_selected),
    unavailableLabel: String = stringResource(R.string.live_source_unavailable_short),
    /** Shows a "Single stream" row after the sources; picking it closes the list and calls this. */
    onSingleStream: (() -> Unit)? = null
) {
    val spacing = LocalAppSpacing.current
    val toggleRequester = remember { FocusRequester() }
    val currentOption = options.firstOrNull { it.source == currentSource }
    val showList = expanded && options.isNotEmpty()
    var containerHasFocus by remember { mutableStateOf(false) }
    var focusedWhileOpen by remember { mutableStateOf(false) }

    fun close() {
        runCatching { toggleRequester.requestFocus() }
        onExpandedChange(false)
    }

    BackHandler(enabled = showList) { close() }

    LaunchedEffect(expanded) { focusedWhileOpen = expanded && containerHasFocus }
    // Close when focus leaves the switcher. Moving focus from the control to a row passes through a moment with no
    // focus inside, so wait a frame: the effect is cancelled and restarted if focus lands back inside.
    LaunchedEffect(expanded, containerHasFocus) {
        if (expanded && focusedWhileOpen && !containerHasFocus) {
            withFrameNanos { }
            onExpandedChange(false)
        }
    }

    Column(
        modifier = modifier.onFocusChanged { state ->
            containerHasFocus = state.hasFocus
            if (state.hasFocus && expanded) focusedWhileOpen = true
        }
    ) {
        Surface(
            onClick = { onExpandedChange(!expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(toggleRequester)
                .mouseClickable(focusRequester = toggleRequester, onClick = { onExpandedChange(!expanded) }),
            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Artwork),
            colors = secondarySurfaceColors(),
            // The library's default 1.1 scale pushes the ring past the panel, which clips it.
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            border = selectableFocusBorder(BrowseShapes.Artwork)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xxs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs)
            ) {
                Text(
                    text = currentOption?.title ?: noSourceLabel,
                    style = MaterialTheme.typography.titleSmall,
                    color = OnBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (showList) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = OnBackground
                )
            }
        }

        if (showList) {
            val focusTarget = options.indexOfFirst { it.source == currentSource }.coerceAtLeast(0)
            // Half the screen at most, so a long list scrolls instead of pushing the categories off screen.
            val maxListHeight = LocalConfiguration.current.screenHeightDp.dp / 2
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = spacing.xs),
                shape = BrowseShapes.Artwork,
                colors = SurfaceDefaults.colors(containerColor = SurfaceElevated)
            ) {
                // Starts scrolled to the current source, so its row is composed when focus is sent to it.
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = focusTarget)
                FocusSafeLazyColumn(
                    // The list bleeds FocusOverflowPadding (spacing.xs) into this padding and pads its rows back in,
                    // so the rows keep their width and the focus ring, drawn outside the row, stays inside the clip.
                    modifier = Modifier
                        .heightIn(max = maxListHeight)
                        .padding(horizontal = spacing.xs),
                    state = listState,
                    contentPadding = PaddingValues(vertical = spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs)
                ) {
                    itemsIndexed(options) { index, option ->
                        LiveSourceItem(
                            option = option,
                            isSelected = option.source == currentSource,
                            onClick = {
                                if (option.source != currentSource) onSourceSelected(option.source)
                                close()
                            },
                            selectedLabel = selectedLabel,
                            unavailableLabel = unavailableLabel,
                            // Lazy rows attach during layout, so focus is sent once the row is placed.
                            modifier = if (index == focusTarget) Modifier.initialFocusTarget(key = Unit, target = "Current live source") else Modifier
                        )
                    }
                    if (onSingleStream != null) item {
                        LiveSingleStreamItem(
                            onClick = {
                                close()
                                onSingleStream()
                            }
                        )
                    }
                }
            }
        }
    }
}

/** The "Single stream" row: same treatment as an unselected source row, with a plus icon. */
@Composable
private fun LiveSingleStreamItem(onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    val requester = remember { FocusRequester() }
    val rowShape = RoundedCornerShape(spacing.xxs)
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(requester)
            .mouseClickable(focusRequester = requester, onClick = onClick),
        shape = ClickableSurfaceDefaults.shape(rowShape),
        colors = selectableSurfaceColors(selected = false),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = selectableFocusBorder(rowShape)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(imageVector = Icons.Default.Add, contentDescription = null, tint = OnBackground)
            Text(
                text = stringResource(R.string.live_source_single_stream),
                style = MaterialTheme.typography.bodyMedium,
                color = OnBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun LiveSourceItem(
    option: ActiveLiveSourceOption,
    isSelected: Boolean,
    onClick: () -> Unit,
    selectedLabel: String,
    unavailableLabel: String,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    var isFocused by remember { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    val rowShape = RoundedCornerShape(spacing.xxs)
    // Selected rows use the tonal selected pair and a check icon (rule 10). Secondary text follows the row fill:
    // tertiary is only readable on the elevated panel, not on the selected or focused fills.
    val primaryInk = if (isSelected) BrowseColors.OnSelectedContainer else OnBackground
    val secondaryInk = when {
        isSelected -> BrowseColors.OnSelectedContainer
        isFocused -> TextSecondary
        else -> OnSurfaceDim
    }
    val typeLabel = stringResource(
        when (option.providerType) {
            ProviderType.XTREAM_CODES -> R.string.epg_source_xtream
            ProviderType.M3U -> if (option.isManagedPlaylist) R.string.live_source_playlist else R.string.epg_source_m3u_playlist
            ProviderType.STALKER_PORTAL -> R.string.epg_source_stalker
            ProviderType.JELLYFIN -> R.string.epg_source_jellyfin
            null -> R.string.epg_source_combined_m3u
        }
    )
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(requester)
            .mouseClickable(focusRequester = requester, onClick = onClick)
            .onFocusChanged { isFocused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(rowShape),
        colors = selectableSurfaceColors(selected = isSelected),
        // No focus scale: the panel clips a scaled row, which cuts the ring on the left and right.
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = selectableFocusBorder(rowShape)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = option.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = primaryInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    Text(
                        text = typeLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = secondaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!option.isEnabled) {
                        Text(
                            text = unavailableLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = secondaryInk,
                            maxLines = 1
                        )
                    }
                }
            }
            if (isSelected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = selectedLabel,
                    tint = primaryInk
                )
            }
        }
    }
}
