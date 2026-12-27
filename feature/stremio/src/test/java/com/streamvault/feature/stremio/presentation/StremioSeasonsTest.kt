package com.streamvault.feature.stremio.presentation

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.stremio.StremioVideo
import org.junit.Test

class StremioSeasonsTest {
    private val videos = listOf(
        StremioVideo("special", season = 0),
        StremioVideo("first", season = 1),
        StremioVideo("extra")
    )

    @Test fun `season 1 opens before the specials`() {
        assertThat(defaultStremioSeason(stremioSeasonGroups(videos))).isEqualTo(1)
    }

    @Test fun `videos without a season get their own group`() {
        assertThat(stremioSeasonGroups(videos)).containsExactly(0, 1, StremioOtherSeason).inOrder()
        assertThat(videos.filter { it.isInSeasonGroup(StremioOtherSeason) }.map { it.id })
            .containsExactly("extra")
    }

    @Test fun `no groups when no video has a season`() {
        assertThat(stremioSeasonGroups(listOf(StremioVideo("a")))).isEmpty()
    }
}
