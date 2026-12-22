package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.feature.settings.R
import com.streamvault.core.ui.theme.ErrorColor
import com.streamvault.core.ui.theme.OnBackground
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.core.ui.theme.Primary
import com.streamvault.core.ui.theme.Secondary
import com.streamvault.domain.model.RecordingItem
import com.streamvault.domain.model.RecordingStatus

@Composable
public fun RecordingMetricCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .settingsDetailPanel()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = OnBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

public fun recordingDisplayTitle(item: RecordingItem): String {
    val title = item.programTitle?.trim().orEmpty()
    return if (title.isNotBlank()) title else item.channelName
}

public fun recordingDisplaySubtitle(item: RecordingItem): String? {
    val title = item.programTitle?.trim().orEmpty()
    return if (title.isNotBlank() && title != item.channelName) item.channelName else null
}

/** A recording whose provider was deleted can be played and deleted, not retried. */
internal fun RecordingItem.canRetry(): Boolean = status == RecordingStatus.FAILED && providerId > 0L

public fun RecordingItem.hasPlayableOutput(): Boolean {
    if (outputUri.isNullOrBlank() && outputPath.isNullOrBlank()) return false
    return when (status) {
        RecordingStatus.COMPLETED -> true
        RecordingStatus.FAILED, RecordingStatus.CANCELLED -> bytesWritten > 0L
        RecordingStatus.SCHEDULED, RecordingStatus.RECORDING -> false
    }
}

@Composable
public fun recordingStatusLabel(status: RecordingStatus): String = when (status) {
    RecordingStatus.SCHEDULED -> stringResource(R.string.settings_recording_status_scheduled)
    RecordingStatus.RECORDING -> stringResource(R.string.settings_recording_status_recording)
    RecordingStatus.COMPLETED -> stringResource(R.string.settings_recording_status_completed)
    RecordingStatus.FAILED -> stringResource(R.string.settings_recording_status_failed)
    RecordingStatus.CANCELLED -> stringResource(R.string.settings_recording_status_cancelled)
}

public fun recordingStatusAccent(status: RecordingStatus): Color = when (status) {
    RecordingStatus.RECORDING -> Primary
    RecordingStatus.SCHEDULED -> Secondary
    RecordingStatus.COMPLETED -> com.streamvault.core.ui.theme.AccentCyan
    RecordingStatus.FAILED -> ErrorColor
    RecordingStatus.CANCELLED -> TextSecondary
}
