package com.streamvault.feature.catalog.presentation.movies

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadRequest
import com.streamvault.domain.model.DownloadStatus
import com.streamvault.domain.model.ExternalRatings
import com.streamvault.domain.model.ExternalRatingsLookup
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.MovieDetailPresentationHint
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.VodCopy
import com.streamvault.domain.model.Result
import com.streamvault.domain.playback.isPlaybackComplete
import com.streamvault.domain.repository.DownloadManager
import com.streamvault.domain.repository.ExternalRatingsRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.VodCopyRepository
import com.streamvault.domain.usecase.ParentalPinRejection
import com.streamvault.domain.usecase.parentalPinRejection
import com.streamvault.feature.catalog.presentation.vod.VodParentalAccess
import com.streamvault.domain.trakt.TraktFavoriteActionResult
import com.streamvault.domain.trakt.TraktFavoriteFailure
import com.streamvault.domain.trakt.TraktFavoriteIdentity
import com.streamvault.domain.trakt.TraktFavoriteType
import com.streamvault.domain.trakt.TraktFavorites
import com.streamvault.domain.trakt.TraktRatingActionResult
import com.streamvault.domain.trakt.TraktRatingIdentity
import com.streamvault.domain.trakt.TraktRatingType
import com.streamvault.domain.trakt.TraktRatings
import com.streamvault.domain.trakt.TraktWatchlist
import com.streamvault.domain.trakt.TraktWatchlistActionResult
import com.streamvault.domain.trakt.TraktWatchlistFailure
import com.streamvault.domain.trakt.TraktWatchlistIdentity
import com.streamvault.domain.trakt.TraktWatchlistType
import com.streamvault.domain.usecase.SetWatchedState
import com.streamvault.domain.usecase.isPlaybackFinished
import com.streamvault.domain.util.StreamEntryUrlPolicy
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.api.CatalogCastPlaybackEvent
import com.streamvault.feature.catalog.api.CatalogCastPort
import com.streamvault.feature.catalog.api.CatalogCastRequest
import com.streamvault.feature.catalog.api.CatalogCastStartResult
import com.streamvault.feature.catalog.api.CatalogDownloadStarter
import com.streamvault.feature.catalog.api.CatalogMessage
import com.streamvault.feature.catalog.api.CatalogStreamPreparer
import com.streamvault.feature.catalog.api.CatalogUiEvent
import com.streamvault.feature.catalog.navigation.CatalogRoutePatterns
import com.streamvault.feature.catalog.presentation.vod.isAnyVodFavorite
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class MovieDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val movieRepository: MovieRepository,
    private val providerRepository: ProviderRepository,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val externalRatingsRepository: ExternalRatingsRepository,
    private val favoriteRepository: FavoriteRepository,
    private val preferencesRepository: PreferencesRepository,
    private val streamPreparer: CatalogStreamPreparer,
    private val downloadManager: DownloadManager,
    private val downloadStarter: CatalogDownloadStarter,
    private val castPort: CatalogCastPort,
    private val traktWatchlist: TraktWatchlist,
    private val traktFavorites: TraktFavorites,
    private val traktRatings: TraktRatings,
    private val vodCopyRepository: VodCopyRepository,
    private val vodParentalAccess: VodParentalAccess,
    private val setWatchedState: SetWatchedState,
) : ViewModel() {

    private val movieId: Long = checkNotNull(
        savedStateHandle.get<Long>("movieId")
            ?: savedStateHandle.get<String>("movieId")?.toLongOrNull()
    )
    private val knownPresentationHint: MovieDetailPresentationHint? =
        savedStateHandle[CatalogRoutePatterns.MOVIE_DETAIL_PRESENTATION_HINT_KEY]

    private val _uiState = MutableStateFlow(MovieDetailUiState())
    val uiState: StateFlow<MovieDetailUiState> = _uiState.asStateFlow()

    private val _uiEvents = MutableSharedFlow<CatalogUiEvent>()
    val uiEvents: SharedFlow<CatalogUiEvent> = _uiEvents.asSharedFlow()
    val castEvents: SharedFlow<CatalogUiEvent> = uiEvents

    /** Incognito saves nothing, so the page then offers no marking. */
    val isIncognito: StateFlow<Boolean> = preferencesRepository.isIncognitoMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private var castPlaybackReportMode = CastPlaybackReportMode.NONE
    /** Title this page sent to the receiver; null once another screen's cast replaced it. */
    private var pageCastTitle: String? = null
    private var alsoOnJob: kotlinx.coroutines.Job? = null
    private var historyJob: kotlinx.coroutines.Job? = null
    private var watchedJob: kotlinx.coroutines.Job? = null

    init {
        observeCastPlaybackEvents()
        observeTraktWatchlist()
        observeTraktRatings()
        loadMovieDetails()
    }

    private fun observeTraktWatchlist() {
        viewModelScope.launch {
            traktWatchlist.state.collect { watchlistState ->
                _uiState.update { current ->
                    val identity = current.movie?.tmdbId?.takeIf { it > 0L }
                        ?.let { TraktWatchlistIdentity(TraktWatchlistType.MOVIE, it) }
                    current.copy(
                        traktWatchlistConnected = watchlistState.connected,
                        traktWatchlistLoaded = watchlistState.loaded,
                        traktWatchlisted = watchlistState.loaded && identity?.let(watchlistState::contains) == true,
                        traktWatchlistBusy = watchlistState.isRefreshing ||
                            (identity != null && identity in watchlistState.updating),
                        traktWatchlistFailure = watchlistState.failure,
                    )
                }
            }
        }
    }

    private fun refreshTraktWatchlist() {
        if (_uiState.value.movie?.tmdbId?.let { it > 0L } != true) return
        viewModelScope.launch { traktWatchlist.refresh() }
    }

    private fun observeTraktRatings() {
        viewModelScope.launch {
            traktRatings.state.collect { ratingsState ->
                _uiState.update { current ->
                    val identity = current.movie?.tmdbId?.takeIf { it > 0L }
                        ?.let { TraktRatingIdentity(TraktRatingType.MOVIE, it) }
                    current.copy(
                        traktUserRating = identity?.let(ratingsState::rating),
                        traktRatingBusy = ratingsState.refreshing.contains(TraktRatingType.MOVIE) ||
                            (identity != null && identity in ratingsState.updating),
                    )
                }
            }
        }
    }

    private fun refreshTraktRatings() {
        _uiState.value.movie?.tmdbId?.takeIf { it > 0L } ?: return
        viewModelScope.launch { traktRatings.refresh(TraktRatingType.MOVIE) }
    }

    fun toggleTraktWatchlist() {
        val movie = _uiState.value.movie ?: return
        val tmdbId = movie.tmdbId?.takeIf { it > 0L } ?: return
        val identity = TraktWatchlistIdentity(TraktWatchlistType.MOVIE, tmdbId)
        viewModelScope.launch {
            val result = traktWatchlist.setWatchlisted(identity, !_uiState.value.traktWatchlisted)
            if (result is TraktWatchlistActionResult.Failure) {
                _uiEvents.emit(CatalogUiEvent.ShowMessage(
                    if (result.reason == TraktWatchlistFailure.LIMIT_REACHED) CatalogMessage.TraktLimitReached
                    else CatalogMessage.TraktWatchlistFailed,
                ))
            }
        }
    }

    private fun loadMovieDetails() {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isLoading = true, error = null, errorResId = null) }

                // Derive the provider from the movie's own row so detail/history remain
                // correct even when the globally active provider differs from the opened movie.
                val movieRow = movieRepository.getMovie(movieId)
                val effectiveProviderId = movieRow?.providerId?.takeIf { it > 0L }
                    ?: providerRepository.getActiveProvider().first()?.id
                    ?: run {
                        _uiState.update { it.copy(isLoading = false, errorResId = R.string.detail_error_no_provider) }
                        return@launch
                    }

                when (val result = movieRepository.getMovieDetails(effectiveProviderId, movieId, knownPresentationHint)) {
                    is Result.Success -> {
                        applyLoadedMovie(effectiveProviderId, result.data)
                        loadExternalRatings(result.data)
                        loadRelatedContent(effectiveProviderId)
                    }
                    is Result.Error -> _uiState.update {
                        it.copy(isLoading = false, error = result.message)
                    }
                    is Result.Loading -> _uiState.update {
                        it.copy(isLoading = true)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = e.message,
                        errorResId = if (e.message == null) R.string.movie_detail_load_failed else null
                    )
                }
            }
        }
    }

    fun retry() {
        if (_uiState.value.isLoading) return
        loadMovieDetails()
    }

    fun selectMovieVariant(rawMovieId: Long) {
        val currentMovie = _uiState.value.movie ?: return
        if (rawMovieId <= 0L || rawMovieId == currentMovie.id) return
        viewModelScope.launch {
            when (val result = movieRepository.getMovieDetails(currentMovie.providerId, rawMovieId, knownPresentationHint)) {
                is Result.Success -> {
                    // Remembered only once it loads, so a broken version is not preselected next time.
                    currentMovie.logicalGroupId?.takeIf { it.isNotBlank() }?.let { logicalGroupId ->
                        preferencesRepository.setPreferredVodVariant(currentMovie.providerId, logicalGroupId, rawMovieId)
                    }
                    applyLoadedMovie(currentMovie.providerId, result.data)
                    loadExternalRatings(result.data)
                }
                // The page stays on the current version, which has no place for an error text.
                is Result.Error -> _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.MovieVariantLoadFailed))
                Result.Loading -> Unit
            }
        }
    }

    suspend fun requiresPin(movie: Movie): Boolean = vodParentalAccess.requiresPin(movie)

    /** A copy from another provider has its own category and lock. */
    suspend fun requiresPin(copy: VodCopy): Boolean = vodParentalAccess.requiresPinForMovie(copy.contentId)

    suspend fun verifyPin(pin: String): Boolean = preferencesRepository.verifyParentalPin(pin)

    /** Why the last PIN was rejected: no PIN set, a lockout, or a wrong PIN. */
    suspend fun explainRejectedPin(): ParentalPinRejection = parentalPinRejection(
        hasParentalPin = preferencesRepository.hasParentalPin.first(),
        lockoutRemainingMs = preferencesRepository.parentalPinLockoutRemainingMs()
    )

    /** Another version of the movie on screen can sit in another category. */
    suspend fun versionRequiresPin(rawMovieId: Long): Boolean =
        rawMovieId != _uiState.value.movie?.id && vodParentalAccess.requiresPinForMovie(rawMovieId)

    fun toggleFavorite() {
        val movie = _uiState.value.movie ?: return
        viewModelScope.launch {
            val newState = !movie.isFavorite
            if (newState) {
                if (favoriteRepository.addFavorite(movie.providerId, movie.id, ContentType.MOVIE) is Result.Error) {
                    _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.FavoriteAddFailed))
                    return@launch
                }
            } else {
                // The favorite may be on another version than the one shown.
                movie.versionIds().forEach { id ->
                    favoriteRepository.removeFavorite(movie.providerId, id, ContentType.MOVIE)
                }
            }
            _uiState.update { it.copy(movie = movie.copy(isFavorite = newState)) }
            movie.tmdbId?.takeIf { it > 0L }?.let { tmdbId ->
                when (val result = traktFavorites.setFavorited(
                    TraktFavoriteIdentity(TraktFavoriteType.MOVIE, tmdbId), newState,
                )) {
                    TraktFavoriteActionResult.Success -> Unit
                    is TraktFavoriteActionResult.Failure -> if (result.reason != TraktFavoriteFailure.DISCONNECTED &&
                        result.reason != TraktFavoriteFailure.INCOGNITO) {
                        _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.TraktFavoriteSyncFailed))
                    }
                }
            }
        }
    }

    fun rateOnTrakt(rating: Int) {
        val movie = _uiState.value.movie ?: return
        val tmdbId = movie.tmdbId?.takeIf { it > 0L } ?: return
        if (rating !in 1..10 || _uiState.value.traktRatingBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(traktRatingBusy = true) }
            try {
                when (traktRatings.setRating(TraktRatingIdentity(TraktRatingType.MOVIE, tmdbId), rating)) {
                    TraktRatingActionResult.Success -> {
                        _uiState.update { it.copy(traktUserRating = rating) }
                        _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.TraktRatingSaved))
                    }
                    is TraktRatingActionResult.Failure ->
                        _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.TraktRatingFailed))
                }
            } finally {
                _uiState.update { it.copy(traktRatingBusy = false) }
            }
        }
    }

    suspend fun resolveCopyStreamUrl(): Result<String> {
        val movie = _uiState.value.movie ?: return Result.error("Could not resolve stream URL")
        val streamInfo = when (val result = movieRepository.getStreamInfo(movie)) {
            is Result.Success -> result.data
            is Result.Error -> return Result.error(result.message, result.exception)
            Result.Loading -> return Result.error("Could not resolve stream URL")
        }
        return when (val prepared = streamPreparer.prepare(streamInfo)) {
            is Result.Success -> prepared.data.url.trim().takeIf { it.isNotBlank() }
                ?.let { Result.success(it) }
                ?: Result.error("Could not resolve stream URL")
            is Result.Error -> Result.error(prepared.message, prepared.exception)
            Result.Loading -> Result.error("Could not resolve stream URL")
        }
    }

    fun downloadMovie() {
        val movie = _uiState.value.movie ?: return
        viewModelScope.launch {
            val resolvedUrl = resolveCopyStreamUrl()
            when (resolvedUrl) {
                is Result.Success -> {
                    if (StreamEntryUrlPolicy.isPlaylistManifestUrl(resolvedUrl.data)) {
                        _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.DownloadStreamOnly))
                        return@launch
                    }
                    val request = DownloadRequest(
                        providerId = movie.providerId,
                        contentType = DownloadContentType.MOVIE,
                        contentId = movie.id,
                        contentName = movie.name,
                        streamUrl = resolvedUrl.data,
                        sourceStreamUrl = movie.streamUrl,
                        sourceStreamId = movie.streamId.takeIf { it > 0L },
                        containerExtension = movie.containerExtension,
                        posterUrl = movie.posterUrl
                    )
                    val result = downloadManager.enqueueDownload(request)
                    when (result) {
                        is Result.Success -> {
                            // A finished download needs no host; a waiting one may.
                            if (result.data.status != DownloadStatus.COMPLETED) {
                                downloadStarter.startDownload(result.data.id)
                            }
                            val message = if (result.data.alreadyListed) {
                                CatalogMessage.DownloadAlreadyListed
                            } else {
                                CatalogMessage.DownloadStarted
                            }
                            _uiEvents.emit(CatalogUiEvent.ShowMessage(message))
                        }
                        is Result.Error ->
                            _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.DownloadFailed))
                        Result.Loading -> Unit
                    }
                }
                is Result.Error ->
                    _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.DownloadUrlUnavailable))
                Result.Loading -> Unit
            }
        }
    }

    fun castMovie() {
        val state = _uiState.value
        if (state.isCasting) return
        val movie = state.movie ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isCasting = true) }
            castPlaybackReportMode = CastPlaybackReportMode.NONE
            var keepCastingPending = false
            try {
                val streamInfo = when (val result = movieRepository.getStreamInfo(movie)) {
                    is Result.Success -> result.data
                    is Result.Error -> {
                        _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.CastItemUnavailable))
                        return@launch
                    }
                    Result.Loading -> {
                        _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.CastItemUnavailable))
                        return@launch
                    }
                }
                val request = CatalogCastRequest(
                    streamInfo = streamInfo,
                    title = movie.name,
                    subtitle = movie.genre,
                    artworkUrl = movie.posterUrl ?: movie.backdropUrl,
                    startPositionMs = state.resumePositionMs,
                    progressItem = PlaybackHistory(
                        contentId = movie.id,
                        contentType = ContentType.MOVIE,
                        providerId = movie.providerId,
                        title = movie.name,
                        posterUrl = movie.posterUrl,
                        streamUrl = movie.streamUrl,
                        totalDurationMs = movie.durationSeconds * 1_000L
                    )
                )
                pageCastTitle = request.title
                keepCastingPending = emitCastResult(castPort.startCasting(request))
            } finally {
                if (!keepCastingPending) {
                    _uiState.update { it.copy(isCasting = false) }
                }
            }
        }
    }

    private fun observeCastPlaybackEvents() {
        viewModelScope.launch {
            castPort.playbackEvents.collect { event ->
                handleCastPlaybackEvent(event)
            }
        }
    }

    private suspend fun handleCastPlaybackEvent(event: CatalogCastPlaybackEvent) {
        if (event is CatalogCastPlaybackEvent.Stopped) {
            // Comes long after the load, so only the title tells whether it is about this page's cast.
            if (event.title != null && event.title == pageCastTitle) {
                _uiEvents.emit(CatalogUiEvent.ShowMessage(event.message))
            }
            return
        }
        val eventTitle = (event as? CatalogCastPlaybackEvent.Finished)?.title
        if (eventTitle != null && eventTitle != pageCastTitle) {
            pageCastTitle = null
            if (castPlaybackReportMode != CastPlaybackReportMode.NONE) {
                castPlaybackReportMode = CastPlaybackReportMode.NONE
                _uiState.update { it.copy(isCasting = false) }
            }
            return
        }
        val reportMode = castPlaybackReportMode
        if (reportMode == CastPlaybackReportMode.NONE) return
        if (event is CatalogCastPlaybackEvent.RouteSelectionCancelled) {
            castPlaybackReportMode = CastPlaybackReportMode.NONE
            _uiState.update { it.copy(isCasting = false) }
            return
        }
        // "Casting" was already shown; a success that says more, such as failed audio conversion, was not.
        val isKnownSuccess = event is CatalogCastPlaybackEvent.Finished && event.succeeded &&
            event.message == CatalogMessage.CastStarted
        if (isKnownSuccess && reportMode == CastPlaybackReportMode.FAILURES_ONLY) {
            castPlaybackReportMode = CastPlaybackReportMode.NONE
            _uiState.update { it.copy(isCasting = false) }
            return
        }
        castPlaybackReportMode = CastPlaybackReportMode.NONE
        _uiState.update { it.copy(isCasting = false) }
        val finished = event as? CatalogCastPlaybackEvent.Finished ?: return
        _uiEvents.emit(CatalogUiEvent.ShowMessage(finished.message))
    }

    private suspend fun emitCastResult(result: CatalogCastStartResult): Boolean {
        _uiEvents.emit(
            when (result) {
                CatalogCastStartResult.Started -> {
                    castPlaybackReportMode = CastPlaybackReportMode.FAILURES_ONLY
                    CatalogUiEvent.ShowMessage(CatalogMessage.CastStarted)
                }
                CatalogCastStartResult.RouteSelectionRequired -> {
                    castPlaybackReportMode = CastPlaybackReportMode.SUCCESS_AND_FAILURE
                    CatalogUiEvent.OpenCastRouteChooser
                }
                CatalogCastStartResult.Unavailable -> CatalogUiEvent.ShowMessage(CatalogMessage.CastUnavailable)
                is CatalogCastStartResult.Unsupported -> CatalogUiEvent.ShowMessage(result.message)
            }
        )
        return result == CatalogCastStartResult.Started || result == CatalogCastStartResult.RouteSelectionRequired
    }

    private fun loadExternalRatings(movie: Movie) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingExternalRatings = true) }
            val ratingsResult = externalRatingsRepository.getRatings(
                ExternalRatingsLookup(
                    contentType = ContentType.MOVIE,
                    title = movie.name,
                    releaseYear = movie.year ?: movie.releaseDate,
                    tmdbId = movie.tmdbId
                )
            )
            _uiState.update { currentState ->
                when (ratingsResult) {
                    is Result.Success -> currentState.copy(
                        isLoadingExternalRatings = false,
                        externalRatings = ratingsResult.data
                    )
                    is Result.Error -> currentState.copy(
                        isLoadingExternalRatings = false,
                        externalRatings = ExternalRatings.unavailable()
                    )
                    is Result.Loading -> currentState
                }
            }
        }
    }

    private fun loadRelatedContent(providerId: Long) {
        viewModelScope.launch {
            val related = vodParentalAccess.listable(
                movieRepository.getRelatedContent(providerId, movieId, limit = 10).first()
            )
            _uiState.update { it.copy(relatedContent = related) }
        }
    }

    private suspend fun applyLoadedMovie(providerId: Long, movie: Movie) {
        val playbackHistory = playbackHistoryRepository.getPlaybackHistory(
            contentId = movie.id,
            contentType = ContentType.MOVIE,
            providerId = providerId
        )
        val isFavorite = isAnyVodFavorite(providerId, movie.versionIds(), ContentType.MOVIE, favoriteRepository)
        val resumePositionMs = movieResumePositionMs(movie, playbackHistory, fallbackProgressMs = movie.watchProgress)
        _uiState.update {
            it.copy(
                isLoading = false,
                movie = movie.copy(isFavorite = isFavorite),
                error = null,
                hasResume = resumePositionMs > 0L,
                resumePositionMs = resumePositionMs,
                isWatched = isMovieWatched(movie, playbackHistory)
            )
        }
        observePlaybackHistory(providerId, movie.id)
        refreshTraktWatchlist()
        refreshTraktRatings()
        loadAlsoOn(movie.copy(isFavorite = isFavorite))
    }

    /**
     * Keeps Resume and the progress marks current: the page stays alive behind the player, and the
     * player can write its last position after the page is already visible again.
     */
    private fun observePlaybackHistory(providerId: Long, contentId: Long) {
        historyJob?.cancel()
        historyJob = viewModelScope.launch {
            var seen = false
            playbackHistoryRepository.getRecentlyWatchedByProvider(providerId, HISTORY_WINDOW)
                .map { rows -> rows.firstOrNull { it.contentType == ContentType.MOVIE && it.contentId == contentId } }
                .distinctUntilChanged()
                .collect { row ->
                    // A row that disappears was removed, or only left the recent window: ask for this title.
                    val history = row ?: if (seen) {
                        playbackHistoryRepository.getPlaybackHistory(contentId, ContentType.MOVIE, providerId)
                    } else {
                        return@collect
                    }
                    seen = true
                    applyPlaybackHistory(contentId, history)
                }
        }
    }

    private fun applyPlaybackHistory(contentId: Long, history: PlaybackHistory?) {
        _uiState.update { state ->
            val movie = state.movie?.takeIf { it.id == contentId } ?: return@update state
            val updated = movie.copy(
                watchProgress = history?.resumePositionMs ?: 0L,
                lastWatchedAt = history?.lastWatchedAt ?: 0L
            )
            val resumePositionMs = movieResumePositionMs(updated, history, fallbackProgressMs = 0L)
            state.copy(
                movie = updated,
                hasResume = resumePositionMs > 0L,
                resumePositionMs = resumePositionMs,
                isWatched = isMovieWatched(updated, history)
            )
        }
    }

    fun toggleWatched() {
        val state = _uiState.value
        val movie = state.movie ?: return
        if (watchedJob?.isActive == true) return
        watchedJob = viewModelScope.launch {
            val result = if (state.isWatched) {
                setWatchedState.markMovieUnwatched(movie, movie.versionIds())
            } else {
                setWatchedState.markMovieWatched(movie)
            }
            if (result is Result.Error) {
                _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.WatchedChangeFailed))
                return@launch
            }
            // The page only follows the most recent rows; an old one can be gone without a sign.
            val history = try {
                playbackHistoryRepository.getPlaybackHistory(movie.id, ContentType.MOVIE, movie.providerId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
            applyPlaybackHistory(movie.id, history)
        }
    }

    /** Other members of the active combined source that hold this title; empty when none or not combined. */
    private fun loadAlsoOn(movie: Movie) {
        alsoOnJob?.cancel()
        alsoOnJob = viewModelScope.launch {
            val copies = try {
                vodCopyRepository.otherMovieCopies(movie)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            _uiState.update { it.copy(alsoOn = copies) }
        }
    }
}

