package com.streamvault.feature.settings.presentation

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.Icons
import com.streamvault.core.ui.design.selectableFocusBorder
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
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
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.theme.OnBackground
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.util.joinProviderNames
import com.streamvault.domain.util.shortSourceName
import com.streamvault.domain.model.CombinedM3uProfileMember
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
    val activeProfileId = (activeLiveSource as? ActiveLiveSource.CombinedM3uSource)?.profileId
    val shownProfile = profiles.firstOrNull { it.id == selectedProfileId }
        ?: profiles.firstOrNull { it.id == activeProfileId }
        ?: profiles.firstOrNull()
    var pendingDeleteProfileId by rememberSaveable { mutableStateOf<Long?>(null) }
    Surface(
        shape = SettingsDetailShapes.Panel,
        colors = SurfaceDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.fillMaxWidth().settingsDetailPanel()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(SettingsDesignTokens.space16),
            verticalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space12)
        ) {
            val heading: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space4)) {
                    Text(
                        stringResource(R.string.settings_combined_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = OnSurface
                    )
                    Text(
                        stringResource(R.string.settings_combined_section_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }
            // Above the sources: below them, each new source would push this focused button off the screen.
            if (currentAppLayout().isPhone) {
                heading(Modifier.fillMaxWidth())
                ProviderActionButton(label = stringResource(R.string.settings_combined_create), onClick = onCreateProfile)
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space16),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    heading(Modifier.weight(1f))
                    ProviderActionButton(label = stringResource(R.string.settings_combined_create), onClick = onCreateProfile)
                }
            }

            // One combined source needs no picker: a chip that changes nothing only invites a wrong press.
            if (profiles.size > 1) {
                FocusSafeLazyRow(
                    horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space12),
                    // The panel pads its content; the row grows into that padding so chips slide off the panel edge.
                    edgeGutterStart = SettingsDesignTokens.space16,
                    edgeGutterEnd = SettingsDesignTokens.space16
                ) {
                    items(profiles, key = { it.id }) { profile ->
                        CombinedProfileChip(
                            title = profile.name,
                            isSelected = shownProfile?.id == profile.id,
                            isInUse = activeProfileId == profile.id,
                            onClick = { onSelectProfile(profile.id) }
                        )
                    }
                }
            }

            if (shownProfile != null) {
                CombinedProfileDetails(
                    profile = shownProfile,
                    isInUse = activeProfileId == shownProfile.id,
                    availableProviders = availableProviders,
                    onActivate = { onActivateProfile(shownProfile.id) },
                    onRename = { onRenameProfile(shownProfile.id) },
                    onOptions = { onOptionsProfile(shownProfile.id) },
                    onAddProvider = { onAddProvider(shownProfile.id) },
                    onDelete = { pendingDeleteProfileId = shownProfile.id },
                    onRemoveProvider = { onRemoveProvider(shownProfile.id, it) },
                    onToggleProvider = { id, enabled -> onToggleProviderEnabled(shownProfile.id, id, enabled) },
                    onMoveProvider = { id, up -> onMoveProvider(shownProfile.id, id, up) },
                    targetItemId = targetItemId,
                    targetFocusModifier = targetFocusModifier
                )
            }
        }
    }

    profiles.firstOrNull { it.id == pendingDeleteProfileId }?.let { profile ->
        PremiumDialog(
            title = stringResource(R.string.settings_combined_delete_title, shortSourceName(profile.name)),
            subtitle = stringResource(R.string.settings_combined_delete_message),
            onDismissRequest = { pendingDeleteProfileId = null },
            widthFraction = 0.48f,
            content = {},
            footer = {
                PremiumDialogFooterButton(
                    label = stringResource(R.string.settings_cancel),
                    onClick = { pendingDeleteProfileId = null }
                )
                PremiumDialogFooterButton(
                    label = stringResource(R.string.settings_combined_delete),
                    onClick = {
                        pendingDeleteProfileId = null
                        onDeleteProfile(profile.id)
                    },
                    destructive = true
                )
            }
        )
    }
}

