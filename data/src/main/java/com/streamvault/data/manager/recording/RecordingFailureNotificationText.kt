package com.streamvault.data.manager.recording

import androidx.annotation.StringRes
import com.streamvault.data.R
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingFailureReasonCodes

/**
 * Persisted diagnostic reason for a live stream that ended before the scheduled stop time.
 * Notifications never show it directly; they localize by category via [recordingFailureNotificationTextRes].
 */
internal const val STREAM_ENDED_EARLY_REASON =
    "The recording stream ended before the scheduled stop time."

/**
 * Persisted diagnostic reason for a start alarm that fired without exact-alarm access and whose
 * foreground-service start Android refused (background start restriction on Android 12+).
 */
internal const val BACKGROUND_START_REFUSED_REASON =
    "Android blocked the recording from starting in the background because exact alarms are not allowed."

/** Maps a persisted failure to a localized notification body; the English reason stays a diagnostic detail. */
@StringRes
internal fun recordingFailureNotificationTextRes(
    category: RecordingFailureCategory,
    reason: String?
): Int {
    if (reason == STREAM_ENDED_EARLY_REASON) return R.string.recording_failure_stream_ended
    if (reason == BACKGROUND_START_REFUSED_REASON) return R.string.recording_failure_background_start
    if (reason == RecordingFailureReasonCodes.SEPARATE_AUDIO) return R.string.recording_failure_separate_audio
    return when (category) {
        RecordingFailureCategory.NETWORK -> R.string.recording_failure_network
        RecordingFailureCategory.STORAGE -> R.string.recording_failure_storage
        RecordingFailureCategory.AUTH,
        RecordingFailureCategory.TOKEN_EXPIRED -> R.string.recording_failure_access
        RecordingFailureCategory.DRM_UNSUPPORTED,
        RecordingFailureCategory.FORMAT_UNSUPPORTED -> R.string.recording_failure_unsupported
        RecordingFailureCategory.SCHEDULE_CONFLICT -> R.string.recording_failure_conflict
        RecordingFailureCategory.PROVIDER_LIMIT -> R.string.recording_failure_provider_limit
        RecordingFailureCategory.NONE,
        RecordingFailureCategory.UNKNOWN -> R.string.recording_failure_unknown
    }
}
