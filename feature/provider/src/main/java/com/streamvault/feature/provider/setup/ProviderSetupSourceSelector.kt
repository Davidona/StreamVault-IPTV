package com.streamvault.feature.provider.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.streamvault.feature.provider.R
import androidx.compose.foundation.shape.RoundedCornerShape
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.mouseClickable

internal enum class SourceType { XTREAM, STALKER, M3U_URL, M3U_FILE, JELLYFIN }

@Composable
internal fun SourceTypeTabRow(
    sourceType: SourceType,
    isEditing: Boolean,
    onSelect: (SourceType) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!isEditing || sourceType == SourceType.XTREAM) {
            TabButton(
                text = androidx.compose.ui.res.stringResource(R.string.setup_xtream),
                isSelected = sourceType == SourceType.XTREAM,
                onClick = { if (!isEditing) onSelect(SourceType.XTREAM) }
            )
        }
        if (!isEditing || sourceType == SourceType.STALKER) {
            TabButton(
                text = androidx.compose.ui.res.stringResource(R.string.setup_stalker),
                isSelected = sourceType == SourceType.STALKER,
                onClick = { if (!isEditing) onSelect(SourceType.STALKER) }
            )
        }
        if (!isEditing || sourceType == SourceType.M3U_URL) {
            TabButton(
                text = androidx.compose.ui.res.stringResource(R.string.setup_tab_url),
                isSelected = sourceType == SourceType.M3U_URL,
                onClick = { if (!isEditing) onSelect(SourceType.M3U_URL) }
            )
        }
        if (!isEditing || sourceType == SourceType.M3U_FILE) {
            TabButton(
                text = androidx.compose.ui.res.stringResource(R.string.setup_tab_file),
                isSelected = sourceType == SourceType.M3U_FILE,
                onClick = { if (!isEditing) onSelect(SourceType.M3U_FILE) }
            )
        }
        if (!isEditing || sourceType == SourceType.JELLYFIN) {
            TabButton(
                text = androidx.compose.ui.res.stringResource(R.string.setup_tab_jellyfin),
                isSelected = sourceType == SourceType.JELLYFIN,
                onClick = { if (!isEditing) onSelect(SourceType.JELLYFIN) }
            )
        }
    }
}

@Composable
private fun TabButton(text: String, isSelected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.mouseClickable(onClick = onClick),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isSelected) BrowseColors.SelectedContainer else BrowseColors.SurfaceElevated,
            focusedContainerColor = if (isSelected) BrowseColors.SelectedContainer else BrowseColors.SurfaceAccent,
            contentColor = optionInk(isSelected),
            focusedContentColor = optionInk(isSelected),
        ),
        // No stroke at rest; the selected tab is a tonal fill plus a check mark.
        border = selectableFocusBorder(RoundedCornerShape(10.dp))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelected) SelectedCheckIcon()
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = optionInk(isSelected)
            )
        }
    }
}
