package com.streamvault.feature.settings.presentation

import androidx.compose.ui.res.pluralStringResource
import com.streamvault.core.ui.components.phone.PhoneScrollColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.TvEmptyState
import com.streamvault.core.ui.components.dialogs.AppDialog
import com.streamvault.core.ui.components.inputFieldColors
import com.streamvault.core.ui.components.phone.PhoneTopBar
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isWidePhoneLayout
import com.streamvault.domain.model.AppTimeFormat
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingRecurrence
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.feature.settings.R

/** Touch target of every button, chip, field and list row control on this screen. */
private val TouchTarget = 48.dp

/** A recording row is at least this tall. */
private val RowMinHeight = 64.dp

/** The status accent bar at the start of a recording row. */
private val AccentBarWidth = 4.dp
private val AccentBarHeight = 40.dp

/** Check icon in a selected filter chip, and the row chevron. */
private val SmallIconSize = 18.dp
private val ChevronSize = 24.dp

/** Dot in front of the status label of the detail page, and the height of that label's pill (not a control). */
private val StatusDotSize = 8.dp
private val PillMinHeight = 32.dp

/**
 * Phone version of the recording browser: a full-screen list (search and status filters on top) and, after a tap on
 * a recording, a full-screen detail page with all of its actions. Back on the detail returns to the list; Back on
 * the list closes the browser, as on television.
 */
@Composable
internal fun RecordingBrowserPhone(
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
) {
    var detailOpen by remember { mutableStateOf(false) }
    // A recording that was deleted from its own detail page is gone from the list: fall back to the list.
    val detailItem = if (detailOpen) recordingItems.firstOrNull { it.id == selectedRecordingId } else null

    AppDialog(
        // The page draws its own opaque full-screen background.
        dimAmount = 0f,
        // Back (dismissOnBackPress) arrives here: the detail page first, then the browser.
        onDismissRequest = { if (detailItem != null) detailOpen = false else onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BrowseColors.Canvas)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            if (detailItem != null) {
                PhoneRecordingDetail(
                    item = detailItem,
                    onBack = { detailOpen = false },
                    onPlay = { onPlay(detailItem) },
                    onStop = { onStop(detailItem) },
                    onCancel = { onCancel(detailItem) },
                    onSkipOccurrence = { onSkipOccurrence(detailItem) },
                    onDelete = { onDelete(detailItem) },
                    onRetry = { onRetry(detailItem) },
                    onToggleSchedule = { enabled -> onToggleSchedule(detailItem, enabled) },
                    appTimeFormat = appTimeFormat
                )
            } else {
                PhoneRecordingList(
                    recordingItems = recordingItems,
                    onClose = onDismiss,
                    onOpen = { item ->
                        onSelectedRecordingChange(item.id)
                        detailOpen = true
                    },
                    appTimeFormat = appTimeFormat
                )
            }
        }
    }
}

