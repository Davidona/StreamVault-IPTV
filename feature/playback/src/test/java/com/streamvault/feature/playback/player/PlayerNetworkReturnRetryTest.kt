package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.player.PlayerError
import com.streamvault.player.PlayerErrorReason
import org.junit.Test

class PlayerNetworkReturnRetryTest {

    @Test
    fun `only failures to reach the server are retried`() {
        assertThat(isCuredByNetworkReturn(PlayerError.NetworkError("x", PlayerErrorReason.TIMEOUT))).isTrue()
        assertThat(isCuredByNetworkReturn(PlayerError.NetworkError("x", PlayerErrorReason.SERVER_NOT_FOUND))).isTrue()
        assertThat(isCuredByNetworkReturn(PlayerError.NetworkError("x", PlayerErrorReason.ACCESS_DENIED))).isFalse()
        assertThat(isCuredByNetworkReturn(PlayerError.SourceError("x", PlayerErrorReason.NOT_FOUND))).isFalse()
        assertThat(isCuredByNetworkReturn(null)).isFalse()
    }

    @Test
    fun `one retry per return of the network`() {
        val detector = NetworkReturnDetector(initiallyUsable = true)

        assertThat(detector.returned(true)).isFalse()
        assertThat(detector.returned(false)).isFalse()
        assertThat(detector.returned(true)).isTrue()
        assertThat(detector.returned(true)).isFalse()
        assertThat(NetworkReturnDetector(initiallyUsable = false).returned(true)).isTrue()
    }
}
