package com.streamvault.feature.live.presentation.epg.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.image.OptionalRemoteImage
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.interaction.TvTertiaryButton
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.feature.live.presentation.epg.LiveCompactGuideProgramLabels
import com.streamvault.feature.live.presentation.time.LocalLiveTimeFormat
import com.streamvault.feature.live.presentation.time.createLiveTimeFormat
import java.util.Date

private const val PROGRAM_ARTWORK_ASPECT_RATIO = 16f / 9f
private val ProgressBarHeight = 4.dp

/**
 * The programme details as a phone sheet: the same description and actions as the TV dialog, with the TV's callbacks.
 * One filled primary: Watch Live, or Play Catch-up when the programme is over and only replay is possible. Every
 * other action is secondary and Cancel is tertiary.
 */
@Composable
internal fun LiveGuideProgramSheetPhone(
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
    onAdjustEpgMatch: (() -> Unit)?
) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    val appTimeFormat = LocalLiveTimeFormat.current
    val format = remember(appTimeFormat) { appTimeFormat.createLiveTimeFormat() }
    val subtitle = buildString {
        channel.displayNumber?.let { number ->
            append(number)
            append(". ")
        }
        append(channel.name)
        append("  |  ")
        append(format.format(Date(program.startTime)))
        append(" - ")
        append(format.format(Date(program.endTime)))
    }
    val replayIsPrimary = onWatchArchive != null && program.endTime <= now
    val fullWidthButton = Modifier
        .fillMaxWidth()
        .heightIn(min = LiveGuidePhoneMinTouchTarget)

    LiveGuidePhoneSheet(title = program.title, subtitle = subtitle, onDismiss = onDismiss) {
        FocusSafeLazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
            fadeHeight = 0.dp
        ) {
            if (providerLabel.isNotBlank()) {
                item {
                    Text(
                        text = providerLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (now in program.startTime until program.endTime) {
                item {
                    LinearProgressIndicator(
                        progress = {
                            ((now - program.startTime).toFloat() / (program.endTime - program.startTime).toFloat())
                                .coerceIn(0f, 1f)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = ProgressBarHeight, max = ProgressBarHeight),
                        color = palette.brand,
                        trackColor = palette.surfaceEmphasis
                    )
                }
            }
            if (!program.imageUrl.isNullOrBlank()) {
                item {
                    OptionalRemoteImage(
                        url = program.imageUrl,
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(PROGRAM_ARTWORK_ASPECT_RATIO)
                            .clip(BrowseShapes.Panel)
                            .background(palette.surfaceElevated)
                    )
                }
            }
            item {
                Text(
                    text = program.description.ifBlank { labels.noInfo },
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary,
                    modifier = Modifier.padding(vertical = spacing.xs)
                )
            }
            item {
                if (replayIsPrimary && onWatchArchive != null) {
                    TvPrimaryButton(onClick = onWatchArchive, modifier = fullWidthButton) {
                        ButtonLabel(labels.watchArchive)
                    }
                } else {
                    TvPrimaryButton(onClick = onWatchLive, modifier = fullWidthButton) {
                        ButtonLabel(labels.watchLive)
                    }
                }
            }
            if (replayIsPrimary) {
                item {
                    TvSecondaryButton(
                        onClick = onWatchLive,
                        modifier = Modifier.fillMaxWidth(),
                        minHeight = LiveGuidePhoneMinTouchTarget
                    ) { ButtonLabel(labels.watchLive) }
                }
            } else if (onWatchArchive != null) {
                item {
                    TvSecondaryButton(
                        onClick = onWatchArchive,
                        modifier = Modifier.fillMaxWidth(),
                        minHeight = LiveGuidePhoneMinTouchTarget
                    ) { ButtonLabel(labels.watchArchive) }
                }
            }
            if (reminderButtonLabel != null && onToggleReminder != null) {
                item {
                    TvSecondaryButton(
                        onClick = onToggleReminder,
                        modifier = Modifier.fillMaxWidth(),
                        minHeight = LiveGuidePhoneMinTouchTarget
                    ) { ButtonLabel(reminderButtonLabel) }
                }
            }
            if (onScheduleRecording != null) {
                item {
                    TvSecondaryButton(
                        onClick = {
                            onScheduleRecording()
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        minHeight = LiveGuidePhoneMinTouchTarget
                    ) { ButtonLabel(labels.scheduleRecording) }
                }
            }
            if (onScheduleDailyRecording != null) {
                item {
                    TvSecondaryButton(
                        onClick = {
                            onScheduleDailyRecording()
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        minHeight = LiveGuidePhoneMinTouchTarget
                    ) { ButtonLabel(labels.scheduleDailyRecording) }
                }
            }
            if (onScheduleWeeklyRecording != null) {
                item {
                    TvSecondaryButton(
                        onClick = {
                            onScheduleWeeklyRecording()
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        minHeight = LiveGuidePhoneMinTouchTarget
                    ) { ButtonLabel(labels.scheduleWeeklyRecording) }
                }
            }
            if (onAdjustEpgMatch != null && labels.adjustEpgMatch != null) {
                item {
                    TvSecondaryButton(
                        onClick = onAdjustEpgMatch,
                        modifier = Modifier.fillMaxWidth(),
                        minHeight = LiveGuidePhoneMinTouchTarget
                    ) { ButtonLabel(labels.adjustEpgMatch) }
                }
            }
            item {
                TvTertiaryButton(onClick = onDismiss, modifier = fullWidthButton) {
                    ButtonLabel(labels.cancel)
                }
            }
        }
    }
}

@Composable
private fun ButtonLabel(text: String) {
    Text(text = text, maxLines = 2, overflow = TextOverflow.Ellipsis)
}