@Composable
private fun PhoneRecordingList(
    recordingItems: List<RecordingItem>,
    onClose: () -> Unit,
    onOpen: (RecordingItem) -> Unit,
    appTimeFormat: AppTimeFormat,
) {
    val spacing = LocalAppSpacing.current
    var searchQuery by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf<RecordingStatus?>(null) }
    val filteredItems = remember(recordingItems, searchQuery, statusFilter) {
        recordingItems.filter { item ->
            val matchesSearch = searchQuery.isBlank() ||
                item.channelName.contains(searchQuery, ignoreCase = true) ||
                item.programTitle?.contains(searchQuery, ignoreCase = true) == true
            val matchesStatus = statusFilter == null || item.status == statusFilter
            matchesSearch && matchesStatus
        }
    }
    val wide = isWidePhoneLayout()

    Column(modifier = Modifier.fillMaxSize()) {
        PhoneTopBar(
            title = stringResource(R.string.settings_recording_title),
            subtitle = if (recordingItems.isNotEmpty()) {
                pluralStringResource(R.plurals.settings_recording_items_count, recordingItems.size, filteredItems.size, recordingItems.size)
            } else {
                stringResource(R.string.settings_recording_empty_title)
            },
            navigationIcon = Icons.AutoMirrored.Rounded.ArrowBack,
            navigationLabel = stringResource(R.string.settings_back_to_app),
            onNavigationClick = onClose,
            compact = currentAppLayout() == AppLayout.PhoneLandscape
        )

        if (recordingItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = spacing.screenGutter),
                contentAlignment = Alignment.Center
            ) {
                TvEmptyState(
                    title = stringResource(R.string.settings_recording_empty_title),
                    subtitle = stringResource(R.string.settings_recording_empty_subtitle)
                )
            }
        } else {
            if (wide) {
                // A phone on its side or an upright tablet: search and filters share one row to leave room for the list.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.screenGutter),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PhoneRecordingSearchField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.weight(1f)
                    )
                    PhoneRecordingFilterRow(
                        statusFilter = statusFilter,
                        onStatusFilterChange = { statusFilter = it },
                        modifier = Modifier.weight(1f),
                        gutter = 0.dp
                    )
                }
            } else {
                PhoneRecordingSearchField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.screenGutter)
                )
                PhoneRecordingFilterRow(
                    statusFilter = statusFilter,
                    onStatusFilterChange = { statusFilter = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = spacing.xs),
                    gutter = spacing.screenGutter
                )
            }

            if (filteredItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = spacing.screenGutter),
                    contentAlignment = Alignment.Center
                ) {
                    TvEmptyState(
                        title = stringResource(R.string.settings_recording_empty_title),
                        subtitle = stringResource(R.string.settings_recording_empty_subtitle)
                    )
                }
            } else {
                FocusSafeLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = spacing.screenGutter,
                        end = spacing.screenGutter,
                        top = spacing.xs,
                        bottom = spacing.md
                    ),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs)
                ) {
                    items(filteredItems, key = { item -> item.id }) { item ->
                        PhoneRecordingRow(
                            item = item,
                            onClick = { onOpen(item) },
                            appTimeFormat = appTimeFormat
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneRecordingSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    var hasFocus by remember { mutableStateOf(false) }
    val colors = remember(palette, hasFocus) { inputFieldColors(palette, hasFocus) }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    Box(
        modifier = modifier
            .heightIn(min = TouchTarget)
            .background(colors.container, BrowseShapes.Control)
            .padding(horizontal = spacing.md),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) {
            Text(
                text = stringResource(R.string.settings_recording_search_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.placeholder,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.text),
            singleLine = true,
            cursorBrush = SolidColor(colors.cursor),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                keyboardController?.hide()
                focusManager.clearFocus()
            }),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { hasFocus = it.hasFocus }
        )
    }
}

@Composable
private fun PhoneRecordingFilterRow(
    statusFilter: RecordingStatus?,
    onStatusFilterChange: (RecordingStatus?) -> Unit,
    modifier: Modifier = Modifier,
    gutter: androidx.compose.ui.unit.Dp,
) {
    val spacing = LocalAppSpacing.current
    FocusSafeLazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = gutter),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        fadeWidth = 0.dp
    ) {
        item(key = "filter:all") {
            PhoneRecordingChip(
                label = stringResource(R.string.settings_recording_filter_all),
                selected = statusFilter == null,
                onClick = { onStatusFilterChange(null) }
            )
        }
        items(RecordingStatus.entries.toList(), key = { status -> "filter:${status.name}" }) { status ->
            PhoneRecordingChip(
                label = recordingStatusLabel(status),
                selected = statusFilter == status,
                onClick = { onStatusFilterChange(if (statusFilter == status) null else status) }
            )
        }
    }
}

