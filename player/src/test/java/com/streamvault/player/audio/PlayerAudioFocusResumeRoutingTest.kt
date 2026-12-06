package com.streamvault.player.audio

import android.content.Context
import android.media.AudioManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PlayerAudioFocusResumeRoutingTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val directCalls = mutableListOf<Boolean>()
    private var resumeRequests = 0
    private val controller = PlayerAudioFocusController(
        context = context,
        applyVolume = {},
        setPlayWhenReady = { directCalls += it },
        onResumeRequested = { resumeRequests++ }
    )

    private fun focusListener(): AudioManager.OnAudioFocusChangeListener {
        val request = org.robolectric.Shadows.shadowOf(audioManager()).lastAudioFocusRequest
        val field = request.javaClass.fields.first { it.name == "listener" }
        return field.get(request) as AudioManager.OnAudioFocusChangeListener
    }

    private fun audioManager() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @Test
    fun `focus regain asks the engine instead of forcing playWhenReady`() {
        controller.requestAudioFocusIfNeeded()
        val change = focusListener()
        change.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        change.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertThat(directCalls).containsExactly(false)
        assertThat(resumeRequests).isEqualTo(1)
    }

    @Test
    fun `focus regain after a user pause does not request a resume`() {
        controller.requestAudioFocusIfNeeded()
        val change = focusListener()
        change.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        controller.onPauseOrStop()
        change.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertThat(resumeRequests).isEqualTo(0)
    }

    @Test
    fun `unmute after focus denial asks the engine to resume`() {
        org.robolectric.Shadows.shadowOf(audioManager())
            .setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        controller.requestAudioFocusIfNeeded()
        org.robolectric.Shadows.shadowOf(audioManager())
            .setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)

        controller.setMuted(true)
        controller.setMuted(false)

        assertThat(resumeRequests).isEqualTo(1)
        assertThat(directCalls).doesNotContain(true)
    }
}
