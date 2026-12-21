@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.streamvault.feature.system.presentation.plugins

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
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
import com.streamvault.feature.system.api.PluginConfigurationAction
import com.streamvault.feature.system.api.PluginConfigurationField
import com.streamvault.feature.system.api.PluginConfigurationSection

/** Touch target of every button, icon button and toggle row on this panel. */
private val TouchTarget = 48.dp

private val CheckSize = 18.dp

/**
 * The plugin configuration panel on phones: a scrolling list of section cards with Refresh and Save pinned at the
 * bottom. Back closes the panel instead of leaving the screen (unless a save or action is running, as the back button
 * is also disabled then).
 */
@Composable
internal fun PluginConfigurationPhone(
    configuration: ActivePluginConfiguration,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSave: () -> Unit,
    onValueChange: (String, String) -> Unit,
    onRunAction: (PluginConfigurationAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val inner = (spacing.screenGutter - LocalPhoneContentGutter.current).coerceAtLeast(0.dp)
    val busy = configuration.isSaving || configuration.runningActionId != null

    BackHandler(enabled = !busy, onBack = onBack)

    Column(modifier = modifier.fillMaxSize()) {
        FocusSafeLazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = inner, end = inner, bottom = spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            item(key = "header") {
                PluginConfigurationHeaderPhone(configuration = configuration, busy = busy, onBack = onBack)
            }
            items(configuration.schema.sections, key = { it.id }) { section ->
                PluginConfigurationSectionPhone(
                    section = section,
                    configuration = configuration,
                    busy = busy,
                    onValueChange = onValueChange
                )
            }
            if (configuration.schema.actions.isNotEmpty()) {
                item(key = "actions") {
                    PluginConfigurationActionsPhone(
                        actions = configuration.schema.actions,
                        runningActionId = configuration.runningActionId,
                        busy = configuration.isSaving,
                        onRunAction = onRunAction
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(BrowseColors.Surface)
                .padding(horizontal = inner, vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            TvSecondaryButton(
                onClick = onRefresh,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                minHeight = TouchTarget
            ) {
                Text(
                    text = stringResource(R.string.plugins_refresh_configuration),
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            // The one primary action of the panel.
            TvButton(
                onClick = onSave,
                enabled = !busy && configuration.isDirty,
                modifier = Modifier.weight(1f).heightIn(min = TouchTarget),
                colors = browsePrimaryButtonColors()
            ) {
                Text(
                    text = stringResource(R.string.plugins_save_configuration),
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
private fun PluginConfigurationHeaderPhone(
    configuration: ActivePluginConfiguration,
    busy: Boolean,
    onBack: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .browsePanel()
            .padding(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TvIconButton(
                onClick = onBack,
                enabled = !busy,
                modifier = Modifier.size(TouchTarget)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.plugins_back_to_plugins),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(spacing.xxs)
            ) {
                Text(
                    text = configuration.plugin.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = BrowseColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                configuration.schema.title
                    .takeIf { it.isNotBlank() && it != configuration.plugin.displayName }
                    ?.let { title ->
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = BrowseColors.TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
            }
        }
        val description = configuration.schema.description.ifBlank { configuration.plugin.manifest.description }
        if (description.isNotBlank()) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (configuration.validationErrors.isNotEmpty()) {
            Text(
                text = stringResource(R.string.plugins_settings_need_attention),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.Live,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PluginConfigurationSectionPhone(
    section: PluginConfigurationSection,
    configuration: ActivePluginConfiguration,
    busy: Boolean,
    onValueChange: (String, String) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .browsePanel()
            .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
            Text(
                text = section.title,
                style = MaterialTheme.typography.titleSmall,
                color = BrowseColors.TextPrimary
            )
            if (section.description.isNotBlank()) {
                Text(
                    text = section.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary
                )
            }
        }
        section.fields.forEach { field ->
            val value = configuration.draftValues[field.key].orEmpty()
            when (field.type) {
                PluginConfigurationField.TYPE_INFO -> PluginInfoFieldPhone(field, value)
                PluginConfigurationField.TYPE_BOOLEAN -> PluginBooleanFieldPhone(
                    field = field,
                    value = value,
                    busy = busy,
                    onValueChange = { onValueChange(field.key, it) }
                )

                PluginConfigurationField.TYPE_SELECT -> PluginSelectFieldPhone(
                    field = field,
                    value = value,
                    busy = busy,
                    onValueChange = { onValueChange(field.key, it) }
                )

                else -> PluginConfigurationTextField(
                    field = field,
                    value = value,
                    error = configuration.validationErrors[field.key],
                    busy = busy,
                    onValueChange = { onValueChange(field.key, it) }
                )
            }
        }
    }
}

@Composable
private fun PluginInfoFieldPhone(field: PluginConfigurationField, value: String) {
    val spacing = LocalAppSpacing.current
    Column(verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
        Text(
            text = field.label,
            style = MaterialTheme.typography.bodyMedium,
            color = BrowseColors.TextSecondary
        )
        Text(
            text = value.ifBlank { field.placeholder.ifBlank { "-" } },
            style = MaterialTheme.typography.bodyLarge,
            color = BrowseColors.TextPrimary
        )
        if (field.description.isNotBlank()) {
            Text(
                text = field.description,
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary
            )
        }
    }
}

/** The whole row toggles, not only the switch. */
@Composable
private fun PluginBooleanFieldPhone(
    field: PluginConfigurationField,
    value: String,
    busy: Boolean,
    onValueChange: (String) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val checked = value.equals("true", ignoreCase = true)
    val enabled = !busy && !field.readOnly
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { onValueChange(it.toString()) }
            ),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs)
        ) {
            Text(
                text = field.label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (field.readOnly) BrowseColors.TextSecondary else BrowseColors.TextPrimary
            )
            if (field.description.isNotBlank()) {
                Text(
                    text = field.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary
                )
            }
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}

/** Options as wrapping chips; the chosen one carries a check as well as its fill. */
@Composable
private fun PluginSelectFieldPhone(
    field: PluginConfigurationField,
    value: String,
    busy: Boolean,
    onValueChange: (String) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val enabled = !busy && !field.readOnly
    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Text(
            text = field.label,
            style = MaterialTheme.typography.bodyLarge,
            color = BrowseColors.TextPrimary
        )
        if (field.description.isNotBlank()) {
            Text(
                text = field.description,
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            field.options.forEach { option ->
                val selected = option.value == value
                val container = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceElevated
                val ink = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
                TvClickableSurface(
                    onClick = { onValueChange(option.value) },
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = TouchTarget),
                    shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = container,
                        contentColor = ink,
                        focusedContainerColor = container,
                        focusedContentColor = ink,
                        disabledContainerColor = container,
                        disabledContentColor = BrowseColors.TextSecondary,
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = TouchTarget)
                            .padding(horizontal = spacing.md),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                modifier = Modifier.size(CheckSize),
                                tint = ink
                            )
                        }
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginConfigurationActionsPhone(
    actions: List<PluginConfigurationAction>,
    runningActionId: String?,
    busy: Boolean,
    onRunAction: (PluginConfigurationAction) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .browsePanel()
            .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        Text(
            text = stringResource(R.string.plugins_actions_title),
            style = MaterialTheme.typography.titleSmall,
            color = BrowseColors.TextPrimary
        )
        actions.forEach { action ->
            TvSecondaryButton(
                onClick = { onRunAction(action) },
                enabled = !busy && runningActionId == null,
                modifier = Modifier.fillMaxWidth(),
                minHeight = TouchTarget
            ) {
                Text(
                    text = if (runningActionId == action.id) "${action.label}..." else action.label,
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
