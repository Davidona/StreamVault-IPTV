package com.streamvault.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HlsSegmentContainerTest {

    @Test
    fun `segment URLs map to their container`() {
        assertThat(hlsSegmentContainerForUrl("https://cdn.test/live/seg-1.ts?token=a")).isEqualTo(HlsSegmentContainer.TS)
        assertThat(hlsSegmentContainerForUrl("https://cdn.test/live/seg-1.m4s")).isEqualTo(HlsSegmentContainer.FMP4)
        assertThat(hlsSegmentContainerForUrl("https://cdn.test/v/chunk.mp4#t=1")).isEqualTo(HlsSegmentContainer.FMP4)
        assertThat(hlsSegmentContainerForUrl("https://cdn.test/live/segment/42")).isEqualTo(HlsSegmentContainer.TS)
    }
}
