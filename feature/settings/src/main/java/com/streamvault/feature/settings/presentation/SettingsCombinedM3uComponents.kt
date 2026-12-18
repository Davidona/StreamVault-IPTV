package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.BorderStroke
import com.streamvault.core.ui.design.selectableFocusBorder
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.theme.ErrorColor
import com.streamvault.core.ui.theme.OnBackground
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.core.ui.theme.Primary
import com.streamvault.core.ui.theme.SurfaceElevated
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedSourceOptions
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ManagedPlaylists
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.isCombinable

@Composable
public fun CombinedM3uProfilesCard(
    profiles: List<CombinedM3uProfile>,
    availableProviders: List<Provider>,
    selectedProfileId: Long?,
    activeLiveSource: ActiveLiveSource?,
    onSelectProfile: (Long) -> Unit,
    onCreateProfile: () -> Unit,
    onActivateProfile: (Long) -> Unit,
    onDeleteProfile: (Long) -> Unit,
    onRenameProfile: (Long) -> Unit,
    onOptionsProfile: (Long) -> Unit,
    onAddProvider: (Long) -> Unit,
    onRemoveProvider: (Long, Long) -> Unit,
    onToggleProviderEnabled: (Long, Long, Boolean) -> Unit,
    onMoveProvider: (Long, Long, Boolean) -> Unit,
    targetItemId: String? = null,
    targetFocusModifier: Modifier = Modifier,
) {
    Surface(
        shape = SettingsDetailShapes.Panel,
        colors = SurfaceDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = Modifier.fillMaxWidth().settingsDetailPanel()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(SettingsDesignTokens.space16),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.settings_combined_section_title), style = MaterialTheme.typography.titleMedium, color = OnSurface)
                    Text(
                    stringResource(R.string.settings_combined_section_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                CompactSettingsActionChip(
                label = stringResource(R.string.settings_combined_create),
                    accent = Primary,
                    onClick = onCreateProfile
                )
            }

            if (profiles.isEmpty()) {
            Text(stringResource(R.string.settings_combined_none), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            } else {
                FocusSafeLazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    // The panel pads its content; the row grows into that padding so chips slide off the panel edge.
                    edgeGutterStart = SettingsDesignTokens.space16,
                    edgeGutterEnd = SettingsDesignTokens.space16
                ) {
                    items(profiles, key = { it.id }) { profile ->
                        val isActive = (activeLiveSource as? ActiveLiveSource.CombinedM3uSource)?.profileId == profile.id
                        ProviderChip(
                            title = profile.name,
                            subtitle = buildList {
                                add(
                                    pluralStringResource(
                                        R.plurals.settings_combined_playlist_count,
                                        profile.members.size,
                                        profile.members.count { it.enabled },
                                        profile.members.size,
                                    )
                                )
                                if (isActive) add(stringResource(R.string.settings_active))
                                if (profile.members.none { it.enabled }) {
                                    add(stringResource(R.string.settings_combined_empty_status))
                                }
                            }.joinToString(" \u00B7 "),
                            isSelected = selectedProfileId == profile.id,
                            isActive = isActive,
                            onClick = { onSelectProfile(profile.id) }
                        )
                    }
                }

                val selectedProfile = profiles.firstOrNull { it.id == selectedProfileId } ?: profiles.first()
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CompactSettingsActionChip(
                            label = stringResource(R.string.settings_combined_use_live),
                            accent = Primary,
                            enabled = selectedProfile.members.any { it.enabled },
                            onClick = { onActivateProfile(selectedProfile.id) },
                            modifier = if (targetItemId == "sources.combined.active") targetFocusModifier else Modifier,
                        )
                        CompactSettingsActionChip(
                            label = stringResource(R.string.settings_combined_rename),
                            accent = OnBackground,
                            onClick = { onRenameProfile(selectedProfile.id) }
                        )
                        CompactSettingsActionChip(
                            label = stringResource(R.string.settings_combined_options),
                            accent = OnBackground,
                            onClick = { onOptionsProfile(selectedProfile.id) }
                        )
                        CompactSettingsActionChip(
                            label = stringResource(R.string.settings_combined_add_playlist),
                            accent = OnBackground,
                            onClick = { onAddProvider(selectedProfile.id) },
                            modifier = if (targetItemId == "sources.combined.members") targetFocusModifier else Modifier,
                        )
                        CompactSettingsActionChip(
                            label = stringResource(R.string.settings_combined_delete),
                            accent = ErrorColor,
                            onClick = { onDeleteProfile(selectedProfile.id) },
                            modifier = if (targetItemId == "sources.combined.delete") targetFocusModifier else Modifier,
                        )
                    }

                    Text(
                        text = stringResource(
                            R.string.settings_combined_enabled_count,
                            selectedProfile.members.count { it.enabled },
                            selectedProfile.members.size,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )

                    if (selectedProfile.members.isEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_combined_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    } else if (selectedProfile.members.none { it.enabled }) {
                        Text(
                            text = stringResource(R.string.settings_combined_all_disabled),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }

                    selectedProfile.members
                        .sortedBy { it.priority }
                        .forEachIndexed { index, member ->
                            val providerName = member.providerName.ifBlank {
                            availableProviders.firstOrNull { it.id == member.providerId }?.name
                                ?: stringResource(R.string.settings_combined_playlist_fallback, member.providerId)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        providerName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = OnSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    availableProviders.firstOrNull { it.id == member.providerId }?.let { memberProvider ->
                                        Text(
                                            stringResource(providerTypeLabelRes(memberProvider)),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                stringResource(
                                    if (member.enabled) R.string.settings_combined_member_enabled
                                    else R.string.settings_combined_member_disabled
                                ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    CompactSettingsActionChip(
                                        label = stringResource(R.string.settings_combined_move_up),
                                        accent = OnBackground,
                                        enabled = index > 0,
                                        onClick = { onMoveProvider(selectedProfile.id, member.providerId, true) }
                                    )
                                    CompactSettingsActionChip(
                                        label = stringResource(R.string.settings_combined_move_down),
                                        accent = OnBackground,
                                        enabled = index < selectedProfile.members.lastIndex,
                                        onClick = { onMoveProvider(selectedProfile.id, member.providerId, false) }
                                    )
                                    Switch(
                                        checked = member.enabled,
                                        onCheckedChange = { onToggleProviderEnabled(selectedProfile.id, member.providerId, it) }
                                    )
                                    CompactSettingsActionChip(
                                        label = stringResource(R.string.settings_combined_remove),
                                        accent = ErrorColor,
                                        onClick = { onRemoveProvider(selectedProfile.id, member.providerId) }
                                    )
                                }
                            }
                        }
                }
            }
        }
    }
}

