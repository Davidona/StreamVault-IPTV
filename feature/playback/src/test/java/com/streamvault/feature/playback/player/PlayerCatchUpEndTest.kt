package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Program
import org.junit.Test

class PlayerCatchUpEndTest {
    private val minute = 60_000L
    private val base = 1_000_000_000L

    private fun program(fromMinute: Int, toMinute: Int) = Program(
        channelId = "news",
        title = "$fromMinute",
        startTime = base + fromMinute * minute,
        endTime = base + toMinute * minute
    )

    private val watched = program(0, 60)
    private val next = program(60, 90)
    private val timeline = listOf(program(-30, 0), watched, next)

    private fun step(
        positionMinutes: Int,
        preparedAtMinute: Int = 500,
        durationMs: Long = 0L,
        timeline: List<Program> = this.timeline,
        canReplay: Boolean = true
    ) = resolveCatchUpEndStep(
        positionMs = positionMinutes * minute,
        durationMs = durationMs,
        program = watched,
        preparedAtMs = base + preparedAtMinute * minute,
        timeline = timeline,
        canReplay = { canReplay }
    )

    @Test
    fun `a finished replay goes on to the next programme`() {
        assertThat(step(60)).isEqualTo(CatchUpEndStep.Replay(next))
    }

    @Test
    fun `it goes live when the next programme cannot be replayed or is not in the guide`() {
        assertThat(step(60, canReplay = false)).isEqualTo(CatchUpEndStep.GoLive)
        assertThat(step(60, timeline = listOf(watched))).isEqualTo(CatchUpEndStep.GoLive)
        assertThat(step(60, timeline = listOf(watched, program(600, 660)))).isEqualTo(CatchUpEndStep.GoLive)
    }

    @Test
    fun `a programme still on air goes live at the live point`() {
        assertThat(step(20, preparedAtMinute = 20)).isEqualTo(CatchUpEndStep.GoLive)
        // The archive trails the broadcast a little.
        assertThat(step(8, preparedAtMinute = 10)).isEqualTo(CatchUpEndStep.GoLive)
    }

    @Test
    fun `a stream cut off early is not finished`() {
        assertThat(step(20)).isEqualTo(CatchUpEndStep.CutOff)
        assertThat(step(5, preparedAtMinute = 40)).isEqualTo(CatchUpEndStep.CutOff)
        assertThat(step(60, durationMs = 120 * minute)).isEqualTo(CatchUpEndStep.CutOff)
    }
}
