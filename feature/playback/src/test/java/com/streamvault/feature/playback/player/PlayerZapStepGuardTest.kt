package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlayerZapStepGuardTest {

    @Test
    fun `single channel list resolves to a no-op step`() {
        val target = nextUnlockedChannelIndex(currentIndex = 0, channelCount = 1, direction = 1) { false }
        assertThat(isNoOpLiveStep(target, currentIndex = 0)).isTrue()
    }

    @Test
    fun `a different channel is not a no-op step`() {
        val target = nextUnlockedChannelIndex(currentIndex = 0, channelCount = 3, direction = 1) { false }
        assertThat(target).isEqualTo(1)
        assertThat(isNoOpLiveStep(target, currentIndex = 0)).isFalse()
    }

    @Test
    fun `every other channel locked yields no target`() {
        val target = nextUnlockedChannelIndex(currentIndex = 1, channelCount = 3, direction = 1) { it != 1 }
        assertThat(target).isEqualTo(-1)
    }

    @Test
    fun `repeated steps from the pending target advance instead of repeating`() {
        // Playing index 0; first CH+ targets 1 and is deferred. Second CH+ steps from pending 1.
        val first = nextUnlockedChannelIndex(0, 4, 1) { false }
        val second = nextUnlockedChannelIndex(first, 4, 1) { false }
        assertThat(first).isEqualTo(1)
        assertThat(second).isEqualTo(2)
    }

    @Test
    fun `a cast that reached the receiver stays tracked after the content changed`() {
        assertThat(shouldTrackCastAfterContentChange(com.streamvault.feature.playback.cast.CastStartResult.STARTED)).isTrue()
        assertThat(
            shouldTrackCastAfterContentChange(com.streamvault.feature.playback.cast.CastStartResult.ROUTE_SELECTION_REQUIRED)
        ).isTrue()
        assertThat(shouldTrackCastAfterContentChange(com.streamvault.feature.playback.cast.CastStartResult.UNAVAILABLE)).isFalse()
        assertThat(shouldTrackCastAfterContentChange(com.streamvault.feature.playback.cast.CastStartResult.UNSUPPORTED)).isFalse()
    }

    @Test
    fun `stepping back from the pending target lands on the playing channel as a no-op`() {
        val back = nextUnlockedChannelIndex(1, 4, -1) { false }
        assertThat(isNoOpLiveStep(back, currentIndex = 0)).isTrue()
    }
}
