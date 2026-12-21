package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlaybackWatchTimeTrackerTest {
    private var now = 0L
    private val tracker = PlaybackWatchTimeTracker { now }

    @Test
    fun `seeking to the end without playing does not count as watched`() {
        assertThat(hasWatchedEnoughForAutoPlay(tracker.watchedMs())).isFalse()
    }

    @Test
    fun `item that ends within seconds is not watched enough`() {
        tracker.onPlayingChanged(true)
        now += 1_500L
        tracker.onPlayingChanged(false)
        assertThat(hasWatchedEnoughForAutoPlay(tracker.watchedMs())).isFalse()
    }

    @Test
    fun `accumulates playing time across pauses and counts the open interval`() {
        tracker.onPlayingChanged(true)
        now += 3_000L
        tracker.onPlayingChanged(false)
        now += 60_000L // paused time does not count
        assertThat(tracker.watchedMs()).isEqualTo(3_000L)
        tracker.onPlayingChanged(true)
        now += 2_000L
        assertThat(tracker.watchedMs()).isEqualTo(5_000L)
        assertThat(hasWatchedEnoughForAutoPlay(tracker.watchedMs())).isTrue()
    }

    @Test
    fun `reset clears accumulated time`() {
        tracker.onPlayingChanged(true)
        now += 10_000L
        tracker.reset()
        assertThat(tracker.watchedMs()).isEqualTo(0L)
    }

    @Test
    fun `low bandwidth is sustained by elapsed time not emission count`() {
        assertThat(isLowBandwidthSustained(sinceMs = 0L, nowMs = 29_999L)).isFalse()
        assertThat(isLowBandwidthSustained(sinceMs = 0L, nowMs = 30_000L)).isTrue()
    }
}
