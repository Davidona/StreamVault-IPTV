package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.AudioOutputPreference
import com.streamvault.player.PlayerTrack
import com.streamvault.player.TrackType
import org.junit.Test

class VodAudioEscapeHatchTest {
    private fun audioTrack(mimeType: String?, selected: Boolean = true) = PlayerTrack(
        id = "audio-1",
        name = "Audio",
        language = "en",
        type = TrackType.AUDIO,
        isSelected = selected,
        mimeType = mimeType,
    )

    @Test
    fun `blocking eac3 marks eac3-joc track as blocked in escape hatch`() {
        val hatch = resolveAudioPassthroughEscapeHatch(
            tracks = listOf(audioTrack("audio/eac3-joc")),
            blockedPassthroughMimeTypes = setOf("audio/eac3"),
            audioOutputPreference = AudioOutputPreference.AUTO,
        )

        assertThat(hatch).isNotNull()
        assertThat(hatch?.mimeType).isEqualTo("audio/eac3-joc")
        assertThat(hatch?.codecLabel).isEqualTo("E-AC-3 JOC (Atmos)")
        assertThat(hatch?.isBlocked).isTrue()
    }

    @Test
    fun `dts express mime type is recognized as passthrough eligible and blocked by dts`() {
        assertThat(isPassthroughEligibleAudioMime("audio/vnd.dts.hd;profile=lbr")).isTrue()

        val hatch = resolveAudioPassthroughEscapeHatch(
            tracks = listOf(audioTrack("audio/vnd.dts.hd;profile=lbr")),
            blockedPassthroughMimeTypes = setOf("audio/vnd.dts"),
            audioOutputPreference = AudioOutputPreference.AUTO,
        )

        assertThat(hatch).isNotNull()
        assertThat(hatch?.codecLabel).isEqualTo("DTS Express")
        assertThat(hatch?.isBlocked).isTrue()
    }

    @Test
    fun `unblocked eac3-joc is not blocked and cast or disable passthrough hides escape hatch`() {
        val unblocked = resolveAudioPassthroughEscapeHatch(
            tracks = listOf(audioTrack("audio/eac3-joc")),
            blockedPassthroughMimeTypes = emptySet(),
            audioOutputPreference = AudioOutputPreference.AUTO,
        )
        assertThat(unblocked?.isBlocked).isFalse()

        assertThat(
            resolveAudioPassthroughEscapeHatch(
                tracks = listOf(audioTrack("audio/eac3-joc")),
                blockedPassthroughMimeTypes = emptySet(),
                audioOutputPreference = AudioOutputPreference.AUTO,
                isCastConnected = true,
            )
        ).isNull()

        assertThat(
            resolveAudioPassthroughEscapeHatch(
                tracks = listOf(audioTrack("audio/eac3-joc")),
                blockedPassthroughMimeTypes = emptySet(),
                audioOutputPreference = AudioOutputPreference.DISABLE_PASSTHROUGH,
            )
        ).isNull()
    }
}
