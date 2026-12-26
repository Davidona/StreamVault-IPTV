package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.AudioOutputPreference
import com.streamvault.domain.model.DecoderMode
import org.junit.Test

class PassthroughRendererOrderTest {

    private fun platformFirst(
        requested: DecoderMode,
        active: DecoderMode,
        preference: AudioOutputPreference = AudioOutputPreference.PREFER_PASSTHROUGH
    ) = passthroughNeedsPlatformAudioRenderer(preference, requested, active)

    @Test
    fun `after the automatic fallback to software the platform renderer is not forced first`() {
        assertThat(platformFirst(DecoderMode.AUTO, DecoderMode.SOFTWARE)).isFalse()
        assertThat(platformFirst(DecoderMode.AUTO, DecoderMode.HARDWARE)).isTrue()
    }

    @Test
    fun `a decoder the user chose does not change the preference`() {
        assertThat(platformFirst(DecoderMode.SOFTWARE, DecoderMode.SOFTWARE)).isTrue()
        assertThat(platformFirst(DecoderMode.HARDWARE, DecoderMode.HARDWARE)).isTrue()
        assertThat(platformFirst(DecoderMode.HARDWARE, DecoderMode.HARDWARE, AudioOutputPreference.AUTO)).isFalse()
    }
}
