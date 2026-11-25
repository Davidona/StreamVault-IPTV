package com.streamvault.player.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioOutputProvider.ConfigurationException
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatConfig
import androidx.media3.exoplayer.audio.AudioOutputProvider.FormatSupport
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

@UnstableApi
class PcmOnlyAudioOutputProviderTest {
    @Test
    fun `encoded audio cannot be passed through or offloaded`() {
        val provider = PcmOnlyAudioOutputProvider(AudioTrackAudioOutputProvider.Builder(null).build())
        val config = FormatConfig.Builder(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_E_AC3).build())
            .setEnableOffload(true)
            .build()

        assertThat(provider.getFormatSupport(config)).isSameInstanceAs(FormatSupport.UNSUPPORTED)
        assertThrows(ConfigurationException::class.java) { provider.getOutputConfig(config) }
    }

    @Test
    fun `PCM support follows the platform provider`() {
        val provider = PcmOnlyAudioOutputProvider(AudioTrackAudioOutputProvider.Builder(null).build())
        val format = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setChannelCount(2)
            .setSampleRate(48_000)
            .build()

        assertThat(provider.getFormatSupport(FormatConfig.Builder(format).build()).supportLevel)
            .isEqualTo(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY)
    }
}
