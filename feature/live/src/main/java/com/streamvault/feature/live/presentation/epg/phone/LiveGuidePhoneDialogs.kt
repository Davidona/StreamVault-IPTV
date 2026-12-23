package com.streamvault.feature.live.presentation.epg.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.interaction.TvTertiaryButton
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ChannelEpgMapping
import com.streamvault.domain.model.EpgOverrideCandidate
import com.streamvault.domain.repository.EpgSourceRepository
import com.streamvault.feature.live.R
import com.streamvault.feature.live.home.localizedName
import com.streamvault.feature.live.home.matchesSearch
import com.streamvault.feature.live.presentation.epg.GuideChannelMode
import com.streamvault.feature.live.presentation.epg.GuideDensity
import com.streamvault.feature.live.presentation.epg.LiveGuideCategoryPickerLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideControlLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideDayRow
import com.streamvault.feature.live.presentation.epg.LiveGuideEpgOverrideLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideOptionsLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideProgramSearchRow
import com.streamvault.feature.live.presentation.epg.LiveGuideSearchField
import com.streamvault.feature.live.presentation.epg.LiveGuideSearchOverlayLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideTimeControlsRow
import com.streamvault.feature.live.presentation.epg.liveEpgSourceDisplayName
import com.streamvault.feature.live.presentation.epg.liveGuideOverrideSummary

private val OverrideListMaxHeight = 320.dp

/** Category picker as a phone sheet: the TV dialog's search, list order and lock label, in a bottom sheet. */
@Composable
internal fun LiveGuideCategoryPickerSheetPhone(
    categories: List<Category>,
    selectedCategoryId: Long,
    labels: LiveGuideCategoryPickerLabels,
    isCategoryLocked: (Category) -> Boolean,
    onDismiss: () -> Unit,
    onCategorySelected: (Category) -> Unit
) {
    val spacing = LocalAppSpacing.current
    var query by rememberSaveable { mutableStateOf("") }
    val resources = LocalContext.current.resources
    val filteredCategories = remember(categories, query, selectedCategoryId, resources) {
        val trimmed = query.trim()
        val baseCategories = if (trimmed.isBlank()) {
            categories
        } else {
            categories.filter { it.matchesSearch(trimmed, resources) }
        }
        val selectedCategory = baseCategories.firstOrNull { it.id == selectedCategoryId }
        buildList {
            if (selectedCategory != null) add(selectedCategory)
            addAll(baseCategories.filterNot { it.id == selectedCategoryId })
        }
    }
    LiveGuidePhoneSheet(
        title = labels.title,
        subtitle = labels.matchesCount(filteredCategories.size),
        onDismiss = onDismiss
    ) {
        LiveGuideProgramSearchRow(
            query = query,
            onQueryChange = { query = it },
            onClear = { query = "" },
            searchLabel = labels.searchLabel,
            searchPlaceholder = labels.searchPlaceholder,
            clearLabel = labels.clearSearch,
            contentPadding = PaddingValues(horizontal = spacing.md),
            showLabel = false
        )
        FocusSafeLazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
            fadeHeight = 0.dp
        ) {
            itemsIndexed(
                items = filteredCategories,
                key = { index, category -> "category:${category.id}:${category.name.trim()}:$index" }
            ) { _, category ->
                val locked = isCategoryLocked(category)
                LiveGuidePhoneChoiceRow(
                    label = category.localizedName(),
                    // Combined source: the provider leads the supporting line, so same-named categories differ.
                    supporting = listOfNotNull(
                        category.providerLabel,
                        when {
                            locked -> labels.parentalControl
                            category.count > 0 -> labels.channelCount(category.count)
                            else -> null
                        }
                    ).joinToString(" · ").ifBlank { null },
                    selected = category.id == selectedCategoryId,
                    onClick = { onCategorySelected(category) }
                )
            }
        }
    }
}

