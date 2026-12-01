package com.streamvault.feature.catalog.presentation.series

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Season
import com.streamvault.domain.model.Series
import org.junit.Test

class GroupedSeriesEpisodesTest {
    @Test
    fun unionsMissingEpisodesAndRetainsPhysicalSourcesForOverlap() {
        val selected = series(1L, 1..10)
        val alternate = series(2L, 3..15)

        val result = groupSeriesEpisodes(selected, listOf(alternate))

        assertThat(result.series.seasons.single().episodes.map { it.episodeNumber })
            .containsExactlyElementsIn((1..15).toList()).inOrder()
        assertThat(result.versions).hasSize(8)
        assertThat(result.versions.getValue(EpisodeSlot(1, 3)).map { it.seriesId }).containsExactly(1L, 2L).inOrder()
        assertThat(result.series.seasons.single().episodes.last().seriesId).isEqualTo(2L)
    }

    @Test
    fun missingEpisodeComesFromTheFirstAlternateInVersionOrder() {
        val selected = series(1L, 1..2)
        val ranked = listOf(series(2L, 3..3), series(3L, 3..4))

        val result = groupSeriesEpisodes(selected, ranked)
        val episodes = result.series.seasons.single().episodes

        assertThat(episodes.map { it.seriesId }).containsExactly(1L, 1L, 2L, 3L).inOrder()
        assertThat(result.versions.getValue(EpisodeSlot(1, 3)).map { it.seriesId }).containsExactly(2L, 3L).inOrder()
    }

    private fun series(id: Long, numbers: IntRange) = Series(
        id = id,
        name = "Russian Doll",
        providerId = 3L,
        seasons = listOf(Season(1, episodes = numbers.map { number ->
            Episode(
                id = 100L * id + number,
                title = "Episode " + number,
                episodeNumber = number,
                seasonNumber = 1,
                seriesId = id,
                providerId = 3L
            )
        }))
    )
}
