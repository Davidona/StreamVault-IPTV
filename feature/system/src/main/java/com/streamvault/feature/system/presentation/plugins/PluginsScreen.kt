@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.streamvault.feature.system.presentation.plugins

import androidx.compose.ui.res.pluralStringResource
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.FocusSafeLazyVerticalGrid
import com.streamvault.core.ui.design.scrollListToTopOnFocus
import com.streamvault.core.ui.layout.AdaptiveRow
import com.streamvault.core.ui.layout.currentAppLayout

import androidx.compose.foundation.layout.FlowRow

import com.streamvault.core.ui.layout.isPortraitLayout

import com.streamvault.core.ui.design.browsePanel
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.navigation.AppDestination
import com.streamvault.feature.system.api.InstalledStreamVaultPlugin
import com.streamvault.feature.system.api.PluginConfigurationAction
import com.streamvault.feature.system.api.PluginConfigurationField
import com.streamvault.feature.system.api.PluginConfigurationSection
import com.streamvault.feature.system.api.StreamVaultPluginContract
import com.streamvault.feature.system.api.owner
import com.streamvault.feature.system.api.toBundleSafeKey
import com.streamvault.feature.system.api.SystemScaffoldContent
import com.streamvault.feature.system.R
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.components.shell.ExtensionsEmptyState
import com.streamvault.core.ui.components.shell.ExtensionsSectionTabs
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.design.BrowseFocusSpec as FocusSpec
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.design.focusRingButtonBorder
import com.streamvault.core.ui.design.secondaryButtonColors
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.components.TvOutlinedTextField
import com.streamvault.core.ui.components.tvOutlinedFieldColors

@Composable
fun PluginsScreen(
    scaffold: SystemScaffoldContent,
    onNavigateToStremioAddons: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: PluginsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingDeactivation by remember { mutableStateOf<InstalledStreamVaultPlugin?>(null) }
    // Google Play build: plugins are discovered among already installed apps; the host never
    // downloads or installs plugin APKs (see docs/PLAY-STORE-RELEASE.md).
    val actions = PluginsActions(
        onRefreshPlugins = viewModel::refreshPlugins,
        onSetPluginEnabled = { plugin, enabled ->
            if (!enabled && deactivationDeletesData(plugin)) {
                pendingDeactivation = plugin
            } else {
                viewModel.setPluginEnabled(plugin, enabled)
            }
        },
        onOpenPluginConfiguration = viewModel::openPluginConfiguration,
        onClosePluginConfiguration = viewModel::closePluginConfiguration,
        onRefreshPluginConfiguration = viewModel::refreshPluginConfiguration,
        onSavePluginConfiguration = viewModel::savePluginConfiguration,
        onUpdateConfigurationValue = viewModel::updateConfigurationValue,
        onRunConfigurationAction = viewModel::runConfigurationAction,
        onClearMessage = viewModel::clearMessage,
    )
    LaunchedEffect(uiState.userMessage) {
        uiState.userMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            actions.onClearMessage()
        }
    }

    PluginsContent(
        uiState = uiState,
        scaffold = scaffold,
        onNavigateToStremioAddons = onNavigateToStremioAddons,
        actions = actions,
        modifier = modifier,
        snackbarHostState = snackbarHostState
    )

    pendingDeactivation?.let { plugin ->
        PluginDeactivateDialog(
            pluginName = plugin.displayName,
            onConfirm = {
                pendingDeactivation = null
                viewModel.setPluginEnabled(plugin, false)
            },
            onDismiss = { pendingDeactivation = null }
        )
    }
}

/** Deactivating a plugin that supplies a provider deletes that provider and everything saved under it. */
internal fun deactivationDeletesData(plugin: InstalledStreamVaultPlugin): Boolean =
    plugin.manifest.hasCapability(StreamVaultPluginContract.CAPABILITY_PROVIDER_M3U)

@Composable
private fun PluginDeactivateDialog(
    pluginName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    PremiumDialog(
        title = stringResource(R.string.plugins_deactivate_title, pluginName),
        onDismissRequest = onDismiss,
        widthFraction = 0.44f,
        bodyHeightFraction = 0.22f,
        content = {
            Text(
                text = stringResource(R.string.plugins_deactivate_message),
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextSecondary
            )
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_cancel),
                onClick = onDismiss
            )
            PremiumDialogFooterButton(
                label = stringResource(R.string.plugins_deactivate_confirm),
                onClick = onConfirm,
                destructive = true,
                emphasized = true
            )
        }
    )
}

