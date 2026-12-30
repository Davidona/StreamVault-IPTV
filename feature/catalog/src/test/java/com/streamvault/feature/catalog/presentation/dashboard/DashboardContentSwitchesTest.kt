package com.streamvault.feature.catalog.presentation.dashboard

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.GuideSourcePolicy
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.ProviderContentSection
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Series
import org.junit.Test

class DashboardContentSwitchesTest {
    private fun provider(type: ProviderType, disabled: Set<ProviderContentSection>) = LegacyProvider(
        id = 7L, name = "P", type = type, serverUrl = "http://example.com",
        disabledContentSections = disabled, guideSourcePolicy = GuideSourcePolicy.AUTO
    )

    private fun history(type: ContentType, id: Long) = PlaybackHistory(
        contentId = id, contentType = type, providerId = 7L, title = "t$id", streamUrl = "http://example.com/$id"
    )

    private fun state(provider: LegacyProvider, combinedProfileId: Long? = null) = DashboardUiState(
        provider = provider,
        currentCombinedProfileId = combinedProfileId,
        favoriteChannels = listOf(Channel(id = 1L, name = "News")),
        recentChannels = listOf(Channel(id = 2L, name = "Sport")),
        recentMovies = listOf(Movie(id = 3L, name = "Film")),
        favoriteMovies = listOf(Movie(id = 4L, name = "Kept")),
        recentSeries = listOf(Series(id = 5L, name = "Show")),
        continueWatching = listOf(history(ContentType.MOVIE, 3L), history(ContentType.SERIES_EPISODE, 6L)),
        pinnedMovieCategories = listOf(DashboardPinnedShelf(1L, "A", listOf(Movie(id = 8L, name = "Pinned")))),
    )

    @Test
    fun moviesOff_dropsMovieShelvesAndMovieHistory() {
        val result = state(provider(ProviderType.XTREAM_CODES, setOf(ProviderContentSection.MOVIES)))
            .withContentSwitches()
        assertThat(result.recentMovies).isEmpty()
        assertThat(result.favoriteMovies).isEmpty()
        assertThat(result.pinnedMovieCategories).isEmpty()
        assertThat(result.continueWatching.map { it.contentType }).containsExactly(ContentType.SERIES_EPISODE)
        assertThat(result.recentSeries).hasSize(1)
        assertThat(result.favoriteChannels).hasSize(1)
    }

    @Test
    fun liveOff_dropsChannelShelvesUnlessACombinedProfileIsTheLiveSource() {
        val p = provider(ProviderType.STALKER_PORTAL, setOf(ProviderContentSection.LIVE))
        val single = state(p).withContentSwitches()
        assertThat(single.favoriteChannels).isEmpty()
        assertThat(single.recentChannels).isEmpty()

        val combined = state(p, combinedProfileId = 3L).withContentSwitches()
        assertThat(combined.favoriteChannels).hasSize(1)
    }

    @Test
    fun m3uIgnoresStoredSwitches() {
        val original = state(provider(ProviderType.M3U, ProviderContentSection.entries.toSet()))
        assertThat(original.withContentSwitches()).isEqualTo(original)
    }
}
