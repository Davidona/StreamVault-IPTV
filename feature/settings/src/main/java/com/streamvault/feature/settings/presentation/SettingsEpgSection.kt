package com.streamvault.feature.settings.presentation

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.sizeIn
import com.streamvault.core.ui.layout.currentAppLayout
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamvault.core.ui.components.PhoneAddQrPanel
import com.streamvault.domain.phone.PhoneAddKind
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.withFrameNanos
import com.streamvault.core.ui.design.requestFocusSafely
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.compose.foundation.lazy.items
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.core.ui.theme.Primary
import com.streamvault.core.ui.theme.SurfaceElevated
import com.streamvault.core.ui.theme.SurfaceHighlight
import com.streamvault.domain.model.ChannelLogoSourcePolicy
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.contentPolicy
import com.streamvault.feature.settings.R

fun LazyListScope.epgSourcesSection(
    uiState: SettingsUiState,
    viewModel: SettingsViewModel,
    firstFocusModifier: Modifier = Modifier,
    targetItemId: String? = null,
    targetFocusModifier: Modifier = Modifier,
    // False on phones: the QR pairing session (add a guide source from a second device) is a television flow, and
    // nothing here may start it there.
    showAddFromPhoneQr: Boolean = true,
    // Opens the provider form, where Xtream and Stalker turn their TV guide on and off.
    onEditProvider: (com.streamvault.domain.model.LegacyProvider) -> Unit = {},
) {
    val epgSources = uiState.epgSources
    val providers = uiState.providers

    item {
        Text(
            text = stringResource(R.string.settings_epg_sources_title),
            style = MaterialTheme.typography.titleMedium,
            color = Primary,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Text(
            text = stringResource(R.string.settings_epg_sources_description),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            modifier = Modifier.padding(bottom = 16.dp)
        )
    }

    item {
        AddEpgSourceCard(
            viewModel = viewModel,
            firstFocusModifier = if (targetItemId == "guide.source.add") {
                targetFocusModifier
            } else firstFocusModifier,
        )
    }

    if (showAddFromPhoneQr) item {
        val phoneState by viewModel.phoneAddState.collectAsStateWithLifecycle()
        PhoneAddQrPanel(
            url = phoneState.url.takeIf { phoneState.kind == PhoneAddKind.EPG },
            title = stringResource(R.string.settings_epg_add_source),
            description = stringResource(R.string.settings_epg_phone_qr_warning),
            status = when {
                phoneState.kind != PhoneAddKind.EPG -> null
                phoneState.completed -> stringResource(R.string.settings_epg_phone_qr_complete)
                phoneState.error -> stringResource(R.string.settings_epg_phone_qr_error)
                // An expired session keeps its kind but has no url; Show QR code then issues a fresh one.
                phoneState.url == null && !phoneState.busy -> stringResource(R.string.settings_epg_phone_qr_expired)
                else -> null
            },
            startLabel = stringResource(R.string.settings_epg_phone_qr_start),
            stopLabel = stringResource(R.string.settings_epg_phone_qr_stop),
            onStart = viewModel::startEpgPhoneAdd,
            onStop = viewModel::stopEpgPhoneAdd,
        )
    }

    if (epgSources.isEmpty()) {
        item {
            Text(
                text = stringResource(R.string.settings_epg_sources_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                modifier = Modifier.padding(vertical = 16.dp)
            )
        }
    } else {
        items(epgSources, key = { source -> "epg-source-${source.id}" }) { source ->
            EpgSourceCard(
                source = source,
                isRefreshing = source.id in uiState.refreshingEpgSourceIds,
                pendingDelete = uiState.epgPendingDeleteSourceId == source.id,
                onToggleEnabled = { enabled -> viewModel.toggleEpgSourceEnabled(source.id, enabled) },
                onRefresh = { viewModel.refreshEpgSource(source.id) },
                onUpdateTimezone = { timezoneId, onSuccess, onError ->
                    viewModel.updateEpgSourceTimezone(source, timezoneId, onSuccess, onError)
                },
                onSetPendingDelete = { pending ->
                    viewModel.setPendingDeleteEpgSource(if (pending) source.id else null)
                },
                onDelete = { viewModel.deleteEpgSource(source.id) }
                ,
                modifier = if (
                    targetItemId in setOf(
                        "guide.source.enabled",
                        "guide.source.refresh",
                        "guide.source.timezone",
                        "guide.source.delete",
                    ) && source.id == epgSources.first().id
                ) targetFocusModifier else Modifier,
            )
        }
    }

    if (providers.isNotEmpty() && epgSources.isNotEmpty()) {
        item {
            Text(
                text = stringResource(R.string.settings_epg_assignments_title),
                style = MaterialTheme.typography.titleMedium,
                color = Primary,
                modifier = Modifier.padding(top = 24.dp, bottom = 8.dp)
            )
            Text(
                text = stringResource(R.string.settings_epg_assignments_description),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }
        items(providers, key = { provider -> "epg-provider-${provider.id}" }) { provider ->
            val assignments = uiState.epgSourceAssignments[provider.id].orEmpty()
            val resolutionSummary = uiState.epgResolutionSummaries[provider.id]
            val assignedSourceIds = assignments.map { it.epgSourceId }.toSet()
            val unassignedSources = epgSources.filter { it.id !in assignedSourceIds }

            LaunchedEffect(provider.id) {
                viewModel.loadEpgAssignments(provider.id)
            }

            ProviderEpgAssignmentsCard(
                providerName = provider.name,
                assignments = assignments,
                resolutionSummary = resolutionSummary,
                unassignedSources = unassignedSources,
                onMoveUp = { epgSourceId -> viewModel.moveEpgSourceAssignmentUp(provider.id, epgSourceId) },
                onMoveDown = { epgSourceId -> viewModel.moveEpgSourceAssignmentDown(provider.id, epgSourceId) },
                onRemove = { epgSourceId -> viewModel.unassignEpgSourceFromProvider(provider.id, epgSourceId) },
                onAssign = { epgSourceId -> viewModel.assignEpgSourceToProvider(provider.id, epgSourceId) },
                modifier = if (
                    targetItemId == "guide.assignment" && provider.id == providers.first().id
                ) targetFocusModifier else Modifier,
            )
            if (supportsGuideAndLogoPolicy(provider.type)) {
                val contentPolicy = provider.contentPolicy()
                ProviderGuideAndLogoPolicyCard(
                    providerName = provider.name,
                    // Xtream and Stalker turn the guide off with the provider's TV guide switch, not a source choice.
                    guideSwitchable = contentPolicy.sectionsSwitchable,
                    guideOff = contentPolicy.sectionsSwitchable && !contentPolicy.guideEnabled,
                    onEditProvider = { onEditProvider(provider) },
                    guideSourcePolicy = provider.guideSourcePolicy,
                    channelLogoSourcePolicy = provider.channelLogoSourcePolicy,
                    onGuideSourceSelected = { policy -> viewModel.setGuideSourcePolicy(provider.id, policy) },
                    onLogoSourceSelected = { policy -> viewModel.setChannelLogoSourcePolicy(provider.id, policy) },
                    modifier = if (
                        targetItemId in setOf("guide.policy", "guide.logo_policy") &&
                            provider.id == providers.first().id
                    ) targetFocusModifier else Modifier,
                )
            }
        }
    }

    if (providers.isNotEmpty()) {
        item {
            Text(
                text = stringResource(R.string.settings_epg_time_shift_title),
                style = MaterialTheme.typography.titleMedium,
                color = Primary,
                modifier = Modifier.padding(top = 24.dp, bottom = 8.dp)
            )
            Text(
                text = stringResource(R.string.settings_epg_time_shift_description),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }
        items(providers, key = { provider -> "epg-shift-${provider.id}" }) { provider ->
            val shiftMinutes = uiState.epgTimeShiftMinutesByProvider[provider.id] ?: 0
            EpgTimeShiftCard(
                providerName = provider.name,
                shiftMinutes = shiftMinutes,
                onAdjust = { delta -> viewModel.adjustEpgTimeShift(provider.id, delta) },
                onReset = { viewModel.resetEpgTimeShift(provider.id) },
                timezoneId = uiState.epgTimezoneByProvider[provider.id],
                onSetTimezone = { input, onResult -> viewModel.setEpgProviderTimezone(provider.id, input, onResult) },
                modifier = if (
                    targetItemId == "guide.time_shift" && provider.id == providers.first().id
                ) targetFocusModifier else Modifier,
            )
        }
    }
}

@Composable
private fun ProviderGuideAndLogoPolicyCard(
    providerName: String,
    guideSwitchable: Boolean,
    guideOff: Boolean,
    onEditProvider: () -> Unit,
    guideSourcePolicy: GuideSourcePolicy,
    channelLogoSourcePolicy: ChannelLogoSourcePolicy,
    onGuideSourceSelected: (GuideSourcePolicy) -> Unit,
    onLogoSourceSelected: (ChannelLogoSourcePolicy) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .settingsDetailPanel()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.settings_epg_provider_controls, providerName),
            style = MaterialTheme.typography.titleSmall,
            color = OnSurface,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = stringResource(R.string.settings_epg_provider_controls_description),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
        if (guideOff) {
            Text(
                text = stringResource(R.string.settings_epg_guide_off_notice),
                style = MaterialTheme.typography.bodySmall,
                color = OnSurface
            )
            ClickableSettingsRow(
                label = stringResource(R.string.settings_epg_guide_off_edit),
                value = "",
                onClick = onEditProvider,
            )
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GuideSourcePolicy.entries
                    .filter { policy -> !guideSwitchable || policy != GuideSourcePolicy.DISABLED }
                    .forEach { policy ->
                        PolicyChip(
                            text = guideSourceLabel(policy),
                            selected = guideSourcePolicy == policy,
                            onClick = { onGuideSourceSelected(policy) }
                        )
                    }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChannelLogoSourcePolicy.entries.forEach { policy ->
                PolicyChip(
                    text = logoSourceLabel(policy),
                    selected = channelLogoSourcePolicy == policy,
                    onClick = { onLogoSourceSelected(policy) }
                )
            }
        }
    }
}

@Composable
private fun PolicyChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val phone = currentAppLayout().isPhone
    TvClickableSurface(
        onClick = onClick,
        modifier = if (phone) Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp) else Modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Primary.copy(alpha = 0.22f) else SurfaceElevated,
            focusedContainerColor = if (selected) Primary.copy(alpha = 0.32f) else SurfaceHighlight
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, if (selected) Primary else OnSurface.copy(alpha = 0.16f))),
            focusedBorder = Border(BorderStroke(2.dp, Primary))
        ),
        glow = ClickableSurfaceDefaults.glow(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f)
    ) {
        Text(
            text = text,
            modifier = if (phone) {
                // The surface does not hand its minimum size to its content: 16dp above and below a 16sp line is 48dp.
                Modifier.padding(horizontal = 12.dp, vertical = 16.dp)
            } else {
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            },
            style = MaterialTheme.typography.labelMedium,
            color = OnSurface
        )
    }
}

