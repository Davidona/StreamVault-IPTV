package com.streamvault.feature.live.presentation.epg

import com.google.common.truth.Truth.assertThat
import java.time.ZoneId
import org.junit.Test

class LiveGuideTimelineTest {
    @Test
    fun `timeline markers include aligned markers and window end`() {
        assertThat(liveGuideTimelineMarkers(10 * MINUTE_MS, 80 * MINUTE_MS, HALF_HOUR_MS, UTC))
            .containsExactly(0L, 30 * MINUTE_MS, 60 * MINUTE_MS, 80 * MINUTE_MS)
            .inOrder()
    }

    @Test
    fun `timeline markers do not duplicate an aligned window end`() {
        assertThat(liveGuideTimelineMarkers(0L, 60 * MINUTE_MS, HALF_HOUR_MS, UTC))
            .containsExactly(0L, 30 * MINUTE_MS, 60 * MINUTE_MS)
            .inOrder()
    }

    @Test
    fun `timeline markers align to local half hours in a quarter-hour offset zone`() {
        // Asia/Kathmandu is UTC+5:45, so local :00/:30 are UTC :15/:45.
        val kathmandu = ZoneId.of("Asia/Kathmandu")
        val base = java.time.Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        assertThat(liveGuideTimelineMarkers(base + 20 * MINUTE_MS, base + 80 * MINUTE_MS, HALF_HOUR_MS, kathmandu))
            .containsExactly(base + 15 * MINUTE_MS, base + 45 * MINUTE_MS, base + 75 * MINUTE_MS, base + 80 * MINUTE_MS)
            .inOrder()
    }

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")
        const val MINUTE_MS = 60_000L
        const val HALF_HOUR_MS = 30 * MINUTE_MS
    }
}