@Composable
public fun RenameCombinedM3uDialog(
    profile: CombinedM3uProfile,
    isSubmitting: Boolean = false,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit
) {
    var name by rememberSaveable(profile.id) { mutableStateOf(profile.name) }

    PremiumDialog(
        title = stringResource(R.string.settings_combined_rename_title),
        subtitle = stringResource(R.string.settings_combined_rename_description),
        onDismissRequest = onDismiss,
        widthFraction = 0.48f,
        content = {
            EpgSourceTextField(
                value = name,
                onValueChange = { updated -> name = updated },
                placeholder = stringResource(R.string.settings_combined_name_hint)
            )
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_cancel),
                onClick = onDismiss,
                enabled = !isSubmitting
            )
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_combined_save),
                onClick = { onRename(name.trim()) },
                enabled = name.isNotBlank() && !isSubmitting,
                emphasized = true
            )
        }
    )
}

@Composable
private fun CombinedMergeCategoriesSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    SwitchSettingsRow(
        label = stringResource(R.string.settings_combined_merge_categories_title),
        value = stringResource(
            if (checked) R.string.settings_combined_merge_categories_on
            else R.string.settings_combined_merge_categories_off
        ),
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
    )
}

/** Include Movies or Include Series: off, the section uses the combined source's first provider (decision 8). */
@Composable
private fun CombinedIncludeSectionSwitchRow(
    titleRes: Int,
    onRes: Int,
    offRes: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    SwitchSettingsRow(
        label = stringResource(titleRes),
        value = stringResource(if (checked) onRes else offRes),
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
public fun CombinedSourceOptionsDialog(
    profile: CombinedM3uProfile,
    isSubmitting: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (CombinedSourceOptions) -> Unit
) {
    var mergeCategories by rememberSaveable(profile.id) { mutableStateOf(profile.options.mergeLiveCategories) }
    var includeMovies by rememberSaveable(profile.id) { mutableStateOf(profile.options.includeMovies) }
    var includeSeries by rememberSaveable(profile.id) { mutableStateOf(profile.options.includeSeries) }
    val switchFocusRequester = remember { FocusRequester() }
    val displayName = remember(profile.name) {
        if (profile.name.length > 40) profile.name.take(40).trimEnd() + "…" else profile.name
    }

    PremiumDialog(
        title = stringResource(R.string.settings_combined_options_title, displayName),
        subtitle = stringResource(R.string.settings_combined_options_description),
        onDismissRequest = onDismiss,
        widthFraction = 0.52f,
        // Three switches: size to the content instead of the default 88% of the screen height.
        heightFraction = null,
        initialBodyFocusRequester = switchFocusRequester,
        content = {
            CombinedMergeCategoriesSwitchRow(
                checked = mergeCategories,
                onCheckedChange = { mergeCategories = it },
                enabled = !isSubmitting,
                modifier = Modifier.focusRequester(switchFocusRequester)
            )
            CombinedIncludeSectionSwitchRow(
                titleRes = R.string.settings_combined_include_movies_title,
                onRes = R.string.settings_combined_include_movies_on,
                offRes = R.string.settings_combined_include_movies_off,
                checked = includeMovies,
                onCheckedChange = { includeMovies = it },
                enabled = !isSubmitting
            )
            CombinedIncludeSectionSwitchRow(
                titleRes = R.string.settings_combined_include_series_title,
                onRes = R.string.settings_combined_include_series_on,
                offRes = R.string.settings_combined_include_series_off,
                checked = includeSeries,
                onCheckedChange = { includeSeries = it },
                enabled = !isSubmitting
            )
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_cancel),
                onClick = onDismiss,
                enabled = !isSubmitting
            )
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_combined_save),
                onClick = {
                    onSave(
                        profile.options.copy(
                            mergeLiveCategories = mergeCategories,
                            includeMovies = includeMovies,
                            includeSeries = includeSeries
                        )
                    )
                },
                enabled = !isSubmitting,
                emphasized = true
            )
        }
    )
}

