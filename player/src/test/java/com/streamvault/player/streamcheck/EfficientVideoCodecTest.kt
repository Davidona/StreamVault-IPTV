package com.streamvault.player.streamcheck

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EfficientVideoCodecTest {
    @Test
    fun `only codecs newer than H264 count as efficient`() {
        listOf("video/hevc", "video/av01", "video/x-vnd.on2.vp9", "video/dolby-vision")
            .forEach { assertThat(isEfficientVideoCodec(it)).isTrue() }
        listOf("video/avc", "video/mpeg2", null).forEach { assertThat(isEfficientVideoCodec(it)).isFalse() }
    }
}
