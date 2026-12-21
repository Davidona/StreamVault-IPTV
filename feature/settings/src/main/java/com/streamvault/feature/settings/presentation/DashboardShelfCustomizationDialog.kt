package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.core.ui.theme.Primary
import com.streamvault.domain.model.AppHomeDashboardShelf

@Composable
fun DashboardShelfCustomizationDialog(
    currentShelves: List<AppHomeDashboardShelf>,
    onDismiss: () -> Unit,
    onSave: (List<AppHomeDashboardShelf>) -> Unit
) {
    var draftShelves by remember(currentShelves) {
        mutableStateOf(AppHomeDashboardShelf.normalizeForStorage(currentShelves))
    }
    val enabledShelves = remember(draftShelves) {
        AppHomeDashboardShelf.normalizeForStorage(draftShelves)
    }
    val availableShelves = remember(enabledShelves) {
        AppHomeDashboardShelf.catalogOrder.filterNot { it in enabledShelves }
    }

    PremiumDialog(
        title = stringResource(R.string.settings_home_dashboard_dialog_title),
        subtitle = stringResource(R.string.settings_home_dashboard_dialog_subtitle),
        onDismissRequest = onDismiss,
        widthFraction = 0.62f,
        bodyHeightFraction = 0.72f,
        content = {
            DashboardShelfSectionTitle(stringResource(R.string.settings_home_dashboard_enabled_section))
            if (enabledShelves.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_home_dashboard_enabled_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
            enabledShelves.forEachIndexed { index, shelf ->
                DashboardShelfCustomizationRow(
                    shelf = shelf,
                    isEnabled = true,
                    canMoveUp = index > 0,
                    canMoveDown = index < enabledShelves.lastIndex,
                    onPrimaryAction = {
                        draftShelves = enabledShelves.filterNot { it == shelf }
                    },
                    onMoveUp = {
                        draftShelves = enabledShelves.toMutableList().also { items ->
                            items[index] = items[index - 1]
                            items[index - 1] = shelf
                        }
                    },
                    onMoveDown = {
                        draftShelves = enabledShelves.toMutableList().also { items ->
                            items[index] = items[index + 1]
                            items[index + 1] = shelf
                        }
                    }
                )
            }

            DashboardShelfSectionTitle(
                text = stringResource(R.string.settings_home_dashboard_available_section),
                modifier = Modifier.padding(top = 12.dp)
            )
            availableShelves.forEach { shelf ->
                DashboardShelfCustomizationRow(
                    shelf = shelf,
                    isEnabled = false,
                    canMoveUp = false,
                    canMoveDown = false,
                    onPrimaryAction = {
                        draftShelves = enabledShelves + shelf
                    },
                    onMoveUp = {},
                    onMoveDown = {}
                )
            }
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_cancel),
                onClick = onDismiss
            )
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_reset),
                onClick = { draftShelves = AppHomeDashboardShelf.defaultOrder }
            )
            PremiumDialogFooterButton(
                label = stringResource(R.string.action_save_order),
                emphasized = true,
                onClick = { onSave(enabledShelves) }
            )
        }
    )
}

@Composable
private fun DashboardShelfSectionTitle(
    text: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = OnSurface,
        modifier = modifier.padding(bottom = 8.dp)
    )
}

