package com.streamvault.data.manager.recording

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.R
import com.streamvault.domain.model.RecordingFailureCategory
import com.streamvault.domain.model.RecordingFailureReasonCodes
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

class RecordingMessageTextTest {

    private val context: Context = mock {
        on { getString(R.string.recording_failure_network) } doReturn "network"
        on { getString(R.string.recording_failure_storage) } doReturn "storage"
        on { getString(R.string.recording_reason_skipped_by_user) } doReturn "skipped"
    }

    @Test
    fun `known english reasons get their own text`() {
        assertThat(displayed(RecordingFailureCategory.NONE, "Skipped by user")).isEqualTo("skipped")
        assertThat(displayed(RecordingFailureCategory.STORAGE, "Insufficient disk space (3 MB free, 100 MB required)."))
            .isEqualTo("storage")
    }

    @Test
    fun `unknown english text is described by its category`() {
        assertThat(displayed(RecordingFailureCategory.NETWORK, "Recording stream failed with HTTP 503"))
            .isEqualTo("network")
    }

    @Test
    fun `codes and missing reasons are passed on`() {
        val code = RecordingFailureReasonCodes.LIVE_CAPTURE_OUTPUT_TOO_SLOW
        assertThat(displayed(RecordingFailureCategory.STORAGE, code)).isEqualTo(code)
        assertThat(displayed(RecordingFailureCategory.NONE, null)).isNull()
    }

    private fun displayed(category: RecordingFailureCategory, reason: String?) =
        displayedRecordingFailureReason(context, category, reason)
}
