package com.streamvault.feature.catalog.presentation.series

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.model.Season
import com.streamvault.domain.model.Series
import org.junit.Test

class GroupedUnwatchedCountTest {
    @Test
    fun `a completed history row counts as watched when the episode has no duration`() {
        val episodes = listOf(1, 2).map { number ->
            Episode(id = number.toLong(), title = "E$number", episodeNumber = number, seasonNumber = 1)
        }
        val series = Series(id = 30L, name = "Series", seasons = listOf(Season(seasonNumber = 1, episodes = episodes)))
        val watched = PlaybackHistory(
            contentId = 1L,
            contentType = ContentType.SERIES_EPISODE,
            providerId = 1L,
            title = "E1",
            streamUrl = "",
            watchedStatus = PlaybackWatchedStatus.COMPLETED_AUTO
        )

        assertThat(countUnwatched(series, mapOf(1L to watched))).isEqualTo(1)
    }

    @Test
    fun `an episode watched in another version counts as watched`() {
        val shown = Episode(id = 1L, title = "E1", episodeNumber = 1, seasonNumber = 1)
        val other = shown.copy(id = 2L)
        val series = Series(id = 30L, name = "Series", seasons = listOf(Season(seasonNumber = 1, episodes = listOf(shown))))
        val watched = PlaybackHistory(
            contentId = 2L,
            contentType = ContentType.SERIES_EPISODE,
            providerId = 1L,
            title = "E1",
            streamUrl = "",
            watchedStatus = PlaybackWatchedStatus.COMPLETED_AUTO
        )
        val versions = mapOf(EpisodeSlot(1, 1) to listOf(shown, other))

        assertThat(countUnwatched(series, mapOf(2L to watched), versions)).isEqualTo(0)
    }
}
