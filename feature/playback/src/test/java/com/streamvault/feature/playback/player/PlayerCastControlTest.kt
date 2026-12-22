package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.playback.cast.CastRemoteProgressTracker
import com.streamvault.feature.playback.cast.castSkipTargetMs
import org.junit.Test

class PlayerCastControlTest {

    @Test
    fun `a skip on the receiver stays inside the timeline`() {
        assertThat(castSkipTargetMs(60_000L, 10_000L, 90_000L)).isEqualTo(70_000L)
        assertThat(castSkipTargetMs(5_000L, -10_000L, 90_000L)).isEqualTo(0L)
        assertThat(castSkipTargetMs(85_000L, 10_000L, 90_000L)).isEqualTo(90_000L)
        // Live has no duration.
        assertThat(castSkipTargetMs(85_000L, 10_000L, 0L)).isEqualTo(95_000L)
    }

    @Test
    fun `an item chosen while casting resumes where the prompt would have offered`() {
        assertThat(castSwitchStartPositionMs(PlaybackResumeAction.Prompt(30_000L))).isEqualTo(30_000L)
        assertThat(castSwitchStartPositionMs(PlaybackResumeAction.Seek(40_000L))).isEqualTo(40_000L)
        assertThat(castSwitchStartPositionMs(PlaybackResumeAction.None)).isEqualTo(0L)
    }

    @Test
    fun `reading the receiver position before a switch keeps it for the end of the session`() {
        val tracker = CastRemoteProgressTracker()
        tracker.onMediaLoaded(isLive = false)
        tracker.onProgress(42_000L)

        assertThat(tracker.peek()?.positionMs).isEqualTo(42_000L)
        assertThat(tracker.consume()?.positionMs).isEqualTo(42_000L)
    }
}
