package com.streamvault.data.manager.recording

import android.content.Context
import androidx.annotation.StringRes
import com.streamvault.data.R
import com.streamvault.data.manager.INTERRUPTED_RESUMED_REASON
import com.streamvault.data.manager.PROVIDER_CONNECTION_LIMIT_MESSAGE
import com.streamvault.data.manager.SCHEDULED_CONFLICT_SKIPPED_MESSAGE
import com.streamvault.data.manager.WIFI_REQUIRED_REASON
import com.streamvault.data.manager.WINDOW_ALREADY_ENDED_REASON
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingFailureReasonCodes

internal const val SKIPPED_BY_USER_REASON = "Skipped by user"
internal const val REPLACED_BY_REASON_PREFIX = "Replaced by "

/** Codes that every screen words itself. */
private val UI_REASON_CODES = setOf(
    RecordingFailureReasonCodes.LIVE_CAPTURE_OUTPUT_TOO_SLOW,
    RecordingFailureReasonCodes.FOREGROUND_SERVICE_TIME_LIMIT,
    RecordingFailureReasonCodes.SEPARATE_AUDIO,
    RecordingFailureReasonCodes.FILE_SIZE_LIMIT
)

/** The string for an English recording message or stored reason, or null when it has none of its own. */
@StringRes
internal fun recordingMessageTextRes(message: String?): Int? = when {
    message == null -> null
    message == SKIPPED_BY_USER_REASON -> R.string.recording_reason_skipped_by_user
    message == SCHEDULED_CONFLICT_SKIPPED_MESSAGE -> R.string.recording_reason_skipped_for_playback
    message == WINDOW_ALREADY_ENDED_REASON -> R.string.recording_reason_window_ended
    message == INTERRUPTED_RESUMED_REASON -> R.string.recording_reason_resumed
    message == RecordingFailureReasonCodes.STOPPED_BEFORE_DATA -> R.string.recording_reason_stopped_before_data
    message.startsWith("Recording was interrupted") -> R.string.recording_reason_interrupted
    message == STREAM_ENDED_EARLY_REASON -> R.string.recording_failure_stream_ended
    message == BACKGROUND_START_REFUSED_REASON -> R.string.recording_failure_background_start
    message == PROVIDER_CONNECTION_LIMIT_MESSAGE -> R.string.recording_failure_provider_limit
    message == WIFI_REQUIRED_REASON -> R.string.recording_error_wifi_only
    message.startsWith("Recording conflicts with") ||
        message.startsWith("Skipped recurring occurrence") -> R.string.recording_failure_conflict
    message == "Recording storage is not writable." ||
        message.startsWith("Not enough disk space") ||
        message.startsWith("Insufficient disk space") ||
        message.startsWith("Recording stopped: storage") -> R.string.recording_failure_storage
    message == "Recording not found" ||
        message == "Recording schedule not found" ||
        message == "Recording provider no longer exists." -> R.string.recording_error_not_found
    message == "DASH live recording is not supported yet." -> R.string.recording_failure_unsupported
    message == RecordingAlarmScheduler.ALARM_SERVICE_UNAVAILABLE_REASON -> R.string.recording_error_alarm
    message == "The selected program has already ended. Refresh the guide and try again." ->
        R.string.recording_error_program_ended
    // The schedule use cases, when the guide or the chosen time gives nothing to record.
    message.startsWith("Recording needs") ||
        message == "The selected recording time is invalid." -> R.string.recording_error_setup
    else -> null
}

/** Localized text of an English recording message, or null when there is none for it. */
fun recordingMessageText(context: Context, message: String?): String? =
    if (message != null && message.startsWith(REPLACED_BY_REASON_PREFIX)) {
        context.getString(R.string.recording_reason_replaced, message.removePrefix(REPLACED_BY_REASON_PREFIX))
    } else {
        recordingMessageTextRes(message)?.let { context.getString(it) }
    }

/**
 * A stored failure reason as screens show it. Codes the screens word themselves are kept; any other
 * English text, also from older versions, is replaced, falling back to the failure category.
 */
internal fun displayedRecordingFailureReason(
    context: Context,
    category: RecordingFailureCategory,
    reason: String?
): String? {
    if (reason.isNullOrBlank() || reason in UI_REASON_CODES) return reason
    return recordingMessageText(context, reason)
        ?: context.getString(recordingFailureNotificationTextRes(category, reason))
}
