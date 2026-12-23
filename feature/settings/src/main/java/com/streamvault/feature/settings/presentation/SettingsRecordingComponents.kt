package com.streamvault.feature.settings.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import com.streamvault.core.ui.design.FocusSpec
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.theme.*
import com.streamvault.feature.settings.R
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingFailureReasonCodes
import com.streamvault.domain.model.RecordingSourceType

@Composable
public fun RecordingMetaPill(label: String, value: String) {
    Column(
        modifier = Modifier
            .widthIn(min = 92.dp, max = 160.dp)
            .settingsDetailPanel()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Text(text = value, style = MaterialTheme.typography.labelMedium, color = OnBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

public fun summarizeRecordingOutputPath(path: String): String {
    val trimmed = path.trim()
    if (trimmed.isBlank()) return trimmed
    val decoded = runCatching { android.net.Uri.decode(trimmed) }.getOrDefault(trimmed)
    return decoded
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .ifBlank { decoded }
}

@Composable
internal fun localizedRecordingFailureReason(reason: String?): String? {
    val value = reason?.takeIf { it.isNotBlank() } ?: return null
    return when (value) {
        RecordingFailureReasonCodes.LIVE_CAPTURE_OUTPUT_TOO_SLOW ->
            stringResource(R.string.settings_recording_failure_output_too_slow)
        RecordingFailureReasonCodes.SEPARATE_AUDIO ->
            stringResource(R.string.settings_recording_failure_separate_audio)
        RecordingFailureReasonCodes.FILE_SIZE_LIMIT ->
            stringResource(R.string.settings_recording_failure_file_size_limit)
        RecordingFailureReasonCodes.FOREGROUND_SERVICE_TIME_LIMIT ->
            stringResource(R.string.settings_recording_failure_time_limit)
        RecordingFailureReasonCodes.INTERRUPTED ->
            stringResource(R.string.settings_recording_failure_interrupted)
        RecordingFailureReasonCodes.STOPPED_BEFORE_DATA ->
            stringResource(R.string.settings_recording_failure_stopped_before_data)
        else -> value
    }
}

@Composable
public fun RecordingActionButton(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    TvButton(
        onClick = onClick,
        modifier = (
            if (currentAppLayout().isPhone) {
                // Phone: the caller sets the width (full width); 168dp would overflow a 360dp row of buttons.
                Modifier.heightIn(min = 52.dp)
            } else {
                Modifier
                    .widthIn(min = 168.dp, max = 220.dp)
                    .heightIn(min = 52.dp)
            }
            ).then(modifier),
        shape = ButtonDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ButtonDefaults.colors(
            containerColor = accent.copy(alpha = 0.14f),
            focusedContainerColor = accent.copy(alpha = 0.28f),
            contentColor = accent,
            focusedContentColor = accent
        ),
        border = ButtonDefaults.border(
            border = Border(
                border = BorderStroke(1.dp, com.streamvault.core.ui.design.AppColors.Divider),
                shape = RoundedCornerShape(10.dp)
            ),
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, FocusBorder),
                shape = RoundedCornerShape(10.dp)
            )
        ),
        scale = ButtonDefaults.scale(focusedScale = 1f)
    ) {
        Text(
            text = label,
            color = accent,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
public fun formatRecordingSourceType(sourceType: RecordingSourceType): String = when (sourceType) {
    RecordingSourceType.TS -> "TS"
    RecordingSourceType.HLS -> "HLS"
    RecordingSourceType.DASH -> "DASH"
    RecordingSourceType.UNKNOWN -> stringResource(R.string.settings_quality_cap_auto)
}

@Composable
public fun formatRecordingFailureCategory(category: RecordingFailureCategory): String = when (category) {
    RecordingFailureCategory.NONE -> stringResource(R.string.settings_recording_padding_none)
    RecordingFailureCategory.NETWORK -> stringResource(R.string.settings_recording_failure_cat_network)
    RecordingFailureCategory.STORAGE -> stringResource(R.string.settings_live_timeshift_backend_storage)
    RecordingFailureCategory.AUTH -> stringResource(R.string.settings_recording_failure_cat_auth)
    RecordingFailureCategory.TOKEN_EXPIRED -> stringResource(R.string.settings_recording_failure_cat_token)
    RecordingFailureCategory.DRM_UNSUPPORTED -> "DRM"
    RecordingFailureCategory.FORMAT_UNSUPPORTED -> stringResource(R.string.settings_recording_failure_cat_format)
    RecordingFailureCategory.SCHEDULE_CONFLICT -> stringResource(R.string.settings_recording_failure_cat_conflict)
    RecordingFailureCategory.PROVIDER_LIMIT -> stringResource(R.string.settings_recording_failure_cat_connection_limit)
    RecordingFailureCategory.UNKNOWN -> stringResource(R.string.settings_status_unknown)
}

