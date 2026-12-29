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

    // Marks by hand. Ids are season * 100 + episode.
    private fun numbered(season: Int, number: Int) =
        Episode(id = season * 100L + number, title = "", episodeNumber = number, seasonNumber = season)

    private fun show(vararg lengths: Pair<Int, Int>) = Series(
        id = 1L, name = "S",
        seasons = lengths.map { (season, count) ->
            Season(seasonNumber = season, episodes = (1..count).map { numbered(season, it) })
        }
    )

    private fun row(
        season: Int, number: Int, at: Long, position: Long = 3_000_000L,
        status: PlaybackWatchedStatus = PlaybackWatchedStatus.IN_PROGRESS
    ) = history(numbered(season, number), position, 3_000_000L, status).copy(lastWatchedAt = at)

    private fun marked(season: Int, number: Int, at: Long) =
        row(season, number, at, status = PlaybackWatchedStatus.COMPLETED_MANUAL)

    private fun resume(series: Series, vararg rows: PlaybackHistory) =
        findResumeEpisode(series, rows.associateBy { it.contentId })?.let { it.seasonNumber to it.episodeNumber }

    @Test
    fun markingAnEarlierSeason_keepsTheHalfWatchedEpisode() {
        val marks = (1..3).map { marked(1, it, at = 500L) }.toTypedArray()
        assertThat(resume(show(1 to 3, 3 to 6), row(3, 5, at = 100L, position = 600_000L), *marks)).isEqualTo(3 to 5)
    }

    @Test
    fun markingPastAHalfWatchedEpisode_movesOn() {
        val marks = (2..3).map { marked(1, it, at = 500L) }.toTypedArray()
        assertThat(resume(show(1 to 3, 2 to 2), row(1, 1, at = 100L, position = 600_000L), *marks)).isEqualTo(2 to 1)
    }

    @Test
    fun markingASpecial_keepsTheHalfWatchedEpisode() {
        assertThat(resume(show(0 to 2, 1 to 3), row(1, 2, at = 100L, position = 600_000L), marked(0, 1, at = 500L)))
            .isEqualTo(1 to 2)
    }

    @Test
    fun afterAFinishedEpisode_markedOnesAreSkipped() {
        assertThat(resume(show(1 to 5), row(1, 1, at = 100L), marked(1, 2, at = 500L), marked(1, 3, at = 500L)))
            .isEqualTo(1 to 4)
    }

    @Test
    fun markingAnEpisodeFurtherOn_doesNotSkipTheGap() {
        assertThat(resume(show(1 to 5), row(1, 1, at = 100L), marked(1, 4, at = 500L))).isEqualTo(1 to 2)
    }

    @Test
    fun onlyMarks_continueAfterTheFurthestOfTheNewest() {
        // Also what older versions left behind: autoplay saved played episodes as marked by hand.
        assertThat(resume(show(1 to 3, 2 to 3), marked(2, 1, at = 100L), marked(2, 2, at = 200L))).isEqualTo(2 to 3)
        assertThat(resume(show(1 to 3, 2 to 3), *(1..3).map { marked(1, it, at = 100L) }.toTypedArray())).isEqualTo(2 to 1)
    }

    @Test
    fun everythingMarked_offersNothing() {
        assertThat(resume(show(1 to 2), marked(1, 1, at = 100L), marked(1, 2, at = 100L))).isNull()
    }
}
