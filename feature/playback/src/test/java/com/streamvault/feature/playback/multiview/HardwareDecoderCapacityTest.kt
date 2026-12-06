package com.streamvault.feature.playback.multiview

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HardwareDecoderCapacityTest {
    @Test
    fun `takes best hardware decoder per codec then the minimum across codecs`() {
        assertThat(conservativeDecoderCapacity(listOf(2, 8), listOf(4))).isEqualTo(4)
    }

    @Test
    fun `codec without hardware decoder is ignored`() {
        assertThat(conservativeDecoderCapacity(listOf(3), emptyList())).isEqualTo(3)
    }

    @Test
    fun `no hardware decoders yields null`() {
        assertThat(conservativeDecoderCapacity(emptyList(), emptyList())).isNull()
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
        assertThat(conservativeDecoderCapacity(listOf(0), listOf(2))).isEqualTo(1)
    }
}
