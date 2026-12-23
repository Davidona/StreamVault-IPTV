package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.feature.playback.cast.CastRemoteProgressTracker
import com.streamvault.feature.playback.cast.castSkipTargetMs
import org.junit.Test

class PlayerCastControlTest {

    @Test
    fun `a skip on the receiver stays inside the timeline`() {
        assertThat(castSkipTargetMs(60_000L, 10_000L, 90_000L)).isEqualTo(70_000L)
        assertThat(castSkipTargetMs(5_000L, -10_000L, 90_000L)).isEqualTo(0L)
        assertThat(castSkipTargetMs(85_000L, 10_000L, 90_000L)).isEqualTo(90_000L)
        // Live has no duration.
        assertThat(castSkipTargetMs(85_000L, 10_000L, 0L)).isEqualTo(95_000L)
    }

    @Test
    fun `an item chosen while casting resumes where the prompt would have offered`() {
        assertThat(castSwitchStartPositionMs(PlaybackResumeAction.Prompt(30_000L))).isEqualTo(30_000L)
        assertThat(castSwitchStartPositionMs(PlaybackResumeAction.Seek(40_000L))).isEqualTo(40_000L)
        assertThat(castSwitchStartPositionMs(PlaybackResumeAction.None)).isEqualTo(0L)
    }

    @Test
    fun `the phone starts no stream of its own while a cast runs or is on its way`() {
        val connected = CastConnectionState.CONNECTED
        val disconnected = CastConnectionState.DISCONNECTED

        assertThat(receiverOwnsPlayback(false, castLoadPending = true, connectionState = connected)).isTrue()
        assertThat(receiverOwnsPlayback(true, castLoadPending = false, connectionState = connected)).isTrue()
        // A suspended session is still the same cast.
        assertThat(receiverOwnsPlayback(true, false, CastConnectionState.CONNECTING)).isTrue()
        // Still choosing a receiver, or nothing asked for: the phone plays.
        assertThat(receiverOwnsPlayback(false, castLoadPending = true, connectionState = disconnected)).isFalse()
        assertThat(receiverOwnsPlayback(false, castLoadPending = false, connectionState = connected)).isFalse()
    }

    @Test
    fun `an archive programme chosen on a live channel is not cast as live`() {
        assertThat(isCastSwitchLive(ContentType.LIVE, PlaybackContentKind.CATCH_UP)).isFalse()
        assertThat(isCastSwitchLive(ContentType.LIVE, PlaybackContentKind.LIVE)).isTrue()
        assertThat(isCastSwitchLive(ContentType.MOVIE, PlaybackContentKind.ON_DEMAND)).isFalse()
    }

    @Test
    fun `reading the receiver position before a switch keeps it for the end of the session`() {
        val tracker = CastRemoteProgressTracker()
        tracker.onMediaLoaded(isLive = false)
        tracker.onProgress(42_000L)

        assertThat(tracker.peek()?.positionMs).isEqualTo(42_000L)
        assertThat(tracker.consume()?.positionMs).isEqualTo(42_000L)
    }

    @Test
    fun `the phone takes over when an item chosen while casting does not reach the TV`() {
        // The TV still has the previous item.
        assertThat(shouldResumeAfterFailedCast(true, castingFromThisPlayer = true, switchPending = true)).isTrue()
        // The first cast failed.
        assertThat(shouldResumeAfterFailedCast(true, castingFromThisPlayer = false, switchPending = false)).isTrue()
        assertThat(shouldResumeAfterFailedCast(true, castingFromThisPlayer = false, switchPending = true)).isTrue()
        // The TV confirmed the item, so a later failed request leaves it there.
        assertThat(shouldResumeAfterFailedCast(true, castingFromThisPlayer = true, switchPending = false)).isFalse()
        // The phone never stopped.
        assertThat(shouldResumeAfterFailedCast(false, castingFromThisPlayer = false, switchPending = false)).isFalse()
    }
}
