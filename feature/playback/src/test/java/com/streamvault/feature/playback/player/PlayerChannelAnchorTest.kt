package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlayerChannelAnchorTest {
    @Test
    fun `forward step from an anchor lands on the channel that slid into the removed slot`() {
        val virtual = computeAnchoredCurrentIndex(anchorIndex = 3, channelCount = 8, direction = 1)
        assertThat(computeWrappedChannelIndex(virtual, 8, 1)).isEqualTo(3)
    }

    @Test
    fun `backward step from an anchor lands on the channel before the removed slot`() {
        val virtual = computeAnchoredCurrentIndex(anchorIndex = 3, channelCount = 8, direction = -1)
        assertThat(computeWrappedChannelIndex(virtual, 8, -1)).isEqualTo(2)
    }

    @Test
    fun `anchor past the end of a shrunken list wraps`() {
        val forward = computeAnchoredCurrentIndex(anchorIndex = 7, channelCount = 7, direction = 1)
        assertThat(computeWrappedChannelIndex(forward, 7, 1)).isEqualTo(0)
        val backward = computeAnchoredCurrentIndex(anchorIndex = 7, channelCount = 7, direction = -1)
        assertThat(computeWrappedChannelIndex(backward, 7, -1)).isEqualTo(6)
    }

    @Test
    fun `no anchor or empty list yields no index`() {
        assertThat(computeAnchoredCurrentIndex(-1, 5, 1)).isEqualTo(-1)
        assertThat(computeAnchoredCurrentIndex(2, 0, 1)).isEqualTo(-1)
    }
}
