package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.settings.PlaybackConnectionType
import org.junit.Test

class QualityNetworkChangePolicyTest {

    @Test
    fun `capability update on the same transport is not a connection change`() {
        assertThat(isQualityConnectionTypeChange(PlaybackConnectionType.WIFI, PlaybackConnectionType.WIFI)).isFalse()
    }

    @Test
    fun `switching transport is a connection change`() {
        assertThat(isQualityConnectionTypeChange(PlaybackConnectionType.WIFI, PlaybackConnectionType.ETHERNET)).isTrue()
        assertThat(isQualityConnectionTypeChange(PlaybackConnectionType.ETHERNET, PlaybackConnectionType.OFFLINE)).isTrue()
    }

    @Test
    fun `unknown previous connection is treated as a change`() {
        assertThat(isQualityConnectionTypeChange(null, PlaybackConnectionType.WIFI)).isTrue()
    }
}
