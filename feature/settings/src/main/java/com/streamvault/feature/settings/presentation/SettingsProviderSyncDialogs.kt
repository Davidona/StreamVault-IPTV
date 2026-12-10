package com.streamvault.feature.settings.presentation

import com.streamvault.feature.settings.presentation.*

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogActionButton
import com.streamvault.core.ui.components.dialogs.PremiumDialogCheckRow
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType

internal fun availableSyncSelections(provider: Provider): List<ProviderSyncSelection> =
    com.streamvault.domain.sync.ProviderRefreshPlanner.plan(
        type = provider.type, metadata = null,
        settings = com.streamvault.domain.sync.AutomaticSyncSettings(), now = 0L, force = true,
        epgAvailable = com.streamvault.domain.sync.ProviderRefreshPlanner.guideWorkAvailable(
            provider.epgSyncMode,
            provider.guideSourcePolicy
        ),
        unifiedVod = provider.catalogLayout == com.streamvault.domain.model.CatalogLayout.UNIFIED_VOD
    ).sections.map {
        when (it) {
            com.streamvault.domain.sync.RefreshSection.LIVE -> ProviderSyncSelection.TV
            com.streamvault.domain.sync.RefreshSection.MOVIES -> ProviderSyncSelection.MOVIES
            com.streamvault.domain.sync.RefreshSection.SERIES -> ProviderSyncSelection.SERIES
            com.streamvault.domain.sync.RefreshSection.EPG -> ProviderSyncSelection.EPG
        }
    }

@Composable
public fun ProviderSyncOptionsDialog(
    provider: Provider,
    onDismiss: () -> Unit,
    onSelect: (ProviderSyncSelection?) -> Unit
) {
    val syncNowFocusRequester = remember { FocusRequester() }
    PremiumDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_sync_dialog_title, provider.name),
        initialBodyFocusRequester = syncNowFocusRequester,
        content = {
            Text(
                text = stringResource(R.string.settings_sync_dialog_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = OnSurface
            )
            // Sync now is the one primary action; the section rows and Custom Sections are secondary.
            PremiumDialogActionButton(
                label = stringResource(R.string.settings_sync_option_sync_now),
                onClick = { onSelect(ProviderSyncSelection.SYNC_NOW) },
                modifier = Modifier.focusRequester(syncNowFocusRequester),
                emphasized = true
            )
            if (provider.type == ProviderType.XTREAM_CODES) {
                PremiumDialogActionButton(
                    label = stringResource(R.string.settings_sync_option_rebuild_index),
                    onClick = { onSelect(ProviderSyncSelection.REBUILD_INDEX) }
                )
            }
            availableSyncSelections(provider).forEach { option ->
                PremiumDialogActionButton(
                    label = syncSelectionLabel(option),
                    onClick = { onSelect(option) }
                )
            }
            PremiumDialogActionButton(
                label = stringResource(R.string.settings_sync_option_custom),
                onClick = { onSelect(null) }
            )
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_cancel),
                onClick = onDismiss
            )
        }
    )
}

@Composable
public fun ProviderCustomSyncDialog(
    provider: Provider,
    selected: Set<ProviderSyncSelection>,
    onToggle: (ProviderSyncSelection) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    PremiumDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.settings_sync_custom_title, provider.name),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.settings_sync_custom_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = OnSurface
                )
                availableSyncSelections(provider).forEach { option ->
                    PremiumDialogCheckRow(
                        label = syncSelectionLabel(option),
                        checked = option in selected,
                        onToggle = { onToggle(option) }
                    )
                }
            }
        },
        footer = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)
            ) {
                PremiumDialogFooterButton(
                    label = stringResource(R.string.settings_cancel),
                    onClick = onDismiss
                )
                PremiumDialogFooterButton(
                    label = stringResource(R.string.settings_sync_btn),
                    onClick = onConfirm,
                    enabled = selected.isNotEmpty(),
                    emphasized = true
                )
            }
        }
    )
}

@Composable
private fun syncSelectionLabel(selection: ProviderSyncSelection): String = when (selection) {
    ProviderSyncSelection.SYNC_NOW -> stringResource(R.string.settings_sync_option_sync_now)
    ProviderSyncSelection.REBUILD_INDEX -> stringResource(R.string.settings_sync_option_rebuild_index)
    ProviderSyncSelection.TV -> stringResource(R.string.settings_sync_option_tv)
    ProviderSyncSelection.MOVIES -> stringResource(R.string.settings_sync_option_movies)
    ProviderSyncSelection.SERIES -> stringResource(R.string.settings_sync_option_series)
    ProviderSyncSelection.EPG -> stringResource(R.string.settings_sync_option_epg)
}
