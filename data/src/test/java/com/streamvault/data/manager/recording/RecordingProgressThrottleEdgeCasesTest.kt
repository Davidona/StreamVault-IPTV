package com.streamvault.data.manager.recording

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RecordingProgressThrottleEdgeCasesTest {

    private var nowMs = 10_000L
    private val throttle = RecordingProgressThrottle(minIntervalMs = 2_000L, clock = { nowMs })

    @Test
    fun `a report exactly one interval after the last write is written`() {
        assertThat(throttle.offer(progress(1))).isTrue()

        nowMs += 1_999
        assertThat(throttle.offer(progress(2))).isFalse()
        nowMs += 1
        assertThat(throttle.offer(progress(3))).isTrue()
    }

    @Test
    fun `the interval is measured from the last write and not from the last report`() {
        throttle.offer(progress(1))

        nowMs += 1_500
        assertThat(throttle.offer(progress(2))).isFalse()
        nowMs += 600
        // 2.1 s after the write, even though only 0.6 s after the previous report.
        assertThat(throttle.offer(progress(3))).isTrue()
    }

    @Test
    fun `a due write clears the pending report`() {
        throttle.offer(progress(1))
        nowMs += 100
        throttle.offer(progress(2))
        nowMs += 2_000

        assertThat(throttle.offer(progress(3))).isTrue()
        assertThat(throttle.takePending()).isNull()
    }

    @Test
    fun `take pending without any report returns null`() {
        assertThat(throttle.takePending()).isNull()
    }

    @Test
    fun `a retry counter reset to zero is written at once`() {
        throttle.offer(progress(1, retryCount = 2))
        nowMs += 10

        assertThat(throttle.offer(progress(2, retryCount = 2))).isFalse()
        nowMs += 10
        assertThat(throttle.offer(progress(3, retryCount = 0))).isTrue()
    }

    @Test
    fun `a retry change restarts the interval`() {
        throttle.offer(progress(1))
        nowMs += 10
        assertThat(throttle.offer(progress(2, retryCount = 1))).isTrue()

        nowMs += 1_000
        assertThat(throttle.offer(progress(3, retryCount = 1))).isFalse()
        assertThat(throttle.takePending()?.bytesWritten).isEqualTo(3L)
    }

    @Test
    fun `a clock that moves backwards does not flood writes`() {
        throttle.offer(progress(1))

        nowMs -= 5_000
        assertThat(throttle.offer(progress(2))).isFalse()
        assertThat(throttle.offer(progress(3))).isFalse()
    }

    @Test
    fun `the first report is always written even with a zero byte count`() {
        assertThat(throttle.offer(progress(0))).isTrue()
    }

    private fun progress(bytes: Long, retryCount: Int = 0) = CaptureProgress(
        bytesWritten = bytes,
        averageThroughputBytesPerSecond = 0L,
        lastProgressAtMs = nowMs,
        retryCount = retryCount
    )
}
