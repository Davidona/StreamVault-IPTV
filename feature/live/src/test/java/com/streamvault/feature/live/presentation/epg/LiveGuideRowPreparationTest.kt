package com.streamvault.feature.live.presentation.epg

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Program
import org.junit.Test

class LiveGuideRowPreparationTest {
    private fun p(title: String, start: Long, end: Long) =
        Program(channelId = "c", title = title, startTime = start, endTime = end)

    private val ws = 1_000L
    private val we = 2_000L

    @Test
    fun `drops programmes with stop not after start`() {
        val cells = prepareLiveGuideRowCells(listOf(p("a", 1_200, 1_200), p("b", 1_300, 1_250)), ws, we)
        assertThat(cells).isEmpty()
    }

    @Test
    fun `drops programmes outside the window including one starting at window end`() {
        val cells = prepareLiveGuideRowCells(
            listOf(p("before", 0, 1_000), p("after", 2_000, 2_500), p("in", 1_500, 1_600)), ws, we
        )
        assertThat(cells.map { it.program.title }).containsExactly("in")
    }

    @Test
    fun `dedupes by start and title`() {
        val cells = prepareLiveGuideRowCells(listOf(p("a", 1_100, 1_200), p("a", 1_100, 1_300)), ws, we)
        assertThat(cells).hasSize(1)
    }

    @Test
    fun `two programmes starting before window do not stack at zero width`() {
        val cells = prepareLiveGuideRowCells(listOf(p("one", 500, 1_400), p("two", 900, 1_800)), ws, we)
        assertThat(cells.map { it.visibleStart to it.visibleEnd })
            .containsExactly(1_000L to 1_400L, 1_400L to 1_800L).inOrder()
    }

    @Test
    fun `longer earlier programme is clipped so later programmes stay visible`() {
        val cells = prepareLiveGuideRowCells(
            listOf(p("long", 900, 2_500), p("inside", 1_200, 1_400), p("later", 1_600, 1_900)), ws, we
        )
        assertThat(cells.map { it.program.title }).containsExactly("long", "inside", "later").inOrder()
        assertThat(cells.map { it.visibleStart to it.visibleEnd })
            .containsExactly(1_000L to 1_200L, 1_200L to 1_400L, 1_600L to 1_900L).inOrder()
    }

    @Test
    fun `programmes sharing a start do not collapse to zero width`() {
        val cells = prepareLiveGuideRowCells(listOf(p("a", 1_200, 1_500), p("b", 1_200, 1_800)), ws, we)
        assertThat(cells.map { it.visibleStart to it.visibleEnd })
            .containsExactly(1_200L to 1_500L, 1_500L to 1_800L).inOrder()
    }

    @Test
    fun `programme swallowed by a longer one after clipping is dropped and edges are clamped`() {
        val cells = prepareLiveGuideRowCells(listOf(p("long", 900, 2_500)), ws, we)
        assertThat(cells.map { it.program.title }).containsExactly("long")
        assertThat(cells[0].visibleStart).isEqualTo(1_000L)
        assertThat(cells[0].visibleEnd).isEqualTo(2_000L)
    }

    @Test
    fun `gaps between programmes are preserved`() {
        val cells = prepareLiveGuideRowCells(listOf(p("a", 1_000, 1_100), p("b", 1_500, 1_600)), ws, we)
        assertThat(cells.map { it.visibleStart }).containsExactly(1_000L, 1_500L).inOrder()
    }

    @Test
    fun `tiny cells are not focusable`() {
        assertThat(liveGuideCellFocusable(1f)).isFalse()
        assertThat(liveGuideCellFocusable(LIVE_GUIDE_MIN_FOCUSABLE_CELL_DP)).isTrue()
        assertThat(liveGuideCellFocusable(liveGuideCellWidthDp(5f, 40f, 100f, 100f))).isFalse()
        assertThat(liveGuideCellFocusable(liveGuideCellWidthDp(5f, 40f, 100f, 200f))).isTrue()
    }

    @Test
    fun `ticker aligns to the next minute boundary`() {
        assertThat(millisUntilNextMinute(120_000L)).isEqualTo(60_000L)
        assertThat(millisUntilNextMinute(150_000L)).isEqualTo(30_000L)
        assertThat(millisUntilNextMinute(179_999L)).isEqualTo(1L)
    }
}