/** One combined source: what it shows, what can be done with it, then its providers in order. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CombinedProfileDetails(
    profile: CombinedM3uProfile,
    isInUse: Boolean,
    availableProviders: List<Provider>,
    onActivate: () -> Unit,
    onRename: () -> Unit,
    onOptions: () -> Unit,
    onAddProvider: () -> Unit,
    onDelete: () -> Unit,
    onRemoveProvider: (Long) -> Unit,
    onToggleProvider: (Long, Boolean) -> Unit,
    onMoveProvider: (Long, Boolean) -> Unit,
    targetItemId: String?,
    targetFocusModifier: Modifier
) {
    val members = profile.members.sortedBy { it.priority }
    val enabledNames = members.filter { it.enabled }.map { memberName(it, availableProviders) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space12),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = shortSourceName(profile.name, maxLength = if (currentAppLayout().isPhone) 24 else 40),
            style = MaterialTheme.typography.titleLarge.copy(textDirection = TextDirection.Content),
            color = OnSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (isInUse) SourceInUseBadge()
    }

    if (enabledNames.isEmpty()) {
        Text(
            text = stringResource(
                if (members.isEmpty()) R.string.settings_combined_empty else R.string.settings_combined_all_disabled
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space4)) {
            CombinedSectionLine(R.string.nav_live_tv, enabledNames)
            CombinedSectionLine(R.string.nav_movies, combinedSectionProviders(enabledNames, profile.options.includeMovies))
            CombinedSectionLine(R.string.nav_series, combinedSectionProviders(enabledNames, profile.options.includeSeries))
        }
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space12),
        verticalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space12)
    ) {
        // One call site: "Use this source" becomes Options in place once it is in use, so focus stays on the button.
        val offersUse = !isInUse && enabledNames.isNotEmpty()
        ProviderActionButton(
            label = stringResource(if (offersUse) R.string.settings_combined_use else R.string.settings_combined_options),
            onClick = if (offersUse) onActivate else onOptions,
            modifier = if (targetItemId == "sources.combined.active") targetFocusModifier else Modifier
        )
        if (offersUse) {
            ProviderActionButton(label = stringResource(R.string.settings_combined_options), onClick = onOptions)
        }
        ProviderActionButton(
            label = stringResource(R.string.settings_combined_add_playlist),
            onClick = onAddProvider,
            modifier = if (targetItemId == "sources.combined.members") targetFocusModifier else Modifier
        )
        ProviderActionButton(label = stringResource(R.string.settings_combined_rename), onClick = onRename)
        ProviderActionButton(
            label = stringResource(R.string.settings_combined_delete),
            destructive = true,
            onClick = onDelete,
            modifier = if (targetItemId == "sources.combined.delete") targetFocusModifier else Modifier
        )
    }

    members.forEachIndexed { index, member ->
        val type = availableProviders.firstOrNull { it.id == member.providerId }
            ?.let { stringResource(providerTypeLabelRes(it)) }
        val row: @Composable (Modifier) -> Unit = { modifier ->
            SwitchSettingsRow(
                label = breakableProviderName(memberName(member, availableProviders)),
                value = type.orEmpty(),
                checked = member.enabled,
                onCheckedChange = { onToggleProvider(member.providerId, it) },
                modifier = modifier
            )
        }
        val actions: @Composable () -> Unit = {
            if (members.size > 1) {
                MemberAction(R.string.settings_combined_move_up, enabled = index > 0, icon = Icons.Filled.KeyboardArrowUp) {
                    onMoveProvider(member.providerId, true)
                }
                MemberAction(R.string.settings_combined_move_down, enabled = index < members.lastIndex, icon = Icons.Filled.KeyboardArrowDown) {
                    onMoveProvider(member.providerId, false)
                }
            }
            MemberAction(R.string.settings_combined_remove) { onRemoveProvider(member.providerId) }
        }
        if (currentAppLayout().isPhone) {
            Column(verticalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space8)) {
                row(Modifier.fillMaxWidth())
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space8),
                    verticalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space8)
                ) { actions() }
            }
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space12),
                verticalAlignment = Alignment.CenterVertically
            ) {
                row(Modifier.weight(1f))
                actions()
            }
        }
    }
}

/** A section that is not combined shows the first switched-on provider only, as `ObserveVodSectionSource` does. */
internal fun combinedSectionProviders(enabledNames: List<String>, includesSection: Boolean): List<String> =
    if (includesSection) enabledNames else enabledNames.take(1)

