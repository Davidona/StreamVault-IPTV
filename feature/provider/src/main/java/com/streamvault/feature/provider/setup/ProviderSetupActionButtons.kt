package com.streamvault.feature.provider.setup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.design.browse.FocusBorder
import com.streamvault.core.ui.design.browse.OnBackground
import com.streamvault.core.ui.design.BrowseFocusSpec
import com.streamvault.core.ui.design.browse.Primary
import com.streamvault.core.ui.design.browse.SurfaceHighlight
import com.streamvault.core.ui.design.browse.TextPrimary
import androidx.compose.foundation.layout.height
import com.streamvault.core.ui.layout.currentAppLayout
import androidx.compose.ui.Alignment
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Glow
import androidx.compose.ui.unit.dp

/**
 * The one primary action of a setup form (Login, Add, Save, Connect): filled brand container.
 * Every other action on the screen uses [SmallActionButton] (secondary).
 */
@Composable
internal fun ActionButton(
    text: String,
    isLoading: Boolean = false,
    onClick: () -> Unit
) {
    ProviderActionButton(
        text = text,
        height = 52.dp,
        isPrimary = true,
        isLoading = isLoading,
        onClick = onClick
    )
}

/** Secondary action: filled surfaceElevated container, textPrimary label, no stroke at rest. */
@Composable
internal fun SmallActionButton(
    text: String,
    isLoading: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    ProviderActionButton(
        text = text,
        height = 40.dp,
        isPrimary = false,
        isLoading = isLoading,
        selected = selected,
        onClick = onClick
    )
}

@Composable
private fun ProviderActionButton(
    text: String,
    height: androidx.compose.ui.unit.Dp,
    isPrimary: Boolean,
    isLoading: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    TvClickableSurface(
        onClick = onClick,
        enabled = !isLoading,
        modifier = androidx.compose.ui.Modifier
            .fillMaxWidth()
            // Phone: the 40dp secondary button grows to the 48dp touch target.
            .height(if (currentAppLayout().isPhone) maxOf(height, 48.dp) else height),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = when {
                isLoading -> SurfaceHighlight
                isPrimary -> Primary
                else -> BrowseColors.ControlContainer
            },
            focusedContainerColor = when {
                isLoading -> SurfaceHighlight
                isPrimary -> Primary
                else -> SurfaceHighlight
            }
        ),
        // Ring plus scale: a focused primary keeps its brand fill (rule 16), so the fill cannot carry focus.
        scale = ClickableSurfaceDefaults.scale(focusedScale = BrowseFocusSpec.FocusedScale),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow.None),
        border = ClickableSurfaceDefaults.border(
            border = Border.None,
            focusedBorder = Border(BorderStroke(3.dp, FocusBorder))
        )
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = OnBackground.copy(alpha = 0.6f)
                )
            } else {
                val contentColor = if (isPrimary) BrowseColors.OnPrimary else TextPrimary
                // The check is an icon, not a glyph in the string, so it mirrors with the layout direction (RTL).
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selected) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp), tint = contentColor)
                    }
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor
                    )
                }
            }
        }
    }
}
