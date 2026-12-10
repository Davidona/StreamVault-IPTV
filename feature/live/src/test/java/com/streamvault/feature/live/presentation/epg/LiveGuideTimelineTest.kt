package com.streamvault.feature.live.presentation.epg

import com.google.common.truth.Truth.assertThat
import java.time.ZoneId
import org.junit.Test

class LiveGuideTimelineTest {
    @Test
    fun `timeline markers start at the first boundary after an unaligned window start`() {
        assertThat(liveGuideTimelineMarkers(20 * MINUTE_MS, 100 * MINUTE_MS, HALF_HOUR_MS, UTC))
            .containsExactly(30 * MINUTE_MS, 60 * MINUTE_MS, 90 * MINUTE_MS)
            .inOrder()
    }

    @Test
    fun `timeline markers keep an aligned window start and end`() {
        assertThat(liveGuideTimelineMarkers(0L, 60 * MINUTE_MS, HALF_HOUR_MS, UTC))
            .containsExactly(0L, 30 * MINUTE_MS, 60 * MINUTE_MS)
            .inOrder()
    }

    @Test
    fun `timeline markers drop a window end just past a boundary`() {
        assertThat(liveGuideTimelineMarkers(0L, 65 * MINUTE_MS, HALF_HOUR_MS, UTC))
            .containsExactly(0L, 30 * MINUTE_MS, 60 * MINUTE_MS)
            .inOrder()
    }

    @Test
    fun `timeline markers are empty when no boundary falls inside the window`() {
        assertThat(liveGuideTimelineMarkers(5 * MINUTE_MS, 25 * MINUTE_MS, HALF_HOUR_MS, UTC)).isEmpty()
    }

    @Test
    fun `timeline markers align to local half hours in a quarter-hour offset zone`() {
        // Asia/Kathmandu is UTC+5:45, so local :00/:30 are UTC :15/:45; the first one inside the window is UTC :45.
        val kathmandu = ZoneId.of("Asia/Kathmandu")
        val base = java.time.Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        assertThat(liveGuideTimelineMarkers(base + 20 * MINUTE_MS, base + 80 * MINUTE_MS, HALF_HOUR_MS, kathmandu))
            .containsExactly(base + 45 * MINUTE_MS, base + 75 * MINUTE_MS)
            .inOrder()
    }

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")
        const val MINUTE_MS = 60_000L
        const val HALF_HOUR_MS = 30 * MINUTE_MS
    }
}
