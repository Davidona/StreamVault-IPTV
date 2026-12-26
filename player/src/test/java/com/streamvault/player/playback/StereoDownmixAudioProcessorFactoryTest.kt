package com.streamvault.player.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@UnstableApi
@RunWith(RobolectricTestRunner::class)
class StereoDownmixAudioProcessorFactoryTest {

    @Test
    fun `shouldEngageStereoDownmix engages when forced or capabilities require downmix`() {
        val earc8ch = AudioDeviceCapabilities(
            routeKind = AudioRouteKind.HDMI_EARC,
            passthroughEncodings = emptySet(),
            passthroughMimeTypes = emptySet(),
            maxPcmChannelCount = 8,
            platformDecodedMimeTypes = emptySet(),
            ffmpegDecodedMimeTypes = emptySet(),
            requiresStereoDownmix = false
        )
        val arc2ch = earc8ch.copy(
            routeKind = AudioRouteKind.HDMI_ARC,
            maxPcmChannelCount = 2,
            requiresStereoDownmix = true
        )

        assertThat(StereoDownmixAudioProcessorFactory.shouldEngageStereoDownmix(false, earc8ch)).isFalse()
        assertThat(StereoDownmixAudioProcessorFactory.shouldEngageStereoDownmix(true, earc8ch)).isTrue()
        assertThat(StereoDownmixAudioProcessorFactory.shouldEngageStereoDownmix(false, arc2ch)).isTrue()
    }

    @Test
    fun `stereoDownmixCoefficients returns null outside 3 to 8 channels`() {
        assertThat(StereoDownmixAudioProcessorFactory.stereoDownmixCoefficients(1)).isNull()
        assertThat(StereoDownmixAudioProcessorFactory.stereoDownmixCoefficients(2)).isNull()
        assertThat(StereoDownmixAudioProcessorFactory.stereoDownmixCoefficients(9)).isNull()
    }

    @Test
    fun `surround matrices have expected shape normalized gain and muted LFE`() {
        for (channels in 3..8) {
            val coeffs = checkNotNull(StereoDownmixAudioProcessorFactory.stereoDownmixCoefficients(channels))
            assertThat(coeffs.size).isEqualTo(channels * 2)

            var leftSum = 0f
            var rightSum = 0f
            for (i in coeffs.indices step 2) {
                leftSum += coeffs[i]
                rightSum += coeffs[i + 1]
            }
            assertThat(leftSum).isAtMost(1.0001f)
            assertThat(rightSum).isAtMost(1.0001f)
            assertThat(leftSum).isGreaterThan(0.99f)
            assertThat(rightSum).isGreaterThan(0.99f)
        }

        // LFE (channel index 3) must be muted for 5.1, 6.1, and 7.1.
        for (channels in 6..8) {
            val coeffs = checkNotNull(StereoDownmixAudioProcessorFactory.stereoDownmixCoefficients(channels))
            assertThat(coeffs[6]).isEqualTo(0f)
            assertThat(coeffs[7]).isEqualTo(0f)
        }
    }

    @Test
    fun `processor bypasses mono and stereo and downmixes 3 to 8 channels to stereo`() {
        val processor = StereoDownmixAudioProcessorFactory.buildStereoDownmixAudioProcessor()

        assertThat(processor.configure(AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT)))
            .isEqualTo(AudioFormat.NOT_SET)
        assertThat(processor.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)))
            .isEqualTo(AudioFormat.NOT_SET)

        for (channels in 3..8) {
            val output = processor.configure(AudioFormat(48_000, channels, C.ENCODING_PCM_16BIT))
            assertThat(output.channelCount).isEqualTo(2)
            assertThat(output.sampleRate).isEqualTo(48_000)
            assertThat(output.encoding).isEqualTo(C.ENCODING_PCM_16BIT)
        }
    }

    @Test
    fun `processor safely extracts stereo for 9 to 16 channel PCM without throwing`() {
        val processor = StereoDownmixAudioProcessorFactory.buildStereoDownmixAudioProcessor()

        for (channels in listOf(9, 10, 12, 16)) {
            val output = processor.configure(AudioFormat(48_000, channels, C.ENCODING_PCM_16BIT))
            assertThat(output.channelCount).isEqualTo(2)
            assertThat(output.sampleRate).isEqualTo(48_000)
            assertThat(output.encoding).isEqualTo(C.ENCODING_PCM_16BIT)
        }
    }
}
