package com.streamvault.feature.live.presentation.epg

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.streamvault.core.ui.components.dialogs.rememberDialogOpenGestureBlocker
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.interaction.TvTertiaryButton
import com.streamvault.core.ui.image.OptionalRemoteImage
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.design.browse.OnSurface
import com.streamvault.core.ui.design.browse.OnSurfaceDim
import com.streamvault.core.ui.design.browse.Primary
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.core.ui.design.browse.SurfaceHighlight
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.feature.live.presentation.time.LocalLiveTimeFormat
import com.streamvault.feature.live.presentation.time.createLiveTimeFormat
import java.util.Date
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.feature.live.presentation.epg.phone.LiveGuideProgramSheetPhone

data class LiveCompactGuideProgramLabels(
    val noInfo: String,
    val watchLive: String,
    val watchArchive: String,
    val scheduleRecording: String,
    val scheduleDailyRecording: String,
    val scheduleWeeklyRecording: String,
    val detailsShow: String,
    val detailsHide: String,
    val cancel: String,
    val adjustEpgMatch: String? = null
)

@Composable
fun LiveCompactGuideProgramDialog(
    channel: Channel,
    program: Program,
    providerLabel: String,
    now: Long,
    labels: LiveCompactGuideProgramLabels,
    onDismiss: () -> Unit,
    onWatchLive: () -> Unit,
    onWatchArchive: (() -> Unit)?,
    reminderButtonLabel: String?,
    onToggleReminder: (() -> Unit)?,
    onScheduleRecording: (() -> Unit)?,
    onScheduleDailyRecording: (() -> Unit)?,
    onScheduleWeeklyRecording: (() -> Unit)?,
    onAdjustEpgMatch: (() -> Unit)? = null
) {
    if (currentAppLayout().isPhone) {
        LiveGuideProgramSheetPhone(
            channel = channel,
            program = program,
            providerLabel = providerLabel,
            now = now,
            labels = labels,
            onDismiss = onDismiss,
            onWatchLive = onWatchLive,
            onWatchArchive = onWatchArchive,
            reminderButtonLabel = reminderButtonLabel,
            onToggleReminder = onToggleReminder,
            onScheduleRecording = onScheduleRecording,
            onScheduleDailyRecording = onScheduleDailyRecording,
            onScheduleWeeklyRecording = onScheduleWeeklyRecording,
            onAdjustEpgMatch = onAdjustEpgMatch
        )
        return
    }
    var showDetails by rememberSaveable(program.startTime, program.endTime, program.title) { mutableStateOf(false) }
    val appTimeFormat = LocalLiveTimeFormat.current
    val format = remember(appTimeFormat) { appTimeFormat.createLiveTimeFormat() }
    val firstButtonFocusRequester = remember { FocusRequester() }
    var initialFocusDone by remember { mutableStateOf(false) }
    val spacing = LocalAppSpacing.current

    LiveCompactGuideModal(onDismiss = onDismiss) {
        BrowseVisualStyle {
        Surface(
            modifier = Modifier.widthIn(min = 420.dp, max = 640.dp),
            colors = SurfaceDefaults.colors(containerColor = BrowseColors.Surface),
            shape = BrowseShapes.Panel
        ) {
            // The title block stays outside the scroller, so no non-focusable row sits above the first button.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(spacing.lg),
                verticalArrangement = Arrangement.spacedBy(spacing.sm)
            ) {
                Text(
                    text = program.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = BrowseColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        channel.displayNumber?.let { number -> append(number); append(". ") }
                        append(channel.name)
                        append("  |  ")
                        append(format.format(Date(program.startTime)))
                        append(" - ")
                        append(format.format(Date(program.endTime)))
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (providerLabel.isNotBlank()) {
                    Text(
                        text = providerLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = BrowseColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (now in program.startTime until program.endTime) {
                    LinearProgressIndicator(
                        progress = { ((now - program.startTime).toFloat() / (program.endTime - program.startTime).toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp),
                        color = BrowseColors.Brand,
                        trackColor = BrowseColors.SurfaceEmphasis
                    )
                }
                if (showDetails) {
                    // Artwork sits beside the description (start side) so both share one row and the
                    // actions below stay on screen; without artwork the description takes the full width.
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
                        OptionalRemoteImage(
                            url = program.imageUrl,
                            contentDescription = null,
                            modifier = Modifier
                                .width(PROGRAM_ARTWORK_WIDTH)
                                .aspectRatio(PROGRAM_ARTWORK_ASPECT_RATIO)
                                .clip(BrowseShapes.Panel)
                                .background(BrowseColors.SurfaceElevated)
                        )
                        LiveGuideScrollableDescription(
                            text = program.description.ifBlank { labels.noInfo },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                FocusSafeLazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs)
                ) {
                    item {
                        // Once: the item leaves and re-enters composition as the list scrolls, which must not pull focus back.
                        LaunchedEffect(Unit) {
                            if (!initialFocusDone) {
                                initialFocusDone = true
                                firstButtonFocusRequester.requestFocusSafely()
                            }
                        }
                        TvPrimaryButton(
                            onClick = onWatchLive,
                            modifier = Modifier.fillMaxWidth().focusRequester(firstButtonFocusRequester)
                        ) { ButtonLabel(labels.watchLive) }
                    }
                    if (onAdjustEpgMatch != null && labels.adjustEpgMatch != null) item {
                        TvSecondaryButton(
                            onClick = onAdjustEpgMatch,
                            modifier = Modifier.fillMaxWidth()
                        ) { ButtonLabel(labels.adjustEpgMatch) }
                    }
                    if (onWatchArchive != null) item {
                        TvSecondaryButton(
                            onClick = onWatchArchive,
                            modifier = Modifier.fillMaxWidth()
                        ) { ButtonLabel(labels.watchArchive) }
                    }
                    if (reminderButtonLabel != null && onToggleReminder != null) item {
                        TvSecondaryButton(
                            onClick = onToggleReminder,
                            modifier = Modifier.fillMaxWidth()
                        ) { ButtonLabel(reminderButtonLabel) }
                    }
                    if (onScheduleRecording != null) item {
                        TvSecondaryButton(
                            onClick = { onScheduleRecording(); onDismiss() },
                            modifier = Modifier.fillMaxWidth()
                        ) { ButtonLabel(labels.scheduleRecording) }
                    }
                    if (onScheduleDailyRecording != null) item {
                        TvSecondaryButton(
                            onClick = { onScheduleDailyRecording(); onDismiss() },
                            modifier = Modifier.fillMaxWidth()
                        ) { ButtonLabel(labels.scheduleDailyRecording) }
                    }
                    if (onScheduleWeeklyRecording != null) item {
                        TvSecondaryButton(
                            onClick = { onScheduleWeeklyRecording(); onDismiss() },
                            modifier = Modifier.fillMaxWidth()
                        ) { ButtonLabel(labels.scheduleWeeklyRecording) }
                    }
                    item {
                        TvTertiaryButton(
                            onClick = { showDetails = !showDetails },
                            modifier = Modifier.fillMaxWidth()
                        ) { ButtonLabel(if (showDetails) labels.detailsHide else labels.detailsShow) }
                    }
                    item {
                        TvTertiaryButton(
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth()
                        ) { ButtonLabel(labels.cancel) }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun ButtonLabel(text: String) {
    Text(text = text, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

private const val PROGRAM_ARTWORK_ASPECT_RATIO = 16f / 9f

/** Artwork width; with the 16:9 ratio the image is 135dp tall, within the 180dp description row. */
private val PROGRAM_ARTWORK_WIDTH = 240.dp
private const val DESCRIPTION_SCROLL_STEP_PX = 120f

/**
 * Full programme description in a bounded, D-pad scrollable region. It is focusable so the user can
 * reach it from the buttons below; Up/Down scroll it while there is more text in that direction and
 * otherwise let focus move on, so there is no dead end.
 */
@Composable
private fun LiveGuideScrollableDescription(text: String, modifier: Modifier = Modifier) {
    val spacing = LocalAppSpacing.current
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 180.dp)
            .clip(BrowseShapes.Panel)
            .border(
                width = if (focused) FocusSpec.BorderWidth else 0.dp,
                color = if (focused) BrowseColors.Focus else Color.Transparent,
                shape = BrowseShapes.Panel
            )
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionDown -> if (scrollState.canScrollForward) {
                        scope.launch { scrollState.animateScrollBy(DESCRIPTION_SCROLL_STEP_PX) }
                        true
                    } else false
                    Key.DirectionUp -> if (scrollState.canScrollBackward) {
                        scope.launch { scrollState.animateScrollBy(-DESCRIPTION_SCROLL_STEP_PX) }
                        true
                    } else false
                    else -> false
                }
            }
            .focusable()
            .verticalScroll(scrollState)
            .padding(horizontal = spacing.xs, vertical = spacing.xs)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = BrowseColors.TextPrimary
        )
    }
}

@Composable
private fun LiveCompactGuideModal(
    onDismiss: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val blockOpenGesture = rememberDialogOpenGestureBlocker()
    Dialog(
        // The dialog draws its own full-screen scrim; the window dim would stack on it.
        dimAmount = 0f,
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onPreviewKeyEvent(blockOpenGesture),
            contentAlignment = androidx.compose.ui.Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.68f))
                    .clickable(
                        onClick = onDismiss,
                        indication = null,
                        interactionSource = androidx.compose.runtime.remember { MutableInteractionSource() }
                    )
            )
            content()
        }
    }
}
