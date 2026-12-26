@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.streamvault.feature.stremio.presentation

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.components.shell.ExtensionsEmptyState
import com.streamvault.core.ui.components.shell.ExtensionsSectionTabs
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.LocalAppTypeTokens
import com.streamvault.core.ui.design.browsePanel
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.domain.model.stremio.StremioResourceKind
import com.streamvault.domain.model.stremio.stremioConfigureUrl
import com.streamvault.feature.stremio.R

private val LogoSize = 46.dp
private val ArrowSize = 24.dp
private val BrowseIconSize = 32.dp

/**
 * The add-on manager on a phone: one column of full-width 48dp controls. The phone itself never shows the QR pairing
 * panel (it would pair a second device with this one), so nothing here starts a pairing session.
 */
@Composable
internal fun AddonsPhoneBody(
    state: AddonsViewModel.UiState,
    viewModel: AddonsViewModel,
    onNavigateToPlugins: () -> Unit,
    onOpenBrowse: () -> Unit,
    onOpenDirectory: () -> Unit,
    onOpenAccount: () -> Unit,
    onRemove: (AddonsViewModel.AddonEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    Column(modifier.fillMaxSize().padding(horizontal = stremioPhoneInnerGutter()), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        ExtensionsSectionTabs(
            selectedIndex = 1,
            pluginsLabel = stringResource(R.string.extensions_tab_plugins),
            stremioAddonsLabel = stringResource(R.string.extensions_tab_stremio_addons),
            onTabSelected = { selectedIndex -> if (selectedIndex == 0) onNavigateToPlugins() }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs), modifier = Modifier.fillMaxWidth()) {
            StremioPhoneSecondaryButton(
                label = stringResource(R.string.stremio_discover),
                onClick = onOpenDirectory,
                modifier = Modifier.weight(1f),
            )
            StremioPhoneSecondaryButton(
                label = stringResource(R.string.stremio_account),
                onClick = onOpenAccount,
                modifier = Modifier.weight(1f),
            )
        }
        state.errorMessage?.let { message -> MessageBanner(message = message, onClick = viewModel::consumeError) }
        state.statusMessageRes?.let { messageRes ->
            MessageBanner(message = stringResource(messageRes), onClick = viewModel::consumeStatusMessage)
        }
        when {
            state.loading && state.addons.isEmpty() -> StremioPhoneCenteredState(Modifier.weight(1f)) {
                CircularProgressIndicator(color = BrowseColors.Brand)
            }
            state.addons.isEmpty() -> ExtensionsEmptyState(
                title = stringResource(R.string.stremio_empty_title),
                description = stringResource(R.string.stremio_empty_description),
                modifier = Modifier.weight(1f),
                action = {
                    StremioPhonePrimaryButton(
                        label = stringResource(R.string.stremio_add),
                        onClick = viewModel::showInstallDialog,
                        leadingIcon = Icons.Filled.Add,
                    )
                }
            )
            else -> FocusSafeLazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                item(key = "browse") { BrowsePanelPhone(onOpenBrowse) }
                item(key = "installed-header") {
                    // The count and the button share a line when both fit; on a narrow phone the button drops to the
                    // next line instead of squeezing the count into an ellipsis.
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        Text(
                            pluralStringResource(R.plurals.stremio_installed_count, state.addons.size, state.addons.size),
                            modifier = Modifier.align(Alignment.CenterVertically),
                            style = MaterialTheme.typography.titleSmall,
                            color = BrowseColors.TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        StremioPhoneSecondaryButton(
                            label = stringResource(R.string.stremio_add),
                            onClick = viewModel::showInstallDialog,
                            leadingIcon = Icons.Filled.Add,
                        )
                    }
                }
                itemsIndexed(items = state.addons, key = { _, entry -> entry.addon.id }) { index, entry ->
                    AddonCardPhone(
                        entry = entry,
                        expanded = state.expandedAddonId == entry.addon.id,
                        refreshing = state.refreshingAddonId == entry.addon.id,
                        busy = entry.addon.id in state.busyAddonIds,
                        canMoveUp = index > 0,
                        canMoveDown = index < state.addons.lastIndex,
                        onEnabledChange = { enabled -> viewModel.setEnabled(entry, enabled) },
                        onMoveUp = { viewModel.moveAddon(entry, -1) },
                        onMoveDown = { viewModel.moveAddon(entry, 1) },
                        onToggleExpanded = { viewModel.toggleExpanded(entry.addon.id) },
                        onCatalogEnabledChange = { catalogKey, enabled ->
                            viewModel.setCatalogEnabled(entry, catalogKey, enabled)
                        },
                        onRefresh = { viewModel.refreshAddon(entry) },
                        onRemove = { onRemove(entry) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BrowsePanelPhone(onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Panel),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = StremioPhoneRowMinHeight)
                .background(Brush.horizontalGradient(listOf(BrowseColors.BrandMuted, BrowseColors.SurfaceEmphasis)))
                .padding(horizontal = spacing.md, vertical = spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Movie,
                contentDescription = null,
                tint = BrowseColors.BrandStrong,
                modifier = Modifier.size(BrowseIconSize),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                Text(
                    stringResource(R.string.stremio_browse_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = BrowseColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.stremio_browse_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = BrowseColors.BrandStrong,
                modifier = Modifier.size(ArrowSize),
            )
        }
    }
}

@Composable
private fun AddonCardPhone(
    entry: AddonsViewModel.AddonEntry,
    expanded: Boolean,
    refreshing: Boolean,
    busy: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggleExpanded: () -> Unit,
    onCatalogEnabledChange: (String, Boolean) -> Unit,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val uriHandler = LocalUriHandler.current
    var openFailed by remember { mutableStateOf(false) }
    val addon = entry.addon
    val manifest = entry.manifest
    val hasStreams = manifest?.resources?.any { it.kind == StremioResourceKind.STREAM } == true
    val hasSubtitles = manifest?.resources?.any { it.kind == StremioResourceKind.SUBTITLES } == true
    Column(
        modifier = Modifier.fillMaxWidth().browsePanel(BrowseShapes.Panel).padding(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(LogoSize).clip(BrowseShapes.Artwork).background(BrowseColors.SurfaceEmphasis),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = addon.name.take(1).uppercase(),
                    style = MaterialTheme.typography.titleMedium,
                    color = BrowseColors.BrandStrong,
                )
                manifest?.logo?.takeIf(String::isNotBlank)?.let { logo ->
                    AsyncImage(
                        model = logo,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                Text(
                    text = addon.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = BrowseColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    val pillStyle = LocalAppTypeTokens.current.labelReadable
                    if (entry.catalogs.isNotEmpty()) StatusPill(label = stringResource(R.string.stremio_catalogs_capability), textStyle = pillStyle)
                    if (hasStreams) StatusPill(label = stringResource(R.string.stremio_streams_capability), textStyle = pillStyle)
                    if (hasSubtitles) StatusPill(label = stringResource(R.string.stremio_subtitles_capability), textStyle = pillStyle)
                }
            }
            Switch(
                checked = addon.enabled,
                onCheckedChange = onEnabledChange,
                enabled = !busy,
                colors = stremioSwitchColors(),
            )
        }
        StremioPhoneSecondaryButton(
            label = stringResource(if (expanded) R.string.stremio_hide_details else R.string.stremio_details),
            onClick = onToggleExpanded,
            leadingIcon = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            modifier = Modifier.fillMaxWidth(),
        )
        if (expanded) {
            if (openFailed) StremioPhoneMessage(stringResource(R.string.stremio_error_generic), error = true)
            if (manifest?.behaviorHints?.configurable == true) {
                StremioPhoneSecondaryButton(
                    label = stringResource(R.string.stremio_configure),
                    onClick = {
                        val url = stremioConfigureUrl(addon.installUrl)
                        openFailed = url == null || runCatching { uriHandler.openUri(url) }.isFailure
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (manifest?.resources?.any { it.kind in setOf(StremioResourceKind.PLAYER, StremioResourceKind.LIBRARY) } == true) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = StremioPhoneTouchTarget),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.stremio_activity),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        color = BrowseColors.TextPrimary,
                    )
                    Switch(
                        checked = addon.catalogSettings["__activity_events"] == true,
                        onCheckedChange = { onCatalogEnabledChange("__activity_events", it) },
                        enabled = !busy,
                        colors = stremioSwitchColors(),
                    )
                }
            }
            Text(
                text = stringResource(
                    R.string.stremio_version_and_server_format,
                    addon.version,
                    stremioAddonOriginLabel(addon.installUrl) ?: stringResource(R.string.stremio_addon_server_unknown)
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            manifest?.description?.takeIf(String::isNotBlank)?.let { description ->
                Text(description, style = MaterialTheme.typography.bodyMedium, color = BrowseColors.TextSecondary)
            }
            if (entry.catalogs.isEmpty()) {
                val capabilityHint = when {
                    hasStreams && hasSubtitles -> R.string.stremio_streams_and_subtitles_only_hint
                    hasStreams -> R.string.stremio_streams_only_hint
                    hasSubtitles -> R.string.stremio_subtitles_only_hint
                    else -> null
                }
                capabilityHint?.let { hint ->
                    Text(
                        text = stringResource(hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = BrowseColors.TextSecondary,
                    )
                }
            }
            StremioPhoneSecondaryButton(
                label = stringResource(R.string.stremio_refresh_manifest),
                onClick = onRefresh,
                enabled = !refreshing && !busy,
                busy = refreshing,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StremioPhoneIconButton(
                    icon = Icons.Filled.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.stremio_move_up),
                    onClick = onMoveUp,
                    enabled = canMoveUp && !busy,
                )
                StremioPhoneIconButton(
                    icon = Icons.Filled.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.stremio_move_down),
                    onClick = onMoveDown,
                    enabled = canMoveDown && !busy,
                )
                Spacer(Modifier.weight(1f))
                StremioPhoneSecondaryButton(
                    label = stringResource(R.string.stremio_remove),
                    onClick = onRemove,
                    enabled = !busy,
                )
            }
            if (entry.catalogs.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.stremio_catalogs_capability),
                    style = MaterialTheme.typography.titleSmall,
                    color = BrowseColors.TextPrimary,
                )
                entry.catalogs.forEach { catalog ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .browsePanel(BrowseShapes.Control)
                            .heightIn(min = StremioPhoneRowMinHeight)
                            .padding(horizontal = spacing.sm, vertical = spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                            Text(
                                text = catalog.name ?: catalog.id,
                                style = MaterialTheme.typography.bodyLarge,
                                color = BrowseColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${catalog.type.typeName} · ${catalog.id}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = BrowseColors.TextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Switch(
                            checked = addon.isCatalogEnabled(catalog.settingsKey),
                            onCheckedChange = { enabled -> onCatalogEnabledChange(catalog.settingsKey, enabled) },
                            enabled = !busy,
                            colors = stremioSwitchColors(),
                        )
                    }
                }
            }
        }
    }
}
