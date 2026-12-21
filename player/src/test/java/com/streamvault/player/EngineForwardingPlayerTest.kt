package com.streamvault.player

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class EngineForwardingPlayerTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val raw = ExoPlayer.Builder(context).build().also {
        it.setMediaItems(listOf(MediaItem.fromUri("https://x.test/a.mp4"), MediaItem.fromUri("https://x.test/b.mp4")))
    }
    private val calls = mutableListOf<String>()
    private val forwarding = EngineForwardingPlayer(raw, object : EngineTransportControls {
        override fun play() { calls += "play" }
        override fun pause() { calls += "pause" }
        override fun stop() { calls += "stop" }
        override fun prepare() { calls += "prepare" }
        override fun seekToDefaultPosition() { calls += "seekDefault" }
        override fun seekTo(positionMs: Long) { calls += "seek:$positionMs" }
        override fun seekForward() { calls += "fwd" }
        override fun seekBack() { calls += "back" }
    })

    @After
    fun tearDown() = raw.release()

    @Test
    fun `transport commands go to the engine and not to the raw player`() {
        forwarding.play()
        forwarding.pause()
        forwarding.playWhenReady = true
        forwarding.playWhenReady = false
        forwarding.stop()
        forwarding.seekTo(500L)
        forwarding.seekTo(forwarding.currentMediaItemIndex, 700L)
        forwarding.seekForward()
        forwarding.seekBack()

        assertThat(calls).containsExactly(
            "play", "pause", "play", "pause", "stop", "seek:500", "seek:700", "fwd", "back"
        ).inOrder()
        assertThat(raw.playWhenReady).isFalse()
        assertThat(raw.currentPosition).isEqualTo(0L)
    }

    @Test
    fun `prepare and seek to default position go to the engine`() {
        forwarding.prepare()
        forwarding.seekToDefaultPosition()
        forwarding.seekToDefaultPosition(forwarding.currentMediaItemIndex)

        assertThat(calls).containsExactly("prepare", "seekDefault", "seekDefault").inOrder()
        assertThat(raw.playbackState).isEqualTo(androidx.media3.common.Player.STATE_IDLE)
    }

    @Test
    fun `non transport state and other item seeks are forwarded`() {
        forwarding.seekTo(1, 0L)

        assertThat(calls).isEmpty()
        assertThat(raw.currentMediaItemIndex).isEqualTo(1)
        assertThat(forwarding.mediaItemCount).isEqualTo(2)
    }
}
