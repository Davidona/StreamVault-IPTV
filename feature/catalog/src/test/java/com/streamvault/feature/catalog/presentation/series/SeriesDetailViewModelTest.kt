package com.streamvault.feature.catalog.presentation.series

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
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
import com.streamvault.feature.catalog.api.CatalogMessage
import com.streamvault.feature.catalog.api.CatalogStreamPreparer
import com.streamvault.feature.catalog.api.CatalogUiEvent
import com.streamvault.feature.catalog.presentation.CatalogMainDispatcherRule
import com.streamvault.feature.catalog.presentation.NoopTraktFavorites
import com.streamvault.feature.catalog.presentation.NoopTraktRatings
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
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

    private val history = MutableStateFlow<List<PlaybackHistory>>(emptyList())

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
    fun `a lookup without an answer is not shown as an unknown show`() = runBlocking {
        val lookup = object : TraktShowLookup {
            override suspend fun findShowTmdbId(imdbId: String?, title: String, year: Int?): Long? =
                throw java.io.IOException("offline")
            override suspend fun findShowForTracking(title: String, year: Int): Long? = error("not asked")
        }
        val viewModel = createViewModel(lookup = lookup, watchlist = FakeWatchlist(connected = true))
        try {
            val state = withTimeout(5_000L) { viewModel.uiState.first { it.traktUnreachable } }
            assertThat(state.traktLookupFailed).isFalse()
            assertThat(state.traktLookupPending).isFalse()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `opening a series marks the episodes Trakt has as watched`() = runBlocking {
        val sync = FakeHistorySync()
        // Older than the recent rows the page follows: only the series' own history has them.
        val imported = listOf(
            episodeHistory(id = 1L, episode = 1, positionMs = 1_000_000L, watchedAt = 10L),
            episodeHistory(id = 2L, episode = 2, positionMs = 1_000_000L, watchedAt = 20L),
        )
        val viewModel = createViewModel(
            series = twoSeasonSeries().copy(tmdbId = 1396L),
            lookup = RecordingLookup(result = null),
            watchlist = FakeWatchlist(connected = true),
            historySync = sync,
            seriesHistory = imported,
        )
        try {
            val state = withTimeout(5_000L) { viewModel.uiState.first { it.resumeEpisode?.id == 3L } }
            assertThat(state.series!!.seasons[0].episodes.map { it.watchProgress }).containsExactly(1_000_000L, 1_000_000L)
            assertThat(state.selectedSeason?.seasonNumber).isEqualTo(2)
            assertThat(sync.calls).containsExactly(listOf(30L) to 1396L)
            Unit
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `marks from Trakt leave a season the viewer chose`() = runBlocking {
        val sync = FakeHistorySync(gate = kotlinx.coroutines.CompletableDeferred())
        val viewModel = createViewModel(
            series = twoSeasonSeries().copy(tmdbId = 1396L),
            lookup = RecordingLookup(result = null),
            watchlist = FakeWatchlist(connected = true),
            historySync = sync,
            seriesHistory = listOf(
                episodeHistory(id = 1L, episode = 1, positionMs = 1_000_000L, watchedAt = 10L),
                episodeHistory(id = 2L, episode = 2, positionMs = 1_000_000L, watchedAt = 20L),
            ),
        )
        try {
            withTimeout(5_000L) { viewModel.uiState.first { it.series != null } }
            viewModel.selectSeason(viewModel.uiState.value.series!!.seasons[0])
            sync.gate!!.complete(Unit)
            val state = withTimeout(5_000L) { viewModel.uiState.first { it.resumeEpisode?.id == 3L } }
            assertThat(state.selectedSeason?.seasonNumber).isEqualTo(1)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `marking a season ticks it, moves play on and keeps the season on screen`() = runBlocking {
        val viewModel = createViewModel(
            series = twoSeasonSeries(), lookup = RecordingLookup(result = null), watchlist = FakeWatchlist(connected = false)
        )
        try {
            val season = withTimeout(5_000L) { viewModel.uiState.first { it.series != null } }.series!!.seasons[0]
            viewModel.setEpisodesWatched(season.episodes, watched = true)
            val marked = withTimeout(5_000L) { viewModel.uiState.first { it.watchedEpisodeIds == setOf(1L, 2L) } }
            assertThat(marked.resumeEpisode?.id).isEqualTo(3L)
            assertThat(marked.selectedSeason?.seasonNumber).isEqualTo(1)

            viewModel.setEpisodesWatched(season.episodes, watched = false)
            val cleared = withTimeout(5_000L) { viewModel.uiState.first { it.watchedEpisodeIds.isEmpty() } }
            assertThat(cleared.resumeEpisode?.id).isEqualTo(1L)
            assertThat(cleared.selectedSeason?.seasonNumber).isEqualTo(1)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a long season is ticked whole although the page follows only the newest rows`() = runBlocking {
        val episodes = (1..150).map { Episode(id = it.toLong(), title = "", episodeNumber = it, seasonNumber = 1) }
        val viewModel = createViewModel(
            series = series().copy(seasons = listOf(Season(seasonNumber = 1, episodes = episodes))),
            lookup = RecordingLookup(result = null), watchlist = FakeWatchlist(connected = false)
        )
        try {
            withTimeout(5_000L) { viewModel.uiState.first { it.series != null } }
            viewModel.setEpisodesWatched(episodes, watched = true)
            val state = withTimeout(5_000L) { viewModel.uiState.first { it.watchedEpisodeIds.size == 150 } }
            assertThat(state.resumeEpisode).isNull()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a failed mark changes nothing and says so`() = runBlocking {
        val viewModel = createViewModel(
            series = twoSeasonSeries(), lookup = RecordingLookup(result = null),
            watchlist = FakeWatchlist(connected = false), failMarks = true
        )
        try {
            val state = withTimeout(5_000L) { viewModel.uiState.first { it.series != null } }
            val event = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { viewModel.uiEvents.first() }
            viewModel.setEpisodesWatched(state.series!!.seasons[0].episodes, watched = true)
            assertThat(withTimeout(5_000L) { event.await() })
                .isEqualTo(CatalogUiEvent.ShowMessage(CatalogMessage.WatchedChangeFailed))
            assertThat(viewModel.uiState.value.watchedEpisodeIds).isEmpty()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `earlier episodes leave out specials and later ones`() {
        fun season(number: Int) = Season(
            seasonNumber = number,
            episodes = (1..3).map { Episode(id = number * 10L + it, title = "", episodeNumber = it, seasonNumber = number) }
        )
        val show = series().copy(seasons = listOf(season(0), season(1), season(2)))
        assertThat(episodesUpTo(show, show.seasons[2].episodes[1]).map { it.id })
            .containsExactly(11L, 12L, 13L, 21L, 22L).inOrder()
        assertThat(episodesUpTo(show, show.seasons[0].episodes[1])).isEmpty()
    }

    @Test
    fun `a show found by title is imported only when title and year are certain`() = runBlocking {
        val certain = FakeHistorySync()
        val unsure = FakeHistorySync()
        val dated = createViewModel(series = series(releaseDate = "2008-01-20"),
            lookup = RecordingLookup(result = 1396L), watchlist = FakeWatchlist(connected = true), historySync = certain)
        val undated = createViewModel(series = series(),
            lookup = RecordingLookup(result = 1396L), watchlist = FakeWatchlist(connected = true), historySync = unsure)
        try {
            withTimeout(5_000L) {
                dated.uiState.first { it.traktResolvedTmdbId != null }
                undated.uiState.first { it.traktResolvedTmdbId != null }
                while (certain.calls.isEmpty()) kotlinx.coroutines.delay(5)
            }
            assertThat(certain.calls).containsExactly(listOf(30L) to 1396L)
            assertThat(unsure.calls).isEmpty()
        } finally {
            dated.viewModelScope.cancel()
            undated.viewModelScope.cancel()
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

    @Test
    fun `history written after playback moves resume without reloading the page`() = runBlocking {
        val viewModel = createViewModel(
            series = twoSeasonSeries(),
            lookup = RecordingLookup(result = null),
            watchlist = FakeWatchlist(connected = false),
        )
        try {
            withTimeout(5_000L) { viewModel.uiState.first { it.resumeEpisode?.id == 1L } }
            viewModel.selectSeason(viewModel.uiState.value.series!!.seasons[1])

            // Finished S1E1, autoplay stopped part way through S1E2.
            history.value = listOf(
                episodeHistory(id = 2L, episode = 2, positionMs = 60_000L, watchedAt = 20L),
                episodeHistory(id = 1L, episode = 1, positionMs = 1_000_000L, watchedAt = 10L),
            )

            val state = withTimeout(5_000L) { viewModel.uiState.first { it.resumeEpisode?.id == 2L } }
            assertThat(state.resumeEpisode?.watchProgress).isEqualTo(60_000L)
            assertThat(state.series!!.seasons[0].episodes[0].watchProgress).isEqualTo(1_000_000L)
            assertThat(state.selectedSeason?.seasonNumber).isEqualTo(2)
            assertThat(state.isLoading).isFalse()

            // Season 1 is finished: resume moves on to season 2.
            history.value = listOf(
                episodeHistory(id = 2L, episode = 2, positionMs = 1_000_000L, watchedAt = 30L),
                episodeHistory(id = 1L, episode = 1, positionMs = 1_000_000L, watchedAt = 10L),
            )
            val next = withTimeout(5_000L) { viewModel.uiState.first { it.resumeEpisode?.id == 3L } }
            assertThat(next.selectedSeason?.seasonNumber).isEqualTo(2)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `only a switch of provider reloads the page`() = runBlocking {
        val provider = provider()
        val providers = MutableStateFlow<Provider?>(provider)
        val viewModel = createViewModel(
            series = twoSeasonSeries(),
            lookup = RecordingLookup(result = null),
            watchlist = FakeWatchlist(connected = false),
            providers = providers,
        )
        try {
            withTimeout(5_000L) { viewModel.uiState.first { it.series != null } }
            viewModel.selectSeason(viewModel.uiState.value.series!!.seasons[1])

            providers.value = provider.copy(lastSyncedAt = 99L)
            assertThat(viewModel.uiState.value.isLoading).isFalse()
            assertThat(viewModel.uiState.value.selectedSeason?.seasonNumber).isEqualTo(2)

            providers.value = null
            withTimeout(5_000L) { viewModel.uiState.first { it.errorResId != null } }
            Unit
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `season only follows the resume episode when it moved to another season`() {
        val seasons = twoSeasonSeries().seasons
        val s1e1 = seasons[0].episodes[0]
        val s1e2 = seasons[0].episodes[1]
        val s2e1 = seasons[1].episodes[0]

        assertThat(seasonAfterHistoryChange(seasons, 2, s1e1, s1e2)?.seasonNumber).isEqualTo(2)
        assertThat(seasonAfterHistoryChange(seasons, 1, s1e2, s2e1)?.seasonNumber).isEqualTo(2)
        assertThat(seasonAfterHistoryChange(seasons, 2, s1e1, null)?.seasonNumber).isEqualTo(2)
    }

    private fun twoSeasonSeries() = series().copy(
        seasons = listOf(
            Season(seasonNumber = 1, episodes = listOf(episode(1L, 1, 1), episode(2L, 1, 2))),
            Season(seasonNumber = 2, episodes = listOf(episode(3L, 2, 1))),
        ),
    )

    private fun episode(id: Long, season: Int, number: Int) = Episode(
        id = id,
        title = "E$number",
        seasonNumber = season,
        episodeNumber = number,
        providerId = 1L,
        seriesId = 30L,
        durationSeconds = 1_000,
    )

    private fun episodeHistory(id: Long, episode: Int, positionMs: Long, watchedAt: Long) = PlaybackHistory(
        contentId = id,
        contentType = ContentType.SERIES_EPISODE,
        providerId = 1L,
        title = "E$episode",
        streamUrl = "",
        seriesId = 30L,
        seasonNumber = 1,
        episodeNumber = episode,
        resumePositionMs = positionMs,
        totalDurationMs = 1_000_000L,
        lastWatchedAt = watchedAt,
    )

    private class FakeHistorySync(
        val gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null,
    ) : com.streamvault.domain.trakt.TraktHistorySync {
        val calls = java.util.concurrent.CopyOnWriteArrayList<Pair<List<Long>, Long>>()
        override suspend fun sync() = error("not used")
        override suspend fun importShow(seriesIds: List<Long>, showTmdbId: Long): Boolean {
            calls += seriesIds to showTmdbId
            gate?.await()
            return true
        }
    }

    private class RecordingLookup(private val result: Long?) : TraktShowLookup {
        val calls = mutableListOf<Triple<String?, String, Int?>>()
        override suspend fun findShowTmdbId(imdbId: String?, title: String, year: Int?): Long? {
            calls += Triple(imdbId, title, year)
            return result
        }

        override suspend fun findShowForTracking(title: String, year: Int): Long? = result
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

    private fun provider() =
        Provider(id = 1L, name = "Provider", type = ProviderType.XTREAM_CODES, serverUrl = "https://provider.test")

    private suspend fun createViewModel(
        series: Series = series(),
        lookup: TraktShowLookup,
        watchlist: TraktWatchlist,
        providers: Flow<Provider?> = flowOf(provider()),
        historySync: com.streamvault.domain.trakt.TraktHistorySync =
            com.streamvault.feature.catalog.presentation.NoopTraktHistorySync(),
        seriesHistory: List<PlaybackHistory> = emptyList(),
        failMarks: Boolean = false,
    ): SeriesDetailViewModel {
        val provider = provider()
        val seriesRepository: SeriesRepository = mock()
        val providerRepository: ProviderRepository = mock()
        val playbackHistoryRepository: PlaybackHistoryRepository = mock()
        val externalRatingsRepository: ExternalRatingsRepository = mock()
        val favoriteRepository: FavoriteRepository = mock()
        whenever(providerRepository.getActiveProvider()).thenReturn(providers)
        whenever(seriesRepository.getSeriesById(series.id)).thenReturn(series)
        whenever(seriesRepository.getSeriesDetails(eq(provider.id), eq(series.id), anyOrNull()))
            .thenReturn(Result.success(series))
        whenever(favoriteRepository.isFavorite(any(), any(), any())).thenReturn(false)
        whenever(playbackHistoryRepository.getUnwatchedCount(any(), any())).thenReturn(flowOf(0))
        whenever(playbackHistoryRepository.getRecentlyWatchedByProvider(any(), any())).thenReturn(history)
        val rows = seriesHistory.associateBy { it.contentId }.toMutableMap()
        whenever(playbackHistoryRepository.getEpisodeHistoryForSeries(any(), any())).thenAnswer { rows.values.toList() }
        whenever(playbackHistoryRepository.setWatched(any(), any())).thenAnswer { call ->
            if (failMarks) return@thenAnswer Result.error("disk full")
            call.getArgument<List<PlaybackHistory>>(0).forEach {
                if (call.getArgument(1)) {
                    rows[it.contentId] = it.copy(watchedStatus = PlaybackWatchedStatus.COMPLETED_MANUAL, lastWatchedAt = 9_000L)
                } else {
                    rows.remove(it.contentId)
                }
            }
            // The page follows the newest rows only.
            history.value = rows.values.sortedByDescending { it.lastWatchedAt }.take(2)
            Result.success(Unit)
        }
        whenever(externalRatingsRepository.getRatings(any())).thenReturn(Result.success(ExternalRatings.unavailable()))
        val preferencesRepository = mock<PreferencesRepository>()
        whenever(preferencesRepository.isIncognitoMode).thenReturn(flowOf(false))
        return SeriesDetailViewModel(
            appContext = mock(),
            savedStateHandle = SavedStateHandle(mapOf("seriesId" to series.id)),
            seriesRepository = seriesRepository,
            providerRepository = providerRepository,
            playbackHistoryRepository = playbackHistoryRepository,
            externalRatingsRepository = externalRatingsRepository,
            favoriteRepository = favoriteRepository,
            preferencesRepository = preferencesRepository,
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
            traktHistorySync = historySync,
            vodCopyRepository = object : com.streamvault.domain.repository.VodCopyRepository {
                override suspend fun otherMovieCopies(movie: com.streamvault.domain.model.Movie) = emptyList<com.streamvault.domain.model.VodCopy>()
                override suspend fun otherSeriesCopies(series: com.streamvault.domain.model.Series) = emptyList<com.streamvault.domain.model.VodCopy>()
            },
            vodParentalAccess = com.streamvault.feature.catalog.presentation.vod.VodParentalAccess(mock(), mock(), mock(), mock(), mock()),
            setWatchedState = com.streamvault.domain.usecase.SetWatchedState(playbackHistoryRepository)
        )
    }
}
