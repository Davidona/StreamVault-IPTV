package com.streamvault.feature.live.presentation.components

import com.streamvault.core.ui.design.selectableFocusBorder
import androidx.compose.ui.res.stringResource
import com.streamvault.feature.live.R
import com.streamvault.core.ui.design.selectableSurfaceColors
import com.streamvault.core.ui.design.secondarySurfaceColors
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamvault.domain.model.ProviderType
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.design.browse.OnBackground
import com.streamvault.core.ui.design.browse.OnSurfaceDim
import com.streamvault.core.ui.design.browse.TextSecondary
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.ActiveLiveSourceOption

@Composable
fun LiveSourceSwitcher(
    currentSource: ActiveLiveSource?,
    options: List<ActiveLiveSourceOption>,
    onSourceSelected: (ActiveLiveSource) -> Unit,
    initiallyExpanded: Boolean = false,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    noSourceLabel: String = stringResource(R.string.playlist_no_provider),
    selectedLabel: String = stringResource(R.string.label_selected),
    unavailableLabel: String = stringResource(R.string.live_source_unavailable_short)
) {
    var showSourceList by remember { mutableStateOf(initiallyExpanded) }
    var isFocused by remember { mutableStateOf(false) }
    val toggleRequester = remember { FocusRequester() }
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val controlWidth = when {
        compact -> if (screenWidth < 700.dp) 132.dp else 156.dp
        screenWidth < 700.dp -> 180.dp
        else -> 220.dp
    }
    val dropdownWidth = when {
        compact -> if (screenWidth < 700.dp) 200.dp else 240.dp
        screenWidth < 700.dp -> 220.dp
        else -> 300.dp
    }
    val currentOption = options.firstOrNull { it.source == currentSource }
    BackHandler(enabled = showSourceList) { showSourceList = false }

    Box(modifier = modifier) {
        Surface(
            onClick = { showSourceList = !showSourceList },
            modifier = Modifier
                .defaultMinSize(minWidth = controlWidth)
                .focusRequester(toggleRequester)
                .mouseClickable(focusRequester = toggleRequester, onClick = { showSourceList = !showSourceList })
                .onFocusChanged { isFocused = it.isFocused },
            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Artwork),
            colors = secondarySurfaceColors(),
            border = selectableFocusBorder(BrowseShapes.Artwork)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (compact) 5.dp else 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = currentOption?.title ?: noSourceLabel,
                    style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).widthIn(max = if (compact) 180.dp else 280.dp),
                    color = Color.Unspecified
                )
                Icon(imageVector = if (showSourceList) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null)
            }
        }

        if (showSourceList && options.isNotEmpty()) {
            Surface(
                modifier = Modifier.padding(top = if (compact) 38.dp else 46.dp).width(dropdownWidth),
                shape = BrowseShapes.Artwork,
                colors = SurfaceDefaults.colors(containerColor = SurfaceElevated)
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    options.forEach { option ->
                        LiveSourceItem(
                            option = option,
                            isSelected = option.source == currentSource,
                            onClick = { onSourceSelected(option.source); showSourceList = false },
                            selectedLabel = selectedLabel,
                            unavailableLabel = unavailableLabel
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveSourceItem(
    option: ActiveLiveSourceOption,
    isSelected: Boolean,
    onClick: () -> Unit,
    selectedLabel: String,
    unavailableLabel: String
) {
    var isFocused by remember { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    val subtitle = option.subtitle?.takeIf { it.isNotBlank() } ?: stringResource(
        when (option.providerType) {
            ProviderType.M3U -> R.string.epg_source_m3u_playlist
            ProviderType.XTREAM_CODES -> R.string.epg_source_xtream
            ProviderType.STALKER_PORTAL -> R.string.epg_source_stalker
            // Null means a combined profile; other types are not offered as live sources.
            else -> R.string.epg_source_combined_m3u
        }
    )
    val rowShape = RoundedCornerShape(4.dp)
    // Selected rows use the tonal selected pair (rule 10: the label text already names the state). Secondary text
    // follows the row fill: tertiary is only readable on the elevated panel, not on the selected or focused fills.
    val primaryInk = if (isSelected) BrowseColors.OnSelectedContainer else OnBackground
    val secondaryInk = when {
        isSelected -> BrowseColors.OnSelectedContainer
        isFocused -> TextSecondary
        else -> OnSurfaceDim
    }
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().focusRequester(requester).mouseClickable(focusRequester = requester, onClick = onClick).onFocusChanged { isFocused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(rowShape),
        colors = selectableSurfaceColors(selected = isSelected),
        // No focus scale: the panel clips a scaled row, which cuts the ring on the left and right.
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = selectableFocusBorder(rowShape)
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = option.title, style = MaterialTheme.typography.bodyMedium, color = primaryInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = secondaryInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(text = when { isSelected -> selectedLabel; !option.isEnabled -> unavailableLabel; else -> "" }, style = MaterialTheme.typography.bodyMedium, color = secondaryInk)
        }
    }
}
