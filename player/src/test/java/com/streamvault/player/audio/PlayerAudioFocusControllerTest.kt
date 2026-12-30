package com.streamvault.player.audio

import android.content.Context
import android.media.AudioManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class PlayerAudioFocusControllerTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val playWhenReadyCalls = mutableListOf<Boolean>()
    private val controller = PlayerAudioFocusController(
        context = context,
        applyVolume = {},
        setPlayWhenReady = { playWhenReadyCalls += it }
    )

    @Test
    fun `a transient focus loss reports a pending resume until a pause or regain`() {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        assertThat(controller.requestAudioFocusIfNeeded()).isTrue()
        val request = shadowOf(audioManager).lastAudioFocusRequest
        val listener = request.javaClass.fields.first { it.name == "listener" }
            .get(request) as AudioManager.OnAudioFocusChangeListener
        fun change(focus: Int) = listener.onAudioFocusChange(focus)

        change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertThat(controller.resumePendingOnGain.value).isTrue()
        change(AudioManager.AUDIOFOCUS_GAIN)
        assertThat(controller.resumePendingOnGain.value).isFalse()

        change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        controller.onPauseOrStop()
        assertThat(controller.resumePendingOnGain.value).isFalse()

        change(AudioManager.AUDIOFOCUS_LOSS)
        assertThat(controller.resumePendingOnGain.value).isFalse()
    }

    @Test
    fun `unmuting a paused player does not resume playback`() {
        assertThat(controller.requestAudioFocusIfNeeded()).isTrue()
        controller.onPauseOrStop()

        controller.setMuted(true)
        controller.setMuted(false)

        assertThat(playWhenReadyCalls).doesNotContain(true)
    }

    @Test
    fun `unmuting after a focus denial retries playback`() {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        shadowOf(audioManager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        assertThat(controller.requestAudioFocusIfNeeded()).isFalse()
        shadowOf(audioManager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)

        controller.setMuted(true)
        controller.setMuted(false)

        assertThat(playWhenReadyCalls).containsExactly(true)
    }
}
