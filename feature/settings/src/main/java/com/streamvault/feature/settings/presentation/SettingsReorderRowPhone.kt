package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.feature.settings.R

/** Touch target of the move buttons and of the action button on a phone. */
private val TouchTarget = 48.dp

/** Size of the glyph inside a 48dp icon button. */
private val IconGlyphSize = 24.dp

/** Size of the check shown in a selected action button. */
private val CheckSize = 18.dp

/**
 * Phone version of one row of the two reorder dialogs. The television row puts the title, a state button and two
 * text move buttons side by side, which leaves the title about 50dp on a 360dp screen. Here the title and the two
 * 48dp move arrows share the first line and the 48dp action button takes the second, full width.
 */
@Composable
internal fun PhoneReorderRow(
    title: String,
    status: String,
    actionLabel: String,
    actionSelected: Boolean,
    actionEnabled: Boolean,
    onAction: () -> Unit,
    showMoveButtons: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.SurfaceElevated, RoundedCornerShape(16.dp))
            .padding(horizontal = spacing.sm, vertical = spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(start = spacing.xxs),
                verticalArrangement = Arrangement.spacedBy(spacing.xxs)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = AppColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                // The state is a word here as well as the button's fill below.
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (showMoveButtons) {
                TvIconButton(
                    onClick = onMoveUp,
                    enabled = canMoveUp,
                    modifier = Modifier.size(TouchTarget)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = stringResource(R.string.settings_top_navigation_move_up),
                        modifier = Modifier.size(IconGlyphSize)
                    )
                }
                TvIconButton(
                    onClick = onMoveDown,
                    enabled = canMoveDown,
                    modifier = Modifier.size(TouchTarget)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.settings_top_navigation_move_down),
                        modifier = Modifier.size(IconGlyphSize)
                    )
                }
            }
        }
        val container = if (actionSelected) AppColors.SelectedContainer else AppColors.ControlContainer
        val ink = if (actionSelected) AppColors.OnSelectedContainer else AppColors.TextPrimary
        TvClickableSurface(
            onClick = onAction,
            enabled = actionEnabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget),
            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = container,
                contentColor = ink,
                focusedContainerColor = container,
                focusedContentColor = ink,
            ),
            border = selectableFocusBorder(BrowseShapes.Control)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = TouchTarget)
                    .padding(horizontal = spacing.md),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (actionSelected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(CheckSize),
                        tint = ink
                    )
                }
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