@Composable
public fun CreateCombinedM3uDialog(
    providers: List<Provider>,
    isSubmitting: Boolean = false,
    onDismiss: () -> Unit,
    onCreate: (String, List<Long>, CombinedSourceOptions) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    var mergeCategories by rememberSaveable { mutableStateOf(false) }
    var selectedProviderIds by rememberSaveable { mutableStateOf(setOf<Long>()) }
    val combinableProviders = remember(providers) { providers.filter { it.type.isCombinable } }
    val firstItemFocusRequester = remember { FocusRequester() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val effectiveName = remember(name, selectedProviderIds, combinableProviders, context) {
        val manualName = name.trim()
        if (manualName.isNotBlank()) {
            manualName
        } else {
            val selectedProviders = combinableProviders.filter { it.id in selectedProviderIds }
            when {
                selectedProviders.isEmpty() -> ""
                selectedProviders.size == 1 ->
                    context.getString(R.string.settings_combined_name_mix, selectedProviders.first().name)
                selectedProviders.size == 2 ->
                    context.getString(R.string.settings_combined_name_pair, selectedProviders[0].name, selectedProviders[1].name)
                else -> context.getString(
                    R.string.settings_combined_name_more,
                    selectedProviders.first().name,
                    selectedProviders.size - 1
                )
            }
        }
    }

    PremiumDialog(
        title = stringResource(R.string.settings_combined_create_title),
        subtitle = stringResource(R.string.settings_combined_create_description),
        onDismissRequest = onDismiss,
        widthFraction = 0.52f,
        initialBodyFocusRequester = firstItemFocusRequester.takeIf { combinableProviders.isNotEmpty() },
        content = {
            EpgSourceTextField(
                value = name,
                onValueChange = { updated -> name = updated },
            placeholder = effectiveName.ifBlank { stringResource(R.string.settings_combined_name_hint) }
            )

            if (combinableProviders.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_combined_no_playlists),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            } else {
                FocusSafeLazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(combinableProviders, key = { it.id }) { provider ->
                        val isSelected = provider.id in selectedProviderIds
                        TvClickableSurface(
                            onClick = {
                                selectedProviderIds = if (isSelected) {
                                    selectedProviderIds - provider.id
                                } else {
                                    selectedProviderIds + provider.id
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (provider.id == combinableProviders.first().id) Modifier.focusRequester(firstItemFocusRequester) else Modifier),
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = choiceOptionContainer(com.streamvault.core.ui.design.AppColors.current, isSelected),
                                focusedContainerColor = choiceOptionContainer(com.streamvault.core.ui.design.AppColors.current, isSelected)
                            ),
                            // The Checkbox carries selection; the ring and scale carry focus.
                            border = selectableFocusBorder(RoundedCornerShape(12.dp)),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = provider.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = OnSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = stringResource(providerTypeLabelRes(provider)),
                                        style = MaterialTheme.typography.bodySmall,
                                        // TextSecondary drops below 4.5:1 on the selected tint in some themes (forest).
                                        color = if (isSelected) OnSurface else TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = stringResource(
                                            if (isSelected) R.string.settings_combined_member_included
                                            else R.string.settings_combined_member_include_action
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isSelected) OnSurface else TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = null
                                )
                            }
                        }
                    }
                }
            }
            CombinedMergeCategoriesSwitchRow(
                checked = mergeCategories,
                onCheckedChange = { mergeCategories = it },
                enabled = !isSubmitting
            )
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_cancel),
                onClick = onDismiss,
                enabled = !isSubmitting
            )
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_combined_create),
                onClick = {
                    onCreate(
                        effectiveName,
                        selectedProviderIds.toList(),
                        CombinedSourceOptions(mergeLiveCategories = mergeCategories)
                    )
                },
                enabled = selectedProviderIds.isNotEmpty() && effectiveName.isNotBlank() && !isSubmitting,
                emphasized = true
            )
        }
    )
}

