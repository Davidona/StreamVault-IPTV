package com.streamvault.feature.settings.presentation

import com.streamvault.core.ui.time.createTimeFormat
import com.streamvault.core.ui.time.LocalUiTimeFormat
import com.streamvault.core.ui.layout.currentAppLayout
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import com.streamvault.core.ui.design.focusDownTo
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.theme.*
import com.streamvault.domain.model.AppTimeFormat
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.contentPolicy

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
public fun ProviderSettingsCard(
    provider: Provider,
    use: ProviderUse,
    /** The provider flagged active in the database; a combined source leaves that flag on one of the providers. */
    isActiveProvider: Boolean,
    availability: ProviderAvailabilityUiState,
    isSyncing: Boolean,
    appTimeFormat: AppTimeFormat,
    xtreamLiveOnboardingPhase: String?,
    xtreamLiveOnboarding: XtreamLiveOnboardingUiModel?,
    xtreamIndexSectionStatuses: Map<String, ProviderCatalogCountStatus>,
    diagnostics: ProviderDiagnosticsUiModel?,
    databaseMaintenance: DatabaseMaintenanceUiModel?,
    syncWarnings: List<SettingsSyncWarning>,
    guideLastError: String? = null,
    onRetryWarningAction: (ProviderWarningAction) -> Unit,
    onConnect: () -> Unit,
    onCheckAvailability: () -> Unit,
    onRefresh: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit,
    onParentalControl: () -> Unit,
    onToggleM3uVodClassification: (Boolean) -> Unit,
    onRefreshM3uClassification: () -> Unit,
    targetItemId: String? = null,
    targetFocusModifier: Modifier = Modifier,
) {
    var diagnosticsExpanded by rememberSaveable(provider.id) { mutableStateOf(false) }
    val primaryActionFocusRequester = remember { FocusRequester() }
    val liveOnboardingIncomplete = provider.type == ProviderType.XTREAM_CODES &&
        provider.status == ProviderStatus.PARTIAL &&
        !isActiveProvider
    val liveOnboardingMessageRes = if (liveOnboardingIncomplete) {
        xtreamLiveOnboardingMessageRes(xtreamLiveOnboardingPhase)
    } else {
        null
    }
    // Use Column layout - provider info + buttons below as separate focusable items
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsDetailPanel(accented = use != ProviderUse.NotInUse)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Provider info
        val identity: @Composable (Modifier) -> Unit = { identityModifier ->
            Column(identityModifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = breakableProviderName(provider.name),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    color = OnBackground
                )
                Text(
                    text = diagnostics?.sourceLabel ?: stringResource(providerTypeLabelRes(provider)),
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
            }
        }
        val badges: @Composable () -> Unit = {
            ProviderConnectionStatusBadge(availability)
            if (use != ProviderUse.NotInUse) {
                SourceInUseBadge(inCombinedSource = use == ProviderUse.InCombinedSource)
            }
        }
        if (currentAppLayout().isPhone) {
            // Beside the badges a phone leaves the name a few letters of width, one syllable per line.
            identity(Modifier.fillMaxWidth())
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) { badges() }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                identity(Modifier.weight(1f))
                badges()
            }
        }

        Row(
            // The right-aligned check chip sits nearest the delete button, so default Down would land on it.
            modifier = Modifier.fillMaxWidth().focusDownTo(primaryActionFocusRequester),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (availability.checkedAt > 0L) {
                val appLocale = LocalContext.current.resources.configuration.locales[0]
                Text(
                    text = formatProviderSummary(
                        listOf(
                            stringResource(R.string.settings_provider_connection_last_checked),
                            LocalUiTimeFormat.current.createTimeFormat(appLocale)
                                .format(java.util.Date(availability.checkedAt))
                        )
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            CompactSettingsActionChip(
                label = stringResource(
                    if (availability.isChecking) R.string.settings_provider_connection_checking
                    else R.string.settings_provider_connection_check_now
                ),
                accent = Secondary,
                tone = SettingsChipTone.Secondary,
                enabled = !availability.isChecking,
                onClick = onCheckAvailability
            )
        }

        // Expiration Date
        val expDate = provider.expirationDate
        val expirationText = when (expDate) {
            null -> stringResource(R.string.settings_expiration_unknown)
            Long.MAX_VALUE -> stringResource(R.string.settings_expiration_never)
            else -> stringResource(
                R.string.settings_expires,
                java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault())
                    .format(java.util.Date(expDate))
            )
        }
        Text(
            text = expirationText,
            style = MaterialTheme.typography.bodySmall,
            color = if (expDate != null && expDate < System.currentTimeMillis() && expDate != Long.MAX_VALUE) ErrorColor else TextSecondary
        )

        val contentPolicy = provider.contentPolicy()
        val turnedOff = turnedOffSectionLabels(contentPolicy)
        if (turnedOff.isNotEmpty()) {
            Text(
                text = stringResource(
                    R.string.settings_provider_content_off,
                    turnedOff.map { stringResource(it) }.joinToString(", ")
                ),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (liveOnboardingMessageRes != null) {
            Text(
                text = stringResource(liveOnboardingMessageRes),
                style = MaterialTheme.typography.bodySmall,
                color = Secondary
            )
            xtreamLiveOnboarding?.let { onboarding ->
                Text(
                    text = onboarding.summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
        }

        if (syncWarnings.isNotEmpty()) {
            ProviderSyncWarningsPanel(
                providerType = provider.type,
                syncWarnings = syncWarnings,
                isSyncing = isSyncing,
                onRetryWarningAction = onRetryWarningAction
            )
        }

        ProviderActionButtons(
            use = use,
            isSyncing = isSyncing,
            liveOnboardingIncomplete = liveOnboardingIncomplete,
            onConnect = onConnect,
            onRefresh = onRefresh,
            onEdit = onEdit,
            onDelete = onDelete,
            onParentalControl = onParentalControl,
            targetItemId = targetItemId,
            targetFocusModifier = targetFocusModifier,
            primaryFocusRequester = primaryActionFocusRequester,
        )

        diagnostics?.let { model ->
            Text(
                text = formatProviderSummary(
                    listOf(model.sourceLabel, model.connectionSummary, model.expirySummary)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = OnSurface
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Sections the provider has turned off have no count to show.
                if (contentPolicy.showsTile(ContentTile.LIVE)) {
                    ProviderCompactStat(
                        title = stringResource(R.string.settings_diagnostic_live),
                        value = model.liveCatalogCount(liveOnboardingIncomplete, xtreamLiveOnboardingPhase),
                        modifier = Modifier.weight(1f)
                    )
                }
                if (contentPolicy.showsTile(ContentTile.MOVIES)) {
                    ProviderCompactStat(
                        title = stringResource(R.string.settings_diagnostic_movies),
                        value = model.movieCatalogCount(xtreamIndexSectionStatuses["MOVIE"]),
                        syncingLabel = stringResource(R.string.settings_catalog_count_indexing),
                        modifier = Modifier.weight(1f)
                    )
                }
                if (provider.type != ProviderType.M3U && contentPolicy.showsTile(ContentTile.SERIES)) {
                    ProviderCompactStat(
                        title = stringResource(R.string.settings_diagnostic_series),
                        value = model.seriesCatalogCount(xtreamIndexSectionStatuses["SERIES"]),
                        syncingLabel = stringResource(R.string.settings_catalog_count_indexing),
                        modifier = Modifier.weight(1f)
                    )
                }
                if (contentPolicy.showsTile(ContentTile.GUIDE)) {
                    ProviderCompactStat(
                        title = stringResource(R.string.settings_diagnostic_epg),
                        value = model.epgCatalogCount(xtreamIndexSectionStatuses["EPG"]),
                        syncingLabel = stringResource(R.string.settings_catalog_count_indexing),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            guideLastError?.let { reason ->
                // The reason from the last failed guide sync, so a failure is diagnosable without logcat.
                val reasonText = formatGuideLastError(LocalContext.current, reason)
                Text(
                    text = stringResource(R.string.settings_provider_guide_last_error, reasonText),
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceDim,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            val movieIndexInProgress = xtreamIndexSectionStatuses["MOVIE"] in setOf(
                    ProviderCatalogCountStatus.QUEUED,
                    ProviderCatalogCountStatus.SYNCING
                )
            ClickableSettingsRow(
                label = stringResource(
                    if (diagnosticsExpanded) R.string.settings_provider_diagnostics_hide
                    else R.string.settings_provider_diagnostics_show
                ),
                value = model.capabilitySummary,
                onClick = { diagnosticsExpanded = !diagnosticsExpanded },
            )
            if (diagnosticsExpanded) {
                ProviderDiagnosticsPanel(
                    provider = provider,
                    diagnostics = model,
                    appTimeFormat = appTimeFormat,
                    movieIndexInProgress = movieIndexInProgress,
                    databaseMaintenance = databaseMaintenance
                )
            }
        }

        if (provider.type == ProviderType.M3U) {
            ProviderM3uOptionsPanel(
                m3uVodClassificationEnabled = provider.m3uVodClassificationEnabled,
                isSyncing = isSyncing,
                onToggleM3uVodClassification = onToggleM3uVodClassification,
                onRefreshM3uClassification = onRefreshM3uClassification,
                classificationModifier = if (targetItemId == "sources.m3u_vod_classification") {
                    targetFocusModifier
                } else Modifier,
            )
        }

    }
}



public fun xtreamLiveOnboardingMessageRes(phase: String?): Int = when (phase?.uppercase()) {
    "STARTING" -> R.string.settings_provider_live_onboarding_starting
    "FETCHING" -> R.string.settings_provider_live_onboarding_fetching
    "RECOVERING" -> R.string.settings_provider_live_onboarding_recovering
    "STAGED" -> R.string.settings_provider_live_onboarding_staged
    "COMMITTING" -> R.string.settings_provider_live_onboarding_committing
    "FAILED" -> R.string.settings_provider_live_onboarding_failed
    else -> R.string.settings_provider_live_onboarding_incomplete
}

public fun ProviderDiagnosticsUiModel.liveCatalogCount(
    liveOnboardingIncomplete: Boolean,
    xtreamLiveOnboardingPhase: String?
): ProviderCatalogCountUiModel {
    if (liveOnboardingIncomplete) {
        return ProviderCatalogCountUiModel(
            count = liveCount,
            status = when (xtreamLiveOnboardingPhase?.uppercase()) {
                "FAILED" -> ProviderCatalogCountStatus.FAILED
                "STARTING", "FETCHING", "RECOVERING", "STAGED", "COMMITTING" -> ProviderCatalogCountStatus.SYNCING
                else -> ProviderCatalogCountStatus.PENDING
            }
        )
    }
    return if (lastLiveSuccess > 0L || liveCount > 0) {
        ProviderCatalogCountUiModel(liveCount, ProviderCatalogCountStatus.READY)
    } else {
        ProviderCatalogCountUiModel(liveCount, ProviderCatalogCountStatus.PENDING)
    }
}

public fun ProviderDiagnosticsUiModel.movieCatalogCount(
    jobStatus: ProviderCatalogCountStatus?
): ProviderCatalogCountUiModel = sectionCatalogCount(
    count = movieCount,
    lastSuccess = lastMovieSuccess,
    jobStatus = jobStatus
)

public fun ProviderDiagnosticsUiModel.seriesCatalogCount(
    jobStatus: ProviderCatalogCountStatus?
): ProviderCatalogCountUiModel = sectionCatalogCount(
    count = seriesCount,
    lastSuccess = lastSeriesSuccess,
    jobStatus = jobStatus
)

public fun ProviderDiagnosticsUiModel.epgCatalogCount(
    jobStatus: ProviderCatalogCountStatus?
): ProviderCatalogCountUiModel = sectionCatalogCount(
    count = epgCount,
    lastSuccess = lastEpgSuccess,
    jobStatus = jobStatus
)

public fun sectionCatalogCount(
    count: Int,
    lastSuccess: Long,
    jobStatus: ProviderCatalogCountStatus?
): ProviderCatalogCountUiModel {
    if (jobStatus != null && jobStatus != ProviderCatalogCountStatus.READY) {
        return ProviderCatalogCountUiModel(count, jobStatus)
    }
    return if (lastSuccess > 0L || count > 0) {
        ProviderCatalogCountUiModel(count, ProviderCatalogCountStatus.READY)
    } else {
        ProviderCatalogCountUiModel(count, ProviderCatalogCountStatus.PENDING)
    }
}

/** Labels of the sections an Xtream or Stalker provider has turned off, in card order; empty for other types. */
internal fun turnedOffSectionLabels(policy: com.streamvault.domain.model.ProviderContentPolicy): List<Int> {
    if (!policy.sectionsSwitchable) return emptyList()
    return buildList {
        if (!policy.liveEnabled) add(R.string.settings_diagnostic_live)
        if (!policy.moviesEnabled) add(R.string.settings_diagnostic_movies)
        if (!policy.isEnabled(com.streamvault.domain.model.ProviderContentSection.SERIES)) {
            add(R.string.settings_diagnostic_series)
        }
        // The guide follows Live TV; it is listed on its own only when Live TV is on.
        if (policy.liveEnabled && !policy.guideEnabled) add(R.string.settings_diagnostic_epg)
    }
}

internal enum class ContentTile { LIVE, MOVIES, SERIES, GUIDE }

/** Every tile shows for providers without content switches; Xtream and Stalker hide the ones turned off. */
internal fun com.streamvault.domain.model.ProviderContentPolicy.showsTile(tile: ContentTile): Boolean =
    !sectionsSwitchable || when (tile) {
        ContentTile.LIVE -> liveEnabled
        ContentTile.MOVIES -> moviesEnabled
        ContentTile.SERIES -> isEnabled(com.streamvault.domain.model.ProviderContentSection.SERIES)
        ContentTile.GUIDE -> guideEnabled
    }

internal fun formatProviderSummary(parts: List<String>): String =
    parts.filter(String::isNotBlank).joinToString(" • ")




