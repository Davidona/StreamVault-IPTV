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
}
