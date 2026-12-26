package com.streamvault.player.playback

import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi

@UnstableApi
internal object StereoDownmixAudioProcessorFactory {
    private const val SQRT_HALF = 0.70710677f
    private const val MAX_FALLBACK_INPUT_CHANNELS = 16

    fun shouldEngageStereoDownmix(
        forceStereoDownmix: Boolean,
        capabilities: AudioDeviceCapabilities
    ): Boolean = forceStereoDownmix || capabilities.requiresStereoDownmix

    /**
     * Normalized constant-power ITU-R BS.775 stereo downmix coefficients laid out as
     * `[inChannel * 2 + outChannel]` for 3..8 input channels. LFE is muted to avoid clipping.
     */
    fun stereoDownmixCoefficients(inputChannelCount: Int): FloatArray? = when (inputChannelCount) {
        3 -> normalize(
            floatArrayOf(
                1f, 0f,
                0f, 1f,
                SQRT_HALF, SQRT_HALF
            )
        )
        4 -> normalize(
            floatArrayOf(
                1f, 0f,
                0f, 1f,
                SQRT_HALF, 0f,
                0f, SQRT_HALF
            )
        )
        5 -> normalize(
            floatArrayOf(
                1f, 0f,
                0f, 1f,
                SQRT_HALF, SQRT_HALF,
                SQRT_HALF, 0f,
                0f, SQRT_HALF
            )
        )
        6 -> normalize(
            floatArrayOf(
                1f, 0f,
                0f, 1f,
                SQRT_HALF, SQRT_HALF,
                0f, 0f,
                SQRT_HALF, 0f,
                0f, SQRT_HALF
            )
        )
        7 -> normalize(
            floatArrayOf(
                1f, 0f,
                0f, 1f,
                SQRT_HALF, SQRT_HALF,
                0f, 0f,
                0.5f, 0.5f,
                SQRT_HALF, 0f,
                0f, SQRT_HALF
            )
        )
        8 -> normalize(
            floatArrayOf(
                1f, 0f,
                0f, 1f,
                SQRT_HALF, SQRT_HALF,
                0f, 0f,
                SQRT_HALF, 0f,
                0f, SQRT_HALF,
                SQRT_HALF, 0f,
                0f, SQRT_HALF
            )
        )
        else -> null
    }

    fun buildStereoDownmixAudioProcessor(): ChannelMixingAudioProcessor {
        return ChannelMixingAudioProcessor().apply {
            putChannelMixingMatrix(ChannelMixingMatrix(1, 1, floatArrayOf(1f)))
            putChannelMixingMatrix(ChannelMixingMatrix(2, 2, floatArrayOf(1f, 0f, 0f, 1f)))
            for (channels in 3..8) {
                val coeffs = checkNotNull(stereoDownmixCoefficients(channels))
                putChannelMixingMatrix(ChannelMixingMatrix(channels, 2, coeffs))
            }
            for (channels in 9..MAX_FALLBACK_INPUT_CHANNELS) {
                putChannelMixingMatrix(
                    ChannelMixingMatrix(channels, 2, fallbackStereoExtractionCoefficients(channels))
                )
            }
        }
    }

    private fun fallbackStereoExtractionCoefficients(inputChannelCount: Int): FloatArray =
        FloatArray(inputChannelCount * 2).apply {
            this[0] = 1f
            this[3] = 1f
        }

    private fun normalize(raw: FloatArray): FloatArray {
        var leftSum = 0f
        var rightSum = 0f
        for (i in raw.indices step 2) {
            leftSum += raw[i]
            rightSum += raw[i + 1]
        }
        val maxSum = maxOf(leftSum, rightSum)
        if (maxSum <= 1f) return raw
        val scale = 1f / maxSum
        return FloatArray(raw.size) { index -> raw[index] * scale }
    }
}
