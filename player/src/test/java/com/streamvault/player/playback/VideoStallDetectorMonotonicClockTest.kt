package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import com.streamvault.player.PlaybackState
import java.util.concurrent.TimeUnit
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock

/**
 * The detector's default clock is the monotonic Android clock, so stall timing follows
 * `SystemClock.elapsedRealtime` and not the wall clock.
 */
@RunWith(RobolectricTestRunner::class)
class VideoStallDetectorMonotonicClockTest {

    private fun advance(ms: Long) = ShadowSystemClock.advanceBy(ms, TimeUnit.MILLISECONDS)

    private fun VideoStallDetector.check(positionMs: Long) = shouldReportStall(
        playbackState = PlaybackState.READY,
        isPlaying = true,
        playbackStarted = true,
        currentPositionMs = positionMs,
        bufferedDurationMs = 5_000L
    )

    @Test
    fun `default clock reports a stall after the monotonic clock advances past the thresholds`() {
        advance(1_000L)
        val detector = VideoStallDetector()
        detector.reset()
        advance(1_000L)
        detector.onVideoFrameRendered(currentPositionMs = 500L)

        advance(9_000L)

        assertThat(detector.check(positionMs = 3_000L)).isTrue()
    }

    @Test
    fun `default clock does not report while the monotonic clock stands still`() {
        advance(1_000L)
        val detector = VideoStallDetector()
        detector.reset()
        detector.onVideoFrameRendered(currentPositionMs = 500L)

        assertThat(detector.check(positionMs = 3_000L)).isFalse()
        assertThat(detector.check(positionMs = 6_000L)).isFalse()
    }

    @Test
    fun `last frame age follows the default clock and is zero before any frame`() {
        advance(1_000L)
        val detector = VideoStallDetector()
        detector.reset()
        assertThat(detector.lastVideoFrameAgoMs()).isEqualTo(0L)

        detector.onVideoFrameRendered()
        advance(2_500L)

        assertThat(detector.lastVideoFrameAgoMs()).isEqualTo(2_500L)
    }

    @Test
    fun `an injected clock that steps backwards never yields a negative frame age`() {
        var now = 10_000L
        val detector = VideoStallDetector(nowMs = { now })
        detector.onVideoFrameRendered()

        now = 4_000L

        assertThat(detector.lastVideoFrameAgoMs()).isEqualTo(0L)
    }

    @Test
    fun `a stall already reported is not reported again until a frame renders`() {
        var now = 1_000L
        val detector = VideoStallDetector(nowMs = { now }, initialGraceMs = 5_000L, stallThresholdMs = 4_000L, minPositionAdvanceMs = 1_000L)
        detector.reset()
        now = 2_000L
        detector.onVideoFrameRendered(currentPositionMs = 500L)
        now = 12_000L
        assertThat(detector.check(positionMs = 4_000L)).isTrue()

        now = 20_000L
        assertThat(detector.check(positionMs = 9_000L)).isFalse()

        detector.onVideoFrameRendered(currentPositionMs = 9_000L)
        now = 30_000L
        assertThat(detector.check(positionMs = 15_000L)).isTrue()
    }
}
