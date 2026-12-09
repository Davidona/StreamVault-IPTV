package com.streamvault.feature.playback.multiview

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HardwareDecoderCapacityTest {
    @Test
    fun `takes the best AVC hardware decoder and is not capped by a scarce HEVC decoder`() {
        assertThat(decoderCapacityForCodecs(listOf(2, 8), listOf(1))).isEqualTo(8)
    }

    @Test
    fun `falls back to HEVC when there is no hardware AVC decoder`() {
        assertThat(decoderCapacityForCodecs(emptyList(), listOf(3, 2))).isEqualTo(3)
    }

    @Test
    fun `no hardware decoders yields null`() {
        assertThat(decoderCapacityForCodecs(emptyList(), emptyList())).isNull()
    }

    @Test
    fun `pre API 29 name heuristic treats platform software decoders as software`() {
        assertThat(isHardwareDecoderName("OMX.google.h264.decoder")).isFalse()
        assertThat(isHardwareDecoderName("c2.android.hevc.decoder")).isFalse()
        assertThat(isHardwareDecoderName("OMX.SEC.avc.sw.dec")).isFalse()
        assertThat(isHardwareDecoderName("OMX.amlogic.avc.decoder.awesome")).isTrue()
        assertThat(isHardwareDecoderName("c2.mtk.hevc.decoder")).isTrue()
    }

    @Test
    fun `floors at one`() {
        assertThat(decoderCapacityForCodecs(listOf(0), listOf(2))).isEqualTo(1)
    }
}
