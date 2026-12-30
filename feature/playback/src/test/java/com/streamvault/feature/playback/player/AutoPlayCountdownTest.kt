package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.player.PlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoPlayCountdownTest {

    @Test
    fun `a pause holds the countdown and playing again finishes it`() = runTest {
        var paused = false
        val ticks = mutableListOf<Int>()
        val countdown = launch { runAutoPlayCountdown(seconds = 3, isHeld = { paused }) { ticks += it } }
        advanceTimeBy(1_000L)
        runCurrent()

        paused = true
        advanceTimeBy(15_000L)
        runCurrent()
        assertThat(countdown.isCompleted).isFalse()
        assertThat(ticks.last()).isEqualTo(2)

        paused = false
        advanceTimeBy(2_000L)
        runCurrent()
        assertThat(countdown.isCompleted).isTrue()
    }

    @Test
    fun `a paused player holds the countdown, also while it buffers`() {
        assertThat(isAutoPlayCountdownHeld(PlaybackState.READY, false, false)).isTrue()
        assertThat(isAutoPlayCountdownHeld(PlaybackState.BUFFERING, false, true)).isTrue()
    }

    @Test
    fun `playing, buffering and the end of the episode do not hold it`() {
        assertThat(isAutoPlayCountdownHeld(PlaybackState.READY, true, false)).isFalse()
        assertThat(isAutoPlayCountdownHeld(PlaybackState.BUFFERING, false, false)).isFalse()
        assertThat(isAutoPlayCountdownHeld(PlaybackState.ENDED, false, true)).isFalse()
    }
}
