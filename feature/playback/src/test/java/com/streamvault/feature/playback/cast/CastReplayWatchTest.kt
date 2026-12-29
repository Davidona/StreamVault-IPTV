package com.streamvault.feature.playback.cast

import com.google.android.gms.cast.MediaStatus
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CastReplayWatchTest {
    private val watch = CastReplayWatch().apply { onLoad(URL) }

    private fun playing(contentId: String? = URL) =
        watch.onStatus(contentId, MediaStatus.PLAYER_STATE_PLAYING, MediaStatus.IDLE_REASON_NONE)

    private fun idle(reason: Int, contentId: String? = null) =
        watch.onStatus(contentId, MediaStatus.PLAYER_STATE_IDLE, reason)

    @Test
    fun `media that played to its end is finished`() {
        playing()
        idle(MediaStatus.IDLE_REASON_FINISHED)

        assertThat(watch.finished).isTrue()
    }

    @Test
    fun `an end reported before our media played is not ours`() {
        idle(MediaStatus.IDLE_REASON_FINISHED)

        assertThat(watch.finished).isFalse()
    }

    @Test
    fun `stopped media and another sender's media are not finished`() {
        playing()
        idle(MediaStatus.IDLE_REASON_CANCELED)
        assertThat(watch.finished).isFalse()

        playing("http://other/video.mp4")
        idle(MediaStatus.IDLE_REASON_FINISHED)
        assertThat(watch.finished).isFalse()
    }

    @Test
    fun `a new load starts over`() {
        playing()
        idle(MediaStatus.IDLE_REASON_FINISHED)
        watch.onLoad(null)

        assertThat(watch.finished).isFalse()
    }

    private companion object {
        const val URL = "http://host/movie.mp4"
    }
}
