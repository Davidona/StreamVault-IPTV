package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.domain.settings.SettingsSyncSection
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.theme.ErrorColor
import com.streamvault.core.ui.theme.OnBackground
import com.streamvault.core.ui.theme.OnSurfaceDim
import com.streamvault.core.ui.theme.Primary
import com.streamvault.core.ui.theme.Secondary
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.core.ui.theme.Surface
import com.streamvault.core.ui.theme.SurfaceHighlight
import com.streamvault.domain.model.ProviderType

@Composable
public fun ProviderM3uOptionsPanel(
    m3uVodClassificationEnabled: Boolean,
    isSyncing: Boolean,
    onToggleM3uVodClassification: (Boolean) -> Unit,
    onRefreshM3uClassification: () -> Unit,
    classificationModifier: Modifier = Modifier,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsDetailPanel()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_m3u_vod_classification_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = OnBackground
                )
                Text(
                    text = stringResource(R.string.settings_m3u_vod_classification_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceDim
                )
            }
            Switch(
                checked = m3uVodClassificationEnabled,
                onCheckedChange = onToggleM3uVodClassification,
                modifier = classificationModifier,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TvClickableSurface(
                onClick = onRefreshM3uClassification,
                enabled = !isSyncing,
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(6.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Primary.copy(alpha = 0.15f),
                    focusedContainerColor = Primary.copy(alpha = 0.3f)
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
            ) {
                Text(
                    text = stringResource(R.string.settings_m3u_vod_classification_refresh),
                    style = MaterialTheme.typography.labelMedium,
                    color = Primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }
    }
}

@Composable
public fun ProviderSyncWarningsPanel(
    providerType: ProviderType,
    syncWarnings: List<SettingsSyncWarning>,
    isSyncing: Boolean,
    onRetryWarningAction: (ProviderWarningAction) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val actionable = syncWarnings.filterNot { it.isNotice }
    val notices = syncWarnings.filter { it.isNotice }
    val hasEpgWarning = actionable.any { it.section == SettingsSyncSection.EPG }
    val hasMoviesWarning = actionable.any { it.section == SettingsSyncSection.MOVIES }
    val hasSeriesWarning = actionable.any { it.section == SettingsSyncSection.SERIES }

    if (actionable.isNotEmpty()) {
        Text(
            text = stringResource(R.string.settings_provider_warnings, actionable.take(3).joinToString(", ") { it.format(context) }),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }
    notices.distinct().take(3).forEach { notice ->
        Text(
            text = notice.format(context),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (hasEpgWarning) {
            ProviderWarningRetryButton(
                label = stringResource(R.string.settings_retry_epg),
                isSyncing = isSyncing,
                onClick = { onRetryWarningAction(ProviderWarningAction.EPG) }
            )
        }
        if (hasMoviesWarning) {
            ProviderWarningRetryButton(
                label = stringResource(R.string.settings_retry_movies),
                isSyncing = isSyncing,
                onClick = { onRetryWarningAction(ProviderWarningAction.MOVIES) }
            )
        }
        if (hasSeriesWarning && providerType == ProviderType.XTREAM_CODES) {
            ProviderWarningRetryButton(
                label = stringResource(R.string.settings_retry_series),
                isSyncing = isSyncing,
                onClick = { onRetryWarningAction(ProviderWarningAction.SERIES) }
            )
        }
    }
}

@Composable
private fun ProviderWarningRetryButton(
    label: String,
    isSyncing: Boolean,
    onClick: () -> Unit
) {
    TvClickableSurface(
        onClick = onClick,
        enabled = !isSyncing,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(6.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Secondary.copy(alpha = 0.16f),
            focusedContainerColor = Secondary.copy(alpha = 0.35f)
        )
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Secondary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        )
    }
}

@Composable
public fun ProviderActionButtons(
    isActive: Boolean,
    isSyncing: Boolean,
    liveOnboardingIncomplete: Boolean,
    onConnect: () -> Unit,
    onRefresh: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onParentalControl: () -> Unit,
    targetItemId: String? = null,
    targetFocusModifier: Modifier = Modifier,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!isActive) {
            ProviderActionButton(
                label = when {
                    liveOnboardingIncomplete && isSyncing -> stringResource(R.string.settings_syncing_btn)
                    liveOnboardingIncomplete -> stringResource(R.string.settings_sync_btn)
                    else -> stringResource(R.string.settings_connect)
                },
                accent = Primary,
                filled = true,
                contentColor = com.streamvault.core.ui.theme.OnPrimary,
                onClick = if (liveOnboardingIncomplete) onRefresh else onConnect,
                modifier = if (targetItemId == "sources.sync") targetFocusModifier else Modifier,
            )
        } else {
            ProviderActionButton(
                label = if (isSyncing) stringResource(R.string.settings_syncing_btn) else stringResource(R.string.settings_sync_btn),
                accent = Primary,
                onClick = onRefresh,
                modifier = if (targetItemId == "sources.sync") targetFocusModifier else Modifier,
            )
        }

        ProviderActionButton(
            label = stringResource(R.string.settings_edit),
            accent = Secondary,
            onClick = onEdit,
            modifier = if (targetItemId == "sources.edit") targetFocusModifier else Modifier,
        )

        if (isActive) {
            ProviderActionButton(
                label = stringResource(R.string.settings_provider_category_controls_action),
                accent = Primary,
                onClick = onParentalControl
            )
        }

        ProviderActionButton(
            label = stringResource(R.string.settings_delete),
            accent = ErrorColor,
            onClick = onDelete,
            modifier = if (targetItemId == "sources.delete") targetFocusModifier else Modifier,
        )
    }
}

@Composable
private fun ProviderActionButton(
    label: String,
    accent: Color,
    onClick: () -> Unit,
    filled: Boolean = false,
    contentColor: Color = accent,
    modifier: Modifier = Modifier,
) {
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(SettingsDetailShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (filled) accent else accent.copy(alpha = 0.12f),
            focusedContainerColor = accent,
            contentColor = contentColor,
            focusedContentColor = com.streamvault.core.ui.design.contentOnColor(accent)
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, com.streamvault.core.ui.theme.FocusBorder),
                shape = SettingsDetailShapes.Control
            )
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier
                .widthIn(min = 0.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp)
        )
    }
}
