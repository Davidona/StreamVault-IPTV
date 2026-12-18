package com.streamvault.data.preferences

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.PlaybackBufferMode
import org.junit.Test

class PreferencesRepositoryPlaybackBufferModeTest {

    @Test
    fun `parsePlaybackBufferModePreference defaults to auto when missing`() {
        assertThat(parsePlaybackBufferModePreference(null)).isEqualTo(PlaybackBufferMode.AUTO)
    }

    @Test
    fun `parsePlaybackBufferModePreference defaults to auto when saved value is invalid`() {
        assertThat(parsePlaybackBufferModePreference("TINY")).isEqualTo(PlaybackBufferMode.AUTO)
    }

    @Test
    fun `parsePlaybackBufferModePreference restores saved mode`() {
        assertThat(parsePlaybackBufferModePreference("MEDIUM")).isEqualTo(PlaybackBufferMode.MEDIUM)
        assertThat(parsePlaybackBufferModePreference("LARGE")).isEqualTo(PlaybackBufferMode.LARGE)
    }

    @Test
    fun `removed small mode is read as auto`() {
        assertThat(parsePlaybackBufferModePreference("SMALL")).isEqualTo(PlaybackBufferMode.AUTO)
        assertThat(parseKnownPlaybackBufferMode("SMALL")).isEqualTo(PlaybackBufferMode.AUTO)
    }

    @Test
    fun `backup restore ignores unknown modes and keeps known ones`() {
        assertThat(parseKnownPlaybackBufferMode("TINY")).isNull()
        assertThat(parseKnownPlaybackBufferMode(null)).isNull()
        assertThat(parseKnownPlaybackBufferMode("LARGE")).isEqualTo(PlaybackBufferMode.LARGE)
    }
}
