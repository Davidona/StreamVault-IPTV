package com.streamvault.feature.catalog.presentation.series

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.model.Season
import com.streamvault.domain.model.Series
import org.junit.Test

class SeriesResumeEpisodeTest {

    private fun episode(number: Int, progress: Long = 0L, watchedAt: Long = 0L, durationSeconds: Int = 0) =
        Episode(
            id = number.toLong(),
            title = "E$number",
            episodeNumber = number,
            seasonNumber = 1,
            durationSeconds = durationSeconds,
            watchProgress = progress,
            lastWatchedAt = watchedAt
        )

    private fun series(vararg episodes: Episode) = Series(
        id = 1L,
        name = "S",
        seasons = listOf(Season(seasonNumber = 1, name = "S1", episodes = episodes.toList()))
    )

    private fun history(
        ep: Episode,
        resume: Long,
        total: Long,
        status: PlaybackWatchedStatus = PlaybackWatchedStatus.IN_PROGRESS
    ) = PlaybackHistory(
        contentId = ep.id,
        contentType = ContentType.SERIES_EPISODE,
        providerId = 1L,
        title = ep.title,
        streamUrl = "",
        resumePositionMs = resume,
        totalDurationMs = total,
        lastWatchedAt = 10L,
        watchedStatus = status
    )

    @Test
    fun finishedEpisodeWithoutProviderDuration_movesToNextEpisode() {
        val e1 = episode(1, progress = 2_850_000L, watchedAt = 10L)
        val e2 = episode(2)
        val result = findResumeEpisode(series(e1, e2), mapOf(e1.id to history(e1, 2_850_000L, 3_000_000L)))
        assertThat(result?.id).isEqualTo(e2.id)
    }

    @Test
    fun watchedStatusCompleted_isNotInProgress() {
        val e1 = episode(1, progress = 600_000L, watchedAt = 10L)
        val e2 = episode(2)
        val h = history(e1, 600_000L, 0L, PlaybackWatchedStatus.COMPLETED_MANUAL)
        assertThat(findResumeEpisode(series(e1, e2), mapOf(e1.id to h))?.id).isEqualTo(e2.id)
    }

    @Test
    fun historyDurationWinsOverProviderDuration() {
        // Provider claims 2h, history says 50min and the episode is finished.
        val e1 = episode(1, progress = 2_900_000L, watchedAt = 10L, durationSeconds = 7200)
        val e2 = episode(2)
        val h = history(e1, 2_900_000L, 3_000_000L)
        assertThat(findResumeEpisode(series(e1, e2), mapOf(e1.id to h))?.id).isEqualTo(e2.id)
    }

    @Test
    fun partiallyWatched_staysInProgress() {
        val e1 = episode(1, progress = 600_000L, watchedAt = 10L)
        val e2 = episode(2)
        val h = history(e1, 600_000L, 3_000_000L)
        assertThat(findResumeEpisode(series(e1, e2), mapOf(e1.id to h))?.id).isEqualTo(e1.id)
    }

    @Test
    fun noHistory_fallsBackToProviderMetadata() {
        val e1 = episode(1, progress = 2_900_000L, watchedAt = 10L, durationSeconds = 3000)
        val e2 = episode(2)
        assertThat(findResumeEpisode(series(e1, e2))?.id).isEqualTo(e2.id)
    }

    @Test
    fun laterFinishedEpisode_winsOverAnOlderHalfWatchedOne() {
        val e1 = episode(1, progress = 600_000L, watchedAt = 10L, durationSeconds = 3000)
        val e2 = episode(2, progress = 2_900_000L, watchedAt = 20L, durationSeconds = 3000)
        val e3 = episode(3)
        assertThat(findResumeEpisode(series(e1, e2, e3))?.id).isEqualTo(e3.id)
    }

    @Test
    fun halfWatchedEpisodeWatchedLast_isResumed() {
        val e1 = episode(1, progress = 600_000L, watchedAt = 30L, durationSeconds = 3000)
        val e2 = episode(2, progress = 2_900_000L, watchedAt = 20L, durationSeconds = 3000)
        assertThat(findResumeEpisode(series(e1, e2))?.id).isEqualTo(e1.id)
    }
}
