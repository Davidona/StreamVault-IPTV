package com.streamvault.player.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@UnstableApi
@RunWith(RobolectricTestRunner::class)
class AutoModeVideoCodecSelectorTest {

    private fun codec(name: String, hardware: Boolean, mime: String = "video/avc") =
        MediaCodecInfo.newInstance(name, mime, mime, null, hardware, !hardware, hardware, false, false)

    private val vendor = codec("OMX.amlogic.avc.decoder.awesome2", true)
    private val vendorAlt = codec("c2.amlogic.avc.decoder", true)
    private val software = codec("c2.android.avc.decoder", false)

    private fun selector(
        policy: ActiveDecoderPolicy,
        avoided: Set<String>,
        infos: List<MediaCodecInfo> = listOf(vendor, vendorAlt, software)
    ) = AutoModeVideoCodecSelector(
        delegate = MediaCodecSelector { _, _, _ -> infos.toMutableList() },
        policyProvider = { policy },
        avoidedDecoderProvider = { avoided }
    )

    @Test
    fun `auto keeps platform order when nothing is avoided`() {
        assertThat(selector(ActiveDecoderPolicy.AUTO, emptySet()).getDecoderInfos("video/avc", false, false))
            .containsExactly(vendor, vendorAlt, software).inOrder()
    }

    @Test
    fun `auto skips a known bad decoder and uses the next one`() {
        val result = selector(ActiveDecoderPolicy.AUTO, setOf("omx.amlogic.avc.decoder.awesome2"))
            .getDecoderInfos("video/avc", false, false)
        assertThat(result).containsExactly(vendorAlt, software).inOrder()
    }

    @Test
    fun `auto keeps the original list when every decoder is avoided`() {
        val result = selector(ActiveDecoderPolicy.AUTO, setOf(vendor.name), infos = listOf(vendor))
            .getDecoderInfos("video/avc", false, false)
        assertThat(result).containsExactly(vendor)
    }

    @Test
    fun `auto software fallback moves software decoders first`() {
        val result = selector(ActiveDecoderPolicy.SOFTWARE_PREFERRED, setOf(vendor.name))
            .getDecoderInfos("video/avc", false, false)
        assertThat(result).containsExactly(software, vendorAlt).inOrder()
    }

    @Test
    fun `failed video decoder name is read from a renderer error`() {
        val decoderError = MediaCodecDecoderException(IllegalStateException("codec"), vendor)
        val playbackError = ExoPlaybackException.createForUnexpected(RuntimeException(decoderError))
        assertThat(failedVideoDecoderName(playbackError)).isEqualTo(vendor.name)
    }

    @Test
    fun `audio decoder failures are not recorded as video decoders`() {
        val audio = codec("c2.android.aac.decoder", false, mime = "audio/mp4a-latm")
        val decoderError = MediaCodecDecoderException(IllegalStateException("codec"), audio)
        assertThat(failedVideoDecoderName(decoderError)).isNull()
        assertThat(failedVideoDecoderName(IllegalStateException("other"))).isNull()
    }
}
