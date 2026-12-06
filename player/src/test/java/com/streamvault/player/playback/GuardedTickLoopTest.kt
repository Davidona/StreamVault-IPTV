package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GuardedTickLoopTest {

    @Test
    fun `a failing tick is reported and later ticks still run`() = runTest {
        var ticks = 0
        val errors = mutableListOf<Throwable>()
        val job = launch {
            runGuardedTickLoop(intervalMs = 1_000L, onError = { errors += it }) {
                ticks++
                if (ticks == 2) throw IllegalStateException("player released")
            }
        }
        advanceTimeBy(5_500L)
        assertThat(ticks).isEqualTo(5)
        assertThat(errors).hasSize(1)
        assertThat(errors.single()).isInstanceOf(IllegalStateException::class.java)
        job.cancel()
    }

    @Test
    fun `a throwing error handler does not end the loop`() = runTest {
        var ticks = 0
        val job = launch {
            runGuardedTickLoop(intervalMs = 1_000L, onError = { throw RuntimeException("log failed") }) {
                ticks++
                error("always")
            }
        }
        advanceTimeBy(3_500L)
        assertThat(ticks).isEqualTo(3)
        job.cancel()
    }

    @Test
    fun `cancellation from a tick propagates and stops the loop`() = runTest {
        var ticks = 0
        val errors = mutableListOf<Throwable>()
        val job = launch {
            runGuardedTickLoop(intervalMs = 1_000L, onError = { errors += it }) {
                ticks++
                throw CancellationException("cancelled")
            }
        }
        advanceTimeBy(3_500L)
        assertThat(ticks).isEqualTo(1)
        assertThat(errors).isEmpty()
        assertThat(job.isCancelled).isTrue()
    }
}
