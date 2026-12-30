package com.streamvault.feature.catalog.presentation.series

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Season
import org.junit.Test

class SeriesDetailSeasonSelectionTest {
    private fun episode(id: Long, season: Int, number: Int) =
        Episode(id = id, title = "E$number", episodeNumber = number, seasonNumber = season)

    private val specials = Season(seasonNumber = 0, episodes = listOf(episode(1, 0, 1)))
    private val season1 = Season(seasonNumber = 1, episodes = listOf(episode(2, 1, 1)))
    private val season2 = Season(seasonNumber = 2, episodes = listOf(episode(3, 2, 1)))

    @Test
    fun `default season skips specials when a regular season exists`() {
        assertThat(defaultSeason(listOf(specials, season1, season2), null, null)).isEqualTo(season1)
    }

    @Test
    fun `default season uses specials when they are the only season`() {
        assertThat(defaultSeason(listOf(specials), null, null)).isEqualTo(specials)
    }

    @Test
    fun `default season follows a resume point inside specials`() {
        assertThat(defaultSeason(listOf(specials, season1), null, specials.episodes.first())).isEqualTo(specials)
    }

    @Test
    fun `default season is the one being watched`() {
        assertThat(defaultSeason(listOf(specials, season1, season2), null, season2.episodes.first())).isEqualTo(season2)
    }

    @Test
    fun `default season keeps the season already selected`() {
        assertThat(defaultSeason(listOf(specials, season1, season2), 2, null)).isEqualTo(season2)
    }

    @Test
    fun `duplicate season numbers are merged into one season`() {
        val duplicate = Season(seasonNumber = 1, episodes = listOf(episode(4, 1, 2), episode(2, 1, 1)))
        val merged = dedupeSeasons(listOf(season1, duplicate, Season(seasonNumber = 2)))

        assertThat(merged.map { it.seasonNumber }).containsExactly(1, 2).inOrder()
        assertThat(merged.first().episodes.map { it.id }).containsExactly(2L, 4L).inOrder()
        assertThat(merged.first().episodeCount).isEqualTo(2)
    }
}
