package com.streamvault.player

enum class PlayerPcmEncoding {
    PCM_16_BIT,
    /** Encoded audio passed through to the output device: no samples to read. */
    PASSTHROUGH,
    UNSUPPORTED
}

data class LiveAudioPcmBuffer(
    val data: ByteArray,
    val presentationTimeUs: Long,
    val sampleRate: Int,
    val channelCount: Int,
    val encoding: PlayerPcmEncoding
)

fun interface LiveAudioTap {
    fun onPcmAudio(buffer: LiveAudioPcmBuffer)
}
