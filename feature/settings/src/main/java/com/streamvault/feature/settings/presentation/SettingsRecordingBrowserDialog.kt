package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.rememberSearchResults
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.domain.util.SearchableList
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.components.TvEmptyState
import com.streamvault.core.ui.theme.ErrorColor
import com.streamvault.core.ui.theme.OnBackground
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.core.ui.theme.Primary
import com.streamvault.core.ui.theme.Secondary
import com.streamvault.core.ui.theme.SurfaceElevated
import com.streamvault.core.ui.theme.SurfaceHighlight
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingRecurrence
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.model.AppTimeFormat
import androidx.compose.foundation.border
@Composable
public fun RecordingBrowserDialog(
    recordingItems: List<RecordingItem>,
    selectedRecordingId: String?,
    onSelectedRecordingChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onPlay: (RecordingItem) -> Unit,
    onStop: (RecordingItem) -> Unit,
    onCancel: (RecordingItem) -> Unit,
    onSkipOccurrence: (RecordingItem) -> Unit,
    onDelete: (RecordingItem) -> Unit,
    onRetry: (RecordingItem) -> Unit,
    onToggleSchedule: (RecordingItem, Boolean) -> Unit,
    appTimeFormat: AppTimeFormat,
    isTelevisionDevice: Boolean
) {
    if (currentAppLayout().isPhone) {
        RecordingBrowserPhone(
            recordingItems = recordingItems,
            selectedRecordingId = selectedRecordingId,
            onSelectedRecordingChange = onSelectedRecordingChange,
            onDismiss = onDismiss,
            onPlay = onPlay,
            onStop = onStop,
            onCancel = onCancel,
            onSkipOccurrence = onSkipOccurrence,
            onDelete = onDelete,
            onRetry = onRetry,
            onToggleSchedule = onToggleSchedule,
            appTimeFormat = appTimeFormat
        )
        return
    }
    Dialog(
        // The dialog draws its own full-screen scrim; the window dim would stack on it.
        dimAmount = 0f,
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.68f)),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.93f)
                    .fillMaxHeight(0.9f),
                colors = SurfaceDefaults.colors(containerColor = SurfaceElevated),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = stringResource(R.string.settings_recording_title),
                                style = MaterialTheme.typography.headlineSmall,
                                color = OnBackground
                            )
                            Text(
                                text = if (recordingItems.isNotEmpty()) {
                                    pluralStringResource(R.plurals.settings_backup_item_count, recordingItems.size, recordingItems.size)
                                } else {
                                    stringResource(R.string.settings_recording_empty_title)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        CompactRecordingActionChip(
                            label = stringResource(R.string.settings_cancel),
                            accent = OnBackground,
                            onClick = onDismiss
                        )
                    }

                    if (recordingItems.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            TvEmptyState(
                                title = stringResource(R.string.settings_recording_empty_title),
                                subtitle = stringResource(R.string.settings_recording_empty_subtitle)
                            )
                        }
                    } else {
                        RecordingBrowserPanel(
                            recordingItems = recordingItems,
                            selectedRecordingId = selectedRecordingId,
                            onSelectedRecordingChange = onSelectedRecordingChange,
                            onPlay = onPlay,
                            onStop = onStop,
                            onCancel = onCancel,
                            onSkipOccurrence = onSkipOccurrence,
                            onDelete = onDelete,
                            onRetry = onRetry,
                            onToggleSchedule = onToggleSchedule,
                            appTimeFormat = appTimeFormat,
                            isTelevisionDevice = isTelevisionDevice
                        )
                    }
                }
            }
        }
    }
}

/** Recordings are found by channel or programme title. */
internal fun recordingSearch(items: List<RecordingItem>): suspend (String) -> List<RecordingItem> =
    SearchableList(items, RecordingItem::channelName, RecordingItem::programTitle)::filter

@Composable
private fun RecordingBrowserPanel(
    recordingItems: List<RecordingItem>,
    selectedRecordingId: String?,
    onSelectedRecordingChange: (String) -> Unit,
    onPlay: (RecordingItem) -> Unit,
    onStop: (RecordingItem) -> Unit,
    onCancel: (RecordingItem) -> Unit,
    onSkipOccurrence: (RecordingItem) -> Unit,
    onDelete: (RecordingItem) -> Unit,
    onRetry: (RecordingItem) -> Unit,
    onToggleSchedule: (RecordingItem, Boolean) -> Unit,
    appTimeFormat: AppTimeFormat,
    isTelevisionDevice: Boolean
) {
    val selectedItem = recordingItems.firstOrNull { it.id == selectedRecordingId } ?: recordingItems.first()
    var searchQuery by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf<RecordingStatus?>(null) }
    val foundItems = rememberSearchResults(recordingItems, searchQuery, createSearch = ::recordingSearch)
    val filteredItems = remember(foundItems, statusFilter) {
        foundItems.filter { statusFilter == null || it.status == statusFilter }
    }

    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top
    ) {
        Surface(
            modifier = Modifier
                .width(380.dp)
                .fillMaxHeight(),
            colors = SurfaceDefaults.colors(containerColor = SurfaceElevated),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RecordingBrowserSidebarControls(
                    filteredCount = filteredItems.size,
                    totalCount = recordingItems.size,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    statusFilter = statusFilter,
                    onStatusFilterChange = { statusFilter = it },
                    isTelevisionDevice = isTelevisionDevice
                )
                FocusSafeLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filteredItems, key = { item -> item.id }) { item ->
                        RecordingPickerRow(
                            item = item,
                            selected = item.id == selectedItem.id,
                            onSelected = { onSelectedRecordingChange(item.id) },
                            appTimeFormat = appTimeFormat
                        )
                    }
                }
            }
        }

        RecordingDetailPanel(
            item = selectedItem,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            onPlay = { onPlay(selectedItem) },
            onStop = { onStop(selectedItem) },
            onCancel = { onCancel(selectedItem) },
            onSkipOccurrence = { onSkipOccurrence(selectedItem) },
            onDelete = { onDelete(selectedItem) },
            onRetry = { onRetry(selectedItem) },
            onToggleSchedule = { enabled -> onToggleSchedule(selectedItem, enabled) },
            appTimeFormat = appTimeFormat
        )
    }
}

