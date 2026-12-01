package com.streamvault.player.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DecoderFailureSideTest {

    @Test
    fun `video renderer error is attributed to video only`() {
        val error = rendererError(MimeTypes.VIDEO_H264)

        assertThat(decoderFailureSide(error)).isEqualTo(DecoderFailureSide.VIDEO)
    }

    @Test
    fun `audio renderer error is attributed to audio only`() {
        val error = rendererError(MimeTypes.AUDIO_E_AC3)

        assertThat(decoderFailureSide(error)).isEqualTo(DecoderFailureSide.AUDIO)
    }

    @Test
    fun `decoder init exception mime type identifies the side`() {
        val error = MediaCodecRenderer.DecoderInitializationException(
            Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).build(),
            null,
            false,
            0
        )

        assertThat(decoderFailureSide(error)).isEqualTo(DecoderFailureSide.VIDEO)
    }

    @Test
    fun `error without renderer information is unknown`() {
        assertThat(decoderFailureSide(IOException("decode failed"))).isEqualTo(DecoderFailureSide.UNKNOWN)
    }

    private fun rendererError(sampleMimeType: String): ExoPlaybackException =
        ExoPlaybackException.createForRenderer(
            IllegalStateException("decode failed"),
            "renderer",
            0,
            Format.Builder().setSampleMimeType(sampleMimeType).build(),
            C.FORMAT_HANDLED,
            false,
            PlaybackException.ERROR_CODE_DECODING_FAILED
        )
}
