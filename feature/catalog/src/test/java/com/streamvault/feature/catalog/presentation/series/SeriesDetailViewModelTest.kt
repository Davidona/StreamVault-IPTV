package com.streamvault.feature.catalog.presentation.series

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ExternalRatings
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.Season
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.repository.DownloadManager
import com.streamvault.domain.repository.ExternalRatingsRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.domain.trakt.TraktShowLookup
import com.streamvault.domain.trakt.TraktWatchlist
import com.streamvault.domain.trakt.TraktWatchlistActionResult
import com.streamvault.domain.trakt.TraktWatchlistIdentity
import com.streamvault.domain.trakt.TraktWatchlistRefreshResult
import com.streamvault.domain.trakt.TraktWatchlistState
import com.streamvault.domain.trakt.TraktWatchlistType
import com.streamvault.feature.catalog.api.CatalogCastPlaybackEvent
import com.streamvault.feature.catalog.api.CatalogCastPort
import com.streamvault.feature.catalog.api.CatalogCastRequest
import com.streamvault.feature.catalog.api.CatalogCastStartResult
import com.streamvault.feature.catalog.api.CatalogDownloadStarter
import com.streamvault.feature.catalog.api.CatalogStreamPreparer
import com.streamvault.feature.catalog.presentation.CatalogMainDispatcherRule
import com.streamvault.feature.catalog.presentation.NoopTraktFavorites
import com.streamvault.feature.catalog.presentation.NoopTraktRatings
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** GH-17: Trakt actions must not vanish for series without a TMDb id. */
class SeriesDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = CatalogMainDispatcherRule()

    @Test
    fun `connected user with no tmdb id gets the show resolved by title and year`() = runBlocking {
        val lookup = RecordingLookup(result = 1396L)
        val watchlist = FakeWatchlist(connected = true)
        val viewModel = createViewModel(series = series(releaseDate = "2008-01-20"), lookup = lookup, watchlist = watchlist)
        try {
            val state = withTimeout(5_000L) { viewModel.uiState.first { it.traktResolvedTmdbId != null } }
            assertThat(state.traktResolvedTmdbId).isEqualTo(1396L)
            assertThat(state.traktLookupFailed).isFalse()
            assertThat(state.traktLookupPending).isFalse()
            assertThat(lookup.calls).containsExactly(Triple<String?, String, Int?>(null, "Series", 2008))

            viewModel.toggleTraktWatchlist()
            assertThat(watchlist.writes)
                .containsExactly(TraktWatchlistIdentity(TraktWatchlistType.SHOW, 1396L) to true)
            Unit
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `unmatched show is flagged so the screen shows disabled actions`() = runBlocking {
        val viewModel = createViewModel(lookup = RecordingLookup(result = null), watchlist = FakeWatchlist(connected = true))
        try {
            val state = withTimeout(5_000L) { viewModel.uiState.first { it.traktLookupFailed } }
            assertThat(state.traktResolvedTmdbId).isNull()
            assertThat(state.traktLookupPending).isFalse()
            viewModel.toggleTraktWatchlist() // no identity: must be a no-op, not a crash
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `existing tmdb id skips the lookup and a disconnected account never queries Trakt`() = runBlocking {
        val withId = RecordingLookup(result = 5L)
        val tagged = createViewModel(series = series().copy(tmdbId = 1396L), lookup = withId, watchlist = FakeWatchlist(connected = true))
        val disconnectedLookup = RecordingLookup(result = 5L)
        val disconnected = createViewModel(lookup = disconnectedLookup, watchlist = FakeWatchlist(connected = false))
        try {
            tagged.uiState.first { it.series != null }
            disconnected.uiState.first { it.series != null }
            assertThat(withId.calls).isEmpty()
            assertThat(disconnectedLookup.calls).isEmpty()
            assertThat(disconnected.uiState.value.traktLookupFailed).isFalse()
        } finally {
            tagged.viewModelScope.cancel()
            disconnected.viewModelScope.cancel()
        }
    }

    private class RecordingLookup(private val result: Long?) : TraktShowLookup {
        val calls = mutableListOf<Triple<String?, String, Int?>>()
        override suspend fun findShowTmdbId(imdbId: String?, title: String, year: Int?): Long? {
            calls += Triple(imdbId, title, year)
            return result
        }
    }

    private class FakeWatchlist(connected: Boolean) : TraktWatchlist {
        private val mutableState = MutableStateFlow(
            TraktWatchlistState(connected = connected, loadedAtMs = if (connected) 1L else null)
        )
        override val state = mutableState.asStateFlow()
        val writes = mutableListOf<Pair<TraktWatchlistIdentity, Boolean>>()
        override suspend fun refresh(force: Boolean) = TraktWatchlistRefreshResult.Success(0)
        override suspend fun setWatchlisted(identity: TraktWatchlistIdentity, watchlisted: Boolean): TraktWatchlistActionResult {
            writes += identity to watchlisted
            return TraktWatchlistActionResult.Success
        }
    }

    private fun series(releaseDate: String? = null) = Series(
        id = 30L,
        name = "Series",
        providerId = 1L,
        releaseDate = releaseDate,
        seasons = listOf(Season(seasonNumber = 1)),
    )

    private suspend fun createViewModel(
        series: Series = series(),
        lookup: TraktShowLookup,
        watchlist: TraktWatchlist,
    ): SeriesDetailViewModel {
        val provider = Provider(id = 1L, name = "Provider", type = ProviderType.XTREAM_CODES, serverUrl = "https://provider.test")
        val seriesRepository: SeriesRepository = mock()
        val providerRepository: ProviderRepository = mock()
        val playbackHistoryRepository: PlaybackHistoryRepository = mock()
        val externalRatingsRepository: ExternalRatingsRepository = mock()
        val favoriteRepository: FavoriteRepository = mock()
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(seriesRepository.getSeriesById(series.id)).thenReturn(series)
        whenever(seriesRepository.getSeriesDetails(eq(provider.id), eq(series.id), anyOrNull()))
            .thenReturn(Result.success(series))
        whenever(favoriteRepository.isFavorite(any(), any(), any())).thenReturn(false)
        whenever(playbackHistoryRepository.getUnwatchedCount(any(), any())).thenReturn(flowOf(0))
        whenever(externalRatingsRepository.getRatings(any())).thenReturn(Result.success(ExternalRatings.unavailable()))
        return SeriesDetailViewModel(
            appContext = mock(),
            savedStateHandle = SavedStateHandle(mapOf("seriesId" to series.id)),
            seriesRepository = seriesRepository,
            providerRepository = providerRepository,
            playbackHistoryRepository = playbackHistoryRepository,
            externalRatingsRepository = externalRatingsRepository,
            favoriteRepository = favoriteRepository,
            preferencesRepository = mock<PreferencesRepository>(),
            streamPreparer = object : CatalogStreamPreparer {
                override suspend fun prepare(streamInfo: StreamInfo): Result<StreamInfo> = Result.success(streamInfo)
            },
            downloadManager = mock<DownloadManager>(),
            downloadStarter = object : CatalogDownloadStarter {
                override fun startDownload(downloadId: String) = Unit
            },
            castPort = object : CatalogCastPort {
                private val events = MutableSharedFlow<CatalogCastPlaybackEvent>(extraBufferCapacity = 1)
                override val playbackEvents: SharedFlow<CatalogCastPlaybackEvent> = events.asSharedFlow()
                override suspend fun startCasting(request: CatalogCastRequest): CatalogCastStartResult =
                    CatalogCastStartResult.Started
            },
            traktWatchlist = watchlist,
            traktFavorites = NoopTraktFavorites(),
            traktRatings = NoopTraktRatings(),
            traktShowLookup = lookup,
            vodCopyRepository = object : com.streamvault.domain.repository.VodCopyRepository {
                override suspend fun otherMovieCopies(movie: com.streamvault.domain.model.Movie) = emptyList<com.streamvault.domain.model.VodCopy>()
                override suspend fun otherSeriesCopies(series: com.streamvault.domain.model.Series) = emptyList<com.streamvault.domain.model.VodCopy>()
            },
        )
    }
}
