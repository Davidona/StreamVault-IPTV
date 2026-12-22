package com.streamvault.domain.streamcheck

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import org.junit.Test

class ChannelCheckRankingTest {
    private fun working(width: Int, height: Int, fps: Int?, bitrateBps: Long?) =
        ChannelCheckState.Working(StreamQuality(width, height, bitrateBps, fps))

    /** Channels in the given order; the ids after sorting. */
    private fun rank(vararg results: Pair<Long, ChannelCheckState.Verdict?>): List<Long> {
        val channels = results.map { (id, _) -> Channel(id = id, name = "C$id", providerId = 9L) }
        val verdicts = results.mapNotNull { (id, verdict) -> verdict?.let { ChannelCheckKey(9L, id) to it } }.toMap()
        return channels.rankedByCheck(verdicts) { it }.map { it.id }
    }

    @Test
    fun `resolution decides first, then frame rate, then bitrate`() {
        val order = rank(
            1L to working(1280, 720, 60, 20_000_000L),
            2L to working(1920, 1080, 25, 12_000_000L),
            3L to working(1920, 1080, 50, 4_000_000L),
            4L to working(1920, 1080, 50, 8_000_000L),
            5L to working(3840, 2160, 25, 3_000_000L)
        )
        assertThat(order).containsExactly(5L, 4L, 3L, 2L, 1L).inOrder()
    }

    @Test
    fun `a value that could not be measured counts as the lowest`() {
        val order = rank(
            1L to working(0, 0, null, null),
            2L to working(1920, 1080, null, 9_000_000L),
            3L to working(1920, 1080, 25, null),
            4L to working(1920, 1080, 25, 1_000_000L)
        )
        assertThat(order).containsExactly(4L, 3L, 2L, 1L).inOrder()
    }

    @Test
    fun `problems go last and unknown channels stay between them and the working ones`() {
        val order = rank(
            1L to ChannelCheckState.NotWorking(StreamFailure.NOT_FOUND),
            2L to ChannelCheckState.BlackScreen(StreamQuality(3840, 2160, 9_000_000L, 50)),
            3L to null,
            4L to ChannelCheckState.Unknown(StreamFailure.REFUSED),
            5L to ChannelCheckState.AudioOnly,
            6L to working(720, 576, 25, 2_000_000L)
        )
        assertThat(order).containsExactly(6L, 5L, 3L, 4L, 2L, 1L).inOrder()
    }

    @Test
    fun `equal and unchecked channels keep their order`() {
        val same = working(1920, 1080, 50, 6_000_000L)
        assertThat(rank(3L to same, 1L to same, 2L to same)).containsExactly(3L, 1L, 2L).inOrder()
        assertThat(rank(3L to null, 1L to null, 2L to null)).containsExactly(3L, 1L, 2L).inOrder()
    }
}
