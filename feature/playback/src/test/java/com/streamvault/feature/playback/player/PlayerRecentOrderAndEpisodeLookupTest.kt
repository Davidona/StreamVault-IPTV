package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Season
import com.streamvault.domain.model.Series
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test

class PlayerRecentOrderAndEpisodeLookupTest {

    @Test
    fun `recent order stays frozen when the current channel is bumped to the front`() = runTest {
        val emissions = flowOf(listOf(1L, 2L, 3L, 4L), listOf(2L, 1L, 3L, 4L), listOf(1L, 2L, 3L, 4L))
            .withFrozenRecentOrder()
            .toList()

        assertThat(emissions).containsExactly(
            listOf(1L, 2L, 3L, 4L),
            listOf(1L, 2L, 3L, 4L),
            listOf(1L, 2L, 3L, 4L)
        )
    }

    @Test
    fun `recent order appends new ids and drops removed ids`() {
        assertThat(freezeRecentOrder(listOf(1L, 2L, 3L), listOf(5L, 3L, 1L)))
            .containsExactly(1L, 3L, 5L).inOrder()
    }

    @Test
    fun `next episode with all zero numbers follows list order`() {
        val series = series(episode(1, 0), episode(2, 0), episode(3, 0), episode(4, 0), episode(5, 0))
        assertThat(findNextEpisode(series, episode(5, 0))).isNull()
        assertThat(findNextEpisode(series, episode(2, 0))!!.id).isEqualTo(3L)
        assertThat(findPreviousEpisode(series, episode(4, 0))!!.id).isEqualTo(3L)
        assertThat(buildEpisodePreloadNeighbors(series, episode(3, 0))!!.map { it.id })
            .containsExactly(2L, 3L, 4L).inOrder()
    }

    @Test
    fun `id match beats duplicate season and number`() {
        val series = series(episode(1, 1), episode(2, 1), episode(3, 2))
        assertThat(findNextEpisode(series, episode(2, 1))!!.id).isEqualTo(3L)
    }

    @Test
    fun `normal numbering still resolves by id and by number`() {
        val series = series(episode(10, 1), episode(11, 2), episode(12, 3))
        assertThat(findNextEpisode(series, episode(10, 1))!!.id).isEqualTo(11L)
        assertThat(findNextEpisode(series, episode(99, 2))!!.id).isEqualTo(12L)
        assertThat(resolveEpisode(series, -1L, 1, 3)!!.id).isEqualTo(12L)
    }

    @Test
    fun `resolveEpisode ignores season number fallback for zero numbers`() {
        val series = series(episode(1, 0), episode(2, 0))
        assertThat(resolveEpisode(series, 2L, 1, 0)!!.id).isEqualTo(2L)
        assertThat(resolveEpisode(series, 99L, 1, 0)).isNull()
    }

    private fun episode(id: Long, number: Int) = Episode(
        id = id,
        title = "Episode $id",
        episodeNumber = number,
        seasonNumber = 1,
        streamUrl = "https://example.com/$id.mp4"
    )

    private fun series(vararg episodes: Episode) = Series(
        id = 1L,
        name = "Show",
        seasons = listOf(Season(seasonNumber = 1, name = "S1", episodes = episodes.toList()))
    )
}
