package com.streamvault.feature.provider.setup

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import com.streamvault.core.ui.design.BrowseColors

/** Label colour on a selectable row: onSelectedContainer when selected, textPrimary otherwise. */
@Composable
internal fun optionInk(selected: Boolean): Color =
    if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary

/** Helper-text colour on a selectable row: onSelectedContainer when selected, textSecondary otherwise. */
@Composable
internal fun optionInkDim(selected: Boolean): Color =
    if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextSecondary

/**
 * Check mark shown on a selected option, so selection is never conveyed by colour alone (rule 10).
 * The label next to it carries the accessibility text; the icon itself is decorative.
 */
@Composable
internal fun SelectedCheckIcon(modifier: Modifier = Modifier) {
    Icon(
        imageVector = Icons.Default.Check,
        contentDescription = null,
        modifier = modifier,
        tint = BrowseColors.OnSelectedContainer
    )
}

/**
 * Colours for an expander or toggle row: filled surfaceElevated container, textPrimary content, no stroke.
 * The state itself is shown by the row's own switch or "show/hide" label, never by colour alone.
 */
@Composable
internal fun rowSurfaceColors() = ClickableSurfaceDefaults.colors(
    containerColor = BrowseColors.SurfaceElevated,
    contentColor = BrowseColors.TextPrimary,
    focusedContainerColor = BrowseColors.SurfaceAccent,
    focusedContentColor = BrowseColors.TextPrimary,
)