@Composable
public fun AddCombinedProviderDialog(
    profile: CombinedM3uProfile,
    availableProviders: List<Provider>,
    isSubmitting: Boolean = false,
    onDismiss: () -> Unit,
    onAddProvider: (Long) -> Unit
) {
    val candidateProviders = remember(profile, availableProviders) {
        availableProviders.filter { provider -> provider.type.isCombinable && profile.members.none { it.providerId == provider.id } }
    }
    var selectedProviderId by rememberSaveable(profile.id) { mutableStateOf(candidateProviders.firstOrNull()?.id) }
    val firstItemFocusRequester = remember { FocusRequester() }
    PremiumDialog(
        title = stringResource(R.string.settings_combined_add_title, profile.name),
        subtitle = stringResource(R.string.settings_combined_add_description),
        onDismissRequest = onDismiss,
        widthFraction = 0.52f,
        initialBodyFocusRequester = firstItemFocusRequester.takeIf { candidateProviders.isNotEmpty() },
        content = {
            if (candidateProviders.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_combined_all_added),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            } else {
                FocusSafeLazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(candidateProviders, key = { it.id }) { provider ->
                        val isSelected = selectedProviderId == provider.id
                        TvClickableSurface(
                            onClick = { selectedProviderId = provider.id },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (provider.id == candidateProviders.first().id) Modifier.focusRequester(firstItemFocusRequester) else Modifier),
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = choiceOptionContainer(com.streamvault.core.ui.design.AppColors.current, isSelected),
                                focusedContainerColor = choiceOptionContainer(com.streamvault.core.ui.design.AppColors.current, isSelected)
                            ),
                            // No resting stroke (rule 14); the RadioButton carries selection, the ring and scale carry focus.
                            border = selectableFocusBorder(RoundedCornerShape(12.dp)),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = provider.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = OnSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = stringResource(providerTypeLabelRes(provider)),
                                        style = MaterialTheme.typography.bodySmall,
                                        // TextSecondary drops below 4.5:1 on the selected tint in some themes (forest).
                                        color = if (isSelected) OnSurface else TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { selectedProviderId = provider.id }
                                )
                            }
                        }
                    }
                }
            }
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_cancel),
                onClick = onDismiss,
                enabled = !isSubmitting
            )
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_combined_add),
                onClick = { selectedProviderId?.let(onAddProvider) },
                enabled = selectedProviderId != null && candidateProviders.isNotEmpty() && !isSubmitting,
                emphasized = true
            )
        }
    )
}

@Composable
private fun ProviderChip(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    isActive: Boolean,
    onClick: () -> Unit
) {
    TvClickableSurface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isSelected) Primary.copy(alpha = 0.16f) else Color.Transparent,
            focusedContainerColor = Primary.copy(alpha = 0.24f)
        )
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = OnSurface)
            Text(
                if (isActive) stringResource(R.string.settings_combined_provider_active_suffix, subtitle) else subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (isActive) Primary else TextSecondary
            )
        }
    }
}

private fun providerTypeLabelRes(provider: Provider): Int = when (provider.type) {
    ProviderType.M3U -> if (ManagedPlaylists.isManagedPlaylist(provider)) {
        R.string.settings_provider_source_playlist
    } else {
        R.string.settings_provider_source_m3u
    }
    ProviderType.XTREAM_CODES -> R.string.settings_provider_source_xtream
    ProviderType.STALKER_PORTAL -> R.string.settings_provider_source_stalker
    else -> R.string.settings_provider_source_m3u
}