internal data class PluginsActions(
    val onRefreshPlugins: () -> Unit,
    val onSetPluginEnabled: (InstalledStreamVaultPlugin, Boolean) -> Unit,
    val onOpenPluginConfiguration: (InstalledStreamVaultPlugin) -> Unit,
    val onClosePluginConfiguration: () -> Unit,
    val onRefreshPluginConfiguration: () -> Unit,
    val onSavePluginConfiguration: () -> Unit,
    val onUpdateConfigurationValue: (String, String) -> Unit,
    val onRunConfigurationAction: (PluginConfigurationAction) -> Unit,
    val onClearMessage: () -> Unit,
)

@Composable
internal fun PluginsContent(
    uiState: PluginsUiState,
    scaffold: SystemScaffoldContent,
    onNavigateToStremioAddons: () -> Unit = {},
    actions: PluginsActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState? = null,
) {
    var expandedPluginKey by rememberSaveable { mutableStateOf<String?>(null) }
    scaffold(
        AppDestination.Plugins,
        stringResource(R.string.extensions_title),
        null,
        true,
        false
    ) {
      if (currentAppLayout().isPhone) {
        PluginsPhoneContent(
            uiState = uiState,
            onNavigateToStremioAddons = onNavigateToStremioAddons,
            actions = actions,
            modifier = modifier.weight(1f)
        )
      } else {
        Column(
            modifier = modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val configuration = uiState.configuration
            if (configuration != null) {
                PluginConfigurationPanel(
                    configuration = configuration,
                    onBack = actions.onClosePluginConfiguration,
                    onRefresh = actions.onRefreshPluginConfiguration,
                    onSave = actions.onSavePluginConfiguration,
                    onValueChange = actions.onUpdateConfigurationValue,
                    onRunAction = actions.onRunConfigurationAction
                )
            } else {
                AdaptiveRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ExtensionsSectionTabs(
                        selectedIndex = 0,
                        pluginsLabel = stringResource(R.string.extensions_tab_plugins),
                        stremioAddonsLabel = stringResource(R.string.extensions_tab_stremio_addons),
                        onTabSelected = { if (it == 1) onNavigateToStremioAddons() }
                    )
                    if (!isPortraitLayout()) Spacer(Modifier.weight(1f))
                    PluginButton(onClick = actions.onRefreshPlugins, enabled = !uiState.isLoading) {
                        Text(stringResource(R.string.plugins_refresh))
                    }
                }


                when {
                    uiState.isLoading && uiState.plugins.isEmpty() -> Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.material3.CircularProgressIndicator(color = AppColors.Brand)
                    }
                    uiState.plugins.isEmpty() -> {
                        ExtensionsEmptyState(
                            title = stringResource(R.string.plugins_empty_title),
                            description = stringResource(R.string.plugins_empty_description),
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }
                    else -> {
                        Text(
                            pluralStringResource(R.plurals.plugins_installed_count, uiState.plugins.size, uiState.plugins.size),
                            style = MaterialTheme.typography.titleSmall, color = AppColors.TextSecondary
                        )
                        uiState.providerSources.takeIf { it.isNotEmpty() }?.let { sources ->
                            Text(
                                text = pluralStringResource(R.plurals.plugins_provider_sources_count, sources.size, sources.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = AppColors.TextTertiary
                            )
                        }
                        uiState.syncProgress?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                color = AppColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        FocusSafeLazyVerticalGrid(
                            columns = GridCells.Adaptive(400.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(FocusOverflowPadding),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            gridItems(uiState.plugins, key = { it.owner.toBundleSafeKey() }) { plugin ->
                                PluginCard(
                                    plugin = plugin,
                                    busy = uiState.activePluginOwner == plugin.owner,
                                    expanded = expandedPluginKey == plugin.owner.toBundleSafeKey(),
                                    onToggleDetails = {
                                        val key = plugin.owner.toBundleSafeKey()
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
      }
        snackbarHostState?.let { hostState ->
            SnackbarHost(hostState = hostState)
        }
    }
}

private enum class PluginButtonTone {
    Primary,
    Secondary
}

@Composable
private fun PluginButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: PluginButtonTone = PluginButtonTone.Secondary,
    content: @Composable RowScope.() -> Unit
) {
    val shape = RoundedCornerShape(8.dp)
    val colors = when (tone) {
        PluginButtonTone.Primary -> browsePrimaryButtonColors()
        PluginButtonTone.Secondary -> secondaryButtonColors()
    }

    TvButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        enabled = enabled,
        shape = ButtonDefaults.shape(shape),
        colors = colors,
        border = focusRingButtonBorder(shape),
        scale = ButtonDefaults.scale(focusedScale = FocusSpec.FocusedScale),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = 20.dp,
            vertical = 7.dp
        ),
        content = content
    )
}

@Composable
private fun PluginCard(
    plugin: InstalledStreamVaultPlugin,
    busy: Boolean,
    expanded: Boolean,
    onToggleDetails: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onOpenConfiguration: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .browsePanel()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = plugin.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = AppColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = plugin.manifest.description.ifBlank { plugin.packageName },
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextSecondary,
                    maxLines = 1,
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
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            plugin.manifest.capabilities.forEach { capability ->
                StatusPill(
                    label = capability,
                    containerColor = AppColors.BrandMuted,
                    contentColor = AppColors.TextSecondary
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PluginButton(onClick = onToggleDetails) {
                Text(stringResource(if (expanded) R.string.plugins_hide_details else R.string.plugins_details))
            }
            if (plugin.manifest.canConfigure) {
                PluginButton(enabled = !busy, onClick = onOpenConfiguration) {
                    Text(stringResource(R.string.plugins_configure))
                }
            }
        }
        if (expanded) {
            val version = plugin.manifest.versionName.ifBlank { "unknown" }
            val details = listOf("${plugin.packageName} · v$version", plugin.statusLabel, plugin.lastMessage)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            Text(
                text = details,
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PluginConfigurationPanel(
    configuration: ActivePluginConfiguration,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSave: () -> Unit,
    onValueChange: (String, String) -> Unit,
    onRunAction: (PluginConfigurationAction) -> Unit
) {
    val busy = configuration.isSaving || configuration.runningActionId != null
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PluginConfigurationHeader(
            configuration = configuration,
            busy = busy,
            onBack = onBack,
            onRefresh = onRefresh,
            onSave = onSave
        )

        val listState = rememberLazyListState()
        FocusSafeLazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            configuration.schema.sections.forEachIndexed { index, section ->
                item(key = section.id) {
                    PluginConfigurationSectionCard(
                        section = section,
                        configuration = configuration,
                        busy = busy,
                        onValueChange = onValueChange,
                        // The card title sits above its first field; entering the first card from below must
                        // scroll that title back into view (rule 28).
                        modifier = if (index == 0) Modifier.scrollListToTopOnFocus(listState) else Modifier
                    )
                }
            }

            if (configuration.schema.actions.isNotEmpty()) {
                item {
                    PluginConfigurationActions(
                        actions = configuration.schema.actions,
                        runningActionId = configuration.runningActionId,
                        busy = configuration.isSaving,
                        onRunAction = onRunAction
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(20.dp)) }
        }
    }
}

@Composable
private fun PluginConfigurationHeader(
    configuration: ActivePluginConfiguration,
    busy: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSave: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .browsePanel()
            .padding(14.dp),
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
                    text = configuration.plugin.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = AppColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                configuration.schema.title
                    .takeIf { it.isNotBlank() && it != configuration.plugin.displayName }
                    ?.let { title ->
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodySmall,
                            color = AppColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                val description = configuration.schema.description
                    .ifBlank { configuration.plugin.manifest.description }
                if (description.isNotBlank()) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PluginButton(enabled = !busy, onClick = onBack) { Text(stringResource(R.string.plugins_back_to_plugins)) }
                PluginButton(enabled = !busy, onClick = onRefresh) { Text(stringResource(R.string.plugins_refresh_configuration)) }
                PluginButton(
                    enabled = !busy && configuration.isDirty,
                    onClick = onSave,
                    tone = PluginButtonTone.Primary
                ) { Text(stringResource(R.string.plugins_save_configuration)) }
            }
        }
        if (configuration.validationErrors.isNotEmpty()) {
            Text(
                text = stringResource(R.string.plugins_settings_need_attention),
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.Live
            )
        }
    }
}

@Composable
private fun PluginConfigurationSectionCard(
    section: PluginConfigurationSection,
    configuration: ActivePluginConfiguration,
    busy: Boolean,
    onValueChange: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .browsePanel()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = section.title,
                style = MaterialTheme.typography.titleSmall,
                color = AppColors.TextPrimary
            )
            if (section.description.isNotBlank()) {
                Text(
                    text = section.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextSecondary
                )
            }
        }

        section.fields.forEach { field ->
            PluginConfigurationFieldRow(
                field = field,
                value = configuration.draftValues[field.key].orEmpty(),
                error = configuration.validationErrors[field.key],
                busy = busy,
                onValueChange = { onValueChange(field.key, it) }
            )
        }
    }
}

@Composable
private fun PluginConfigurationFieldRow(
    field: PluginConfigurationField,
    value: String,
    error: String?,
    busy: Boolean,
    onValueChange: (String) -> Unit
) {
    when (field.type) {
        PluginConfigurationField.TYPE_INFO -> PluginConfigurationInfoField(field, value)
        PluginConfigurationField.TYPE_BOOLEAN -> PluginConfigurationBooleanField(field, value, busy, onValueChange)
        PluginConfigurationField.TYPE_SELECT -> PluginConfigurationSelectField(field, value, busy, onValueChange)
        else -> PluginConfigurationTextField(field, value, error, busy, onValueChange)
    }
}

@Composable
private fun PluginConfigurationInfoField(field: PluginConfigurationField, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = field.label,
            style = MaterialTheme.typography.bodySmall,
            color = AppColors.TextTertiary
        )
        Text(
            text = value.ifBlank { field.placeholder.ifBlank { "-" } },
            style = MaterialTheme.typography.bodyMedium,
            color = AppColors.TextPrimary
        )
        if (field.description.isNotBlank()) {
            Text(
                text = field.description,
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextSecondary
            )
        }
    }
}

@Composable
private fun PluginConfigurationBooleanField(
    field: PluginConfigurationField,
    value: String,
    busy: Boolean,
    onValueChange: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .browsePanel()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = field.label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (field.readOnly) AppColors.TextSecondary else AppColors.TextPrimary
            )
            if (field.description.isNotBlank()) {
                Text(
                    text = field.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextTertiary
                )
            }
        }
        Switch(
            checked = value.equals("true", ignoreCase = true),
            enabled = !busy && !field.readOnly,
            onCheckedChange = { onValueChange(it.toString()) }
        )
    }
}