@Composable
private fun DashboardShelfCustomizationRow(
    shelf: AppHomeDashboardShelf,
    isEnabled: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onPrimaryAction: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    if (currentAppLayout().isPhone) {
        Box(modifier = Modifier.padding(bottom = 10.dp)) {
            PhoneReorderRow(
                title = stringResource(shelf.labelResId()),
                status = stringResource(
                    if (isEnabled) R.string.settings_top_navigation_visible
                    else R.string.settings_top_navigation_hidden
                ),
                actionLabel = stringResource(
                    if (isEnabled) R.string.settings_home_dashboard_remove
                    else R.string.settings_home_dashboard_add
                ),
                actionSelected = false,
                actionEnabled = true,
                onAction = onPrimaryAction,
                showMoveButtons = isEnabled,
                canMoveUp = canMoveUp,
                canMoveDown = canMoveDown,
                onMoveUp = onMoveUp,
                onMoveDown = onMoveDown
            )
        }
        return
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .background(com.streamvault.core.ui.theme.SurfaceElevated, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = stringResource(shelf.labelResId()),
                    style = MaterialTheme.typography.titleSmall,
                    color = OnSurface
                )
                Text(
                    text = stringResource(
                        if (isEnabled) R.string.settings_top_navigation_visible
                        else R.string.settings_top_navigation_hidden
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isEnabled) Primary else TextSecondary
                )
            }
            DashboardShelfActionChip(
                label = stringResource(
                    if (isEnabled) R.string.settings_home_dashboard_remove
                    else R.string.settings_home_dashboard_add
                ),
                emphasized = isEnabled,
                onClick = onPrimaryAction
            )
            if (isEnabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvButton(enabled = canMoveUp, onClick = onMoveUp) {
                        Text(stringResource(R.string.settings_top_navigation_move_up))
                    }
                    TvButton(enabled = canMoveDown, onClick = onMoveDown) {
                        Text(stringResource(R.string.settings_top_navigation_move_down))
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardShelfActionChip(
    label: String,
    emphasized: Boolean,
    onClick: () -> Unit
) {
    TvClickableSurface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (emphasized) Primary.copy(alpha = 0.16f) else com.streamvault.core.ui.theme.SurfaceElevated,
            focusedContainerColor = if (emphasized) Primary.copy(alpha = 0.24f) else com.streamvault.core.ui.theme.SurfaceHighlight,
            contentColor = OnSurface,
            focusedContentColor = OnSurface
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(1.dp, com.streamvault.core.ui.design.AppColors.Divider),
                shape = RoundedCornerShape(12.dp)
            ),
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, com.streamvault.core.ui.theme.FocusBorder),
                shape = RoundedCornerShape(12.dp)
            )
        )
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        )
    }
}

@Composable
private fun AppHomeDashboardShelf.labelResId(): Int = when (this) {
    AppHomeDashboardShelf.FAVORITE_CHANNELS -> R.string.dashboard_favorite_channels
    AppHomeDashboardShelf.RECENT_CHANNELS -> R.string.dashboard_recent_channels
    AppHomeDashboardShelf.LIVE_SHORTCUTS -> R.string.dashboard_live_shortcuts
    AppHomeDashboardShelf.CONTINUE_WATCHING -> R.string.dashboard_continue_watching
    AppHomeDashboardShelf.RECENT_MOVIES -> R.string.dashboard_recent_movies
    AppHomeDashboardShelf.RECENT_SERIES -> R.string.dashboard_recent_series
    AppHomeDashboardShelf.PINNED_CATEGORIES -> R.string.dashboard_pinned_categories
    AppHomeDashboardShelf.FAVORITE_MOVIES -> R.string.dashboard_favorite_movies
    AppHomeDashboardShelf.FAVORITE_SERIES -> R.string.dashboard_favorite_series
    AppHomeDashboardShelf.TRAKT_WATCHLIST_MOVIES -> R.string.dashboard_trakt_watchlist_movies
    AppHomeDashboardShelf.TRAKT_WATCHLIST_SERIES -> R.string.dashboard_trakt_watchlist_series
    AppHomeDashboardShelf.CONTINUE_WATCHING_MOVIES -> R.string.dashboard_continue_watching_movies
    AppHomeDashboardShelf.CONTINUE_WATCHING_SERIES -> R.string.dashboard_continue_watching_series
    AppHomeDashboardShelf.TOP_RATED_MOVIES -> R.string.dashboard_top_rated_movies
    AppHomeDashboardShelf.RECOMMENDED_MOVIES -> R.string.dashboard_recommended_movies
}
