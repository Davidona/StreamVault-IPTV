package com.streamvault.player.audio

import android.content.Context
import android.media.AudioManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Unmute, focus denial and volume bookkeeping edge cases of [PlayerAudioFocusController]. */
@RunWith(RobolectricTestRunner::class)
class PlayerAudioFocusUnmuteEdgeCasesTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val playWhenReadyCalls = mutableListOf<Boolean>()
    private val volumes = mutableListOf<Float>()
    private var denied = 0
    private val controller = PlayerAudioFocusController(
        context = context,
        applyVolume = { volumes += it },
        setPlayWhenReady = { playWhenReadyCalls += it },
        onAudioFocusDenied = { denied++ }
    )

    private fun denyNextFocusRequest() =
        shadowOf(audioManager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

    private fun grantNextFocusRequest() =
        shadowOf(audioManager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)

    @Test
    fun `unmuting while focus is still denied reports the denial and does not start playback`() {
        denyNextFocusRequest()
        assertThat(controller.requestAudioFocusIfNeeded()).isFalse()
        denyNextFocusRequest()

        controller.setMuted(true)
        controller.setMuted(false)

        assertThat(playWhenReadyCalls).isEmpty()
        assertThat(denied).isEqualTo(1)
    }

    @Test
    fun `a still denied unmute can be retried by the next unmute`() {
        denyNextFocusRequest()
        controller.requestAudioFocusIfNeeded()
        denyNextFocusRequest()
        controller.setMuted(true)
        controller.setMuted(false)
        grantNextFocusRequest()

        controller.setMuted(true)
        controller.setMuted(false)

        assertThat(playWhenReadyCalls).containsExactly(true)
        assertThat(denied).isEqualTo(1)
    }

    @Test
    fun `a pause after a denial cancels the pending retry`() {
        denyNextFocusRequest()
        controller.requestAudioFocusIfNeeded()
        grantNextFocusRequest()
        controller.onPauseOrStop()

        controller.setMuted(true)
        controller.setMuted(false)

        assertThat(playWhenReadyCalls).isEmpty()
        assertThat(denied).isEqualTo(0)
    }

    @Test
    fun `once focus was regained later unmutes do not touch playback`() {
        denyNextFocusRequest()
        controller.requestAudioFocusIfNeeded()
        grantNextFocusRequest()
        controller.setMuted(true)
        controller.setMuted(false)
        playWhenReadyCalls.clear()

        controller.setMuted(true)
        controller.setMuted(false)

        assertThat(playWhenReadyCalls).isEmpty()
    }

    @Test
    fun `unmuting while focus is held never changes playback`() {
        assertThat(controller.requestAudioFocusIfNeeded()).isTrue()

        controller.setMuted(true)
        controller.setMuted(false)

        assertThat(playWhenReadyCalls).isEmpty()
        assertThat(denied).isEqualTo(0)
    }

    @Test
    fun `bypassing audio focus never retries on unmute`() {
        denyNextFocusRequest()
        controller.requestAudioFocusIfNeeded()
        controller.bypassAudioFocus = true

        controller.setMuted(true)
        controller.setMuted(false)

        assertThat(playWhenReadyCalls).isEmpty()
        assertThat(denied).isEqualTo(0)
    }

    @Test
    fun `muting applies silence and unmuting restores the previous volume`() {
        controller.setVolume(0.5f)

        controller.setMuted(true)
        assertThat(volumes.last()).isEqualTo(0f)
        assertThat(controller.isMuted.value).isTrue()

        controller.setMuted(false)
        assertThat(volumes.last()).isEqualTo(0.5f)
        assertThat(controller.isMuted.value).isFalse()
    }

    @Test
    fun `unmuting a zero volume restores the volume from before it was zeroed`() {
        controller.setVolume(0.7f)
        controller.setVolume(0f)

        controller.setMuted(true)
        controller.setMuted(false)

        assertThat(volumes.last()).isEqualTo(0.7f)
    }

    @Test
    fun `raising the volume while muted unmutes`() {
        controller.setVolume(0.4f)
        controller.setMuted(true)

        controller.setVolume(0.6f)

        assertThat(controller.isMuted.value).isFalse()
        assertThat(volumes.last()).isEqualTo(0.6f)
    }

    @Test
    fun `volume is clamped to the valid range`() {
        controller.setVolume(3f)
        assertThat(volumes.last()).isEqualTo(1f)
        controller.setVolume(-1f)
        assertThat(volumes.last()).isEqualTo(0f)
    }

    @Test
    fun `repeating the same mute state only reapplies the volume`() {
        controller.setVolume(0.5f)
        controller.setMuted(true)
        val before = volumes.size

        controller.setMuted(true)

        assertThat(volumes.size).isEqualTo(before + 1)
        assertThat(volumes.last()).isEqualTo(0f)
        assertThat(playWhenReadyCalls).isEmpty()
    }

    @Test
    fun `toggle mute flips the state`() {
        controller.toggleMute()
        assertThat(controller.isMuted.value).isTrue()
        controller.toggleMute()
        assertThat(controller.isMuted.value).isFalse()
    }
}
