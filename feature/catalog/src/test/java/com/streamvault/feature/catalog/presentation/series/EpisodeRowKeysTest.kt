package com.streamvault.feature.catalog.presentation.series

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Episode
import org.junit.Test

class EpisodeRowKeysTest {
    private fun episode(id: Long, season: Int, number: Int) =
        Episode(id = id, title = "E$number", episodeNumber = number, seasonNumber = season)

    @Test
    fun `duplicate slots without alternates get unique keys`() {
        val keys = episodeRowKeys(listOf(episode(1, 1, 1), episode(2, 1, 1), episode(3, 1, 2)))
        assertThat(keys).hasSize(3)
        assertThat(keys.toSet()).hasSize(3)
        assertThat(keys[0]).isEqualTo("episode/1/1")
        assertThat(keys[2]).isEqualTo("episode/1/2")
    }

    @Test
    fun `unnumbered episodes and repeated ids stay unique`() {
        val keys = episodeRowKeys(listOf(episode(5, 1, 0), episode(5, 1, 0), episode(5, 1, 3), episode(5, 1, 3)))
        assertThat(keys.toSet()).hasSize(4)
    }
}
