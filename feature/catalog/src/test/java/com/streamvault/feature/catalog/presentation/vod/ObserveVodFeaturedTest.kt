package com.streamvault.feature.catalog.presentation.vod

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.CombinedM3uProfile
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.FeaturedPoolRequest
import com.streamvault.domain.model.LegacyProvider
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.VodFeaturedMode
import com.streamvault.domain.model.VodSectionMember
import com.streamvault.domain.model.VodSectionSource
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktAccountState
import com.streamvault.domain.trakt.TraktWatchlist
import com.streamvault.domain.trakt.TraktWatchlistState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class ObserveVodFeaturedTest {
    @Test
    fun `combined source picks the hero from its members`() = runBlocking {
        val scope = CombinedVodScope.scopeId(7)
        val source = VodSectionSource(
            scopeId = scope,
            provider = LegacyProvider(id = 2, name = "A", type = ProviderType.M3U, serverUrl = "http://a"),
            members = listOf(VodSectionMember(2, "A", ProviderType.M3U), VodSectionMember(3, "B", ProviderType.M3U)),
            combinedProfile = CombinedM3uProfile(id = 7, name = "Mix")
        )
        val preferences: SettingsPreferences = mock {
            on { isIncognitoMode } doReturn flowOf(false)
            on { movieFeaturedMode } doReturn flowOf(VodFeaturedMode.RECENTLY_ADDED.name)
            on { parentalControlLevel } doReturn flowOf(0)
        }
        whenever(preferences.getHiddenCategoryIds(any(), any<ContentType>())).thenReturn(flowOf(emptySet()))
        val movies: MovieRepository = mock()
        whenever(movies.getFeaturedPool(any(), any<FeaturedPoolRequest>())).thenReturn(flowOf(emptyList()))
        whenever(movies.getFeaturedPool(org.mockito.kotlin.eq(2L), any<FeaturedPoolRequest>()))
            .thenReturn(flowOf(listOf(Movie(id = 1, name = "Older", providerId = 2, addedAt = 1))))
        whenever(movies.getFeaturedPool(org.mockito.kotlin.eq(3L), any<FeaturedPoolRequest>()))
            .thenReturn(flowOf(listOf(Movie(id = 2, name = "Newer", providerId = 3, addedAt = 2))))
        val playback: PlaybackHistoryRepository = mock()
        whenever(playback.getRecentlyWatchedByProviders(setOf(2L, 3L), 5000)).thenReturn(flowOf(emptyList()))
        val watchlist: TraktWatchlist = mock { on { state } doReturn MutableStateFlow(TraktWatchlistState()) }
        val account: TraktAccount = mock { on { state } doReturn MutableStateFlow(TraktAccountState()) }

        val selection = observeVodFeatured(
            series = false, preferences = preferences, sources = flowOf(source), movies = movies,
            shows = null, playback = playback, watchlist = watchlist, account = account,
        ).filterNotNull().first()

        assertThat(selection.candidate.title).isEqualTo("Newer")
    }
}
