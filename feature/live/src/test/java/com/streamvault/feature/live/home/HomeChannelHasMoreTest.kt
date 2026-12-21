package com.streamvault.feature.live.home

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HomeChannelHasMoreTest {
    @Test
    fun `non-paged sources never report more channels`() {
        assertThat(resolveHasMoreChannels(null)).isFalse()
    }

    @Test
    fun `paged sources keep their own answer`() {
        assertThat(resolveHasMoreChannels(true)).isTrue()
        assertThat(resolveHasMoreChannels(false)).isFalse()
    }
}
