package com.streamvault.feature.playback.player.phone

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.playback.api.PlaybackPictureInPictureAction.FORWARD
import com.streamvault.feature.playback.api.PlaybackPictureInPictureAction.NEXT
import com.streamvault.feature.playback.api.PlaybackPictureInPictureAction.PAUSE
import com.streamvault.feature.playback.api.PlaybackPictureInPictureAction.PLAY
import com.streamvault.feature.playback.api.PlaybackPictureInPictureAction.PREVIOUS
import com.streamvault.feature.playback.api.PlaybackPictureInPictureAction.REWIND
import org.junit.Test

class PlayerPictureInPictureActionsTest {
    @Test
    fun `a live channel offers previous and next`() {
        assertThat(pictureInPictureActions(live = true, isSingleStream = false, isPlaying = true))
            .containsExactly(PREVIOUS, PAUSE, NEXT).inOrder()
    }

    @Test
    fun `a single live stream offers no channel change`() {
        assertThat(pictureInPictureActions(live = true, isSingleStream = true, isPlaying = false))
            .containsExactly(PLAY)
    }

    @Test
    fun `a single stream that can seek keeps rewind and forward`() {
        assertThat(pictureInPictureActions(live = false, isSingleStream = true, isPlaying = true))
            .containsExactly(REWIND, PAUSE, FORWARD).inOrder()
    }
}
