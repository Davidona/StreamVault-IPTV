package com.streamvault.player.playback

import com.google.common.truth.Truth.assertThat
import com.streamvault.player.playback.LiveHeavyChannelClassifier.Decision
import org.junit.Test

class LiveHeavyChannelClassifierTest {
    private fun decide(seconds: Long, height: Int, bps: Long, remembered: Boolean) =
        LiveHeavyChannelClassifier.decide(seconds, height, bps, remembered)

    @Test
    fun `marks heavy after 20 seconds for 2160 height`() {
        assertThat(decide(19, 2160, 0, false)).isEqualTo(Decision.NONE)
        assertThat(decide(20, 2160, 0, false)).isEqualTo(Decision.MARK_HEAVY)
        assertThat(decide(20, 2161, 0, false)).isEqualTo(Decision.MARK_HEAVY)
        assertThat(decide(20, 1080, 0, false)).isEqualTo(Decision.NONE)
    }

    @Test
    fun `marks heavy at 12 Mbps and not below`() {
        assertThat(decide(20, 1080, 12_000_000L, false)).isEqualTo(Decision.MARK_HEAVY)
        assertThat(decide(20, 0, 12_000_000L, false)).isEqualTo(Decision.MARK_HEAVY)
        assertThat(decide(60, 1080, 11_999_999L, false)).isEqualTo(Decision.NONE)
    }

    @Test
    fun `already remembered heavy channels are not marked again`() {
        assertThat(decide(30, 2160, 20_000_000L, true)).isEqualTo(Decision.NONE)
    }

    @Test
    fun `clears after 60 seconds only when clearly light`() {
        assertThat(decide(59, 1080, 5_000_000L, true)).isEqualTo(Decision.NONE)
        assertThat(decide(60, 1080, 5_000_000L, true)).isEqualTo(Decision.CLEAR_HEAVY)
        assertThat(decide(60, 1080, 7_999_999L, true)).isEqualTo(Decision.CLEAR_HEAVY)
    }

    @Test
    fun `hysteresis keeps the mark between 8 and 12 Mbps and at 2160`() {
        assertThat(decide(120, 1080, 8_000_000L, true)).isEqualTo(Decision.NONE)
        assertThat(decide(120, 1080, 10_000_000L, true)).isEqualTo(Decision.NONE)
        assertThat(decide(120, 2160, 1_000_000L, true)).isEqualTo(Decision.NONE)
    }

    @Test
    fun `unknown height never clears`() {
        assertThat(decide(120, 0, 1_000_000L, true)).isEqualTo(Decision.NONE)
    }

    @Test
    fun `a channel that is not remembered is never cleared`() {
        assertThat(decide(120, 720, 1_000_000L, false)).isEqualTo(Decision.NONE)
    }

    @Test
    fun `media bitrate is bytes over the main timeline and waits for ten seconds of media`() {
        val meter = MediaBitrateAccumulator()
        // Four 2 s segments of 5 Mbps video: 8 s of media is not enough yet.
        repeat(4) { i -> meter.add(1_250_000L, i * 2_000L, (i + 1) * 2_000L, countsDuration = true) }
        assertThat(meter.bitrateBps).isEqualTo(0L)
        meter.add(1_250_000L, 8_000L, 10_000L, countsDuration = true)
        assertThat(meter.bitrateBps).isEqualTo(5_000_000L)
    }

    @Test
    fun `separate audio adds bytes but not duration`() {
        val meter = MediaBitrateAccumulator()
        meter.add(15_000_000L, 0L, 10_000L, countsDuration = true) // 12 Mbps video
        meter.add(160_000L, 0L, 10_000L, countsDuration = false) // 128 kbps audio
        assertThat(meter.bitrateBps).isEqualTo(12_128_000L)
    }

    @Test
    fun `load speed does not matter and reset starts over`() {
        val meter = MediaBitrateAccumulator()
        // The same 10 s of 3 Mbps media whether it arrived in a burst or slowly.
        meter.add(3_750_000L, 0L, 10_000L, countsDuration = true)
        assertThat(meter.bitrateBps).isEqualTo(3_000_000L)
        meter.add(-1L, 10_000L, 12_000L, countsDuration = true)
        meter.add(500L, C_TIME_UNSET, C_TIME_UNSET, countsDuration = true)
        assertThat(meter.bitrateBps).isEqualTo(3_000_400L)
        meter.reset()
        assertThat(meter.bitrateBps).isEqualTo(0L)
    }

    private companion object {
        const val C_TIME_UNSET = Long.MIN_VALUE + 1
    }
}