@Composable
private fun PluginConfigurationSelectField(
    field: PluginConfigurationField,
    value: String,
    busy: Boolean,
    onValueChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = field.label,
            style = MaterialTheme.typography.bodyMedium,
            color = AppColors.TextPrimary
        )
        if (field.description.isNotBlank()) {
            Text(
                text = field.description,
                style = MaterialTheme.typography.bodySmall,
                color = AppColors.TextSecondary
            )
        }
        FocusSafeLazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(field.options) { option ->
                PluginButton(
                    enabled = !busy && !field.readOnly,
                    onClick = { onValueChange(option.value) }
                ) {
                    if (option.value == value) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 8.dp).size(16.dp)
                        )
                    }
                    Text(
                        text = option.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
internal fun PluginConfigurationTextField(
    field: PluginConfigurationField,
    value: String,
    error: String?,
    busy: Boolean,
    onValueChange: (String) -> Unit
) {
    val singleLine = field.type != PluginConfigurationField.TYPE_TEXTAREA
    TvOutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (singleLine) Modifier else Modifier.heightIn(min = 96.dp)),
        enabled = !busy && !field.readOnly,
        readOnly = field.readOnly,
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 5,
        label = { androidx.compose.material3.Text(field.label) },
        placeholder = {
            if (field.placeholder.isNotBlank()) {
                androidx.compose.material3.Text(field.placeholder)
            }
        },
        isError = error != null,
        supportingText = {
            val helper = error ?: field.description.takeIf { it.isNotBlank() }
            if (helper != null) {
                androidx.compose.material3.Text(helper)
            }
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = when (field.type) {
                PluginConfigurationField.TYPE_NUMBER -> KeyboardType.Number
                PluginConfigurationField.TYPE_URL -> KeyboardType.Uri
                else -> KeyboardType.Text
            }
        ),
        visualTransformation = if (field.secret || field.type == PluginConfigurationField.TYPE_PASSWORD) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        colors = { containerFocused -> tvOutlinedFieldColors(containerFocused) }
    )
}

@Composable
private fun PluginConfigurationActions(
    actions: List<PluginConfigurationAction>,
    runningActionId: String?,
    busy: Boolean,
    onRunAction: (PluginConfigurationAction) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .browsePanel()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = stringResource(R.string.plugins_actions_title),
            style = MaterialTheme.typography.titleSmall,
            color = AppColors.TextPrimary
        )
        FocusSafeLazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(actions) { action ->
                PluginButton(
                    enabled = !busy && runningActionId == null,
                    onClick = { onRunAction(action) },
                    modifier = Modifier.widthIn(min = 120.dp)
                ) {
                    Text(
                        text = if (runningActionId == action.id) "${action.label}..." else action.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
