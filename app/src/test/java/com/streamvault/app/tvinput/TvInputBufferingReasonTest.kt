package com.streamvault.app.tvinput

import android.media.tv.TvInputManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TvInputBufferingReasonTest {

    @Test
    fun `buffering after the first frame is reported as buffering`() {
        assertThat(tvInputBufferingReason(firstVideoFrameRendered = false))
            .isEqualTo(TvInputManager.VIDEO_UNAVAILABLE_REASON_TUNING)
        assertThat(tvInputBufferingReason(firstVideoFrameRendered = true))
            .isEqualTo(TvInputManager.VIDEO_UNAVAILABLE_REASON_BUFFERING)
    }
}
