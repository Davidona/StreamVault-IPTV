package com.streamvault.core.ui.components.streamcheck

import com.google.common.truth.Truth.assertThat
import com.streamvault.core.ui.components.streamcheck.StreamQualityLevel.BEST
import com.streamvault.core.ui.components.streamcheck.StreamQualityLevel.GOOD
import com.streamvault.core.ui.components.streamcheck.StreamQualityLevel.OK
import com.streamvault.core.ui.components.streamcheck.StreamQualityLevel.WEAK
import org.junit.Test

class StreamQualityLevelTest {
    @Test
    fun `4K ranks above 1080p, then 720p, then SD`() {
        assertThat(resolutionLevel(3840, 2160)).isEqualTo(BEST)
        assertThat(resolutionLevel(3840, 1600)).isEqualTo(BEST)
        assertThat(resolutionLevel(2560, 1440)).isEqualTo(GOOD)
        assertThat(resolutionLevel(1920, 1080)).isEqualTo(GOOD)
        assertThat(resolutionLevel(1440, 1080)).isEqualTo(GOOD)
        assertThat(resolutionLevel(1920, 800)).isEqualTo(GOOD)
        assertThat(resolutionLevel(1280, 720)).isEqualTo(OK)
        assertThat(resolutionLevel(720, 576)).isEqualTo(WEAK)
        assertThat(resolutionLevel(0, 1080)).isNull()
    }

    @Test
    fun `the measured size gets the usual short name`() {
        assertThat(resolutionLabel(7680, 4320)).isEqualTo("8K")
        assertThat(resolutionLabel(3840, 2160)).isEqualTo("4K")
        assertThat(resolutionLabel(3840, 1600)).isEqualTo("4K")
        assertThat(resolutionLabel(2560, 1440)).isEqualTo("2K")
        assertThat(resolutionLabel(1920, 1080)).isEqualTo("FHD")
        assertThat(resolutionLabel(1440, 1080)).isEqualTo("FHD")
        assertThat(resolutionLabel(1280, 720)).isEqualTo("HD")
        assertThat(resolutionLabel(720, 576)).isEqualTo("SD")
        assertThat(resolutionLabel(0, 0)).isNull()
    }

    @Test
    fun `50 frames is good and film rate is still OK`() {
        assertThat(listOf(60, 50, 49, 30, 25, 24, 23, 15).map(::frameRateLevel))
            .containsExactly(GOOD, GOOD, OK, OK, OK, OK, WEAK, WEAK).inOrder()
    }

    @Test
    fun `the same bitrate is good for 1080p and weak for 4K`() {
        assertThat(h264(13.0, 1920, 1080)).isEqualTo(GOOD)
        assertThat(h264(13.0, 3840, 2160)).isEqualTo(WEAK)
        assertThat(hevc(13.0, 3840, 2160)).isEqualTo(WEAK)
    }

    @Test
    fun `each size has its own bitrate limits`() {
        assertThat(listOf(24.9, 25.0, 42.0, 42.1).map { h264(it, 3840, 2160) }).containsExactly(WEAK, OK, OK, GOOD).inOrder()
        assertThat(listOf(7.9, 8.0, 14.0, 14.1).map { h264(it, 2560, 1440) }).containsExactly(WEAK, OK, OK, GOOD).inOrder()
        assertThat(listOf(3.9, 4.0, 8.0, 8.1).map { h264(it, 1920, 1080) }).containsExactly(WEAK, OK, OK, GOOD).inOrder()
        assertThat(listOf(2.4, 2.5, 5.0, 5.1).map { h264(it, 1280, 720) }).containsExactly(WEAK, OK, OK, GOOD).inOrder()
        assertThat(listOf(0.9, 1.0, 2.0, 2.1).map { h264(it, 720, 576) }).containsExactly(WEAK, OK, OK, GOOD).inOrder()
    }

    @Test
    fun `an efficient codec needs less for the same level`() {
        assertThat(listOf(14.9, 15.0, 25.0, 25.3).map { hevc(it, 3840, 2160) }).containsExactly(WEAK, OK, OK, GOOD).inOrder()
        assertThat(h264(3.0, 1920, 1080)).isEqualTo(WEAK)
        assertThat(hevc(3.0, 1920, 1080)).isEqualTo(OK)
    }

    @Test
    fun `a bitrate without a size is not rated`() {
        assertThat(h264(6.0, 0, 0)).isNull()
    }

    private fun h264(mbps: Double, width: Int, height: Int) = bitrateLevel((mbps * 1_000_000).toLong(), width, height, false)
    private fun hevc(mbps: Double, width: Int, height: Int) = bitrateLevel((mbps * 1_000_000).toLong(), width, height, true)
}