@Composable
private fun PhoneRecordingChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val container = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceElevated
    val ink = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.heightIn(min = TouchTarget),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = ink,
            focusedContainerColor = container,
            focusedContentColor = ink,
        ),
        border = selectableFocusBorder(BrowseShapes.Control)
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = TouchTarget)
                .padding(horizontal = spacing.md),
            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Selected is shown by the check as well as the fill.
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(SmallIconSize),
                    tint = ink
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PhoneRecordingRow(
    item: RecordingItem,
    onClick: () -> Unit,
    appTimeFormat: AppTimeFormat,
) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = BrowseColors.SurfaceElevated,
            contentColor = BrowseColors.TextPrimary,
            focusedContainerColor = BrowseColors.SurfaceEmphasis,
            focusedContentColor = BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(BrowseShapes.Control)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RowMinHeight)
                .padding(horizontal = spacing.md, vertical = spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = AccentBarWidth, height = AccentBarHeight)
                    .background(recordingStatusAccent(item.status), CircleShape)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(spacing.xxs)
            ) {
                Text(
                    text = recordingDisplayTitle(item),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = recordingListSecondaryLine(item, appTimeFormat),
                    style = MaterialTheme.typography.bodySmall,
                    color = BrowseColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // The state is a word, not only the colour of the bar.
                Text(
                    text = recordingStatusLabel(item.status),
                    style = MaterialTheme.typography.bodySmall,
                    color = BrowseColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(ChevronSize),
                tint = BrowseColors.TextSecondary
            )
        }
    }
}

@Composable
private fun PhoneRecordingDetail(
    item: RecordingItem,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    onSkipOccurrence: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    onToggleSchedule: (Boolean) -> Unit,
    appTimeFormat: AppTimeFormat,
) {
    val spacing = LocalAppSpacing.current
    val dateTimeFormat = remember(appTimeFormat) { appTimeFormat.createSettingsDateTimeFormat() }

    Column(modifier = Modifier.fillMaxSize()) {
        PhoneTopBar(
            title = recordingDisplayTitle(item),
            subtitle = recordingDisplaySubtitle(item),
            navigationIcon = Icons.AutoMirrored.Rounded.ArrowBack,
            navigationLabel = stringResource(R.string.settings_back_to_app),
            onNavigationClick = onBack,
            compact = currentAppLayout() == AppLayout.PhoneLandscape
        )
        PhoneScrollColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = spacing.screenGutter, end = spacing.screenGutter, bottom = spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.sm)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PhoneStatusPill(
                    label = recordingStatusLabel(item.status),
                    accent = recordingStatusAccent(item.status)
                )
                if (item.recurrence != RecordingRecurrence.NONE) {
                    PhoneStatusPill(
                        label = when (item.recurrence) {
                            RecordingRecurrence.DAILY -> stringResource(R.string.settings_recording_recurrence_daily)
                            RecordingRecurrence.WEEKLY -> stringResource(R.string.settings_recording_recurrence_weekly)
                            RecordingRecurrence.NONE -> stringResource(R.string.settings_recording_recurrence_none)
                        },
                        accent = BrowseColors.TextSecondary
                    )
                }
            }
            Text(
                text = stringResource(
                    R.string.settings_recording_time_window,
                    formatTimestamp(item.scheduledStartMs, dateTimeFormat),
                    formatTimestamp(item.scheduledEndMs, dateTimeFormat)
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextPrimary
            )

            PhoneRecordingActions(
                item = item,
                onPlay = onPlay,
                onStop = onStop,
                onCancel = onCancel,
                onSkipOccurrence = onSkipOccurrence,
                onDelete = onDelete,
                onRetry = onRetry,
                onToggleSchedule = onToggleSchedule
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BrowseColors.SurfaceElevated, BrowseShapes.Panel)
                    .padding(spacing.md),
                verticalArrangement = Arrangement.spacedBy(spacing.sm)
            ) {
                PhoneRecordingFact(
                    label = stringResource(R.string.settings_recording_source_label),
                    value = formatRecordingSourceType(item.sourceType)
                )
                PhoneRecordingFact(
                    label = stringResource(R.string.settings_recording_bytes_label),
                    value = formatBytes(item.bytesWritten)
                )
                PhoneRecordingFact(
                    label = stringResource(R.string.settings_recording_speed_label),
                    value = if (item.averageThroughputBytesPerSecond > 0L) {
                        "${formatBytes(item.averageThroughputBytesPerSecond)}/s"
                    } else {
                        "N/A"
                    }
                )
                if (item.retryCount > 0) {
                    PhoneRecordingFact(
                        label = stringResource(R.string.settings_recording_retry_count_label),
                        value = item.retryCount.toString()
                    )
                }
                item.outputDisplayPath?.takeIf { output -> output.isNotBlank() }?.let { output ->
                    PhoneRecordingFact(
                        label = stringResource(R.string.settings_recording_output_label),
                        value = summarizeRecordingOutputPath(output)
                    )
                }
                if (item.failureCategory != RecordingFailureCategory.NONE) {
                    PhoneRecordingFact(
                        label = stringResource(R.string.settings_recording_failure_label),
                        value = formatRecordingFailureCategory(item.failureCategory)
                    )
                }
            }

            localizedRecordingFailureReason(item.failureReason)?.let { reason ->
                // Error text says what failed; the state also shows in the status pill's word.
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextPrimary
                )
            }
        }
    }
}