@Composable
private fun guideSourceLabel(policy: GuideSourcePolicy): String = stringResource(when (policy) {
    GuideSourcePolicy.AUTO -> R.string.settings_epg_policy_auto
    GuideSourcePolicy.EXTERNAL_ONLY -> R.string.settings_epg_policy_external_only
    GuideSourcePolicy.PROVIDER_ONLY -> R.string.settings_epg_policy_provider_only
    GuideSourcePolicy.DISABLED -> R.string.settings_epg_policy_disabled
})

@Composable
private fun logoSourceLabel(policy: ChannelLogoSourcePolicy): String = stringResource(when (policy) {
    ChannelLogoSourcePolicy.SUPPLIER_PREFERRED -> R.string.settings_epg_logo_supplier_preferred
    ChannelLogoSourcePolicy.EPG_PREFERRED -> R.string.settings_epg_logo_epg_preferred
    ChannelLogoSourcePolicy.SUPPLIER_ONLY -> R.string.settings_epg_logo_supplier_only
    ChannelLogoSourcePolicy.EPG_ONLY -> R.string.settings_epg_logo_epg_only
})

private fun supportsGuideAndLogoPolicy(providerType: ProviderType): Boolean = when (providerType) {
    ProviderType.XTREAM_CODES,
    ProviderType.STALKER_PORTAL,
    ProviderType.M3U -> true
    ProviderType.JELLYFIN -> false
}

