package com.streamvault.data.manager.recording

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RecordingProgressThrottleTest {

    private var nowMs = 1_000L
    private val throttle = RecordingProgressThrottle(minIntervalMs = 2_000L, clock = { nowMs })

    @Test
    fun `writes the first report and then at most once per interval`() {
        assertThat(throttle.offer(progress(bytes = 8_192))).isTrue()

        nowMs += 10
        assertThat(throttle.offer(progress(bytes = 16_384))).isFalse()
        nowMs += 1_000
        assertThat(throttle.offer(progress(bytes = 24_576))).isFalse()
        nowMs += 1_000
        assertThat(throttle.offer(progress(bytes = 32_768))).isTrue()
        assertThat(throttle.takePending()).isNull()
    }

    @Test
    fun `keeps the latest unwritten report for the final flush`() {
        throttle.offer(progress(bytes = 8_192))
        nowMs += 10
        throttle.offer(progress(bytes = 16_384))
        nowMs += 10
        throttle.offer(progress(bytes = 24_576))

        assertThat(throttle.takePending()?.bytesWritten).isEqualTo(24_576)
        assertThat(throttle.takePending()).isNull()
    }

    @Test
    fun `writes a retry count change at once`() {
        throttle.offer(progress(bytes = 8_192))
        nowMs += 10

        assertThat(throttle.offer(progress(bytes = 16_384, retryCount = 1))).isTrue()
    }

    private fun progress(bytes: Long, retryCount: Int = 0) = CaptureProgress(
        bytesWritten = bytes,
        averageThroughputBytesPerSecond = 0L,
        lastProgressAtMs = nowMs,
        retryCount = retryCount
    )
}
