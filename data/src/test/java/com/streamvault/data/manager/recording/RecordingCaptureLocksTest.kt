package com.streamvault.data.manager.recording

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecordingCaptureLocksTest {

    private class FakeLock : CaptureLock {
        var held = false
        var acquisitions = 0
        var lastTimeoutMs = 0L

        override fun acquire(timeoutMs: Long) {
            held = true
            acquisitions++
            lastTimeoutMs = timeoutMs
        }

        override fun release() {
            held = false
        }
    }

    @Test
    fun `locks are held while a capture runs and released when none does`() = runTest {
        val lock = FakeLock()
        val locks = RecordingCaptureLocks(backgroundScope, listOf(lock))

        locks.update(captureActive = true)
        runCurrent()
        assertThat(lock.held).isTrue()
        assertThat(lock.lastTimeoutMs).isEqualTo(RECORDING_LOCK_TIMEOUT_MS)

        locks.update(captureActive = false)
        assertThat(lock.held).isFalse()
    }

    @Test
    fun `safety timeout is renewed before it runs out for as long as captures run`() = runTest {
        val lock = FakeLock()
        val locks = RecordingCaptureLocks(backgroundScope, listOf(lock))

        locks.update(captureActive = true)
        locks.update(captureActive = true)
        advanceTimeBy(6L * 60L * 60L * 1000L)
        runCurrent()

        assertThat(RECORDING_LOCK_RENEW_MS).isLessThan(RECORDING_LOCK_TIMEOUT_MS)
        assertThat(lock.acquisitions).isEqualTo(37)

        locks.release()
        advanceTimeBy(RECORDING_LOCK_TIMEOUT_MS)
        runCurrent()
        assertThat(lock.acquisitions).isEqualTo(37)
        assertThat(lock.held).isFalse()
    }
}