/** "Movies   Alpha + Bravo": the section, then exactly the providers it shows while this source is in use. */
@Composable
private fun CombinedSectionLine(sectionRes: Int, providerNames: List<String>) {
    Row(horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space12)) {
        Text(
            text = stringResource(sectionRes),
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            modifier = Modifier.width(SectionNameWidth)
        )
        Text(
            // Shortened per name: the rows below list every provider in full.
            text = joinProviderNames(providerNames),
            style = MaterialTheme.typography.bodyMedium,
            color = OnSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

private val SectionNameWidth = 120.dp

@Composable
private fun MemberAction(labelRes: Int, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) {
    CompactSettingsActionChip(
        label = stringResource(labelRes),
        accent = OnBackground,
        tone = SettingsChipTone.Secondary,
        enabled = enabled,
        // Arrows for the order: the words are long in some languages and would squeeze the provider's name.
        icon = icon,
        onClick = onClick
    )
}

@Composable
private fun memberName(member: CombinedM3uProfileMember, availableProviders: List<Provider>): String =
    member.providerName.ifBlank {
        availableProviders.firstOrNull { it.id == member.providerId }?.name
            ?: stringResource(R.string.settings_combined_playlist_fallback, member.providerId)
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

/** Include Movies and Include Series: off, the section shows the combined source's first provider only. */
@Composable
private fun CombinedSectionSwitches(
    includeMovies: Boolean,
    onIncludeMoviesChange: (Boolean) -> Unit,
    includeSeries: Boolean,
    onIncludeSeriesChange: (Boolean) -> Unit,
    enabled: Boolean
) {
    SwitchSettingsRow(
        label = stringResource(R.string.settings_combined_include_movies_title),
        value = stringResource(
            if (includeMovies) R.string.settings_combined_include_movies_on else R.string.settings_combined_include_movies_off
        ),
        checked = includeMovies,
        onCheckedChange = onIncludeMoviesChange,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth()
    )
    SwitchSettingsRow(
        label = stringResource(R.string.settings_combined_include_series_title),
        value = stringResource(
            if (includeSeries) R.string.settings_combined_include_series_on else R.string.settings_combined_include_series_off
        ),
        checked = includeSeries,
        onCheckedChange = onIncludeSeriesChange,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth()
    )
}

/** One provider is not a combination: the result would look exactly like the provider by itself. */
private const val MIN_PROVIDERS_TO_COMBINE = 2

private const val MAX_PAIR_NAME_LENGTH = 40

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
    val displayName = shortSourceName(profile.name)

    PremiumDialog(
        title = stringResource(R.string.settings_combined_options_title, displayName),
        subtitle = stringResource(R.string.settings_combined_options_description),
        onDismissRequest = onDismiss,
        widthFraction = 0.52f,
        initialBodyFocusRequester = switchFocusRequester,
        content = {
            CombinedMergeCategoriesSwitchRow(
                checked = mergeCategories,
                onCheckedChange = { mergeCategories = it },
                enabled = !isSubmitting,
                modifier = Modifier.focusRequester(switchFocusRequester)
            )
            CombinedSectionSwitches(
                includeMovies = includeMovies,
                onIncludeMoviesChange = { includeMovies = it },
                includeSeries = includeSeries,
                onIncludeSeriesChange = { includeSeries = it },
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
    // Picking providers to combine means all of their content; the switches are on screen for anyone who wants less.
    var includeMovies by rememberSaveable { mutableStateOf(true) }
    var includeSeries by rememberSaveable { mutableStateOf(true) }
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
            val pair = selectedProviders.takeIf { it.size == 2 }
                ?.let { (first, second) -> context.getString(R.string.settings_combined_name_pair, first.name, second.name) }
            when {
                selectedProviders.isEmpty() -> ""
                selectedProviders.size == 1 ->
                    context.getString(R.string.settings_combined_name_mix, selectedProviders.first().name)
                // Two long names in one title would be cut everywhere it is shown: then "first + 1 more".
                pair != null && pair.length <= MAX_PAIR_NAME_LENGTH -> pair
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
        bodyHeightFraction = 0.62f,
        initialBodyFocusRequester = firstItemFocusRequester.takeIf { combinableProviders.isNotEmpty() },
        content = {
            if (combinableProviders.isEmpty()) {
                Text(
                    text = stringResource(R.string.settings_combined_no_playlists),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            } else {
                // A plain column: the dialog body scrolls, and a list scrolling inside it would hide the switches below.
                Column(verticalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space8)) {
                    combinableProviders.forEach { provider ->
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
                                containerColor = choiceOptionContainer(AppColors.current, isSelected),
                                focusedContainerColor = choiceOptionContainer(AppColors.current, isSelected)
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
            CombinedSectionSwitches(
                includeMovies = includeMovies,
                onIncludeMoviesChange = { includeMovies = it },
                includeSeries = includeSeries,
                onIncludeSeriesChange = { includeSeries = it },
                enabled = !isSubmitting
            )
            CombinedMergeCategoriesSwitchRow(
                checked = mergeCategories,
                onCheckedChange = { mergeCategories = it },
                enabled = !isSubmitting
            )
            EpgSourceTextField(
                value = name,
                onValueChange = { updated -> name = updated },
                placeholder = effectiveName.ifBlank { stringResource(R.string.settings_combined_name_hint) }
            )
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_cancel),
                onClick = onDismiss,
                enabled = !isSubmitting
            )
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_combined_create_use),
                onClick = {
                    onCreate(
                        effectiveName,
                        selectedProviderIds.toList(),
                        CombinedSourceOptions(
                            mergeLiveCategories = mergeCategories,
                            includeMovies = includeMovies,
                            includeSeries = includeSeries
                        )
                    )
                },
                enabled = selectedProviderIds.size >= MIN_PROVIDERS_TO_COMBINE && effectiveName.isNotBlank() && !isSubmitting,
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
                                containerColor = choiceOptionContainer(AppColors.current, isSelected),
                                focusedContainerColor = choiceOptionContainer(AppColors.current, isSelected)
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
                                    onClick = null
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
private fun CombinedProfileChip(
    title: String,
    isSelected: Boolean,
    isInUse: Boolean,
    onClick: () -> Unit
) {
    val palette = AppColors.current
    val container = sourceTabContainer(palette, isSelected)
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.semantics { selected = isSelected },
        shape = ClickableSurfaceDefaults.shape(SettingsDetailShapes.Control),
        colors = ClickableSurfaceDefaults.colors(containerColor = container, focusedContainerColor = container),
        border = selectableFocusBorder(SettingsDetailShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f)
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = SettingsDesignTokens.space12, vertical = SettingsDesignTokens.space8),
            horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space8),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = sourceTabContent(palette, isSelected),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (isInUse) SourceInUseBadge()
        }
    }
}

internal fun providerTypeLabelRes(provider: Provider): Int = when (provider.type) {
    ProviderType.M3U -> if (ManagedPlaylists.isManagedPlaylist(provider)) {
        R.string.settings_provider_source_playlist
    } else {
        R.string.settings_provider_source_m3u
    }
    ProviderType.XTREAM_CODES -> R.string.settings_provider_source_xtream
    ProviderType.STALKER_PORTAL -> R.string.settings_provider_source_stalker
    ProviderType.JELLYFIN -> R.string.settings_provider_source_jellyfin
}
