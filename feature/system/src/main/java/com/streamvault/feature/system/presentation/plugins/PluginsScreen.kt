@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.streamvault.feature.system.presentation.plugins

import com.streamvault.core.ui.layout.AdaptiveRow

import com.streamvault.core.ui.layout.isPortraitLayout

import com.streamvault.core.ui.design.browsePanel
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.tv.material3.Border
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.navigation.AppDestination
import com.streamvault.feature.system.api.InstalledStreamVaultPlugin
import com.streamvault.feature.system.api.PluginConfigurationAction
import com.streamvault.feature.system.api.PluginConfigurationField
import com.streamvault.feature.system.api.PluginConfigurationSection
import com.streamvault.feature.system.api.owner
import com.streamvault.feature.system.api.toBundleSafeKey
import com.streamvault.feature.system.api.SystemScaffoldContent
import com.streamvault.feature.system.R
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.components.shell.ExtensionsEmptyState
import com.streamvault.core.ui.components.shell.ExtensionsSectionTabs
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.design.BrowseFocusSpec as FocusSpec
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.design.browse.FocusBorder
import com.streamvault.core.ui.design.browse.OnSurface
import com.streamvault.core.ui.design.browse.Primary

@Composable
fun PluginsScreen(
    scaffold: SystemScaffoldContent,
    onNavigateToStremioAddons: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: PluginsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val actions = PluginsActions(
        onRefreshPlugins = viewModel::refreshPlugins,
        onSetPluginEnabled = viewModel::setPluginEnabled,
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
                            stringResource(R.string.plugins_installed_count, uiState.plugins.size),
                            style = MaterialTheme.typography.titleSmall, color = AppColors.TextSecondary
                        )
                        uiState.providerSources.takeIf { it.isNotEmpty() }?.let { sources ->
                            Text(
                                text = stringResource(R.string.plugins_provider_sources_count, sources.size),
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
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(400.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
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
        PluginButtonTone.Primary -> ButtonDefaults.colors(
            containerColor = Primary,
            contentColor = AppColors.OnPrimary,
            focusedContainerColor = Primary.copy(alpha = 0.88f),
            focusedContentColor = AppColors.OnPrimary,
            disabledContainerColor = AppColors.SurfaceEmphasis.copy(alpha = 0.56f),
            disabledContentColor = AppColors.TextDisabled
        )
        PluginButtonTone.Secondary -> ButtonDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = OnSurface,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedContentColor = OnSurface,
            disabledContainerColor = AppColors.SurfaceEmphasis.copy(alpha = 0.56f),
            disabledContentColor = AppColors.TextDisabled
        )
    }

    TvButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        enabled = enabled,
        shape = ButtonDefaults.shape(shape),
        colors = colors,
        border = ButtonDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, FocusBorder),
                shape = shape
            )
        ),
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
            val details = listOf("${plugin.packageName} Â· v$version", plugin.statusLabel, plugin.lastMessage)
                .filter { it.isNotBlank() }
                .joinToString(" Â· ")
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

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            configuration.schema.sections.forEach { section ->
                item(key = section.id) {
                    PluginConfigurationSectionCard(
                        section = section,
                        configuration = configuration,
                        busy = busy,
                        onValueChange = onValueChange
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
                color = AppColors.Live,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PluginConfigurationSectionCard(
    section: PluginConfigurationSection,
    configuration: ActivePluginConfiguration,
    busy: Boolean,
    onValueChange: (String, String) -> Unit
) {
    Column(
        modifier = Modifier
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            field.options.forEach { option ->
                PluginButton(
                    enabled = !busy && !field.readOnly,
                    onClick = { onValueChange(option.value) }
                ) {
                    Text(
                        text = if (option.value == value) "${option.label} âœ“" else option.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginConfigurationTextField(
    field: PluginConfigurationField,
    value: String,
    error: String?,
    busy: Boolean,
    onValueChange: (String) -> Unit
) {
    val singleLine = field.type != PluginConfigurationField.TYPE_TEXTAREA
    OutlinedTextField(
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
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = AppColors.TextPrimary,
            unfocusedTextColor = AppColors.TextPrimary,
            disabledTextColor = AppColors.TextSecondary,
            focusedBorderColor = AppColors.Brand,
            unfocusedBorderColor = AppColors.Outline,
            disabledBorderColor = AppColors.Outline.copy(alpha = 0.4f),
            errorBorderColor = AppColors.Live,
            focusedLabelColor = AppColors.Brand,
            unfocusedLabelColor = AppColors.TextSecondary,
            disabledLabelColor = AppColors.TextTertiary,
            cursorColor = AppColors.Brand
        )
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
            color = AppColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            actions.forEach { action ->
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
