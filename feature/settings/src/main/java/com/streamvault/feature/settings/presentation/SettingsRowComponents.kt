package com.streamvault.feature.settings.presentation

import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.shell.KindPill
import com.streamvault.core.ui.components.dialogs.PremiumDialogActionButton
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.core.ui.theme.Primary
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.LocalAppSpacing

/** One focus and activation target shared by touch, keyboard, and remote controls. */
@Composable
internal fun SettingsActionSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    overview: Boolean = false,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit
) {
    val colors = SettingsDesignTokens.colors(AppColors.current)
    val shape = if (overview) RoundedCornerShape(SettingsDesignTokens.groupRadius) else SettingsDetailShapes.Row
    TvClickableSurface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (overview) colors.groupSurface else AppColors.current.surfaceElevated,
            focusedContainerColor = colors.focusedSurface,
            pressedContainerColor = colors.focusedSurface,
            disabledContainerColor = colors.groupSurface.copy(alpha = 0.58f)
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = androidx.tv.material3.Border(
                androidx.compose.foundation.BorderStroke(SettingsDesignTokens.focusStroke, colors.focusOutline),
                shape = shape
            )
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        content = content
    )
}

@Composable
public fun SettingsRow(label: String, value: String, modifier: Modifier = Modifier) {
    val colors = SettingsDesignTokens.colors(AppColors.current)
    Column(modifier.fillMaxWidth().settingsDetailPanel().heightIn(min = SettingsDesignTokens.simpleRowMinHeight)
        .padding(horizontal = SettingsDesignTokens.space16, vertical = SettingsDesignTokens.space12),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.secondaryText)
        Text(value, style = MaterialTheme.typography.titleSmall, color = colors.primaryText)
    }
}

@Composable
public fun ClickableSettingsRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    indent: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val colors = SettingsDesignTokens.colors(AppColors.current)
    SettingsActionSurface(onClick = onClick, enabled = enabled, modifier = modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compactValue = value.isNotBlank() && value.length <= 28 &&
                !value.contains('\n') && maxWidth >= 520.dp
            val valueMaxWidth = maxWidth * 0.4f
            Row(
                Modifier.fillMaxWidth().heightIn(min = SettingsDesignTokens.explanatoryRowMinHeight)
                    .padding(
                        start = SettingsDesignTokens.space16 + indent,
                        end = SettingsDesignTokens.space16,
                        top = SettingsDesignTokens.space8,
                        bottom = SettingsDesignTokens.space8,
                    ),
                horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space16),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(label, style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (enabled) colors.primaryText else colors.disabledText)
                    if (value.isNotBlank() && !compactValue) {
                        Text(value, style = MaterialTheme.typography.bodySmall,
                            color = if (enabled) colors.secondaryText else colors.disabledText)
                    }
                }
                if (compactValue) {
                    Text(value, style = MaterialTheme.typography.labelLarge,
                        color = if (enabled) colors.primaryText else colors.disabledText,
                        modifier = Modifier.widthIn(max = valueMaxWidth)
                            .background(AppColors.current.surfaceElevated, SettingsDetailShapes.Control)
                            .padding(horizontal = 12.dp, vertical = 8.dp))
                }
                androidx.tv.material3.Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = if (enabled) colors.secondaryText else colors.disabledText,
                    modifier = Modifier.size(20.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
public fun SwitchSettingsRow(
    label: String,
    value: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    indent: Dp = 0.dp,
    modifier: Modifier = Modifier,
    badge: String? = null,
) {
    val palette = AppColors.current
    val colors = SettingsDesignTokens.colors(palette)
    val spacing = LocalAppSpacing.current
    SettingsActionSurface(
        onClick = { onCheckedChange(!checked) },
        enabled = enabled,
        modifier = modifier.semantics {
            role = androidx.compose.ui.semantics.Role.Switch
            toggleableState = androidx.compose.ui.state.ToggleableState(checked)
        }
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = SettingsDesignTokens.explanatoryRowMinHeight)
            .padding(start = spacing.md + indent, end = spacing.md,
                top = spacing.xs, bottom = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.md), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                val labelText: @Composable () -> Unit = {
                    Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium,
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                        color = if (enabled) colors.primaryText else colors.disabledText)
                }
                if (badge == null) {
                    labelText()
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        labelText()
                        // bodyMedium is the 14sp step: TV text must be at least 14sp (project rule 20).
                        KindPill(
                            label = badge,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
                        )
                    }
                }
                if (value.isNotBlank()) Text(value, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 5, overflow = TextOverflow.Ellipsis,
                    color = if (enabled) colors.secondaryText else colors.disabledText)
            }
            Switch(checked = checked, onCheckedChange = null, enabled = enabled,
                thumbContent = if (checked) ({
                    androidx.tv.material3.Icon(Icons.Rounded.Check, contentDescription = null,
                        tint = palette.brandStrong, modifier = Modifier.size(14.dp))
                }) else null,
                colors = androidx.compose.material3.SwitchDefaults.colors(
                    checkedTrackColor = palette.brandStrong,
                    checkedThumbColor = palette.canvas,
                    uncheckedTrackColor = palette.textSecondary,
                    uncheckedThumbColor = palette.canvas,
                    uncheckedBorderColor = Color.Transparent,
                    disabledUncheckedBorderColor = Color.Transparent,
                ))
        }
    }
}

@Composable
public fun LiveTvQuickFiltersDialog(
    filters: List<String>,
    onDismiss: () -> Unit,
    onAddFilter: (String) -> Unit,
    onRemoveFilter: (String) -> Unit
) {
    var pendingFilter by rememberSaveable { mutableStateOf("") }

    PremiumDialog(
        title = stringResource(R.string.settings_live_tv_quick_filters_dialog_title),
        subtitle = stringResource(R.string.settings_live_tv_quick_filters_dialog_subtitle),
        onDismissRequest = onDismiss,
        widthFraction = 0.5f,
        content = {
            EpgSourceTextField(
                value = pendingFilter,
                onValueChange = { pendingFilter = it },
                placeholder = stringResource(R.string.settings_live_tv_quick_filters_placeholder)
            )
            PremiumDialogActionButton(
                label = stringResource(R.string.settings_live_tv_quick_filters_add),
                enabled = pendingFilter.isNotBlank(),
                onClick = {
                    onAddFilter(pendingFilter)
                    pendingFilter = ""
                }
            )
            if (filters.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_live_tv_quick_filters_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            } else {
                Text(
                    text = stringResource(R.string.settings_live_tv_quick_filters_saved),
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
                FocusSafeLazyColumn(
                    modifier = Modifier.heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filters, key = { it }) { filter ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(com.streamvault.core.ui.theme.SurfaceElevated, RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = filter,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = OnSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                TvButton(onClick = { onRemoveFilter(filter) }) {
                                    Text(stringResource(R.string.settings_live_tv_quick_filters_remove))
                                }
                            }
                        }
                    }
                }
            }
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_cancel),
                onClick = onDismiss
            )
        }
    )
}

public fun formatLiveTvQuickFiltersValue(filters: List<String>, context: android.content.Context): String {
    if (filters.isEmpty()) {
        return context.getString(R.string.settings_live_tv_quick_filters_none)
    }
    return context.resources.getQuantityString(
        R.plurals.settings_live_tv_quick_filters_count,
        filters.size,
        filters.size
    )
}
