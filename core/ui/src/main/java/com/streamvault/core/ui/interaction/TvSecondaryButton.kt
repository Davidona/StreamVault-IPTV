package com.streamvault.core.ui.interaction

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ButtonDefaults
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.design.LocalBrowseVisuals

private val DefaultButtonShape = RoundedCornerShape(8.dp)

@Composable
private fun buttonPalette(): AppPalette =
    if (LocalBrowseVisuals.current) BrowseColors.current else AppColors.current

/**
 * Secondary action: filled `surfaceElevated` container, `textPrimary` label, no stroke at rest.
 * Focus swaps to `surfaceAccent` and adds the shared focus ring, so it stays visually below
 * the primary button.
 */
@Composable
fun TvSecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 7.dp),
    minHeight: Dp = 44.dp,
    shape: RoundedCornerShape? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val palette = buttonPalette()
    val resolvedShape = shape ?: if (LocalBrowseVisuals.current) BrowseShapes.Control else DefaultButtonShape
    TvButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = minHeight),
        enabled = enabled,
        shape = ButtonDefaults.shape(resolvedShape),
        colors = ButtonDefaults.colors(
            containerColor = palette.surfaceElevated,
            contentColor = palette.textPrimary,
            focusedContainerColor = palette.surfaceAccent,
            focusedContentColor = palette.textPrimary,
            disabledContainerColor = palette.surfaceElevated,
            disabledContentColor = palette.textDisabled,
        ),
        border = ButtonDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, palette.focus),
                shape = resolvedShape,
            ),
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.035f, pressedScale = 0.98f),
        contentPadding = contentPadding,
        content = phoneCenteredButtonContent(contentPadding, minHeight, content),
    )
}

/** Tertiary action: text only (transparent container at rest) with the shared focus ring. */
@Composable
fun TvTertiaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 7.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val palette = buttonPalette()
    val shape = if (LocalBrowseVisuals.current) BrowseShapes.Control else DefaultButtonShape
    TvButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        enabled = enabled,
        shape = ButtonDefaults.shape(shape),
        colors = ButtonDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = palette.textSecondary,
            focusedContainerColor = palette.surfaceAccent,
            focusedContentColor = palette.textPrimary,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = palette.textDisabled,
        ),
        border = ButtonDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, palette.focus),
                shape = shape,
            ),
        ),
        scale = ButtonDefaults.scale(focusedScale = 1.035f, pressedScale = 0.98f),
        contentPadding = contentPadding,
        content = content,
    )
}
