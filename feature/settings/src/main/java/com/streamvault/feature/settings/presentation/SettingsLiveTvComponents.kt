package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.secondarySurfaceColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.domain.model.LiveTvChannelMode
import com.streamvault.domain.model.LiveTvQuickFilterVisibilityMode
import com.streamvault.core.ui.theme.OnBackground

private val ParentalActionShape = RoundedCornerShape(6.dp)

// Live (error red) and Brand fall under 4.5:1 on the panel start corner in ocean and vintage, so the status uses the
// warning and brand-strong roles. The label text still carries the state, not the color alone.
internal fun protectionStatusColor(level: Int): Color =
    if (level == 0) AppColors.Warning else AppColors.BrandStrong

@Composable
public fun ParentalControlCard(
    level: Int,
    hasParentalPin: Boolean,
    hasActiveProvider: Boolean,
    onChangeLevel: () -> Unit,
    onChangePin: () -> Unit,
    onRemovePin: () -> Unit,
    onNewRecoveryCode: () -> Unit,
    firstActionModifier: Modifier = Modifier,
    secondActionModifier: Modifier = Modifier,
) {
    val phone = currentAppLayout().isPhone
    val spacing = LocalAppSpacing.current
    // 16dp above and below a 16sp line makes the 48dp touch target on a phone.
    val actionVerticalPadding = if (phone) 16.dp else 10.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsDetailPanel()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = if (phone) Modifier.weight(1f).padding(end = 12.dp) else Modifier) {
                Text(stringResource(R.string.settings_protection_level), style = MaterialTheme.typography.bodyLarge, color = OnBackground)
                Text(
                    text = when (level) {
                        0 -> stringResource(R.string.settings_level_off)
                        1 -> stringResource(R.string.settings_level_locked)
                        2 -> stringResource(R.string.settings_level_private)
                        3 -> stringResource(R.string.settings_level_hidden)
                        else -> stringResource(R.string.settings_level_unknown)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = protectionStatusColor(level)
                )
            }

            TvClickableSurface(
                onClick = onChangeLevel,
                modifier = firstActionModifier,
                shape = ClickableSurfaceDefaults.shape(ParentalActionShape),
                colors = secondarySurfaceColors(),
                border = selectableFocusBorder(ParentalActionShape),
                scale = ClickableSurfaceDefaults.scale(focusedScale = FocusSpec.FocusedScale)
            ) {
                Text(
                    text = stringResource(R.string.settings_change),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = actionVerticalPadding)
                )
            }
        }

        HorizontalDivider(color = AppColors.Divider)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.settings_parental_pin), style = MaterialTheme.typography.bodyLarge, color = OnBackground)

            TvClickableSurface(
                onClick = onChangePin,
                modifier = secondActionModifier,
                shape = ClickableSurfaceDefaults.shape(ParentalActionShape),
                colors = secondarySurfaceColors(),
                border = selectableFocusBorder(ParentalActionShape),
                scale = ClickableSurfaceDefaults.scale(focusedScale = FocusSpec.FocusedScale)
            ) {
                Text(
                    text = stringResource(if (hasParentalPin) R.string.settings_change_pin else R.string.settings_set_pin),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = actionVerticalPadding)
                )
            }
        }

        if (hasParentalPin) {
            // Wraps when the two labels of a long translation do not fit on one line of a phone.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(spacing.sm)
            ) {
                TvClickableSurface(
                    onClick = onNewRecoveryCode,
                    shape = ClickableSurfaceDefaults.shape(ParentalActionShape),
                    colors = secondarySurfaceColors(),
                    border = selectableFocusBorder(ParentalActionShape),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = FocusSpec.FocusedScale)
                ) {
                    Text(
                        text = stringResource(R.string.settings_recovery_code),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = actionVerticalPadding)
                    )
                }
                TvClickableSurface(
                    onClick = onRemovePin,
                    shape = ClickableSurfaceDefaults.shape(ParentalActionShape),
                    colors = secondarySurfaceColors(),
                    border = selectableFocusBorder(ParentalActionShape),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = FocusSpec.FocusedScale)
                ) {
                    Text(
                        text = stringResource(R.string.settings_remove_pin),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = actionVerticalPadding)
                    )
                }
            }
        }
    }
}

@Composable
public fun LiveTvChannelModeDialog(
    selectedMode: LiveTvChannelMode,
    onDismiss: () -> Unit,
    onModeSelected: (LiveTvChannelMode) -> Unit
) {
    SettingsSingleChoiceDialog(
        title = stringResource(R.string.settings_live_tv_channel_mode),
        subtitle = stringResource(R.string.settings_live_tv_channel_mode_subtitle),
        onDismiss = onDismiss,
    ) {
        LiveTvChannelMode.entries.forEach { mode ->
            SettingsChoiceOption(
                label = stringResource(mode.labelResId()),
                description = stringResource(mode.descriptionResId()),
                selected = mode == selectedMode,
                onSelect = { onModeSelected(mode) },
            )
        }
    }
}

@Composable
public fun LiveTvQuickFilterVisibilityDialog(
    selectedMode: LiveTvQuickFilterVisibilityMode,
    onDismiss: () -> Unit,
    onModeSelected: (LiveTvQuickFilterVisibilityMode) -> Unit
) {
    SettingsSingleChoiceDialog(
        title = stringResource(R.string.settings_live_tv_quick_filter_visibility),
        subtitle = stringResource(R.string.settings_live_tv_quick_filter_visibility_subtitle),
        onDismiss = onDismiss,
    ) {
        LiveTvQuickFilterVisibilityMode.entries.forEach { mode ->
            SettingsChoiceOption(
                label = stringResource(mode.labelResId()),
                description = stringResource(mode.descriptionResId()),
                selected = mode == selectedMode,
                onSelect = { onModeSelected(mode) },
            )
        }
    }
}
