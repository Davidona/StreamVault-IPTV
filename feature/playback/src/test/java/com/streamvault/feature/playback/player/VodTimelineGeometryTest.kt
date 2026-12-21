package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VodTimelineGeometryTest {

    @Test
    fun `timeline fractions retain left to right order in LTR`() {
        assertThat(vodTimelinePhysicalFraction(0f, isRtl = false)).isEqualTo(0f)
        assertThat(vodTimelinePhysicalFraction(0.25f, isRtl = false)).isEqualTo(0.25f)
        assertThat(vodTimelinePhysicalFraction(1f, isRtl = false)).isEqualTo(1f)
    }

    @Test
    fun `timeline fractions mirror in RTL`() {
        assertThat(vodTimelinePhysicalFraction(0f, isRtl = true)).isEqualTo(1f)
        assertThat(vodTimelinePhysicalFraction(0.25f, isRtl = true)).isEqualTo(0.75f)
        assertThat(vodTimelinePhysicalFraction(1f, isRtl = true)).isEqualTo(0f)
    }

    @Test
    fun `played segment fills from the left in LTR`() {
        assertThat(vodTimelinePlayedBounds(0f, 1f, 0.25f, isRtl = false))
            .isEqualTo(0f to 0.25f)
    }

    @Test
    fun `played segment fills from the right in RTL`() {
        assertThat(vodTimelinePlayedBounds(0f, 1f, 0.75f, isRtl = true))
            .isEqualTo(0.75f to 1f)
    }

    @Test
    fun `chapter segment outside played range remains unplayed`() {
        assertThat(vodTimelinePlayedBounds(0f, 0.5f, 0.75f, isRtl = true)).isNull()
        assertThat(vodTimelinePlayedBounds(0.5f, 1f, 0.25f, isRtl = false)).isNull()
    }

    @Test
    fun `chapter cuts closer than the minimum width merge into the previous chapter`() {
        val spans = chapterSegmentSpans(cutXs = listOf(0f, 500f, 510f, 1000f), width = 1000f, halfGap = 3f, minWidth = 16f)

        // The cut at 0 has no room, the one at 510 leaves a 10px chapter, and the one at 1000 is the end of the track.
        assertThat(spans.map { it.start to it.end }).containsExactly(0f to 500f, 500f to 1000f).inOrder()
    }

    @Test
    fun `a chapter wider than the minimum keeps its own segment with a gap at each inner cut`() {
        val spans = chapterSegmentSpans(cutXs = listOf(0f, 500f, 525f), width = 1000f, halfGap = 3f, minWidth = 16f)

        assertThat(spans.map { it.start to it.end }).containsExactly(0f to 500f, 500f to 525f, 525f to 1000f).inOrder()
        assertThat(spans[1].left).isEqualTo(503f)
        assertThat(spans[1].right).isEqualTo(522f)
        assertThat(spans.first().left).isEqualTo(0f)
        assertThat(spans.last().right).isEqualTo(1000f)
    }

    @Test
    fun `a title with no usable chapter cuts draws one full segment`() {
        val spans = chapterSegmentSpans(cutXs = emptyList(), width = 1000f, halfGap = 3f, minWidth = 16f)

        assertThat(spans).containsExactly(ChapterSegmentSpan(0f, 1000f, 0f, 1000f))
    }
}