@Composable
private fun EpgTimeShiftCard(
    providerName: String,
    shiftMinutes: Int,
    onAdjust: (Int) -> Unit,
    onReset: () -> Unit,
    timezoneId: String?,
    onSetTimezone: (String?, (Boolean) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val settingsColors = SettingsDesignTokens.colors(com.streamvault.core.ui.design.AppColors.current)
    val phone = currentAppLayout().isPhone
    var editingTimezone by remember(providerName) { mutableStateOf(false) }
    var timezoneInput by remember(providerName, timezoneId) { mutableStateOf(timezoneId.orEmpty()) }
    var timezoneInvalid by remember(providerName) { mutableStateOf(false) }
    val timezoneButtonFocus = remember { FocusRequester() }
    val timezoneFieldFocus = remember { FocusRequester() }
    // Focus moves only after the user toggles the editor: into the field on open, back to the
    // Timezone button on close, so Save/Cancel never leave focus on a removed node (rule 18).
    var timezoneEditorToggled by remember(providerName) { mutableStateOf(false) }
    LaunchedEffect(editingTimezone, timezoneEditorToggled) {
        if (!timezoneEditorToggled) return@LaunchedEffect
        withFrameNanos { }
        if (editingTimezone) {
            timezoneFieldFocus.requestFocusSafely(tag = "EpgTimeShiftCard", target = "Provider timezone field")
        } else {
            timezoneButtonFocus.requestFocusSafely(tag = "EpgTimeShiftCard", target = "Provider timezone button")
        }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .settingsDetailPanel()
            .padding(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = providerName,
                    style = MaterialTheme.typography.titleSmall,
                    color = settingsColors.primaryText,
                    fontWeight = FontWeight.SemiBold,
                    // A long provider name must not push the shift label off a phone's width.
                    modifier = if (phone) Modifier.weight(1f) else Modifier,
                    maxLines = if (phone) 2 else Int.MAX_VALUE,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                Text(
                    text = formatShiftLabel(shiftMinutes),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (shiftMinutes == 0) TextSecondary else Primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ShiftAdjustButton("−1h", onClick = { onAdjust(-60) })
                ShiftAdjustButton("−30m", onClick = { onAdjust(-30) })
                ShiftAdjustButton("−15m", onClick = { onAdjust(-15) })
                ShiftAdjustButton("−5m", onClick = { onAdjust(-5) })
                ShiftAdjustButton(stringResource(R.string.settings_epg_reset_shift), onClick = onReset, enabled = shiftMinutes != 0)
                ShiftAdjustButton("+5m", onClick = { onAdjust(5) })
                ShiftAdjustButton("+15m", onClick = { onAdjust(15) })
                ShiftAdjustButton("+30m", onClick = { onAdjust(30) })
                ShiftAdjustButton("+1h", onClick = { onAdjust(60) })
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_epg_timezone_value, timezoneId ?: "UTC"),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = settingsColors.secondaryText,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                ShiftAdjustButton(
                    stringResource(R.string.settings_epg_timezone_action),
                    onClick = {
                        timezoneInput = timezoneId.orEmpty()
                        timezoneInvalid = false
                        editingTimezone = !editingTimezone
                        timezoneEditorToggled = true
                    },
                    modifier = Modifier.focusRequester(timezoneButtonFocus)
                )
            }
            if (editingTimezone) {
                Text(
                    text = stringResource(R.string.settings_epg_provider_timezone_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = settingsColors.secondaryText
                )
                EpgSourceTextField(
                    value = timezoneInput,
                    onValueChange = {
                        timezoneInput = it
                        timezoneInvalid = false
                    },
                    placeholder = stringResource(R.string.settings_epg_provider_timezone_hint),
                    modifier = Modifier.focusRequester(timezoneFieldFocus)
                )
                if (timezoneInvalid) {
                    // `live` text is under 4.5:1 on this panel in some themes, so the message uses
                    // textPrimary and the error state is carried by a live-tinted icon (rules 7, 10).
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(SettingsDesignTokens.space8)
                    ) {
                        androidx.tv.material3.Icon(
                            imageVector = androidx.compose.material.icons.Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = settingsColors.error,
                            modifier = Modifier.size(SettingsDesignTokens.space16)
                        )
                        Text(
                            text = stringResource(R.string.settings_epg_provider_timezone_invalid),
                            style = MaterialTheme.typography.bodySmall,
                            color = settingsColors.primaryText,
                            maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }
                // Inline editor inside a settings card: Save is secondary and Cancel tertiary, so the
                // card never shows a filled brand button next to the screen's own actions (rules 12, 13).
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ShiftAdjustButton(
                        stringResource(R.string.settings_epg_timezone_save),
                        onClick = {
                            onSetTimezone(timezoneInput) { valid ->
                                if (valid) editingTimezone = false else timezoneInvalid = true
                            }
                        }
                    )
                    ShiftAdjustButton(
                        stringResource(R.string.settings_cancel),
                        tertiary = true,
                        onClick = { editingTimezone = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun ShiftAdjustButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tertiary: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val settingsColors = SettingsDesignTokens.colors(com.streamvault.core.ui.design.AppColors.current)
    val phone = currentAppLayout().isPhone
    TvClickableSurface(
        onClick = onClick,
        modifier = if (phone) modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp) else modifier,
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        colors = ClickableSurfaceDefaults.colors(
            // Secondary: filled surfaceElevated. Tertiary: text only until focused.
            containerColor = if (tertiary) Color.Transparent else settingsColors.searchSurface,
            contentColor = settingsColors.primaryText,
            focusedContainerColor = settingsColors.focusedSurface,
            focusedContentColor = settingsColors.primaryText,
            disabledContainerColor = settingsColors.groupSurface,
            disabledContentColor = settingsColors.disabledText,
        ),
        // No stroke at rest (AGENTS.md rule 14); the focus ring is the only stroke.
        border = ClickableSurfaceDefaults.border(
            border = Border.None,
            focusedBorder = Border(
                border = androidx.compose.foundation.BorderStroke(SettingsDesignTokens.focusStroke, settingsColors.focusOutline)
            ),
        )
    ) {
        Text(
            text = label,
            modifier = if (phone) {
                // The surface does not hand its minimum size to its content: 16dp above and below a 16sp line is 48dp.
                Modifier.padding(horizontal = 12.dp, vertical = 16.dp)
            } else {
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            },
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) settingsColors.primaryText else settingsColors.disabledText,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun formatShiftLabel(minutes: Int): String {
    if (minutes == 0) return stringResource(R.string.settings_epg_no_shift)
    val sign = if (minutes < 0) "−" else "+"
    val abs = kotlin.math.abs(minutes)
    val hours = abs / 60
    val mins = abs % 60
    return when {
        hours > 0 && mins > 0 -> "$sign${hours}h ${mins}m"
        hours > 0 -> "$sign${hours}h"
        else -> "$sign${mins}m"
    }
}

