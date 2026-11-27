package com.streamvault.feature.catalog.presentation.series

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Season
import org.junit.Test

class SeriesDetailSeasonEdgeCasesTest {
    private fun episode(id: Long, season: Int, number: Int) =
        Episode(id = id, title = "E$number", episodeNumber = number, seasonNumber = season)

    private val specials = Season(seasonNumber = 0, episodes = listOf(episode(1, 0, 1)))
    private val season1 = Season(seasonNumber = 1, episodes = listOf(episode(2, 1, 1)))
    private val season2 = Season(seasonNumber = 2, episodes = listOf(episode(3, 2, 1)))

    @Test
    fun `no seasons gives no default`() {
        assertThat(defaultSeason(emptyList(), null, null)).isNull()
        assertThat(defaultSeason(emptyList(), 1, episode(9, 1, 1))).isNull()
    }

    @Test
    fun `a selected season that no longer exists falls back to the first regular season`() {
        assertThat(defaultSeason(listOf(specials, season1, season2), 7, null)).isEqualTo(season1)
    }

    @Test
    fun `a resume point in missing specials falls back to the first regular season`() {
        assertThat(defaultSeason(listOf(season1, season2), null, episode(9, 0, 1))).isEqualTo(season1)
    }

    @Test
    fun `the selected season wins over a resume point in specials`() {
        assertThat(defaultSeason(listOf(specials, season1, season2), 2, specials.episodes.first())).isEqualTo(season2)
    }

    @Test
    fun `a selected specials season is kept`() {
        assertThat(defaultSeason(listOf(specials, season1), 0, null)).isEqualTo(specials)
    }

    @Test
    fun `seasons are returned untouched when none repeat`() {
        val seasons = listOf(specials, season1, season2)

        assertThat(dedupeSeasons(seasons)).isSameInstanceAs(seasons)
    }

    @Test
    fun `an empty list stays empty`() {
        assertThat(dedupeSeasons(emptyList())).isEmpty()
    }

    @Test
    fun `duplicate seasons keep the order of first appearance`() {
        val merged = dedupeSeasons(
            listOf(season2, season1, Season(seasonNumber = 2, episodes = listOf(episode(8, 2, 2))))
        )

        assertThat(merged.map { it.seasonNumber }).containsExactly(2, 1).inOrder()
    }

    @Test
    fun `an empty duplicate does not replace the season that has episodes`() {
        val named = season1.copy(name = "Real name", coverUrl = "cover")
        val empty = Season(seasonNumber = 1, name = "Empty copy")

        val merged = dedupeSeasons(listOf(empty, named)).single()

        assertThat(merged.name).isEqualTo("Real name")
        assertThat(merged.coverUrl).isEqualTo("cover")
        assertThat(merged.episodes.map { it.id }).containsExactly(2L)
    }

    @Test
    fun `the same episode listed in both duplicates appears once`() {
        val copy = Season(seasonNumber = 1, episodes = listOf(episode(2, 1, 1), episode(5, 1, 2)))

        val merged = dedupeSeasons(listOf(season1, copy)).single()

        assertThat(merged.episodes.map { it.id }).containsExactly(2L, 5L).inOrder()
        assertThat(merged.episodeCount).isEqualTo(2)
    }

    @Test
    fun `declared episode count is kept when it exceeds the loaded episodes`() {
        val declared = Season(seasonNumber = 1, episodes = listOf(episode(2, 1, 1)), episodeCount = 12)
        val other = Season(seasonNumber = 1, episodes = listOf(episode(3, 1, 2)), episodeCount = 4)

        val merged = dedupeSeasons(listOf(declared, other)).single()

        assertThat(merged.episodes).hasSize(2)
        assertThat(merged.episodeCount).isEqualTo(12)
    }

    @Test
    fun `duplicate empty seasons merge into one empty season`() {
        val merged = dedupeSeasons(listOf(Season(seasonNumber = 3), Season(seasonNumber = 3, episodeCount = 6)))

        assertThat(merged).hasSize(1)
        assertThat(merged.single().episodes).isEmpty()
        assertThat(merged.single().episodeCount).isEqualTo(6)
    }
}
