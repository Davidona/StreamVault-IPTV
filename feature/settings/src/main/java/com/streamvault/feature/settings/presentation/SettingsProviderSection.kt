package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import com.streamvault.core.ui.design.FocusSafeLazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.streamvault.core.ui.design.ActiveRowTarget
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isWidePhoneLayout
import com.streamvault.core.ui.design.enterOnActiveItem
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.components.TvEmptyState
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.core.ui.theme.Primary
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope

public fun LazyListScope.providerSection(
    uiState: SettingsUiState,
    onAddProvider: () -> Unit,
    /** Null hides the Single stream button. */
    onSingleStream: (() -> Unit)?,
    onEditProvider: (Provider) -> Unit,
    onNavigateToParentalControl: (Long) -> Unit,
    viewModel: SettingsViewModel,
    providerState: SettingsProviderSectionState,
    targetItemId: String? = null,
    targetFocusModifier: Modifier = Modifier,
) {
    item {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_provider_inventory_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = OnSurface,
                )
                // No count until the list has loaded: an empty default would read as "0 saved providers".
                if (uiState.providersLoaded) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.settings_provider_inventory_count,
                            uiState.providers.size,
                            uiState.providers.size,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactSettingsActionChip(
                    label = stringResource(R.string.settings_add_provider),
                    accent = Primary,
                    tone = SettingsChipTone.Secondary,
                    onClick = onAddProvider,
                    modifier = if (targetItemId == "sources.add") targetFocusModifier else Modifier,
                )
                // After Add Provider, which keeps the page's entry focus. Watch one stream link without adding a
                // provider; the dialog can also save it to a playlist.
                if (onSingleStream != null) {
                    CompactSettingsActionChip(
                        label = stringResource(R.string.settings_single_stream),
                        accent = Primary,
                        tone = SettingsChipTone.Secondary,
                        onClick = onSingleStream,
                        modifier = if (targetItemId == "sources.single_stream") targetFocusModifier else Modifier,
                    )
                }
            }
        }
    }
    if (!uiState.providersLoaded) {
        item {
            val loadingLabel = stringResource(R.string.settings_providers_loading)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = LocalAppSpacing.current.lg)
                    .semantics(mergeDescendants = true) {
                        contentDescription = loadingLabel
                        liveRegion = LiveRegionMode.Polite
                    },
                horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    color = Primary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = loadingLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    } else if (uiState.providers.isEmpty()) {
        item {
            TvEmptyState(
                title = stringResource(R.string.settings_no_providers),
                subtitle = stringResource(
                    if (currentAppLayout().isPhone) R.string.settings_no_providers_subtitle_phone
                    else R.string.settings_no_providers_subtitle
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 8.dp)
            )
        }
    } else {
        item {
            val phone = currentAppLayout().isPhone
            val widePhone = isWidePhoneLayout()
            val phoneGutter = LocalAppSpacing.current.screenGutter
            val providerIds = uiState.providers.map { it.id }
            LaunchedEffect(uiState.providers) {
                while (true) {
                    viewModel.checkProviderAvailabilityIfStale(providerIds)
                    delay(60_000L)
                }
            }
            var selectedProviderId by rememberSaveable(uiState.providers, uiState.activeProviderId) {
                mutableStateOf(uiState.activeProviderId ?: uiState.providers.first().id)
            }
            LaunchedEffect(uiState.providers, uiState.activeProviderId) {
                val availableIds = uiState.providers.map { it.id }.toSet()
                if (selectedProviderId !in availableIds) {
                    selectedProviderId = uiState.activeProviderId ?: uiState.providers.first().id
                }
            }
            val selectedProvider = uiState.providers.firstOrNull { it.id == selectedProviderId }
                ?: uiState.providers.first()
            val qualityPreferenceScope = remember(selectedProvider.id) {
                PlaybackQualityPreferenceScope.providerDefault(selectedProvider.id)
            }
            val qualityPreferenceFlow = remember(viewModel, qualityPreferenceScope) {
                viewModel.playbackQualityPreference(qualityPreferenceScope)
            }
            val providerQualityPreference by qualityPreferenceFlow.collectAsStateWithLifecycle(initialValue = null)

            if (uiState.providers.size > 1 || targetItemId == "sources.active_provider") {
                Text(
                    text = stringResource(R.string.settings_provider_selector_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
                // Entering the row lands on the selected provider (the one whose card is shown), not the first tab.
                val providerTabsState = rememberLazyListState(
                    initialFirstVisibleItemIndex = uiState.providers.indexOfFirst { it.id == selectedProvider.id }.coerceAtLeast(0)
                )
                val selectedTabFocus = remember { FocusRequester() }
                FocusSafeLazyRow(
                    state = providerTabsState,
                    modifier = Modifier.enterOnActiveItem(
                        ActiveRowTarget(
                            selectedTabFocus,
                            uiState.providers.indexOfFirst { it.id == selectedProvider.id },
                            providerTabsState
                        )
                    ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 14.dp),
                    // The content pane pads its start and end (TV layout); the tabs slide off the pane edge past it.
                    // On a phone the pane pads by the screen gutter beside the category list, or by compactInset alone.
                    edgeGutterStart = if (phone) {
                        if (widePhone) phoneGutter else SettingsDesignTokens.compactInset
                    } else SettingsDesignTokens.space24,
                    edgeGutterEnd = if (phone) {
                        if (widePhone) 0.dp else SettingsDesignTokens.compactInset
                    } else SettingsDesignTokens.tvHorizontalInset
                ) {
                    items(uiState.providers, key = { it.id }) { provider ->
                        ProviderSelectorTab(
                            provider = provider,
                            isSelected = provider.id == selectedProvider.id,
                            use = uiState.providerUse(provider.id),
                            showType = uiState.providers.count { it.name == provider.name } > 1,
                            onClick = { selectedProviderId = provider.id },
                            modifier = if (provider.id == selectedProvider.id) {
                                Modifier
                                    .focusRequester(selectedTabFocus)
                                    .then(if (targetItemId == "sources.active_provider") targetFocusModifier else Modifier)
                            } else Modifier,
                        )
                    }
                }
            }
            ProviderSettingsCard(
                provider = selectedProvider,
                use = uiState.providerUse(selectedProvider.id),
                isActiveProvider = selectedProvider.id == uiState.activeProviderId,
                availability = uiState.providerAvailabilityById[selectedProvider.id]
                    ?: ProviderAvailabilityUiState(),
                isSyncing = uiState.isSyncing,
                appTimeFormat = uiState.appTimeFormat,
                xtreamLiveOnboardingPhase = uiState.xtreamLiveOnboardingPhaseByProvider[selectedProvider.id],
                xtreamLiveOnboarding = uiState.xtreamLiveOnboardingByProvider[selectedProvider.id],
                xtreamIndexSectionStatuses = uiState.xtreamIndexSectionStatusByProvider[selectedProvider.id].orEmpty(),
                diagnostics = uiState.diagnosticsByProvider[selectedProvider.id],
                databaseMaintenance = uiState.databaseMaintenance,
                syncWarnings = uiState.syncWarningsByProvider[selectedProvider.id].orEmpty(),
                guideLastError = uiState.guideLastErrorByProvider[selectedProvider.id],
                onRetryWarningAction = { action -> viewModel.retryWarningAction(selectedProvider.id, action) },
                onConnect = { viewModel.setActiveProvider(selectedProvider.id) },
                onCheckAvailability = { viewModel.checkProviderAvailability(selectedProvider.id) },
                onRefresh = {
                    providerState.pendingSyncProviderId = selectedProvider.id
                    providerState.customSyncSelections = availableSyncSelections(selectedProvider).toSet()
                    providerState.showProviderSyncDialog = true
                },
                onDelete = { providerState.pendingDeleteProviderId = selectedProvider.id },
                onEdit = { onEditProvider(selectedProvider) },
                onParentalControl = { onNavigateToParentalControl(selectedProvider.id) },
                onToggleM3uVodClassification = { enabled ->
                    viewModel.setM3uVodClassificationEnabled(selectedProvider.id, enabled)
                },
                onRefreshM3uClassification = {
                    viewModel.refreshProviderClassification(selectedProvider.id)
                },
                targetItemId = targetItemId,
                targetFocusModifier = targetFocusModifier,
            )

            Spacer(modifier = Modifier.height(12.dp))
            SettingsProviderQualityControls(
                providerId = selectedProvider.id,
                preference = providerQualityPreference,
                globalProfileLimit = uiState.playbackQualityPreferences.profileLimit(),
                onChange = { preference ->
                    viewModel.setPlaybackQualityPreference(qualityPreferenceScope, preference)
                }
            )

            Spacer(modifier = Modifier.height(18.dp))
            // Directly under the provider: choosing a combined source is the alternative to using one provider.
            if (uiState.availableM3uProviders.size > 1 || uiState.combinedProfiles.isNotEmpty()) {
                CombinedM3uProfilesCard(
                    profiles = uiState.combinedProfiles,
                    availableProviders = uiState.availableM3uProviders,
                    selectedProfileId = providerState.selectedCombinedProfileId,
                    activeLiveSource = uiState.activeLiveSource,
                    onSelectProfile = { providerState.selectedCombinedProfileId = it },
                    onCreateProfile = { providerState.showCreateCombinedDialog = true },
                    onActivateProfile = { profileId -> viewModel.setActiveCombinedProfile(profileId) },
                    onDeleteProfile = { profileId ->
                        if (providerState.selectedCombinedProfileId == profileId) {
                            providerState.selectedCombinedProfileId = null
                        }
                        viewModel.deleteCombinedProfile(profileId)
                    },
                    onRenameProfile = { profileId ->
                        providerState.selectedCombinedProfileId = profileId
                        providerState.showRenameCombinedDialog = true
                    },
                    onOptionsProfile = { profileId ->
                        providerState.selectedCombinedProfileId = profileId
                        providerState.showCombinedOptionsDialog = true
                    },
                    onAddProvider = { profileId ->
                        providerState.selectedCombinedProfileId = profileId
                        providerState.showAddCombinedMemberDialog = true
                    },
                    onRemoveProvider = { profileId, providerId ->
                        viewModel.removeProviderFromCombinedProfile(profileId, providerId)
                    },
                    onToggleProviderEnabled = { profileId, providerId, enabled ->
                        viewModel.setCombinedProviderEnabled(profileId, providerId, enabled)
                    },
                    onMoveProvider = { profileId, providerId, moveUp ->
                        viewModel.moveCombinedProvider(profileId, providerId, moveUp)
                    },
                    targetItemId = targetItemId,
                    targetFocusModifier = targetFocusModifier,
                )
                Spacer(modifier = Modifier.height(18.dp))
            }
            AutomaticSyncSettingsCard(
                viewModel = viewModel,
                modifier = if (targetItemId == "sources.automatic_sync") targetFocusModifier else Modifier,
            )
            Spacer(modifier = Modifier.height(18.dp))
            AutomaticSyncSettingsCard(viewModel = viewModel, provider = selectedProvider)
        }
    }

}
