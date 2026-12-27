package com.streamvault.feature.playback.cast

import com.google.android.gms.cast.MediaStatus
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CastBridgeReceiverWatchTest {

    private val watch = CastBridgeReceiverWatch(NEW)

    private fun playing(contentId: String?) =
        watch.hasMovedOn(contentId, MediaStatus.PLAYER_STATE_PLAYING, MediaStatus.IDLE_REASON_NONE)

    private fun idle(contentId: String?, reason: Int) =
        watch.hasMovedOn(contentId, MediaStatus.PLAYER_STATE_IDLE, reason)

    @Test
    fun `loading over other media on the TV keeps the conversion`() {
        assertThat(playing(OLD)).isFalse()
        assertThat(idle(OLD, MediaStatus.IDLE_REASON_INTERRUPTED)).isFalse()
        assertThat(idle(OLD, MediaStatus.IDLE_REASON_CANCELED)).isFalse()
        assertThat(idle(null, MediaStatus.IDLE_REASON_NONE)).isFalse()
        assertThat(playing(NEW)).isFalse()
        // A late update about the replaced item.
        assertThat(idle(OLD, MediaStatus.IDLE_REASON_INTERRUPTED)).isFalse()
    }

    @Test
    fun `the end or a stop from the TV stops the conversion`() {
        assertThat(playing(NEW)).isFalse()

        assertThat(idle(NEW, MediaStatus.IDLE_REASON_FINISHED)).isTrue()
        assertThat(idle(null, MediaStatus.IDLE_REASON_CANCELED)).isTrue()
        assertThat(idle(NEW, MediaStatus.IDLE_REASON_ERROR)).isTrue()
    }

    @Test
    fun `other media after ours stops the conversion`() {
        assertThat(playing(NEW)).isFalse()
        assertThat(idle(NEW, MediaStatus.IDLE_REASON_INTERRUPTED)).isFalse()

        assertThat(playing(OLD)).isTrue()
    }

    @Test
    fun `a successful load is enough to judge later updates`() {
        watch.onLoadSucceeded()

        assertThat(idle(null, MediaStatus.IDLE_REASON_CANCELED)).isTrue()
    }

    @Test
    fun `an error on the converted stream is a failure, a normal end is not`() {
        fun failed(contentId: String?, reason: Int) =
            watch.failedToPlay(contentId, MediaStatus.PLAYER_STATE_IDLE, reason)

        // Before the receiver took the stream, an error is about what it played before.
        assertThat(failed(null, MediaStatus.IDLE_REASON_ERROR)).isFalse()

        watch.onLoadSucceeded()

        assertThat(failed(NEW, MediaStatus.IDLE_REASON_ERROR)).isTrue()
        assertThat(failed(null, MediaStatus.IDLE_REASON_ERROR)).isTrue()
        assertThat(failed(OLD, MediaStatus.IDLE_REASON_ERROR)).isFalse()
        assertThat(failed(NEW, MediaStatus.IDLE_REASON_FINISHED)).isFalse()
    }

    private companion object {
        const val OLD = "http://phone/old/index.m3u8"
        const val NEW = "http://phone/new/index.m3u8"
    }
}