/** Programme search as a phone sheet. Apply is the one primary action; Clear & Close is secondary. */
@Composable
internal fun LiveGuideSearchSheetPhone(
    query: String,
    labels: LiveGuideSearchOverlayLabels,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val spacing = LocalAppSpacing.current
    LiveGuidePhoneSheet(title = labels.title, onDismiss = onDismiss) {
        LiveGuideProgramSearchRow(
            query = query,
            onQueryChange = onQueryChange,
            onClear = onClear,
            searchLabel = labels.title,
            searchPlaceholder = labels.searchPlaceholder,
            clearLabel = labels.clear,
            onSearch = { submitted ->
                onQueryChange(submitted)
                onDismiss()
            },
            contentPadding = PaddingValues(horizontal = spacing.md),
            showLabel = false
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            TvPrimaryButton(
                onClick = {
                    onQueryChange(query.trim())
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = LiveGuidePhoneMinTouchTarget)
            ) {
                Text(text = labels.apply, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TvSecondaryButton(
                onClick = {
                    onClear()
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                minHeight = LiveGuidePhoneMinTouchTarget
            ) {
                Text(text = labels.clearAndClose, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun OptionsSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = BrowseColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/**
 * Guide options as a phone sheet: the TV overlay's time jumps, day, mode, density, scheduled-only, favourites and
 * refresh. Time and day jumps close the sheet so the guide shows the result; the other settings stay open.
 * [showDensity] is false where only the now-and-next list is drawn, which has no row density.
 */
@Composable
internal fun LiveGuideOptionsSheetPhone(
    selectedDayStart: Long,
    selectedMode: GuideChannelMode,
    selectedDensity: GuideDensity,
    showScheduledOnly: Boolean,
    showFavoritesOnly: Boolean,
    showDensity: Boolean,
    controlLabels: LiveGuideControlLabels,
    labels: LiveGuideOptionsLabels,
    onDismiss: () -> Unit,
    onJumpToPreviousDay: () -> Unit,
    onPageBackward: () -> Unit,
    onJumpBackwardHalfHour: () -> Unit,
    onJumpBackward: () -> Unit,
    onJumpToNow: () -> Unit,
    onJumpForwardHalfHour: () -> Unit,
    onJumpForward: () -> Unit,
    onPageForward: () -> Unit,
    onJumpToPrimeTime: () -> Unit,
    onJumpToTomorrow: () -> Unit,
    onJumpToNextDay: () -> Unit,
    onDaySelected: (Long) -> Unit,
    onModeSelected: (GuideChannelMode) -> Unit,
    onDensitySelected: (GuideDensity) -> Unit,
    onToggleScheduledOnly: () -> Unit,
    onToggleFavoritesOnly: () -> Unit,
    onRefresh: () -> Unit
) {
    val spacing = LocalAppSpacing.current
    val closeAfter: (() -> Unit) -> (() -> Unit) = { action ->
        {
            action()
            onDismiss()
        }
    }
    LiveGuidePhoneSheet(title = labels.title, onDismiss = onDismiss) {
        FocusSafeLazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
            fadeHeight = 0.dp
        ) {
            item {
                LiveGuideTimeControlsRow(
                    labels = controlLabels.time,
                    onJumpToPreviousDay = closeAfter(onJumpToPreviousDay),
                    onPageBackward = closeAfter(onPageBackward),
                    onJumpBackwardHalfHour = closeAfter(onJumpBackwardHalfHour),
                    onJumpBackward = closeAfter(onJumpBackward),
                    onJumpToNow = closeAfter(onJumpToNow),
                    onJumpForwardHalfHour = closeAfter(onJumpForwardHalfHour),
                    onJumpForward = closeAfter(onJumpForward),
                    onPageForward = closeAfter(onPageForward),
                    onJumpToPrimeTime = closeAfter(onJumpToPrimeTime),
                    onJumpToTomorrow = closeAfter(onJumpToTomorrow),
                    onJumpToNextDay = closeAfter(onJumpToNextDay),
                    contentPadding = PaddingValues(vertical = spacing.xs)
                )
            }
            item {
                LiveGuideDayRow(
                    selectedDayStart = selectedDayStart,
                    labels = controlLabels.day,
                    onDaySelected = { dayStart ->
                        onDaySelected(dayStart)
                        onDismiss()
                    },
                    contentPadding = PaddingValues(vertical = spacing.xs)
                )
            }
            item { OptionsSectionTitle(controlLabels.mode.title) }
            item {
                LiveGuidePhoneChoiceRow(
                    label = controlLabels.mode.all,
                    supporting = controlLabels.mode.allHint,
                    selected = selectedMode == GuideChannelMode.ALL,
                    onClick = { onModeSelected(GuideChannelMode.ALL) }
                )
            }
            item {
                LiveGuidePhoneChoiceRow(
                    label = controlLabels.mode.anchored,
                    supporting = controlLabels.mode.anchoredHint,
                    selected = selectedMode == GuideChannelMode.ANCHORED,
                    onClick = { onModeSelected(GuideChannelMode.ANCHORED) }
                )
            }
            item {
                LiveGuidePhoneChoiceRow(
                    label = controlLabels.mode.archiveReady,
                    supporting = controlLabels.mode.archiveReadyHint,
                    selected = selectedMode == GuideChannelMode.ARCHIVE_READY,
                    onClick = { onModeSelected(GuideChannelMode.ARCHIVE_READY) }
                )
            }
            if (showDensity) {
                item { OptionsSectionTitle(controlLabels.density.title) }
                item {
                    LiveGuidePhoneChoiceRow(
                        label = controlLabels.density.compact,
                        supporting = controlLabels.density.compactHint,
                        selected = selectedDensity == GuideDensity.COMPACT,
                        onClick = { onDensitySelected(GuideDensity.COMPACT) }
                    )
                }
                item {
                    LiveGuidePhoneChoiceRow(
                        label = controlLabels.density.comfortable,
                        supporting = controlLabels.density.comfortableHint,
                        selected = selectedDensity == GuideDensity.COMFORTABLE,
                        onClick = { onDensitySelected(GuideDensity.COMFORTABLE) }
                    )
                }
                item {
                    LiveGuidePhoneChoiceRow(
                        label = controlLabels.density.cinematic,
                        supporting = controlLabels.density.cinematicHint,
                        selected = selectedDensity == GuideDensity.CINEMATIC,
                        onClick = { onDensitySelected(GuideDensity.CINEMATIC) }
                    )
                }
            }
            item { OptionsSectionTitle(controlLabels.viewOptions.title) }
            item {
                LiveGuidePhoneChoiceRow(
                    label = if (showScheduledOnly) {
                        controlLabels.viewOptions.scheduledOnlyOn
                    } else {
                        controlLabels.viewOptions.scheduledOnlyOff
                    },
                    supporting = controlLabels.viewOptions.scheduledOnlyHint,
                    selected = showScheduledOnly,
                    onClick = onToggleScheduledOnly,
                    role = Role.Switch
                )
            }
            item { OptionsSectionTitle(controlLabels.favorites.title) }
            item {
                LiveGuidePhoneChoiceRow(
                    label = controlLabels.favorites.all,
                    supporting = controlLabels.favorites.allHint,
                    selected = !showFavoritesOnly,
                    onClick = { if (showFavoritesOnly) onToggleFavoritesOnly() }
                )
            }
            item {
                LiveGuidePhoneChoiceRow(
                    label = controlLabels.favorites.favorites,
                    supporting = controlLabels.favorites.favoritesHint,
                    selected = showFavoritesOnly,
                    onClick = { if (!showFavoritesOnly) onToggleFavoritesOnly() }
                )
            }
            item {
                TvSecondaryButton(
                    onClick = closeAfter(onRefresh),
                    modifier = Modifier.fillMaxWidth(),
                    minHeight = LiveGuidePhoneMinTouchTarget
                ) {
                    Text(text = labels.refreshGuide, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Guide-source (EPG match) override as a phone sheet: current match, search, candidate list, clear and cancel. */
@Composable
internal fun LiveGuideOverrideSheetPhone(
    channel: Channel,
    currentMapping: ChannelEpgMapping?,
    searchQuery: String,
    candidates: List<EpgOverrideCandidate>,
    isLoading: Boolean,
    isSaving: Boolean,
    error: String?,
    labels: LiveGuideEpgOverrideLabels,
    onDismiss: () -> Unit,
    onQueryChange: (String) -> Unit,
    onCandidateSelected: (EpgOverrideCandidate) -> Unit,
    onClearOverride: () -> Unit
) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    val currentCandidate = remember(currentMapping, candidates) {
        candidates.firstOrNull {
            it.epgSourceId == currentMapping?.epgSourceId &&
                it.xmltvChannelId == currentMapping.xmltvChannelId
        }
    }
    val playlistSourceFormat = stringResource(R.string.live_epg_playlist_source_name)
    val sourceName: (String) -> String = { name -> liveEpgSourceDisplayName(name, playlistSourceFormat) }
    val currentSummary = liveGuideOverrideSummary(
        mapping = currentMapping,
        currentCandidate = currentCandidate,
        unknownValue = labels.unknownValue,
        currentNone = labels.currentNone,
        currentManualFormat = labels.currentManualFormat,
        currentProviderFormat = labels.currentProviderFormat,
        currentExternalFormat = labels.currentExternalFormat,
        sourceName = sourceName
    )
    LiveGuidePhoneSheet(
        title = labels.title,
        subtitle = channel.displayNumber?.let { "$it. ${channel.name}" } ?: channel.name,
        onDismiss = onDismiss
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            Text(
                text = labels.currentLabel,
                style = MaterialTheme.typography.labelMedium,
                color = palette.textSecondary
            )
            Text(
                text = currentSummary,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary
            )
            if (!error.isNullOrBlank()) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary
                )
            }
            if (isLoading || isSaving) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = palette.brand,
                    trackColor = palette.surfaceEmphasis
                )
            }
            LiveGuideSearchField(
                value = searchQuery,
                onValueChange = onQueryChange,
                placeholder = labels.searchPlaceholder,
                modifier = Modifier.fillMaxWidth(),
                onSearch = onQueryChange
            )
        }
        if (candidates.isEmpty()) {
            Text(
                text = if (searchQuery.isBlank()) labels.noCandidates else labels.noSearchResults,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary,
                modifier = Modifier.padding(horizontal = spacing.md)
            )
        } else {
            if (candidates.size >= EpgSourceRepository.OVERRIDE_CANDIDATE_LIMIT) {
                Text(
                    text = stringResource(R.string.epg_override_more_results),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(horizontal = spacing.md)
                )
            }
            FocusSafeLazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = OverrideListMaxHeight),
                contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
                fadeHeight = 0.dp
            ) {
                items(
                    items = candidates,
                    key = { candidate -> "${candidate.epgSourceId}:${candidate.xmltvChannelId}" }
                ) { candidate ->
                    val isCurrent = currentMapping?.epgSourceId == candidate.epgSourceId &&
                        currentMapping?.xmltvChannelId == candidate.xmltvChannelId
                    LiveGuidePhoneChoiceRow(
                        label = candidate.displayName,
                        supporting = "${sourceName(candidate.epgSourceName)} • ${candidate.xmltvChannelId}",
                        selected = isCurrent,
                        onClick = { if (!isSaving) onCandidateSelected(candidate) }
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            if (currentMapping?.isManualOverride == true) {
                TvSecondaryButton(
                    onClick = onClearOverride,
                    enabled = !isSaving,
                    modifier = Modifier.fillMaxWidth(),
                    minHeight = LiveGuidePhoneMinTouchTarget
                ) {
                    Text(text = labels.clear, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            TvTertiaryButton(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = LiveGuidePhoneMinTouchTarget)
            ) {
                Text(text = labels.cancel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
