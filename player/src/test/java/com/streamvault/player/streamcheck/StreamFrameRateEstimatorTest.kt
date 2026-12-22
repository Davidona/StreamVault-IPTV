package com.streamvault.player.streamcheck

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StreamFrameRateEstimatorTest {
    private fun rateOf(timesUs: Iterable<Long>): Int? =
        StreamFrameRateEstimator().apply { timesUs.forEach(::onFrame) }.framesPerSecond

    private fun frames(fps: Double, count: Int = 30) = (0 until count).map { (it * 1_000_000.0 / fps).toLong() }

    @Test
    fun `common broadcast rates are recognised`() {
        assertThat(listOf(23.976, 25.0, 29.97, 50.0, 59.94).map { rateOf(frames(it)) })
            .containsExactly(24, 25, 30, 50, 60).inOrder()
    }

    @Test
    fun `frame times rounded to a millisecond give the same rate`() {
        assertThat(rateOf(frames(59.94).map { it / 1_000L * 1_000L })).isEqualTo(60)
        assertThat(rateOf(frames(29.97).map { it / 1_000L * 1_000L })).isEqualTo(30)
    }

    @Test
    fun `dropped frames do not lower the rate`() {
        // Every third frame is missing: as many double gaps as single ones.
        assertThat(rateOf(frames(50.0, count = 60).filterIndexed { index, _ -> index % 3 != 2 })).isEqualTo(50)
    }

    @Test
    fun `a jump in the stream clock is left out`() {
        val before = frames(25.0, count = 10)
        assertThat(rateOf(before + before.map { it + 90_000_000L })).isEqualTo(25)
        assertThat(rateOf(before.map { it + 90_000_000L } + before)).isEqualTo(25)
    }

    @Test
    fun `too few frames give no rate`() {
        assertThat(rateOf(emptyList())).isNull()
        assertThat(rateOf(frames(25.0, count = StreamFrameRateEstimator.MIN_GAPS))).isNull()
        assertThat(rateOf(frames(25.0, count = StreamFrameRateEstimator.MIN_GAPS + 1))).isEqualTo(25)
    }
}
