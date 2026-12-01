package com.streamvault.feature.live.presentation.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Program
import org.junit.Test

class LiveGuideGridRowsTest {
    @Test
    fun `current program selects the program containing now`() {
        val programs = listOf(
            Program(channelId = "news", title = "Earlier", startTime = 0L, endTime = 100L),
            Program(channelId = "news", title = "Current", startTime = 100L, endTime = 200L),
            Program(channelId = "news", title = "Later", startTime = 200L, endTime = 300L)
        )

        assertThat(programs.liveCurrentProgramAt(150L)?.title).isEqualTo("Current")
    }

    @Test
    fun `current program excludes the end boundary`() {
        val program = Program(channelId = "news", title = "Current", startTime = 100L, endTime = 200L)

        assertThat(listOf(program).liveCurrentProgramAt(200L)).isNull()
    }

    @Test
    fun `short cell is widened but clipped at the next programme start`() {
        assertThat(liveGuideCellWidthDp(10f, 48f, 100f, 130f)).isEqualTo(30f)
        assertThat(liveGuideCellWidthDp(10f, 48f, 100f, 200f)).isEqualTo(48f)
        assertThat(liveGuideCellWidthDp(10f, 48f, 100f, null)).isEqualTo(48f)
    }

    @Test
    fun `cell never collapses below one dp and long cells are clipped to overlap`() {
        assertThat(liveGuideCellWidthDp(5f, 40f, 100f, 100f)).isEqualTo(1f)
        assertThat(liveGuideCellWidthDp(300f, 40f, 100f, 250f)).isEqualTo(150f)
    }
}