private const val HISTORY_WINDOW = 100

/** The row on screen and every other version grouped with it. */
private fun Movie.versionIds(): List<Long> = (listOf(id) + variants.map { it.rawMovieId }).distinct()

/** History decides; without a row, the position stored with the movie does. */
internal fun isMovieWatched(movie: Movie, history: PlaybackHistory?): Boolean =
    history?.isPlaybackFinished() ?: isPlaybackComplete(movie.watchProgress, movie.durationSeconds * 1000L)

/** Where Resume starts, or 0 when there is nothing to resume (barely started or finished). */
internal fun movieResumePositionMs(movie: Movie, history: PlaybackHistory?, fallbackProgressMs: Long): Long {
    val positionMs = history?.resumePositionMs ?: fallbackProgressMs
    val durationMs = history?.totalDurationMs?.takeIf { it > 0L }
        ?: movie.durationSeconds.takeIf { it > 0 }?.times(1000L)
        ?: 0L
    if (history?.isPlaybackFinished() == true) return 0L
    return positionMs.takeIf { it > 5000L && !isPlaybackComplete(progressMs = it, totalDurationMs = durationMs) } ?: 0L
}

data class MovieDetailUiState(
    val isLoading: Boolean = false,
    val movie: Movie? = null,
    val error: String? = null,
    @StringRes val errorResId: Int? = null,
    val hasResume: Boolean = false,
    val resumePositionMs: Long = 0L,
    val isWatched: Boolean = false,
    val isCasting: Boolean = false,
    val isLoadingExternalRatings: Boolean = false,
    val externalRatings: ExternalRatings = ExternalRatings.unavailable(),
    val relatedContent: List<Movie> = emptyList(),
    val alsoOn: List<VodCopy> = emptyList(),
    val traktWatchlistConnected: Boolean = false,
    val traktWatchlistLoaded: Boolean = false,
    val traktWatchlisted: Boolean = false,
    val traktWatchlistBusy: Boolean = false,
    val traktWatchlistFailure: TraktWatchlistFailure? = null,
    val traktUserRating: Int? = null,
    val traktRatingBusy: Boolean = false,
)

private enum class CastPlaybackReportMode {
    NONE,
    FAILURES_ONLY,
    SUCCESS_AND_FAILURE
}
