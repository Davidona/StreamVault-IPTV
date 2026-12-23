package com.streamvault.data.manager.recording

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.RecordingStatus
import org.junit.Test

class RecordingSmbPlaybackProviderTest {

    @Test
    fun `the captured part of a failed or cancelled recording can be played`() {
        assertThat(isPlayableRecording(RecordingStatus.FAILED, bytesWritten = 1L)).isTrue()
        assertThat(isPlayableRecording(RecordingStatus.CANCELLED, bytesWritten = 1L)).isTrue()
        assertThat(isPlayableRecording(RecordingStatus.COMPLETED, bytesWritten = 0L)).isTrue()
    }

    @Test
    fun `a recording with nothing captured or still pending cannot be played`() {
        assertThat(isPlayableRecording(RecordingStatus.FAILED, bytesWritten = 0L)).isFalse()
        assertThat(isPlayableRecording(RecordingStatus.CANCELLED, bytesWritten = 0L)).isFalse()
        assertThat(isPlayableRecording(RecordingStatus.RECORDING, bytesWritten = 1L)).isFalse()
        assertThat(isPlayableRecording(RecordingStatus.SCHEDULED, bytesWritten = 1L)).isFalse()
    }
}