@Composable
private fun RecordingPickerRow(
    item: RecordingItem,
    selected: Boolean,
    onSelected: () -> Unit,
    appTimeFormat: AppTimeFormat
) {
    val accent = recordingStatusAccent(item.status)
    TvClickableSurface(
        onClick = onSelected,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) accent.copy(alpha = 0.14f) else Color.Transparent,
            contentColor = OnBackground,
            focusedContainerColor = SurfaceHighlight.copy(alpha = 0.48f),
            focusedContentColor = OnBackground
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(
                    1.dp,
                    if (selected) accent.copy(alpha = 0.55f) else com.streamvault.core.ui.design.AppColors.Divider
                ),
                shape = RoundedCornerShape(12.dp)
            ),
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, com.streamvault.core.ui.theme.FocusBorder),
                shape = RoundedCornerShape(12.dp)
            )
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focusState ->
                if (focusState.isFocused) onSelected()
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = 5.dp, height = 36.dp)
                    .background(accent.copy(alpha = 0.92f), RoundedCornerShape(999.dp))
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = recordingDisplayTitle(item),
                    style = MaterialTheme.typography.bodyMedium,
                    color = OnBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = recordingListSecondaryLine(item, appTimeFormat),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = recordingStatusLabel(item.status),
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun RecordingDetailPanel(
    item: RecordingItem,
    modifier: Modifier = Modifier,
    onPlay: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    onSkipOccurrence: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    onToggleSchedule: (Boolean) -> Unit,
    appTimeFormat: AppTimeFormat
) {
    val accent = recordingStatusAccent(item.status)
    val dateTimeFormat = remember(appTimeFormat) { appTimeFormat.createSettingsDateTimeFormat() }
    Surface(
        modifier = modifier,
        colors = SurfaceDefaults.colors(containerColor = SurfaceElevated),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = recordingDisplayTitle(item),
                    style = MaterialTheme.typography.titleLarge,
                    color = OnBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                recordingDisplaySubtitle(item)?.let { subtitle ->
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusTonePill(
                        label = recordingStatusLabel(item.status),
                        accent = accent
                    )
                    if (item.recurrence != RecordingRecurrence.NONE) {
                        StatusTonePill(
                            label = when (item.recurrence) {
                                RecordingRecurrence.DAILY -> stringResource(R.string.settings_recording_recurrence_daily)
                                RecordingRecurrence.WEEKLY -> stringResource(R.string.settings_recording_recurrence_weekly)
                                RecordingRecurrence.NONE -> stringResource(R.string.settings_recording_recurrence_none)
                            },
                            accent = Secondary
                        )
                    }
                }
                Text(
                    text = stringResource(
                        R.string.settings_recording_time_window,
                        formatTimestamp(item.scheduledStartMs, dateTimeFormat),
                        formatTimestamp(item.scheduledEndMs, dateTimeFormat)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurface
                )
            }

            RecordingDetailMetricsRow(item = item)

            if (item.retryCount > 0) {
                RecordingMetaPill(
                    label = stringResource(R.string.settings_recording_retry_count_label),
                    value = item.retryCount.toString()
                )
            }

            item.outputDisplayPath?.takeIf { output -> output.isNotBlank() }?.let { output ->
                Text(
                    text = "${stringResource(R.string.settings_recording_output_label)}: ${summarizeRecordingOutputPath(output)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            localizedRecordingFailureReason(item.failureReason)?.let { reason ->
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = ErrorColor
                )
            }

            if (item.failureCategory != RecordingFailureCategory.NONE) {
                Text(
                    text = "${stringResource(R.string.settings_recording_failure_label)}: ${formatRecordingFailureCategory(item.failureCategory)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = ErrorColor
                )
            }

            RecordingDetailActions(
                item = item,
                onPlay = onPlay,
                onStop = onStop,
                onCancel = onCancel,
                onSkipOccurrence = onSkipOccurrence,
                onDelete = onDelete,
                onRetry = onRetry,
                onToggleSchedule = onToggleSchedule
            )
        }
    }
}

