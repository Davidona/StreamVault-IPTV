package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import org.junit.Test

private const val TIME_UNSET = Long.MIN_VALUE + 1 // androidx.media3.common.C.TIME_UNSET

class PlayerPlaybackHistorySupportTest {

    @Test
    fun `completion uses the known duration when available`() {
        assertThat(resolveCompletionDurationMs(durationMs = 90_000L, positionMs = 89_000L)).isEqualTo(90_000L)
    }

    @Test
    fun `completion falls back to position when duration is unknown`() {
        assertThat(resolveCompletionDurationMs(durationMs = TIME_UNSET, positionMs = 120_000L)).isEqualTo(120_000L)
        assertThat(resolveCompletionDurationMs(durationMs = 0L, positionMs = 5_000L)).isEqualTo(5_000L)
    }

    @Test
    fun `completion is skipped when neither duration nor position is usable`() {
        assertThat(resolveCompletionDurationMs(durationMs = TIME_UNSET, positionMs = 0L)).isNull()
    }

    @Test
    fun `mid playback snapshot still requires a known duration`() {
        val snapshot = buildPlaybackHistorySnapshot(
            positionMs = 30_000L,
            durationMs = TIME_UNSET,
            currentContentId = 1L,
            currentProviderId = 1L,
            currentContentType = ContentType.MOVIE,
            currentTitle = "t",
            currentArtworkUrl = null,
            currentStreamUrl = "http://x",
            currentSeriesId = null,
            currentEpisode = null,
            currentSeasonNumber = null,
            currentEpisodeNumber = null
        )

        assertThat(snapshot).isNull()
    }

    @Test
    fun `completion snapshot with position as duration is built`() {
        val duration = resolveCompletionDurationMs(TIME_UNSET, 60_000L)!!
        val snapshot = buildPlaybackHistorySnapshot(
            positionMs = duration,
            durationMs = duration,
            currentContentId = 1L,
            currentProviderId = 1L,
            currentContentType = ContentType.MOVIE,
            currentTitle = "t",
            currentArtworkUrl = null,
            currentStreamUrl = "http://x",
            currentSeriesId = null,
            currentEpisode = null,
            currentSeasonNumber = null,
            currentEpisodeNumber = null
        )

        assertThat(snapshot).isNotNull()
        assertThat(snapshot!!.totalDurationMs).isEqualTo(60_000L)
    }
}
