package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ExternalPlaybackMode
import org.junit.Test

class PlayerExternalPlayerSupportTest {

    @Test
    fun `http and https urls are launchable`() {
        assertThat(isExternalPlayerLaunchableUrl("http://example.com/live.ts")).isTrue()
        assertThat(isExternalPlayerLaunchableUrl("  HTTPS://example.com/a.m3u8 ")).isTrue()
    }

    @Test
    fun `blank null and logical urls are not launchable`() {
        assertThat(isExternalPlayerLaunchableUrl(null)).isFalse()
        assertThat(isExternalPlayerLaunchableUrl("  ")).isFalse()
        assertThat(isExternalPlayerLaunchableUrl("xtream://provider/live/1")).isFalse()
        assertThat(isExternalPlayerLaunchableUrl("file:///sdcard/a.mp4")).isFalse()
    }

    @Test
    fun `only internal mode keeps playback in the app`() {
        assertThat(ExternalPlaybackMode.INTERNAL_PLAYER.defersPlaybackToExternalPlayer()).isFalse()
        assertThat(ExternalPlaybackMode.EXTERNAL_PLAYER.defersPlaybackToExternalPlayer()).isTrue()
        assertThat(ExternalPlaybackMode.ASK_EVERY_TIME.defersPlaybackToExternalPlayer()).isTrue()
    }

    @Test
    fun `chooser is shown only for ask every time`() {
        assertThat(ExternalPlaybackMode.ASK_EVERY_TIME.showsExternalPlayerChooser()).isTrue()
        assertThat(ExternalPlaybackMode.EXTERNAL_PLAYER.showsExternalPlayerChooser()).isFalse()
        assertThat(ExternalPlaybackMode.INTERNAL_PLAYER.showsExternalPlayerChooser()).isFalse()
    }
}
