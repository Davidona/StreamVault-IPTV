package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.AppTimeFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone
import org.junit.Test

class LiveClockFormattingTest {

    private val timestamp = Instant.parse("2026-01-02T17:05:00Z").toEpochMilli()
    private val utc = TimeZone.getTimeZone(ZoneId.of("UTC"))

    @Test
    fun `twelve hour format includes meridiem`() {
        assertThat(formatLiveClock(timestamp, AppTimeFormat.TWELVE_HOUR, Locale.US, utc))
            .isEqualTo("5:05 PM")
    }

    @Test
    fun `twenty four hour format uses leading hour`() {
        assertThat(formatLiveClock(timestamp, AppTimeFormat.TWENTY_FOUR_HOUR, Locale.US, utc))
            .isEqualTo("17:05")
    }

    private fun show(
        contentType: String,
        live: Boolean = false,
        movie: Boolean = false,
        series: Boolean = false,
        catchUp: Boolean = false,
        pip: Boolean = false
    ) = shouldShowPlayerClock(
        contentType = contentType,
        isCatchUpPlayback = catchUp,
        isInPictureInPictureMode = pip,
        liveEnabled = live,
        movieEnabled = movie,
        seriesEnabled = series
    )

    @Test
    fun `live clock shows only for enabled non catch up live playback`() {
        assertThat(show("LIVE", live = true)).isTrue()
        assertThat(show("LIVE", live = true, catchUp = true)).isFalse()
        assertThat(show("LIVE", live = true, pip = true)).isFalse()
        assertThat(show("LIVE", movie = true, series = true)).isFalse()
    }

    @Test
    fun `movie clock follows the movie switch only`() {
        assertThat(show("MOVIE", movie = true)).isTrue()
        assertThat(show("VOD", movie = true)).isTrue()
        assertThat(show("MOVIE", live = true, series = true)).isFalse()
        assertThat(show("MOVIE", movie = true, pip = true)).isFalse()
    }

    @Test
    fun `series clock follows the series switch only`() {
        assertThat(show("SERIES_EPISODE", series = true)).isTrue()
        assertThat(show("SERIES_EPISODE", live = true, movie = true)).isFalse()
        assertThat(show("SERIES_EPISODE", series = true, pip = true)).isFalse()
    }

    @Test
    fun `unknown content types never show the clock`() {
        assertThat(show("RECORDING", live = true, movie = true, series = true)).isFalse()
    }
}
