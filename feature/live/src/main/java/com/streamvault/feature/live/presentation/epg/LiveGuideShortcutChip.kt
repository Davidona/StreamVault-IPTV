package com.streamvault.feature.live.presentation.epg

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.interaction.TvTertiaryButton

/**
 * Guide action chip. Secondary by default (filled `surfaceElevated`, no stroke at rest); [tertiary]
 * renders text only for dismissive actions such as Cancel. A selected chip adds a check icon so the
 * state never relies on colour alone.
 */
@Composable
fun LiveGuideShortcutChip(
    modifier: Modifier = Modifier,
    label: String,
    onClick: () -> Unit,
    isSelected: Boolean = false,
    tertiary: Boolean = false
) {
    val spacing = LocalAppSpacing.current
    val padding = PaddingValues(horizontal = spacing.sm, vertical = spacing.xs)
    val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        ChipLabel(label = label, isSelected = isSelected)
    }
    if (tertiary) {
        TvTertiaryButton(onClick = onClick, modifier = modifier, contentPadding = padding, content = content)
    } else {
        TvSecondaryButton(onClick = onClick, modifier = modifier, contentPadding = padding, content = content)
    }
}

@Composable
private fun ChipLabel(label: String, isSelected: Boolean) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs / 2),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isSelected) {
            Icon(imageVector = Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
        }
        Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
