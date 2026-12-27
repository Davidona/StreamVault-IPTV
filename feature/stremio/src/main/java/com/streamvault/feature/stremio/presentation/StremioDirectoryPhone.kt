package com.streamvault.feature.stremio.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browsePanel
import com.streamvault.domain.model.stremio.stremioConfigureUrl
import com.streamvault.feature.stremio.R

/**
 * Add-on directory on a phone: back bar, source chips and a column of cards. Add and Configure are 48dp secondary
 * buttons; an installed add-on shows a check with its status.
 */
@Composable
internal fun StremioDirectoryPhone(
    state: StremioDirectoryState,
    openFailed: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onSelectSource: (String) -> Unit,
    onInstall: (String) -> Unit,
    onConfigure: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val shellGutter = LocalPhoneContentGutter.current
    Column(modifier.fillMaxSize().padding(horizontal = stremioPhoneInnerGutter()), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        StremioPhoneBackBar(
            backDescription = stringResource(R.string.stremio_browse),
            onBack = onBack,
            title = stringResource(R.string.stremio_discover),
        ) {
            StremioPhoneIconButton(
                icon = Icons.Filled.Refresh,
                contentDescription = stringResource(R.string.stremio_refresh),
                onClick = onRefresh,
            )
        }
        FocusSafeLazyRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            edgeGutterStart = shellGutter,
            edgeGutterEnd = shellGutter,
            fadeWidth = 0.dp,
        ) {
            items(state.sources, key = { it.key }) { source ->
                StremioPhoneChip(
                    label = source.name,
                    selected = source.key == state.selectedKey,
                    onClick = { onSelectSource(source.key) },
                )
            }
        }
        if (state.failed || openFailed) StremioPhoneMessage(stringResource(R.string.stremio_error_generic), error = true)
        when {
            state.loading && state.entries.isEmpty() -> StremioPhoneCenteredState(Modifier.weight(1f)) {
                CircularProgressIndicator(color = BrowseColors.Brand)
            }
            state.failed && state.entries.isEmpty() -> StremioPhoneCenteredState(Modifier.weight(1f)) {
                StremioPhoneSecondaryButton(label = stringResource(R.string.stremio_retry), onClick = onRetry)
            }
            state.entries.isEmpty() -> StremioPhoneCenteredState(Modifier.weight(1f)) {
                StremioPhoneStateText(stringResource(R.string.stremio_empty_catalog))
            }
            else -> FocusSafeLazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                items(state.entries, key = { it.transportUrl }) { entry ->
                    val installed = entry.transportUrl in state.installedUrls
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .browsePanel(BrowseShapes.Panel)
                            .padding(spacing.md),
                        verticalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        Text(
                            entry.manifest.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = BrowseColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        entry.manifest.description?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = BrowseColors.TextSecondary,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        StremioPhoneSecondaryButton(
                            label = stringResource(
                                if (installed) R.string.stremio_status_installed else R.string.stremio_add
                            ),
                            onClick = { onInstall(entry.transportUrl) },
                            enabled = !installed && !entry.manifest.behaviorHints.configurationRequired,
                            leadingIcon = if (installed) Icons.Filled.Check else Icons.Filled.Add,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (entry.manifest.behaviorHints.configurable || entry.manifest.behaviorHints.configurationRequired) {
                            StremioPhoneSecondaryButton(
                                label = stringResource(R.string.stremio_configure),
                                onClick = { onConfigure(stremioConfigureUrl(entry.transportUrl)) },
                                leadingIcon = Icons.Filled.Settings,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}
