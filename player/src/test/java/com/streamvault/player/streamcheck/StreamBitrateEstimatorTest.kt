package com.streamvault.player.streamcheck

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StreamBitrateEstimatorTest {
    private val estimator = StreamBitrateEstimator()

    /** 5 Mbps is 625 bytes per media millisecond. */
    private fun bytesFor(mediaMs: Long) = mediaMs * 625L

    @Test
    fun `a burst at the start does not inflate the bitrate of a continuous stream`() {
        // 8 s of media before the first reading, then real time.
        estimator.onBuffered(bytesFor(8_000L), 8_000L)
        estimator.onBuffered(bytesFor(8_250L), 8_250L)

        assertThat(estimator.bitrateBps).isEqualTo(5_000_000L)
        assertThat(estimator.measuredMs).isEqualTo(8_250L)
    }

    @Test
    fun `bytes that arrive without progress count towards the next step`() {
        estimator.onBuffered(bytesFor(1_000L), 1_000L)
        estimator.onBuffered(bytesFor(2_500L), 1_000L)
        estimator.onBuffered(bytesFor(4_000L), 4_000L)

        assertThat(estimator.bitrateBps).isEqualTo(5_000_000L)
    }

    @Test
    fun `a jump in the stream clock is left out`() {
        estimator.onBuffered(bytesFor(3_000L), 3_000L)
        estimator.onBuffered(bytesFor(3_250L), 95_000_000L)
        estimator.onBuffered(bytesFor(6_250L), 95_003_000L)
        estimator.onBuffered(bytesFor(6_500L), 2_000L)

        assertThat(estimator.bitrateBps).isEqualTo(5_000_000L)
        assertThat(estimator.measuredMs).isEqualTo(6_000L)
    }

    @Test
    fun `segments give the exact bitrate and win over the buffered position`() {
        estimator.onBuffered(0L, 1_000L)
        estimator.onBuffered(99_000_000L, 9_000L)
        estimator.onSegment(bytesFor(6_000L), 6_000L)
        estimator.onSegment(bytesFor(4_000L), 4_000L)

        assertThat(estimator.bitrateBps).isEqualTo(5_000_000L)
        assertThat(estimator.measuredMs).isEqualTo(10_000L)
    }

    @Test
    fun `too little media or an impossible value gives no bitrate`() {
        estimator.onSegment(bytesFor(1_000L), 1_000L)
        assertThat(estimator.bitrateBps).isNull()

        val broken = StreamBitrateEstimator()
        broken.onSegment(900_000_000L, 3_000L)
        assertThat(broken.bitrateBps).isNull()
    }
}
