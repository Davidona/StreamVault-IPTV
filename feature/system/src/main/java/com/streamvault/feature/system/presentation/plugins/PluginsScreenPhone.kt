@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.streamvault.feature.system.presentation.plugins

import androidx.compose.ui.res.pluralStringResource
import com.streamvault.core.ui.components.phone.PhoneScrollColumn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.shell.ExtensionsSectionTabs
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browsePanel
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.feature.system.R
import com.streamvault.feature.system.api.InstalledStreamVaultPlugin
import com.streamvault.feature.system.api.owner
import com.streamvault.feature.system.api.toBundleSafeKey

/** Touch target of every button and icon button on this screen. */
private val TouchTarget = 48.dp

/** Widest the list grows on a tablet or a wide phone window. */
private val ContentMaxWidth = 720.dp

/**
 * Phone content of the Plugins screen, drawn inside the shell's scaffold: single-column cards, 48dp buttons and the
 * configuration panel in place of the list. The install options are an action sheet; the install URL dialog is the
 * shared [PluginInstallUrlDialog] (a sheet on phones).
 */
@Composable
internal fun PluginsPhoneContent(
    uiState: PluginsUiState,
    onNavigateToStremioAddons: () -> Unit,
    showInstallUrlDialog: Boolean,
    showInstallOptionsDialog: Boolean,
    onShowInstallOptionsDialog: () -> Unit,
    onDismissInstallOptionsDialog: () -> Unit,
    onChooseInstallFromUrl: () -> Unit,
    onShowInstallUrlDialog: () -> Unit,
    onDismissInstallUrlDialog: () -> Unit,
    onInstallFromFile: () -> Unit,
    actions: PluginsActions,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val inner = (spacing.screenGutter - LocalPhoneContentGutter.current).coerceAtLeast(0.dp)
    var expandedPluginKey by rememberSaveable { mutableStateOf<String?>(null) }
    val configuration = uiState.configuration

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            if (configuration != null) {
                PluginConfigurationPhone(
                    configuration = configuration,
                    onBack = actions.onClosePluginConfiguration,
                    onRefresh = actions.onRefreshPluginConfiguration,
                    onSave = actions.onSavePluginConfiguration,
                    onValueChange = actions.onUpdateConfigurationValue,
                    onRunAction = actions.onRunConfigurationAction,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = inner),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs)
                ) {
                    ExtensionsSectionTabs(
                        selectedIndex = 0,
                        pluginsLabel = stringResource(R.string.extensions_tab_plugins),
                        stremioAddonsLabel = stringResource(R.string.extensions_tab_stremio_addons),
                        onTabSelected = { index -> if (index == 1) onNavigateToStremioAddons() },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // The one primary action of the screen.
                        TvButton(
                            onClick = onShowInstallOptionsDialog,
                            modifier = Modifier.weight(1f).heightIn(min = TouchTarget),
                            colors = browsePrimaryButtonColors()
                        ) {
                            Text(
                                text = stringResource(R.string.plugins_add),
                                style = MaterialTheme.typography.labelLarge,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        TvIconButton(
                            onClick = actions.onRefreshPlugins,
                            enabled = !uiState.isLoading,
                            modifier = Modifier.size(TouchTarget)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = stringResource(R.string.plugins_refresh),
                            )
                        }
                    }
                }

                when {
                    uiState.isLoading && uiState.plugins.isEmpty() -> Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = BrowseColors.Brand)
                    }

                    uiState.plugins.isEmpty() -> PluginsEmptyPhone(
                        isInstalling = uiState.isInstalling,
                        onInstallFromUrl = onShowInstallUrlDialog,
                        onInstallFromFile = onInstallFromFile,
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = inner)
                    )

                    else -> FocusSafeLazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(start = inner, end = inner, bottom = spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm)
                    ) {
                        item(key = "summary") {
                            Column(verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                                Text(
                                    text = pluralStringResource(R.plurals.plugins_installed_count, uiState.plugins.size, uiState.plugins.size),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = BrowseColors.TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                uiState.providerSources.takeIf { it.isNotEmpty() }?.let { sources ->
                                    Text(
                                        text = pluralStringResource(R.plurals.plugins_provider_sources_count, sources.size, sources.size),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = BrowseColors.TextSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                uiState.syncProgress?.let {
                                    Text(
                                        text = it,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = BrowseColors.TextPrimary,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        items(
                            uiState.plugins,
                            key = { it.owner.toBundleSafeKey() }
                        ) { plugin ->
                            val key = plugin.owner.toBundleSafeKey()
                            PluginCardPhone(
                                plugin = plugin,
                                busy = uiState.activePluginOwner == plugin.owner,
                                expanded = expandedPluginKey == key,
                                onToggleDetails = {
                                    expandedPluginKey = if (expandedPluginKey == key) null else key
                                },
                                onEnabledChange = { enabled -> actions.onSetPluginEnabled(plugin, enabled) },
                                onOpenConfiguration = { actions.onOpenPluginConfiguration(plugin) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (configuration == null) {
        if (showInstallOptionsDialog) {
            AppActionSheet(
                title = stringResource(R.string.plugins_add),
                subtitle = stringResource(R.string.plugins_install_hint),
                actions = listOf(
                    AppSheetAction(
                        label = stringResource(R.string.plugins_install_url),
                        onClick = onChooseInstallFromUrl,
                    ),
                    AppSheetAction(
                        label = stringResource(R.string.plugins_install_file),
                        onClick = onInstallFromFile,
                    ),
                ),
                onDismissRequest = onDismissInstallOptionsDialog,
            )
        }
        if (showInstallUrlDialog) {
            PluginInstallUrlDialog(
                installUrl = uiState.installUrl,
                isInstalling = uiState.isInstalling,
                onInstallUrlChange = actions.onUpdateInstallUrl,
                onDismiss = onDismissInstallUrlDialog,
                onInstall = actions.onInstallFromUrl
            )
        }
    }
}

@Composable
private fun PluginsEmptyPhone(
    isInstalling: Boolean,
    onInstallFromUrl: () -> Unit,
    onInstallFromFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    Box(modifier = modifier) {
        PhoneScrollColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
            centerWhenShort = true
        ) {
            Text(
                text = stringResource(R.string.plugins_empty_title),
                style = MaterialTheme.typography.titleLarge,
                color = BrowseColors.TextPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.plugins_empty_description),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                textAlign = TextAlign.Center
            )
            TvSecondaryButton(
                onClick = onInstallFromUrl,
                enabled = !isInstalling,
                modifier = Modifier.fillMaxWidth(),
                minHeight = TouchTarget
            ) {
                Text(
                    text = stringResource(R.string.plugins_install_url),
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            TvSecondaryButton(
                onClick = onInstallFromFile,
                enabled = !isInstalling,
                modifier = Modifier.fillMaxWidth(),
                minHeight = TouchTarget
            ) {
                Text(
                    text = stringResource(R.string.plugins_install_file),
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun PluginCardPhone(
    plugin: InstalledStreamVaultPlugin,
    busy: Boolean,
    expanded: Boolean,
    onToggleDetails: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onOpenConfiguration: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .browsePanel()
            .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(spacing.xxs)
            ) {
                Text(
                    text = plugin.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = BrowseColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = plugin.manifest.description.ifBlank { plugin.packageName },
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Switch(
                checked = plugin.enabled,
                enabled = !busy,
                onCheckedChange = onEnabledChange,
                modifier = Modifier.semantics { contentDescription = plugin.displayName }
            )
        }
        if (plugin.manifest.capabilities.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalArrangement = Arrangement.spacedBy(spacing.xs)
            ) {
                plugin.manifest.capabilities.forEach { capability ->
                    StatusPill(
                        label = capability,
                        containerColor = BrowseColors.BrandMuted,
                        contentColor = BrowseColors.TextSecondary,
                        textStyle = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            TvSecondaryButton(
                onClick = onToggleDetails,
                modifier = Modifier.weight(1f),
                minHeight = TouchTarget
            ) {
                Text(
                    text = stringResource(if (expanded) R.string.plugins_hide_details else R.string.plugins_details),
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            if (plugin.manifest.canConfigure) {
                TvSecondaryButton(
                    onClick = onOpenConfiguration,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    minHeight = TouchTarget
                ) {
                    Text(
                        text = stringResource(R.string.plugins_configure),
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        if (expanded) {
            val version = plugin.manifest.versionName.takeIf { it.isNotBlank() }?.let { "v$it" }
            val details = listOfNotNull(
                listOfNotNull(plugin.packageName, version).joinToString(" · "),
                plugin.statusLabel.takeIf { it.isNotBlank() },
                plugin.lastMessage.takeIf { it.isNotBlank() }
            ).joinToString(" · ")
            Text(
                text = details,
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
