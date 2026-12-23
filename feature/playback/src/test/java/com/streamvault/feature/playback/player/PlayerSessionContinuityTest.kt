package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlayerSessionContinuityTest {

    @Test
    fun `saved aspect ratio is parsed and unknown values fall back to fit`() {
        assertThat(parseSavedAspectRatio(AspectRatio.ZOOM.name)).isEqualTo(AspectRatio.ZOOM)
        assertThat(parseSavedAspectRatio(null)).isEqualTo(AspectRatio.FIT)
        assertThat(parseSavedAspectRatio("STRETCH_LEGACY")).isEqualTo(AspectRatio.FIT)
    }

    @Test
    fun `recording during catch-up uses the live channel url`() {
        assertThat(
            selectLiveRecordingStreamUrl(
                isCatchUpPlayback = true,
                playingStreamUrl = "https://example.test/timeshift/120/2024-01-01:10-00/1.ts",
                channelStreamUrl = "https://example.test/live/1.ts"
            )
        ).isEqualTo("https://example.test/live/1.ts")
    }

    @Test
    fun `recording live keeps the playing url, including an alternate stream`() {
        assertThat(
            selectLiveRecordingStreamUrl(
                isCatchUpPlayback = false,
                playingStreamUrl = "https://backup.example.test/live/1.ts",
                channelStreamUrl = "https://example.test/live/1.ts"
            )
        ).isEqualTo("https://backup.example.test/live/1.ts")
    }

    @Test
    fun `leaving pip after the activity stopped pauses playback`() {
        assertThat(
            shouldPauseAfterPictureInPictureExit(
                wasInPictureInPicture = true,
                inPictureInPicture = false,
                activityStarted = false
            )
        ).isTrue()
    }

    @Test
    fun `a stop after pip was left without a resume is a dismissal`() {
        assertThat(isStopAfterPictureInPicture(pictureInPictureSinceResume = true, inPictureInPicture = false)).isTrue()
        // Screen off with the small window open, and an ordinary Home press.
        assertThat(isStopAfterPictureInPicture(pictureInPictureSinceResume = true, inPictureInPicture = true)).isFalse()
        assertThat(isStopAfterPictureInPicture(pictureInPictureSinceResume = false, inPictureInPicture = false)).isFalse()
    }

    @Test
    fun `expanding pip back to full screen keeps playing`() {
        assertThat(
            shouldPauseAfterPictureInPictureExit(
                wasInPictureInPicture = true,
                inPictureInPicture = false,
                activityStarted = true
            )
        ).isFalse()
        assertThat(
            shouldPauseAfterPictureInPictureExit(
                wasInPictureInPicture = false,
                inPictureInPicture = false,
                activityStarted = false
            )
        ).isFalse()
    }
}
