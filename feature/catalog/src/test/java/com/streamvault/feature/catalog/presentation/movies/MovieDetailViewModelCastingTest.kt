package com.streamvault.feature.catalog.presentation.movies

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.catalog.api.CatalogCastPlaybackEvent
import com.streamvault.feature.catalog.api.CatalogCastPort
import com.streamvault.feature.catalog.api.CatalogCastRequest
import com.streamvault.feature.catalog.api.CatalogCastStartResult
import com.streamvault.feature.catalog.api.CatalogMessage
import com.streamvault.feature.catalog.api.CatalogStreamPreparer
import com.streamvault.feature.catalog.api.CatalogUiEvent
import com.streamvault.feature.catalog.presentation.CatalogMainDispatcherRule
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.ExternalRatings
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.VodMovieVariant
import com.streamvault.domain.repository.DownloadManager
import com.streamvault.domain.repository.ExternalRatingsRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.trakt.TraktFavoriteActionResult
import com.streamvault.domain.trakt.TraktFavoriteIdentity
import com.streamvault.domain.trakt.TraktFavoriteType
import com.streamvault.domain.trakt.TraktFavorites
import com.streamvault.domain.trakt.TraktRatingActionResult
import com.streamvault.domain.trakt.TraktRatingIdentity
import com.streamvault.domain.trakt.TraktRatingType
import com.streamvault.domain.trakt.TraktRatingRefreshResult
import com.streamvault.domain.trakt.TraktRatings
import com.streamvault.domain.trakt.TraktRatingsState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class MovieDetailViewModelCastingTest {

    @get:Rule
    val mainDispatcherRule = CatalogMainDispatcherRule()

    private val history = kotlinx.coroutines.flow.MutableStateFlow<List<com.streamvault.domain.model.PlaybackHistory>>(emptyList())

    @Test
    fun `retry loads a movie page that failed`() = runBlocking {
        val viewModel = createViewModel(failFirstLoad = true)

        try {
            val failed = withTimeout(5_000L) { viewModel.uiState.first { !it.isLoading } }
            assertThat(failed.movie).isNull()

            viewModel.retry()

            val loaded = withTimeout(5_000L) { viewModel.uiState.first { it.movie != null } }
            assertThat(loaded.error).isNull()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `rateOnTrakt sends exact movie identity and records successful rating`() = runBlocking {
        val ratings = RecordingTraktRatings()
        val viewModel = createViewModel(movie = movie().copy(tmdbId = 603L), traktRatings = ratings)

        try {
            viewModel.uiState.first { it.movie != null }
            val event = async(start = CoroutineStart.UNDISPATCHED) { viewModel.uiEvents.first() }
            viewModel.rateOnTrakt(8)

            assertThat(withTimeout(5_000L) { event.await() })
                .isEqualTo(CatalogUiEvent.ShowMessage(CatalogMessage.TraktRatingSaved))
            assertThat(ratings.writes).containsExactly(TraktRatingIdentity(TraktRatingType.MOVIE, 603L) to 8)
            assertThat(viewModel.uiState.value.traktUserRating).isEqualTo(8)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `castMovie emits route chooser and preserves resume position`() = runBlocking {
        val movie = movie(watchProgress = 42_000L)
        val castPort = FakeCatalogCastPort(CatalogCastStartResult.RouteSelectionRequired)
        val viewModel = createViewModel(movie = movie, castPort = castPort)

        try {
            val event = async(start = CoroutineStart.UNDISPATCHED) { viewModel.castEvents.first() }
            viewModel.castMovie()

            assertThat(withTimeout(5_000L) { event.await() }).isEqualTo(CatalogUiEvent.OpenCastRouteChooser)
            assertThat(castPort.lastRequest?.streamInfo?.url).isEqualTo("https://example.test/movie.m3u8")
            assertThat(castPort.lastRequest?.startPositionMs).isEqualTo(42_000L)
            assertThat(viewModel.uiState.value.isCasting).isTrue()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `castMovie emits unsupported message from coordinator result`() = runBlocking {
        val castPort = FakeCatalogCastPort(CatalogCastStartResult.Unsupported(CatalogMessage.CastUnsupported))
        val viewModel = createViewModel(castPort = castPort)

        try {
            val event = async(start = CoroutineStart.UNDISPATCHED) { viewModel.castEvents.first() }
            viewModel.castMovie()

            assertThat(withTimeout(5_000L) { event.await() })
                .isEqualTo(CatalogUiEvent.ShowMessage(CatalogMessage.CastUnsupported))
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `castMovie reports started after route-selected media load succeeds`() = runBlocking {
        val castPort = FakeCatalogCastPort(CatalogCastStartResult.RouteSelectionRequired)
        val viewModel = createViewModel(castPort = castPort)

        try {
            val routeEvent = async(start = CoroutineStart.UNDISPATCHED) { viewModel.castEvents.first() }
            viewModel.castMovie()
            assertThat(withTimeout(5_000L) { routeEvent.await() }).isEqualTo(CatalogUiEvent.OpenCastRouteChooser)

            val lifecycleEvent = async(start = CoroutineStart.UNDISPATCHED) { viewModel.castEvents.first() }
            castPort.emit(CatalogCastPlaybackEvent.Finished(true, CatalogMessage.CastStarted))

            assertThat(withTimeout(5_000L) { lifecycleEvent.await() })
                .isEqualTo(CatalogUiEvent.ShowMessage(CatalogMessage.CastStarted))
            assertThat(viewModel.uiState.value.isCasting).isFalse()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a connected receiver still reports failed conversion and later playback errors`() = runBlocking {
        val castPort = FakeCatalogCastPort(CatalogCastStartResult.Started)
        val viewModel = createViewModel(castPort = castPort)
        val shown = mutableListOf<CatalogUiEvent>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { viewModel.castEvents.collect { shown += it } }

        try {
            viewModel.castMovie()
            withTimeout(5_000L) { while (shown.isEmpty()) delay(10) }
            val title = castPort.lastRequest!!.title
            castPort.emit(CatalogCastPlaybackEvent.Finished(true, CatalogMessage.CastAudioConversionFailed, title))
            castPort.emit(CatalogCastPlaybackEvent.Stopped(CatalogMessage.CastAudioConversionStopped, title))
            // Another screen casts something else: its errors are not this page's.
            castPort.emit(CatalogCastPlaybackEvent.Finished(true, CatalogMessage.CastStarted, "Other"))
            castPort.emit(CatalogCastPlaybackEvent.Stopped(CatalogMessage.CastLoadFailed, "Other"))
            castPort.emit(CatalogCastPlaybackEvent.Stopped(CatalogMessage.CastLoadFailed, title))
            withTimeout(5_000L) { while (shown.size < 3) delay(10) }
            delay(100)

            assertThat(shown).containsExactly(
                CatalogUiEvent.ShowMessage(CatalogMessage.CastStarted),
                CatalogUiEvent.ShowMessage(CatalogMessage.CastAudioConversionFailed),
                CatalogUiEvent.ShowMessage(CatalogMessage.CastAudioConversionStopped),
            ).inOrder()
        } finally {
            collector.cancel()
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `castMovie reports receiver load failure after immediate start`() = runBlocking {
        val castPort = FakeCatalogCastPort(CatalogCastStartResult.Started)
        val viewModel = createViewModel(castPort = castPort)

        try {
            val startEvent = async(start = CoroutineStart.UNDISPATCHED) { viewModel.castEvents.first() }
            viewModel.castMovie()
            assertThat(withTimeout(5_000L) { startEvent.await() })
                .isEqualTo(CatalogUiEvent.ShowMessage(CatalogMessage.CastStarted))

            val lifecycleEvent = async(start = CoroutineStart.UNDISPATCHED) { viewModel.castEvents.first() }
            castPort.emit(CatalogCastPlaybackEvent.Finished(false, CatalogMessage.CastLoadFailed))

            assertThat(withTimeout(5_000L) { lifecycleEvent.await() })
                .isEqualTo(CatalogUiEvent.ShowMessage(CatalogMessage.CastLoadFailed))
            assertThat(viewModel.uiState.value.isCasting).isFalse()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `castMovie resets pending state when route selection is cancelled`() = runBlocking {
        val castPort = FakeCatalogCastPort(CatalogCastStartResult.RouteSelectionRequired)
        val viewModel = createViewModel(castPort = castPort)

        try {
            val routeEvent = async(start = CoroutineStart.UNDISPATCHED) { viewModel.castEvents.first() }
            viewModel.castMovie()
            assertThat(withTimeout(5_000L) { routeEvent.await() }).isEqualTo(CatalogUiEvent.OpenCastRouteChooser)
            assertThat(viewModel.uiState.value.isCasting).isTrue()

            castPort.emit(CatalogCastPlaybackEvent.RouteSelectionCancelled)

            withTimeout(5_000L) { viewModel.uiState.first { !it.isCasting } }
            assertThat(viewModel.uiState.value.isCasting).isFalse()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `castMovie ignores repeated launches while route selection is pending`() = runBlocking {
        val castPort = FakeCatalogCastPort(CatalogCastStartResult.RouteSelectionRequired)
        val viewModel = createViewModel(castPort = castPort)

        try {
            val routeEvent = async(start = CoroutineStart.UNDISPATCHED) { viewModel.castEvents.first() }
            viewModel.castMovie()
            assertThat(withTimeout(5_000L) { routeEvent.await() }).isEqualTo(CatalogUiEvent.OpenCastRouteChooser)

            viewModel.castMovie()

            assertThat(castPort.startCount).isEqualTo(1)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `heart toggle also syncs the movie TMDB id to Trakt favorites`() = runBlocking {
        val favorites = RecordingTraktFavorites()
        val viewModel = createViewModel(movie = movie().copy(tmdbId = 603L), traktFavorites = favorites)

        try {
            withTimeout(5_000L) { viewModel.uiState.first { it.movie != null } }
            viewModel.toggleFavorite()

            assertThat(withTimeout(5_000L) { favorites.completed.await() }).isEqualTo(Unit)
            assertThat(favorites.writes).containsExactly(
                TraktFavoriteIdentity(TraktFavoriteType.MOVIE, 603L) to true,
            )
            assertThat(viewModel.uiState.value.movie?.isFavorite).isTrue()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `castMovie explains streams that need header rewrite when cast remains unsupported`() = runBlocking {
        val castPort = FakeCatalogCastPort(CatalogCastStartResult.Unsupported(CatalogMessage.CastUnsupported))
        val streamInfo = StreamInfo(
            url = "https://example.test/movie.m3u8",
            headers = mapOf("Cookie" to "session=abc")
        )
        val viewModel = createViewModel(
            streamInfo = streamInfo,
            castPort = castPort
        )

        try {
            val event = async(start = CoroutineStart.UNDISPATCHED) { viewModel.castEvents.first() }
            viewModel.castMovie()

            assertThat(withTimeout(5_000L) { event.await() })
                .isEqualTo(CatalogUiEvent.ShowMessage(CatalogMessage.CastUnsupported))
            assertThat(castPort.lastRequest?.streamInfo).isEqualTo(streamInfo)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `other provider copies reach the ui state`() = runBlocking {
        val copies = listOf(com.streamvault.domain.model.VodCopy(providerId = 2L, providerName = "Provider B", contentId = 77L))
        val viewModel = createViewModel(vodCopies = copies)

        try {
            val state = withTimeout(5_000L) { viewModel.uiState.first { it.alsoOn.isNotEmpty() } }
            assertThat(state.alsoOn).isEqualTo(copies)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `progress written after playback turns play into resume and back`() = runBlocking {
        val movie = movie().copy(durationSeconds = 6_000)
        val viewModel = createViewModel(movie = movie)
        try {
            withTimeout(5_000L) { viewModel.uiState.first { it.movie != null } }
            assertThat(viewModel.uiState.value.hasResume).isFalse()

            val watched = PlaybackHistory(
                contentId = movie.id,
                contentType = ContentType.MOVIE,
                providerId = movie.providerId,
                title = movie.name,
                streamUrl = "",
                resumePositionMs = 1_200_000L,
                totalDurationMs = 6_000_000L,
                lastWatchedAt = 10L,
            )
            history.value = listOf(watched)
            val resumed = withTimeout(5_000L) { viewModel.uiState.first { it.hasResume } }
            assertThat(resumed.resumePositionMs).isEqualTo(1_200_000L)
            assertThat(resumed.movie?.watchProgress).isEqualTo(1_200_000L)
            assertThat(resumed.isLoading).isFalse()

            history.value = listOf(watched.copy(resumePositionMs = 6_000_000L))
            val finished = withTimeout(5_000L) { viewModel.uiState.first { !it.hasResume } }
            assertThat(finished.resumePositionMs).isEqualTo(0L)
            assertThat(finished.movie?.watchProgress).isEqualTo(6_000_000L)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a favorite on another version fills the heart and is removed with it`() = runBlocking<Unit> {
        val favorites: FavoriteRepository = mock()
        val movie = movie().let { it.copy(variants = listOf(version(it.id), version(it.id + 1))) }
        whenever(favorites.isFavorite(movie.providerId, movie.id + 1, ContentType.MOVIE)).thenReturn(true)
        val viewModel = createViewModel(movie = movie, favoriteRepository = favorites)

        try {
            withTimeout(5_000L) { viewModel.uiState.first { it.movie?.isFavorite == true } }
            viewModel.toggleFavorite()
            withTimeout(5_000L) { viewModel.uiState.first { it.movie?.isFavorite == false } }

            verify(favorites).removeFavorite(movie.providerId, movie.id, ContentType.MOVIE)
            verify(favorites).removeFavorite(movie.providerId, movie.id + 1, ContentType.MOVIE)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `a version that fails to load is reported and not remembered`() = runBlocking {
        val preferences: PreferencesRepository = mock()
        val movie = movie().copy(logicalGroupId = "group")
        val viewModel = createViewModel(
            movie = movie,
            preferencesRepository = preferences,
            failingVariantId = movie.id + 1,
        )

        try {
            withTimeout(5_000L) { viewModel.uiState.first { it.movie != null } }
            val event = async(start = CoroutineStart.UNDISPATCHED) { viewModel.uiEvents.first() }
            viewModel.selectMovieVariant(movie.id + 1)

            assertThat(withTimeout(5_000L) { event.await() })
                .isEqualTo(CatalogUiEvent.ShowMessage(CatalogMessage.MovieVariantLoadFailed))
            assertThat(viewModel.uiState.value.movie?.id).isEqualTo(movie.id)
            assertThat(org.mockito.kotlin.mockingDetails(preferences).invocations.map { it.method.name }.distinct())
                .containsExactly("isIncognitoMode")
            Unit
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    private fun version(id: Long) = VodMovieVariant(
        rawMovieId = id,
        name = "Movie",
        streamUrl = "https://example.test/$id.mp4",
        streamId = id,
        containerExtension = "mp4",
        releaseDate = null,
        year = null,
        durationSeconds = 0,
        rating = 0f,
        addedAt = 0L,
        qualityScore = 0,
        recencyScore = 0L,
        reliabilityScore = 0,
        label = "$id",
    )

    @Test
    fun `marking a half watched movie takes Resume away and unmarking starts it over`() = runBlocking {
        val repository: PlaybackHistoryRepository = mock()
        val movie = movie().copy(durationSeconds = 6_000)
        val viewModel = createViewModel(movie = movie, playbackHistoryRepository = repository)
        var row: com.streamvault.domain.model.PlaybackHistory? = null
        whenever(repository.getPlaybackHistory(any(), any(), any(), anyOrNull(), anyOrNull(), anyOrNull())).thenAnswer { row }
        whenever(repository.setWatched(any(), any())).thenAnswer { call ->
            row = call.getArgument<List<com.streamvault.domain.model.PlaybackHistory>>(0).first()
                .copy(watchedStatus = com.streamvault.domain.model.PlaybackWatchedStatus.COMPLETED_MANUAL)
                .takeIf { call.getArgument(1) }
            Result.success(Unit)
        }
        try {
            withTimeout(5_000L) { viewModel.uiState.first { it.movie != null } }
            viewModel.toggleWatched()
            val marked = withTimeout(5_000L) { viewModel.uiState.first { it.isWatched } }
            assertThat(marked.hasResume).isFalse()
            viewModel.toggleWatched()
            val unmarked = withTimeout(5_000L) { viewModel.uiState.first { !it.isWatched } }
            assertThat(unmarked.hasResume).isFalse()
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    private suspend fun createViewModel(
        movie: Movie = movie(),
        streamInfo: StreamInfo = StreamInfo(url = "https://example.test/movie.m3u8"),
        castPort: FakeCatalogCastPort = FakeCatalogCastPort(),
        traktFavorites: TraktFavorites = com.streamvault.feature.catalog.presentation.NoopTraktFavorites(),
        traktRatings: TraktRatings = com.streamvault.feature.catalog.presentation.NoopTraktRatings(),
        vodCopies: List<com.streamvault.domain.model.VodCopy> = emptyList(),
        failFirstLoad: Boolean = false,
        favoriteRepository: FavoriteRepository = mock(),
        preferencesRepository: PreferencesRepository = mock(),
        failingVariantId: Long? = null,
        playbackHistoryRepository: PlaybackHistoryRepository = mock(),
    ): MovieDetailViewModel {
        val provider = Provider(
            id = movie.providerId,
            name = "Provider",
            type = ProviderType.XTREAM_CODES,
            serverUrl = "https://provider.test"
        )
        val movieRepository: MovieRepository = mock()
        val providerRepository: ProviderRepository = mock()
        val externalRatingsRepository: ExternalRatingsRepository = mock()

        whenever(movieRepository.getMovie(movie.id)).thenReturn(movie)
        whenever(movieRepository.getMovieDetails(eq(provider.id), eq(movie.id), anyOrNull()))
            .thenReturn(
                if (failFirstLoad) Result.error("offline") else Result.success(movie),
                Result.success(movie),
            )
        failingVariantId?.let {
            whenever(movieRepository.getMovieDetails(eq(provider.id), eq(it), anyOrNull()))
                .thenReturn(Result.error("offline"))
        }
        whenever(movieRepository.getRelatedContent(eq(provider.id), eq(movie.id), any()))
            .thenReturn(flowOf(emptyList()))
        whenever(movieRepository.getStreamInfo(any()))
            .thenReturn(Result.success(streamInfo))
        whenever(providerRepository.getActiveProvider()).thenReturn(flowOf(provider))
        whenever(
            playbackHistoryRepository.getPlaybackHistory(
                contentId = eq(movie.id),
                contentType = any(),
                providerId = eq(provider.id),
                seriesId = anyOrNull(),
                seasonNumber = anyOrNull(),
                episodeNumber = anyOrNull()
            )
        ).thenReturn(null)
        whenever(playbackHistoryRepository.getRecentlyWatchedByProvider(any(), any())).thenReturn(history)
        whenever(favoriteRepository.isFavorite(eq(provider.id), eq(movie.id), any()))
            .thenReturn(false)
        whenever(externalRatingsRepository.getRatings(any()))
            .thenReturn(Result.success(ExternalRatings.unavailable()))

        whenever(preferencesRepository.isIncognitoMode).thenReturn(kotlinx.coroutines.flow.flowOf(false))
        return MovieDetailViewModel(
            savedStateHandle = SavedStateHandle(mapOf("movieId" to movie.id)),
            movieRepository = movieRepository,
            providerRepository = providerRepository,
            playbackHistoryRepository = playbackHistoryRepository,
            externalRatingsRepository = externalRatingsRepository,
            favoriteRepository = favoriteRepository,
            preferencesRepository = preferencesRepository,
            streamPreparer = object : CatalogStreamPreparer {
                override suspend fun prepare(streamInfo: StreamInfo): Result<StreamInfo> =
                    Result.success(streamInfo)
            },
            downloadManager = mock<DownloadManager>(),
            downloadStarter = object : com.streamvault.feature.catalog.api.CatalogDownloadStarter {
                override fun startDownload(downloadId: String) = Unit
            },
            castPort = castPort,
            traktWatchlist = com.streamvault.feature.catalog.presentation.NoopTraktWatchlist(),
            traktFavorites = traktFavorites,
            traktRatings = traktRatings,
            vodCopyRepository = object : com.streamvault.domain.repository.VodCopyRepository {
                override suspend fun otherMovieCopies(movie: com.streamvault.domain.model.Movie) = vodCopies
                override suspend fun otherSeriesCopies(series: com.streamvault.domain.model.Series) = emptyList<com.streamvault.domain.model.VodCopy>()
            },
            vodParentalAccess = com.streamvault.feature.catalog.presentation.vod.VodParentalAccess(mock(), mock(), mock(), mock(), mock()),
            setWatchedState = com.streamvault.domain.usecase.SetWatchedState(playbackHistoryRepository)
        )
    }

    private class RecordingTraktFavorites : TraktFavorites {
        val writes = mutableListOf<Pair<TraktFavoriteIdentity, Boolean>>()
        val completed = CompletableDeferred<Unit>()

        override suspend fun setFavorited(identity: TraktFavoriteIdentity, favorited: Boolean): TraktFavoriteActionResult {
            writes += identity to favorited
            completed.complete(Unit)
            return TraktFavoriteActionResult.Success
        }
    }

    private class FakeCatalogCastPort(
        var result: CatalogCastStartResult = CatalogCastStartResult.Started
    ) : CatalogCastPort {
        private val mutablePlaybackEvents = MutableSharedFlow<CatalogCastPlaybackEvent>(extraBufferCapacity = 8)
        override val playbackEvents: SharedFlow<CatalogCastPlaybackEvent> = mutablePlaybackEvents.asSharedFlow()
        var lastRequest: CatalogCastRequest? = null

        override suspend fun startCasting(request: CatalogCastRequest): CatalogCastStartResult {
            lastRequest = request
            startCount += 1
            return result
        }

        var startCount: Int = 0

        suspend fun emit(event: CatalogCastPlaybackEvent) {
            mutablePlaybackEvents.emit(event)
        }
    }

    private class RecordingTraktRatings : TraktRatings {
        private val mutableState = kotlinx.coroutines.flow.MutableStateFlow(TraktRatingsState())
        override val state = mutableState.asStateFlow()
        val writes = mutableListOf<Pair<TraktRatingIdentity, Int>>()
        override suspend fun refresh(type: TraktRatingType, force: Boolean) = TraktRatingRefreshResult.Success(0)
        override suspend fun setRating(identity: TraktRatingIdentity, rating: Int): TraktRatingActionResult {
            writes += identity to rating
            mutableState.value = mutableState.value.copy(ratings = mutableState.value.ratings + (identity to rating))
            return TraktRatingActionResult.Success
        }
    }

    private companion object {
        fun movie(watchProgress: Long = 0L) = Movie(
            id = 10L,
            name = "Movie",
            providerId = 1L,
            posterUrl = "https://example.test/poster.jpg",
            watchProgress = watchProgress
        )
    }
}
