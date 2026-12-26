package com.streamvault.player.playback

import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi

private const val MINUS_3_DB = 0.7071f

/** Far above any real layout: a processor without a matrix for a channel count fails playback. */
private const val MAX_INPUT_CHANNELS = 32

/** How much of one input channel goes to the left and to the right output. */
private enum class Speaker(val left: Float, val right: Float) {
    FRONT_LEFT(1f, 0f),
    FRONT_RIGHT(0f, 1f),
    FRONT_CENTER(MINUS_3_DB, MINUS_3_DB),
    LOW_FREQUENCY(0f, 0f),
    SURROUND_LEFT(MINUS_3_DB, 0f),
    SURROUND_RIGHT(0f, MINUS_3_DB),
    BACK_CENTER(0.5f, 0.5f)
}

/** Channel order of the layouts Android plays for 3 to 8 PCM channels. */
private fun layout(channelCount: Int): List<Speaker> {
    val front = listOf(Speaker.FRONT_LEFT, Speaker.FRONT_RIGHT)
    val surround = listOf(Speaker.SURROUND_LEFT, Speaker.SURROUND_RIGHT)
    val fivePointOne = front + Speaker.FRONT_CENTER + Speaker.LOW_FREQUENCY + surround
    return when (channelCount) {
        3 -> front + Speaker.FRONT_CENTER
        4 -> front + surround
        5 -> front + Speaker.FRONT_CENTER + surround
        6 -> fivePointOne
        7 -> fivePointOne + Speaker.BACK_CENTER
        else -> fivePointOne + surround
    }
}

/**
 * Mono and stereo pass unchanged. More channels are mixed to stereo, scaled so full-scale input cannot
 * clip. Channels beyond 7.1 are dropped. Media3's own factories stop at 6 channels and do not scale.
 */
@UnstableApi
private fun stereoMatrix(channelCount: Int): ChannelMixingMatrix {
    if (channelCount <= 2) return ChannelMixingMatrix.createForConstantGain(channelCount, channelCount)
    val speakers = layout(channelCount)
    val scale = 1f / maxOf(
        speakers.sumOf { it.left.toDouble() },
        speakers.sumOf { it.right.toDouble() }
    ).toFloat()
    val coefficients = FloatArray(channelCount * 2)
    speakers.forEachIndexed { input, speaker ->
        coefficients[input * 2] = speaker.left * scale
        coefficients[input * 2 + 1] = speaker.right * scale
    }
    return ChannelMixingMatrix(channelCount, 2, coefficients)
}

@UnstableApi
internal fun stereoDownmixProcessor(): ChannelMixingAudioProcessor = ChannelMixingAudioProcessor().apply {
    (1..MAX_INPUT_CHANNELS).forEach { putChannelMixingMatrix(stereoMatrix(it)) }
}
