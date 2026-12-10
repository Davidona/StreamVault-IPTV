package com.streamvault.feature.live.presentation.epg

import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.streamvault.core.ui.components.dialogs.rememberDialogOpenGestureBlocker
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvPrimaryButton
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
    var showDetails by rememberSaveable(program.startTime, program.endTime, program.title) { mutableStateOf(false) }
    val appTimeFormat = LocalLiveTimeFormat.current
    val format = remember(appTimeFormat) { appTimeFormat.createLiveTimeFormat() }
    val firstButtonFocusRequester = remember { FocusRequester() }
    var initialFocusDone by remember { mutableStateOf(false) }

    LiveCompactGuideModal(onDismiss = onDismiss) {
        Surface(
            modifier = Modifier.widthIn(min = 420.dp, max = 640.dp),
            colors = SurfaceDefaults.colors(containerColor = SurfaceElevated),
            shape = BrowseShapes.Panel
        ) {
            // The title block stays outside the scroller, so no non-focusable row sits above the first button.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = program.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = OnSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        if (channel.number > 0) { append(channel.number); append(". ") }
                        append(channel.name)
                        append("  |  ")
                        append(format.format(Date(program.startTime)))
                        append(" - ")
                        append(format.format(Date(program.endTime)))
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = OnSurfaceDim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (providerLabel.isNotBlank()) {
                    Text(
                        text = providerLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = Primary
                    )
                }
                if (now in program.startTime until program.endTime) {
                    LinearProgressIndicator(
                        progress = { ((now - program.startTime).toFloat() / (program.endTime - program.startTime).toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp),
                        color = Primary,
                        trackColor = SurfaceHighlight
                    )
                }
                if (showDetails) {
                    Text(
                        text = program.description.ifBlank { labels.noInfo },
                        style = MaterialTheme.typography.bodyMedium,
                        color = OnSurface,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                FocusSafeLazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        // Once: the item leaves and re-enters composition as the list scrolls, which must not pull focus back.
                        LaunchedEffect(Unit) {
                            if (!initialFocusDone) {
                                initialFocusDone = true
                                firstButtonFocusRequester.requestFocus()
                            }
                        }
                        TvPrimaryButton(
                            onClick = onWatchLive,
                            modifier = Modifier.fillMaxWidth().focusRequester(firstButtonFocusRequester)
                        ) { Text(labels.watchLive) }
                    }
                    if (onAdjustEpgMatch != null && labels.adjustEpgMatch != null) item {
                        TvButton(
                            onClick = onAdjustEpgMatch,
                            modifier = Modifier.fillMaxWidth(),
                            scale = ButtonDefaults.scale(focusedScale = 1f),
                            colors = ButtonDefaults.colors(
                                containerColor = SurfaceHighlight,
                                contentColor = OnSurface
                            )
                        ) {
                            Text(
                                text = labels.adjustEpgMatch,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (onWatchArchive != null) item {
                        TvButton(
                            onClick = onWatchArchive,
                            modifier = Modifier.fillMaxWidth(),
                            scale = ButtonDefaults.scale(focusedScale = 1f),
                            colors = ButtonDefaults.colors(containerColor = SurfaceHighlight, contentColor = OnSurface)
                        ) { Text(labels.watchArchive) }
                    }
                    if (reminderButtonLabel != null && onToggleReminder != null) item {
                        TvButton(
                            onClick = onToggleReminder,
                            modifier = Modifier.fillMaxWidth(),
                            scale = ButtonDefaults.scale(focusedScale = 1f),
                            colors = ButtonDefaults.colors(containerColor = SurfaceHighlight, contentColor = OnSurface)
                        ) { Text(reminderButtonLabel) }
                    }
                    if (onScheduleRecording != null) item {
                        TvButton(
                            onClick = { onScheduleRecording(); onDismiss() },
                            modifier = Modifier.fillMaxWidth(),
                            scale = ButtonDefaults.scale(focusedScale = 1f),
                            colors = ButtonDefaults.colors(containerColor = SurfaceHighlight, contentColor = OnSurface)
                        ) { Text(labels.scheduleRecording) }
                    }
                    if (onScheduleDailyRecording != null) item {
                        TvButton(
                            onClick = { onScheduleDailyRecording(); onDismiss() },
                            modifier = Modifier.fillMaxWidth(),
                            scale = ButtonDefaults.scale(focusedScale = 1f),
                            colors = ButtonDefaults.colors(containerColor = SurfaceHighlight, contentColor = OnSurface)
                        ) { Text(labels.scheduleDailyRecording) }
                    }
                    if (onScheduleWeeklyRecording != null) item {
                        TvButton(
                            onClick = { onScheduleWeeklyRecording(); onDismiss() },
                            modifier = Modifier.fillMaxWidth(),
                            scale = ButtonDefaults.scale(focusedScale = 1f),
                            colors = ButtonDefaults.colors(containerColor = SurfaceHighlight, contentColor = OnSurface)
                        ) { Text(labels.scheduleWeeklyRecording) }
                    }
                    item {
                        TvButton(
                            onClick = { showDetails = !showDetails },
                            modifier = Modifier.fillMaxWidth(),
                            scale = ButtonDefaults.scale(focusedScale = 1f),
                            colors = ButtonDefaults.colors(containerColor = SurfaceHighlight, contentColor = OnSurface)
                        ) { Text(if (showDetails) labels.detailsHide else labels.detailsShow) }
                    }
                    item {
                        TvButton(
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                            scale = ButtonDefaults.scale(focusedScale = 1f),
                            colors = ButtonDefaults.colors(containerColor = Color.Transparent, contentColor = OnSurface)
                        ) { Text(labels.cancel) }
                    }
                }
            }
        }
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
