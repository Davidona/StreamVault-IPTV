package com.streamvault.data.manager.recording

import com.google.common.truth.Truth.assertThat
import com.streamvault.data.R
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingFailureReasonCodes
import org.junit.Test

class RecordingFailureNotificationTextTest {

    @Test
    fun `stream ended early gets its own localized text instead of an empty reason`() {
        assertThat(STREAM_ENDED_EARLY_REASON).isNotEmpty()
        assertThat(
            recordingFailureNotificationTextRes(RecordingFailureCategory.NETWORK, STREAM_ENDED_EARLY_REASON)
        ).isEqualTo(R.string.recording_failure_stream_ended)
    }

    @Test
    fun `separate audio gets its own text instead of the general unsupported one`() {
        assertThat(
            recordingFailureNotificationTextRes(
                RecordingFailureCategory.FORMAT_UNSUPPORTED,
                RecordingFailureReasonCodes.SEPARATE_AUDIO
            )
        ).isEqualTo(R.string.recording_failure_separate_audio)
    }

    @Test
    fun `every category maps to a localized notification text`() {
        RecordingFailureCategory.values().forEach { category ->
            assertThat(recordingFailureNotificationTextRes(category, "English diagnostic detail"))
                .isNotEqualTo(0)
        }
        assertThat(recordingFailureNotificationTextRes(RecordingFailureCategory.STORAGE, "Insufficient disk space"))
            .isEqualTo(R.string.recording_failure_storage)
        assertThat(recordingFailureNotificationTextRes(RecordingFailureCategory.NETWORK, "Recording requires Wi-Fi"))
            .isEqualTo(R.string.recording_failure_network)
    }
}
