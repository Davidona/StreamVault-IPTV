package com.streamvault.player.playback

import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioOutputProvider.ConfigurationException
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatConfig
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatSupport
import androidx.media3.exoplayer.audio.AudioOutputProvider.OutputConfig
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider

@UnstableApi
internal class PcmOnlyAudioOutputProvider(delegate: AudioOutputProvider) :
    ForwardingAudioOutputProvider(delegate) {

    override fun getFormatSupport(formatConfig: FormatConfig): FormatSupport =
        if (formatConfig.format.sampleMimeType == MimeTypes.AUDIO_RAW) {
            super.getFormatSupport(formatConfig)
        } else {
            FormatSupport.UNSUPPORTED
        }

    override fun getOutputConfig(formatConfig: FormatConfig): OutputConfig {
        if (formatConfig.format.sampleMimeType != MimeTypes.AUDIO_RAW) {
            throw ConfigurationException("Encoded audio output is disabled.")
        }
        return super.getOutputConfig(formatConfig)
    }
}