@Composable
private fun PhoneStatusPill(
    label: String,
    accent: androidx.compose.ui.graphics.Color,
) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = Modifier
            .heightIn(min = PillMinHeight)
            .background(BrowseColors.ControlContainer, CircleShape)
            .padding(horizontal = spacing.sm, vertical = spacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(StatusDotSize)
                .background(accent, CircleShape)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = BrowseColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PhoneRecordingFact(label: String, value: String) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = BrowseColors.TextSecondary,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = BrowseColors.TextPrimary,
            textAlign = TextAlign.End,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * Every action the television detail pane offers, as full-width 48dp buttons. The first applicable one of play,
 * retry, stop and enable/disable is the single primary button; the rest are secondary.
 */
@Composable
private fun PhoneRecordingActions(
    item: RecordingItem,
    onPlay: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    onSkipOccurrence: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    onToggleSchedule: (Boolean) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val actions = buildList {
        if (item.hasPlayableOutput()) {
            add(PhoneRecordingAction(stringResource(R.string.settings_recording_play), onPlay))
        }
        if (item.canRetry()) {
            add(PhoneRecordingAction(stringResource(R.string.settings_recording_retry), onRetry))
        }
        if (item.status == RecordingStatus.RECORDING) {
            add(PhoneRecordingAction(stringResource(R.string.settings_recording_stop), onStop))
        }
        if (item.status == RecordingStatus.SCHEDULED) {
            add(
                PhoneRecordingAction(
                    label = stringResource(
                        if (item.scheduleEnabled) R.string.settings_recording_disable
                        else R.string.settings_recording_enable
                    ),
                    onClick = { onToggleSchedule(!item.scheduleEnabled) }
                )
            )
            if (item.recurringRuleId != null) {
                add(PhoneRecordingAction(stringResource(R.string.settings_recording_skip), onSkipOccurrence))
            }
            add(PhoneRecordingAction(stringResource(R.string.settings_recording_cancel), onCancel))
        }
        if (item.status == RecordingStatus.COMPLETED || item.status == RecordingStatus.FAILED || item.status == RecordingStatus.CANCELLED) {
            add(PhoneRecordingAction(stringResource(R.string.settings_recording_delete), onDelete, neverPrimary = true))
        }
    }
    if (actions.isEmpty()) return
    val primaryIndex = actions.indexOfFirst { !it.neverPrimary }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        actions.forEachIndexed { index, action ->
            if (index == primaryIndex) {
                TvPrimaryButton(
                    onClick = action.onClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = TouchTarget)
                ) {
                    PhoneActionLabel(action.label)
                }
            } else {
                TvSecondaryButton(
                    onClick = action.onClick,
                    modifier = Modifier.fillMaxWidth(),
                    minHeight = TouchTarget
                ) {
                    PhoneActionLabel(action.label)
                }
            }
        }
    }
}

@Composable
private fun PhoneActionLabel(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.titleSmall,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}

private class PhoneRecordingAction(
    val label: String,
    val onClick: () -> Unit,
    val neverPrimary: Boolean = false,
)
