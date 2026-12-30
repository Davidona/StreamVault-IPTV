package com.streamvault.player.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StereoDownmixTest {

    @Test
    fun `three to eight channels become stereo without clipping and keep their sides`() {
        for (channels in 3..8) {
            // Every channel at full scale: the sum must still fit.
            val loud = mix(channels) { Short.MAX_VALUE }
            assertWithMessage("$channels channels").that(loud.size).isEqualTo(2)
            loud.forEach { assertThat(it.toInt()).isAtLeast(Short.MAX_VALUE - 8) }

            val (frontLeft, frontRightOfLeft) = mix(channels) { if (it == 0) Short.MAX_VALUE else 0 }
            assertThat(frontLeft.toInt()).isGreaterThan(0)
            assertThat(frontRightOfLeft.toInt()).isEqualTo(0)
            val (leftOfFrontRight, frontRight) = mix(channels) { if (it == 1) Short.MAX_VALUE else 0 }
            assertThat(leftOfFrontRight.toInt()).isEqualTo(0)
            assertThat(frontRight.toInt()).isGreaterThan(0)
        }
    }

    @Test
    fun `dialogue in the centre channel reaches both sides`() {
        val (left, right) = mix(6) { if (it == 2) Short.MAX_VALUE else 0 }

        assertThat(left.toInt()).isGreaterThan(0)
        assertThat(right).isEqualTo(left)
    }

    @Test
    fun `mono and stereo are left alone`() {
        for (channels in 1..2) {
            val processor = stereoDownmixProcessor()
            processor.configure(AudioFormat(48_000, channels, C.ENCODING_PCM_16BIT))
            processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
            assertThat(processor.isActive).isFalse()
        }
    }

    @Test
    fun `an unusual channel count is accepted`() {
        for (channels in listOf(10, 12, 16, 24)) {
            assertThat(mix(channels) { Short.MAX_VALUE }.size).isEqualTo(2)
        }
    }

    /** One frame through the processor, with [sample] for each input channel. */
    private fun mix(channels: Int, sample: (Int) -> Short): ShortArray {
        val processor = stereoDownmixProcessor()
        processor.configure(AudioFormat(48_000, channels, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val input = ByteBuffer.allocateDirect(channels * 2).order(ByteOrder.nativeOrder())
        repeat(channels) { input.putShort(sample(it)) }
        input.flip()
        processor.queueInput(input)
        val output = processor.output.order(ByteOrder.nativeOrder())
        return ShortArray(output.remaining() / 2) { output.short }
    }
}
