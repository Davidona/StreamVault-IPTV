package com.streamvault.feature.catalog.presentation.series

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.DownloadContentType
import com.streamvault.domain.model.DownloadRequest
import com.streamvault.domain.model.DownloadStatus
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.titleOrCode
import com.streamvault.domain.model.ExternalRatings
import com.streamvault.domain.model.ExternalRatingsLookup
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.Season
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.SeriesDetailPresentationHint
import com.streamvault.domain.model.VodCopy
import com.streamvault.domain.model.VodSeriesVariant
import com.streamvault.domain.repository.DownloadManager
import com.streamvault.domain.repository.ExternalRatingsRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.SeriesDetailsUnavailableException
import com.streamvault.domain.repository.SeriesRepository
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
import com.streamvault.domain.trakt.TraktHistorySync
import com.streamvault.domain.trakt.TraktShowLookup
import com.streamvault.domain.trakt.traktShowSearchTerm
import com.streamvault.domain.trakt.TraktWatchlistState
import com.streamvault.domain.trakt.TraktRatingsState
import com.streamvault.domain.trakt.TraktWatchlistActionResult
import com.streamvault.domain.trakt.TraktWatchlistFailure
import com.streamvault.domain.trakt.TraktWatchlistIdentity
import com.streamvault.domain.trakt.TraktWatchlistType
import com.streamvault.domain.usecase.SetWatchedState
import com.streamvault.domain.usecase.isMarkedByHand
import com.streamvault.domain.util.isPlaybackComplete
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
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

@HiltViewModel
class SeriesDetailViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    savedStateHandle: SavedStateHandle,
    private val seriesRepository: SeriesRepository,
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
    private val traktShowLookup: TraktShowLookup,
    private val traktHistorySync: TraktHistorySync,
    private val vodCopyRepository: VodCopyRepository,
    private val vodParentalAccess: VodParentalAccess,
    private val setWatchedState: SetWatchedState,
) : ViewModel() {

    private val seriesId: Long = checkNotNull(
        savedStateHandle.get<Long>("seriesId")
            ?: savedStateHandle.get<String>("seriesId")?.toLongOrNull()
    )
    private val knownPresentationHint: SeriesDetailPresentationHint? =
        savedStateHandle[CatalogRoutePatterns.SERIES_DETAIL_PRESENTATION_HINT_KEY]

    private val _uiState = MutableStateFlow(SeriesDetailUiState())
    val uiState: StateFlow<SeriesDetailUiState> = _uiState.asStateFlow()

    private val _uiEvents = MutableSharedFlow<CatalogUiEvent>()
    val uiEvents: SharedFlow<CatalogUiEvent> = _uiEvents.asSharedFlow()
    val castEvents: SharedFlow<CatalogUiEvent> = uiEvents

    /** Incognito saves nothing, so the page then offers no marking. */
    val isIncognito: StateFlow<Boolean> = preferencesRepository.isIncognitoMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private var castPlaybackReportMode = CastPlaybackReportMode.NONE
    /** Title this page sent to the receiver; null once another screen's cast replaced it. */
    private var pageCastTitle: String? = null

    private var providerDetailJob: Job? = null
    private var traktLookupJob: Job? = null
    private var traktLookupSeriesId: Long? = null
    private var traktHistoryJob: Job? = null
    /** The viewer chose the season on screen, so marks arriving from Trakt must not move it. */
    private var seasonPicked = false
    private var watchedJob: Job? = null
    private var unwatchedCountJob: Job? = null
    private var episodeHistory: Map<Long, PlaybackHistory> = emptyMap()
    private var activeProviderId: Long? = null
    private var groupedEpisodesJob: Job? = null
    private var alsoOnJob: Job? = null
    private var historyJob: Job? = null
    /** Latest stored history per episode id; a null value means the row was removed. */
    private val historyRows = mutableMapOf<Long, PlaybackHistory?>()
    private var countsGroupedEpisodes = false
    private val detailsByVersion = mutableMapOf<Long, Series>()

    init {
        observeCastPlaybackEvents()
        observeTraktWatchlist()
        observeTraktRatings()
        viewModelScope.launch {
            // Only a switch of provider reloads the page, not a sync time or status written to the same one.
            providerRepository.getActiveProvider().distinctUntilChangedBy { it?.id }.collect { provider ->
                providerDetailJob?.cancel()
                groupedEpisodesJob?.cancel()
                alsoOnJob?.cancel()
                unwatchedCountJob?.cancel()
                traktLookupJob?.cancel()
                traktHistoryJob?.cancel()
                historyJob?.cancel()
                traktLookupSeriesId = null
                detailsByVersion.clear()
                activeProviderId = null
                _uiState.value = SeriesDetailUiState(isLoading = true)
                // The reset above wipes the Trakt flags, and the state flows will not re-emit on their own.
                applyTraktWatchlistState(traktWatchlist.state.value)
                applyTraktRatingsState(traktRatings.state.value)
                if (provider == null) {
                    _uiState.update { it.copy(isLoading = false, errorResId = R.string.detail_error_no_provider) }
                    return@collect
                }
                providerDetailJob = launch {
                    val effectiveProviderId = resolveEffectiveProviderId(provider.id)
                    activeProviderId = effectiveProviderId
                    val result = loadSeriesDetailsForProvider(effectiveProviderId, seriesId)
                    if (result !is Result.Success) {
                        loadAvailableVariants(seriesId)
                    }
                }
            }
        }
    }

    private fun observeTraktWatchlist() {
        viewModelScope.launch {
            traktWatchlist.state.collect { watchlistState ->
                applyTraktWatchlistState(watchlistState)
                resolveTraktShowIdIfNeeded()
            }
        }
    }

    private fun applyTraktWatchlistState(watchlistState: TraktWatchlistState) {
        _uiState.update { current ->
            val identity = effectiveTraktTmdbId(current)
                ?.let { TraktWatchlistIdentity(TraktWatchlistType.SHOW, it) }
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

    private fun refreshTraktWatchlist() {
        if (effectiveTraktTmdbId(_uiState.value) == null) return
        viewModelScope.launch { traktWatchlist.refresh() }
    }

    private fun observeTraktRatings() {
        viewModelScope.launch {
            traktRatings.state.collect { ratingsState -> applyTraktRatingsState(ratingsState) }
        }
    }

    private fun applyTraktRatingsState(ratingsState: TraktRatingsState) {
        _uiState.update { current ->
            val identity = effectiveTraktTmdbId(current)
                ?.let { TraktRatingIdentity(TraktRatingType.SHOW, it) }
            current.copy(
                traktUserRating = identity?.let(ratingsState::rating),
                traktRatingBusy = ratingsState.refreshing.contains(TraktRatingType.SHOW) ||
                    (identity != null && identity in ratingsState.updating),
            )
        }
    }

    private fun refreshTraktRatings() {
        effectiveTraktTmdbId(_uiState.value) ?: return
        viewModelScope.launch { traktRatings.refresh(TraktRatingType.SHOW) }
    }

    /** The catalog's TMDb id, or the one recovered from Trakt for this exact series row. */
    private fun effectiveTraktTmdbId(state: SeriesDetailUiState): Long? {
        val series = state.series ?: return null
        return series.tmdbId?.takeIf { it > 0L }
            ?: state.traktResolvedTmdbId?.takeIf { state.traktResolvedSeriesId == series.id }
    }

    /**
     * Series without a TMDb id would lose the Trakt actions, so look the show up on Trakt (IMDb id when
     * the model carries one, otherwise exact title + year). Runs once per series row, and only for a
     * connected account, so no title leaves the device for users who do not use Trakt.
     */
    private fun resolveTraktShowIdIfNeeded() {
        val state = _uiState.value
        val series = state.series ?: return
        if (!state.traktWatchlistConnected) return
        if (effectiveTraktTmdbId(state) != null) return
        if (traktLookupSeriesId == series.id) return
        traktLookupSeriesId = series.id
        traktLookupJob?.cancel()
        _uiState.update { it.copy(traktLookupPending = true, traktLookupFailed = false, traktUnreachable = false) }
        traktLookupJob = viewModelScope.launch {
            var unreachable = false
            val resolved = try {
                traktShowLookup.findShowTmdbId(
                    imdbId = null, // Series rows carry no IMDb id; the lookup accepts one when they do.
                    title = series.name,
                    year = series.releaseDate?.trim()?.take(4)?.toIntOrNull(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                unreachable = true
                null
            }
            // Not an answer: the next load of this row may ask again.
            if (unreachable && traktLookupSeriesId == series.id) traktLookupSeriesId = null
            _uiState.update { current ->
                if (current.series?.id != series.id) {
                    // The user switched series versions while the lookup ran: drop the stale result, but
                    // release the pending flag and the lookup id (unless a newer lookup owns them).
                    if (traktLookupSeriesId == series.id) {
                        traktLookupSeriesId = null
                        current.copy(traktLookupPending = false)
                    } else current
                }
                else current.copy(
                    traktLookupPending = false,
                    traktLookupFailed = resolved == null && !unreachable,
                    traktUnreachable = unreachable,
                    traktResolvedTmdbId = resolved,
                    traktResolvedSeriesId = resolved?.let { series.id },
                )
            }
            if (resolved != null) {
                applyTraktWatchlistState(traktWatchlist.state.value)
                applyTraktRatingsState(traktRatings.state.value)
                refreshTraktWatchlist()
                refreshTraktRatings()
                importTraktHistory()
            }
        }
    }

    /**
     * Marks the episodes Trakt has as watched. The full sync only sees series whose episodes are
     * already stored, which usually means series that were opened before.
     */
    private fun importTraktHistory() {
        if (effectiveTraktTmdbId(_uiState.value) == null) return
        val series = _uiState.value.series ?: return
        val previous = traktHistoryJob
        traktHistoryJob = viewModelScope.launch {
            previous?.join()
            val tmdbId = series.tmdbId?.takeIf { it > 0L } ?: certainTraktShowId(series) ?: return@launch
            val ids = series.versionIds()
            if (!traktHistorySync.importShow(ids, tmdbId)) return@launch
            // Older plays are not among the recent rows this page follows, so read the series' own.
            val rows = try {
                playbackHistoryRepository.getEpisodeHistoryForSeries(series.providerId, ids)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
            if (_uiState.value.series?.id != series.id) return@launch
            rows.filter { it.lastWatchedAt >= (historyRows[it.contentId]?.lastWatchedAt ?: 0L) }
                .forEach { historyRows[it.contentId] = it }
            applyEpisodeHistory(keepSeason = seasonPicked)
        }
    }

    /** A title match good enough for tracking: the watchlist accepts less, but writes no history. */
    private suspend fun certainTraktShowId(series: Series): Long? {
        val term = traktShowSearchTerm(
            series.name,
            series.releaseDate?.trim()?.take(4)?.toIntOrNull()?.takeIf { it in 1900..2099 },
        )
        return try {
            term.year?.let { traktShowLookup.findShowForTracking(term.title, it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    fun toggleTraktWatchlist() {
        val series = _uiState.value.series ?: return
        val tmdbId = effectiveTraktTmdbId(_uiState.value) ?: return
        val identity = TraktWatchlistIdentity(TraktWatchlistType.SHOW, tmdbId)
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

    /** Other members of the active combined source that hold this title; empty when none or not combined. */
    private fun loadAlsoOn(series: Series) {
        alsoOnJob?.cancel()
        alsoOnJob = viewModelScope.launch {
            val copies = try {
                vodCopyRepository.otherSeriesCopies(series)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            _uiState.update { it.copy(alsoOn = copies) }
        }
    }

    private suspend fun resolveEffectiveProviderId(fallbackProviderId: Long): Long {
        return seriesRepository.getSeriesById(seriesId)?.providerId?.takeIf { it > 0L }
            ?: fallbackProviderId
    }

    fun retry() {
        val providerId = activeProviderId ?: return
        if (_uiState.value.isLoading) return
        providerDetailJob?.cancel()
        providerDetailJob = viewModelScope.launch {
            _uiState.update { it.copy(errorResId = null, detailsUnavailable = false) }
            if (loadSeriesDetailsForProvider(providerId, seriesId) !is Result.Success) {
                loadAvailableVariants(seriesId)
            }
        }
    }

    private suspend fun loadSeriesDetailsForProvider(
        providerId: Long,
        requestedSeriesId: Long
    ): Result<Series> {
        groupedEpisodesJob?.cancel()
        traktHistoryJob?.cancel()
        seasonPicked = false
        _uiState.update { it.copy(isLoading = true, error = null, episodeVersions = emptyMap()) }
        return try {
            when (val result = seriesRepository.getSeriesDetails(providerId, requestedSeriesId, knownPresentationHint)) {
                is Result.Success -> {
                    val isFavoriteDeferred = viewModelScope.async {
                        isAnyVodFavorite(providerId, result.data.versionIds(), ContentType.SERIES, favoriteRepository)
                    }
                    loadExternalRatings(result.data)
                    startUnwatchedCountCollection(providerId, result.data.id)
                    val selectedSeasonNumber = _uiState.value.selectedSeason?.seasonNumber
                    val series = result.data.copy(seasons = dedupeSeasons(result.data.seasons))
                    refreshEpisodeHistory(series.seasons.flatMap { it.episodes }, series.providerId, series.id)
                    val resumeEpisode = findResumeEpisode(series)
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            series = series.copy(isFavorite = isFavoriteDeferred.await()),
                            selectedSeason = defaultSeason(series.seasons, selectedSeasonNumber, resumeEpisode),
                            resumeEpisode = resumeEpisode,
                            watchedEpisodeIds = watchedEpisodeIds(series, episodeHistory),
                            error = null,
                            detailsUnavailable = false
                        )
                    }
                    refreshTraktWatchlist()
                    refreshTraktRatings()
                    resolveTraktShowIdIfNeeded()
                    observeEpisodeHistory(providerId)
                    importTraktHistory()
                    loadGroupedEpisodes(result.data)
                    loadAlsoOn(series)
                    result
                }
                is Result.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = result.message,
                            detailsUnavailable = result.exception is SeriesDetailsUnavailableException
                        )
                    }
                    result
                }
                is Result.Loading -> {
                    _uiState.update { it.copy(isLoading = true) }
                    result
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    error = e.message,
                    errorResId = if (e.message == null) R.string.series_detail_load_failed else null,
                    detailsUnavailable = true
                )
            }
            Result.error(e.message ?: appContext.getString(R.string.series_detail_error_load_failed), e)
        }
    }

    private fun loadGroupedEpisodes(selected: Series) {
        val ids = selected.variants.map { it.rawSeriesId }.distinct().filter { it > 0 && it != selected.id }
        if (ids.isEmpty()) return
        detailsByVersion[selected.id] = selected
        groupedEpisodesJob = viewModelScope.launch {
            val hiddenCategories = preferencesRepository.getHiddenCategoryIds(selected.providerId, ContentType.SERIES).first()
            val hideProtected = preferencesRepository.parentalControlLevel.first() >= 3
            fun visible(series: Series): Boolean =
                series.providerId == selected.providerId &&
                    series.categoryId !in hiddenCategories &&
                    (!hideProtected || !series.isAdult && !series.isUserProtected)

            val requests = Semaphore(2)
            val alternates = coroutineScope {
                ids.map { id ->
                    val cached = detailsByVersion[id]?.takeIf(::visible)
                    async {
                        cached ?: requests.withPermit {
                            withTimeoutOrNull(VERSION_DETAILS_TIMEOUT_MILLIS) {
                                try {
                                    val raw = seriesRepository.getSeriesById(id)?.takeIf(::visible)
                                        ?: return@withTimeoutOrNull null
                                    val detail = seriesRepository.getSeriesDetails(raw.providerId, raw.id)
                                    (detail as? Result.Success)?.data?.takeIf { it.id == raw.id && visible(it) }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    null
                                }
                            }
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            val current = _uiState.value
            val currentSeries = current.series?.takeIf {
                it.id == selected.id && it.providerId == selected.providerId && !current.isLoading
            } ?: return@launch
            if (alternates.isEmpty()) return@launch
            alternates.forEach { detailsByVersion[it.id] = it }
            val combined = groupSeriesEpisodes(currentSeries, alternates)
            // The count covers every version, so a watched episode needs its history however old it is.
            refreshEpisodeHistory(
                episodes = combined.series.seasons.flatMap { it.episodes } + combined.versions.values.flatten(),
                providerId = combined.series.providerId,
                seriesId = combined.series.id
            )
            val seasons = combined.series.seasons
            unwatchedCountJob?.cancel()
            countsGroupedEpisodes = true
            val resume = findResumeEpisode(combined.series)
            _uiState.update {
                it.copy(
                    series = combined.series,
                    // Another version may have been watched further: follow resume into its season.
                    selectedSeason = seasonAfterHistoryChange(
                        seasons, it.selectedSeason?.seasonNumber, it.resumeEpisode, resume
                    ),
                    resumeEpisode = resume,
                    episodeVersions = combined.versions,
                    watchedEpisodeIds = watchedEpisodeIds(combined.series, episodeHistory, combined.versions),
                    unwatchedEpisodeCount = countUnwatched(combined.series, episodeHistory, combined.versions)
                )
            }
            applyEpisodeHistory()
            // The other versions have episodes now, too.
            importTraktHistory()
        }
    }

    /**
     * Keeps Resume, progress bars and watched marks current: the page stays alive behind the player,
     * and the player can write its last position after the page is already visible again.
     */
    private fun observeEpisodeHistory(providerId: Long) {
        historyJob?.cancel()
        historyRows.clear()
        historyJob = viewModelScope.launch {
            var previous = emptyMap<Long, PlaybackHistory>()
            playbackHistoryRepository.getRecentlyWatchedByProvider(providerId, HISTORY_WINDOW)
                .map { rows ->
                    rows.filter { it.contentType == ContentType.SERIES_EPISODE }.associateBy { it.contentId }
                }
                .distinctUntilChanged()
                .collect { rows ->
                    // A row that disappears was removed, or only left the recent window: ask for that episode.
                    (previous.keys - rows.keys).forEach { id ->
                        val gone = previous.getValue(id)
                        historyRows[id] = playbackHistoryRepository.getPlaybackHistory(
                            contentId = id,
                            contentType = ContentType.SERIES_EPISODE,
                            providerId = providerId,
                            seriesId = gone.seriesId,
                            seasonNumber = gone.seasonNumber,
                            episodeNumber = gone.episodeNumber
                        )
                    }
                    historyRows.putAll(rows)
                    previous = rows
                    // Marking episodes changes what comes next, but must not turn the page to another season.
                    applyEpisodeHistory(keepSeason = watchedJob?.isActive == true)
                }
        }
    }

    /** Updates the shown episodes in place, without reloading the page. */
    private fun applyEpisodeHistory(keepSeason: Boolean = false) {
        val state = _uiState.value
        val series = state.series?.takeUnless { state.isLoading } ?: return
        fun Episode.current(): Episode = if (id !in historyRows) this else copy(
            watchProgress = historyRows[id]?.resumePositionMs ?: 0L,
            lastWatchedAt = historyRows[id]?.lastWatchedAt ?: 0L
        )
        val updated = series.copy(
            seasons = series.seasons.map { season -> season.copy(episodes = season.episodes.map { it.current() }) }
        )
        val versions = state.episodeVersions.mapValues { (_, episodes) -> episodes.map { it.current() } }
        val history = episodeHistory.toMutableMap()
        (updated.seasons.flatMap { it.episodes } + versions.values.flatten())
            .filter { it.id in historyRows }
            .forEach { episode ->
                val row = historyRows[episode.id]
                if (row == null) history.remove(episode.id) else history[episode.id] = row
            }
        if (updated == series && versions == state.episodeVersions && history == episodeHistory) return
        episodeHistory = history
        val resume = findResumeEpisode(updated)
        _uiState.update {
            it.copy(
                series = updated,
                selectedSeason = seasonAfterHistoryChange(
                    updated.seasons, it.selectedSeason?.seasonNumber,
                    if (keepSeason) resume else it.resumeEpisode, resume
                ),
                resumeEpisode = resume,
                episodeVersions = versions,
                watchedEpisodeIds = watchedEpisodeIds(updated, history, versions),
                unwatchedEpisodeCount =
                    if (countsGroupedEpisodes) countUnwatched(updated, history, versions) else it.unwatchedEpisodeCount
            )
        }
    }

    /** Marks [episodes] by hand. One watched version makes an episode watched, so unwatched covers all versions. */
    fun setEpisodesWatched(episodes: List<Episode>, watched: Boolean) {
        val state = _uiState.value
        val series = state.series?.takeUnless { state.isLoading } ?: return
        if (watchedJob?.isActive == true) return
        val targets = if (watched) {
            episodes.filterNot { it.id in state.watchedEpisodeIds }
        } else {
            episodes.flatMap { episode -> episode.versionsIn(state.episodeVersions) }.distinctBy { it.id }
        }
        if (targets.isEmpty()) return
        seasonPicked = true
        watchedJob = viewModelScope.launch {
            val result = if (watched) {
                setWatchedState.markEpisodesWatched(series, targets)
            } else {
                setWatchedState.markEpisodesUnwatched(series, targets)
            }
            if (result is Result.Error) {
                _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.WatchedChangeFailed))
                return@launch
            }
            rereadEpisodeHistory(series.id)
        }
    }

    /** The page only follows the most recent rows, and a season can be longer than that. */
    private suspend fun rereadEpisodeHistory(shownSeriesId: Long) {
        fun shown() = _uiState.value.takeIf { it.series?.id == shownSeriesId }
        val before = shown() ?: return
        val series = before.series ?: return
        val episodes = series.seasons.flatMap { it.episodes } + before.episodeVersions.values.flatten()
        val rows = readEpisodeHistory(episodes, series.providerId, series.id) ?: return
        if (shown() == null) return
        episodes.forEach { historyRows[it.id] = rows[it.id] }
        applyEpisodeHistory(keepSeason = true)
    }

    fun selectEpisodeVersion(episode: Episode) {
        val slot = episode.slot() ?: return
        _uiState.update { state ->
            val series = state.series ?: return@update state
            if (state.episodeVersions[slot]?.none { it.id == episode.id } != false) return@update state
            val seasons = series.seasons.map { season ->
                if (season.seasonNumber != slot.seasonNumber) season else {
                    season.copy(episodes = season.episodes.map { if (it.slot() == slot) episode else it })
                }
            }
            val updated = series.copy(seasons = seasons)
            state.copy(
                series = updated,
                selectedSeason = seasons.firstOrNull { it.seasonNumber == state.selectedSeason?.seasonNumber },
                resumeEpisode = findResumeEpisode(updated),
                watchedEpisodeIds = watchedEpisodeIds(updated, episodeHistory, state.episodeVersions),
                unwatchedEpisodeCount = countUnwatched(updated, episodeHistory, state.episodeVersions)
            )
        }
    }

    private suspend fun loadAvailableVariants(requestedSeriesId: Long) {
        val variants = try {
            seriesRepository.getSeriesVariants(requestedSeriesId).filter { it.rawSeriesId > 0L }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        if (variants.isEmpty()) return
        _uiState.update { it.copy(availableVariants = variants) }
    }

    fun selectSeriesVariant(rawSeriesId: Long) {
        val state = _uiState.value
        val currentSeries = state.series
        if (rawSeriesId <= 0L || rawSeriesId == currentSeries?.id || state.isLoading) return
        viewModelScope.launch {
            val providerId = currentSeries?.providerId ?: activeProviderId ?: return@launch
            when (val result = loadSeriesDetailsForProvider(providerId, rawSeriesId)) {
                is Result.Success -> {
                    val logicalGroupId = result.data.logicalGroupId.takeIf { it.isNotBlank() }
                        ?: currentSeries?.logicalGroupId?.takeIf { it.isNotBlank() }
                    logicalGroupId?.let { groupId ->
                        preferencesRepository.setPreferredVodVariant(providerId, groupId, rawSeriesId)
                    }
                }
                is Result.Error -> if (currentSeries != null) {
                    _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.SeriesVariantLoadFailed))
                }
                is Result.Loading -> Unit
            }
        }
    }

    /** A copy from another provider has its own category and lock. */
    suspend fun requiresPin(copy: VodCopy): Boolean = vodParentalAccess.requiresPinForSeries(copy.contentId)

    suspend fun verifyPin(pin: String): Boolean = preferencesRepository.verifyParentalPin(pin)

    /** Why the last PIN was rejected: no PIN set, a lockout, or a wrong PIN. */
    suspend fun explainRejectedPin(): ParentalPinRejection = parentalPinRejection(
        hasParentalPin = preferencesRepository.hasParentalPin.first(),
        lockoutRemainingMs = preferencesRepository.parentalPinLockoutRemainingMs()
    )

    /** Another version of the series on screen can sit in another category. */
    suspend fun versionRequiresPin(rawSeriesId: Long): Boolean =
        rawSeriesId != _uiState.value.series?.id && vodParentalAccess.requiresPinForSeries(rawSeriesId)

    /**
     * Episodes can be merged in from another version of the series, in another category. A protected
     * version needs the PIN, unless the series on screen is protected itself and so was already unlocked.
     */
    suspend fun episodeRequiresPin(episode: Episode): Boolean {
        val open = _uiState.value.series ?: return false
        return episode.seriesId > 0L && episode.seriesId != open.id &&
            vodParentalAccess.requiresPinForSeries(episode.seriesId) && !vodParentalAccess.requiresPin(open)
    }

    fun toggleFavorite() {
        val series = _uiState.value.series ?: return
        viewModelScope.launch {
            val newState = !series.isFavorite
            if (newState) {
                if (favoriteRepository.addFavorite(series.providerId, series.id, ContentType.SERIES) is Result.Error) {
                    _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.FavoriteAddFailed))
                    return@launch
                }
            } else {
                // The favorite may be on another version than the one shown.
                series.versionIds().forEach { id ->
                    favoriteRepository.removeFavorite(series.providerId, id, ContentType.SERIES)
                }
            }
            _uiState.update { it.copy(series = series.copy(isFavorite = newState)) }
            effectiveTraktTmdbId(_uiState.value)?.let { tmdbId ->
                when (val result = traktFavorites.setFavorited(
                    TraktFavoriteIdentity(TraktFavoriteType.SHOW, tmdbId), newState,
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
        val series = _uiState.value.series ?: return
        val tmdbId = effectiveTraktTmdbId(_uiState.value) ?: return
        if (rating !in 1..10 || _uiState.value.traktRatingBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(traktRatingBusy = true) }
            try {
                when (traktRatings.setRating(TraktRatingIdentity(TraktRatingType.SHOW, tmdbId), rating)) {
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

    private fun startUnwatchedCountCollection(providerId: Long, selectedSeriesId: Long) {
        unwatchedCountJob?.cancel()
        countsGroupedEpisodes = false
        unwatchedCountJob = viewModelScope.launch {
            playbackHistoryRepository.getUnwatchedCount(
                providerId = providerId,
                seriesId = selectedSeriesId
            ).collect { count ->
                _uiState.update { it.copy(unwatchedEpisodeCount = count) }
            }
        }
    }

    suspend fun resolveCopyStreamUrl(episode: Episode): Result<String> {
        val streamInfo = when (val result = seriesRepository.getEpisodeStreamInfo(episode)) {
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

    private fun loadExternalRatings(series: Series) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingExternalRatings = true) }
            val ratingsResult = externalRatingsRepository.getRatings(
                ExternalRatingsLookup(
                    contentType = ContentType.SERIES,
                    title = series.name,
                    releaseYear = series.releaseDate,
                    tmdbId = series.tmdbId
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

    fun selectSeason(season: Season) {
        seasonPicked = true
        _uiState.update { it.copy(selectedSeason = season) }
    }

    fun downloadEpisode(episode: Episode) {
        val series = _uiState.value.series ?: return
        viewModelScope.launch {
            val resolvedUrl = resolveCopyStreamUrl(episode)
            when (resolvedUrl) {
                is Result.Success -> {
                    if (StreamEntryUrlPolicy.isPlaylistManifestUrl(resolvedUrl.data)) {
                        _uiEvents.emit(CatalogUiEvent.ShowMessage(CatalogMessage.DownloadStreamOnly))
                        return@launch
                    }
                    val request = DownloadRequest(
                        providerId = episode.providerId,
                        contentType = DownloadContentType.SERIES_EPISODE,
                        contentId = episode.id,
                        contentName = episode.titleOrCode(),
                        streamUrl = resolvedUrl.data,
                        sourceStreamUrl = episode.streamUrl,
                        sourceStreamId = episode.episodeId.takeIf { it > 0L } ?: episode.id,
                        containerExtension = episode.containerExtension,
                        posterUrl = episode.coverUrl,
                        seriesId = episode.seriesId.takeIf { it > 0 } ?: series.id,
                        seasonNumber = episode.seasonNumber,
                        episodeNumber = episode.episodeNumber,
                        seriesName = series.name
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

    fun castEpisode(episode: Episode) {
        if (_uiState.value.isCasting) return
        val series = _uiState.value.series ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isCasting = true) }
            castPlaybackReportMode = CastPlaybackReportMode.NONE
            var keepCastingPending = false
            try {
                val streamInfo = when (val result = seriesRepository.getEpisodeStreamInfo(episode)) {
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
                    title = "${series.name} - S${episode.seasonNumber}E${episode.episodeNumber}",
                    subtitle = episode.title.takeIf { it.isNotBlank() },
                    artworkUrl = episode.coverUrl ?: series.posterUrl ?: series.backdropUrl,
                    // A finished episode starts over: its saved position is in the credits.
                    startPositionMs = if (isEpisodeComplete(episode, episodeHistory[episode.id])) {
                        0L
                    } else {
                        episode.watchProgress
                    },
                    progressItem = PlaybackHistory(
                        contentId = episode.id,
                        contentType = ContentType.SERIES_EPISODE,
                        providerId = series.providerId,
                        title = "${series.name} - S${episode.seasonNumber}E${episode.episodeNumber}",
                        posterUrl = episode.coverUrl ?: series.posterUrl,
                        streamUrl = episode.streamUrl,
                        totalDurationMs = episode.durationSeconds * 1_000L,
                        seriesId = series.id,
                        seasonNumber = episode.seasonNumber,
                        episodeNumber = episode.episodeNumber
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

    private fun findResumeEpisode(series: Series): Episode? = findResumeEpisode(series, episodeHistory)

    /** The history of all [episodes], read at once: a long grouped series has thousands. */
    private suspend fun refreshEpisodeHistory(episodes: List<Episode>, providerId: Long, seriesId: Long) {
        // Without an answer the page falls back to provider metadata.
        episodeHistory = readEpisodeHistory(episodes, providerId, seriesId).orEmpty()
    }

    private suspend fun readEpisodeHistory(
        episodes: List<Episode>, providerId: Long, seriesId: Long
    ): Map<Long, PlaybackHistory>? {
        fun Episode.ownSeriesId(): Long = this.seriesId.takeIf { it > 0L } ?: seriesId
        return try {
            val rows = playbackHistoryRepository.getEpisodeHistoryForSeries(
                providerId = providerId,
                seriesIds = episodes.map { it.ownSeriesId() }.distinct()
            )
            val byId = rows.associateBy { it.contentId }
            // As for a single episode: without a row of its own, the last one for its season and number.
            val byNumber = rows.sortedBy { it.lastWatchedAt }
                .associateBy { Triple(it.seriesId, it.seasonNumber, it.episodeNumber) }
            episodes.mapNotNull { episode ->
                val row = byId[episode.id]
                    ?: byNumber[Triple(episode.ownSeriesId(), episode.seasonNumber, episode.episodeNumber)]
                row?.let { episode.id to it }
            }.toMap()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}

// As long as a series gets on its own: a long show on a slow panel is a large reply.
private const val VERSION_DETAILS_TIMEOUT_MILLIS = 30_000L
private const val HISTORY_WINDOW = 100

/**
 * The season to show after history changed: the one already chosen, unless the episode to resume
 * moved to another season (for example autoplay ran past a season finale).
 */
internal fun seasonAfterHistoryChange(
    seasons: List<Season>,
    selectedSeasonNumber: Int?,
    oldResume: Episode?,
    newResume: Episode?
): Season? {
    val movedTo = newResume?.seasonNumber?.takeIf { it != oldResume?.seasonNumber }
    return seasons.firstOrNull { it.seasonNumber == movedTo }
        ?: seasons.firstOrNull { it.seasonNumber == selectedSeasonNumber }
        ?: defaultSeason(seasons, null, newResume)
}

/**
 * Whether [episode] is finished. Playback history (watched status, then its own duration) wins;
 * the provider's `durationSeconds` is only a fallback when history carries no duration.
 */
internal fun isEpisodeComplete(episode: Episode, history: PlaybackHistory?): Boolean {
    if (history != null) {
        if (history.watchedStatus != PlaybackWatchedStatus.IN_PROGRESS) return true
        if (history.totalDurationMs > 0L) {
            return isPlaybackComplete(history.resumePositionMs, history.totalDurationMs)
        }
    }
    val progress = maxOf(episode.watchProgress, history?.resumePositionMs ?: 0L)
    return isPlaybackComplete(progress, episode.durationSeconds.toLong() * 1000L)
}

/**
 * Episodes of a grouped series that are not finished, by the same rule as the watched marks.
 * An episode finished in any of its [versions] counts as watched.
 */
internal fun countUnwatched(
    series: Series,
    history: Map<Long, PlaybackHistory>,
    versions: Map<EpisodeSlot, List<Episode>> = emptyMap()
): Int = series.seasons.sumOf { it.episodes.size } -
    series.seasons.sumOf { season -> season.episodes.count { it.isWatchedInAnyVersion(history, versions) } }

/** Ids of the shown episodes that carry the watched mark, by the same rule as [countUnwatched]. */
internal fun watchedEpisodeIds(
    series: Series,
    history: Map<Long, PlaybackHistory>,
    versions: Map<EpisodeSlot, List<Episode>> = emptyMap()
): Set<Long> = series.seasons.flatMap { it.episodes }
    .filter { it.isWatchedInAnyVersion(history, versions) }
    .mapTo(HashSet()) { it.id }

private fun Episode.versionsIn(versions: Map<EpisodeSlot, List<Episode>>): List<Episode> =
    slot()?.let { versions[it] }.orEmpty() + this

private fun Episode.isWatchedInAnyVersion(
    history: Map<Long, PlaybackHistory>, versions: Map<EpisodeSlot, List<Episode>>
): Boolean = versionsIn(versions).any { isEpisodeComplete(it, history[it.id]) }

/** [episode] and all before it, for "mark this and earlier". Specials have no place in that order. */
internal fun episodesUpTo(series: Series, episode: Episode): List<Episode> = series.seasons
    .filter { it.seasonNumber in 1..episode.seasonNumber }
    .flatMap { it.episodes }
    .filter { it.seasonNumber < episode.seasonNumber || it.episodeNumber <= episode.episodeNumber }

/**
 * The episode the series page offers, by the same rule as Continue Watching (see decidingSeriesRow): the one played
 * last decides. Unfinished, it is resumed; finished, the one after it follows, and an older half-watched one stays
 * behind. Episodes marked by hand were not played: they decide only when nothing else does, or when they are newer
 * and further on than an unfinished one, and they are skipped when looking for the next episode.
 */
internal fun findResumeEpisode(series: Series, history: Map<Long, PlaybackHistory> = emptyMap()): Episode? {
    // Regular seasons come before Season 0 (Specials) so an unwatched series
    // suggests S1E1 rather than a special.
    val ordered = series.seasons
        .sortedWith(regularSeasonsFirst)
        .flatMap { season -> season.episodes.sortedBy { it.episodeNumber } }
    fun lastWatched(ep: Episode) = maxOf(ep.lastWatchedAt, history[ep.id]?.lastWatchedAt ?: 0L)
    fun started(ep: Episode) = lastWatched(ep) > 0L || ep.watchProgress > 0L || history[ep.id] != null
    fun markedByHand(ep: Episode) = history[ep.id]?.isMarkedByHand() == true
    // Reversed, so that of episodes marked at the same moment the furthest one counts.
    val newestFirst = ordered.withIndex().reversed().filter { started(it.value) }
        .sortedByDescending { lastWatched(it.value) }
    val played = newestFirst.firstOrNull { !markedByHand(it.value) }
    val deciding = when {
        played == null -> newestFirst.firstOrNull()
        isEpisodeComplete(played.value, history[played.value.id]) -> played
        else -> newestFirst.firstOrNull {
            markedByHand(it.value) && it.index > played.index && lastWatched(it.value) > lastWatched(played.value) &&
                (it.value.seasonNumber <= 0) == (played.value.seasonNumber <= 0)
        } ?: played
    }
    if (deciding != null) {
        if (!isEpisodeComplete(deciding.value, history[deciding.value.id])) return deciding.value
        ordered.drop(deciding.index + 1).firstOrNull { !markedByHand(it) }?.let { return it }
    }
    // Nothing watched yet, or the last episode is finished: the first one never started.
    return ordered.firstOrNull { ep -> !started(ep) }
}

private val regularSeasonsFirst: Comparator<Season> =
    compareBy<Season>({ it.seasonNumber <= 0 }, { it.seasonNumber })

/**
 * Season shown when the details open: the season already selected, else the one resume points into,
 * else the first regular season, else the first season.
 */
internal fun defaultSeason(seasons: List<Season>, selectedSeasonNumber: Int?, resumeEpisode: Episode?): Season? {
    seasons.firstOrNull { it.seasonNumber == selectedSeasonNumber }?.let { return it }
    resumeEpisode?.let { resume ->
        seasons.firstOrNull { it.seasonNumber == resume.seasonNumber }?.let { return it }
    }
    return seasons.firstOrNull { it.seasonNumber > 0 } ?: seasons.firstOrNull()
}

/** Merges seasons that share a season number (some panels send duplicates) into one entry. */
internal fun dedupeSeasons(seasons: List<Season>): List<Season> {
    if (seasons.distinctBy { it.seasonNumber }.size == seasons.size) return seasons
    return seasons.groupBy { it.seasonNumber }.map { (_, group) ->
        val primary = group.firstOrNull { it.episodes.isNotEmpty() } ?: group.first()
        val episodes = group.flatMap { it.episodes }.distinctBy { it.id }
        primary.copy(
            episodes = episodes,
            episodeCount = maxOf(group.maxOf { it.episodeCount }, episodes.size)
        )
    }
}

data class SeriesDetailUiState(
    val isLoading: Boolean = false,
    val series: Series? = null,
    val selectedSeason: Season? = null,
    val resumeEpisode: Episode? = null,
    val watchedEpisodeIds: Set<Long> = emptySet(),
    val unwatchedEpisodeCount: Int = 0,
    val error: String? = null,
    @StringRes val errorResId: Int? = null,
    val detailsUnavailable: Boolean = false,
    val availableVariants: List<VodSeriesVariant> = emptyList(),
    val alsoOn: List<VodCopy> = emptyList(),
    internal val episodeVersions: Map<EpisodeSlot, List<Episode>> = emptyMap(),
    val isCasting: Boolean = false,
    val isLoadingExternalRatings: Boolean = false,
    val externalRatings: ExternalRatings = ExternalRatings.unavailable(),
    val traktWatchlistConnected: Boolean = false,
    val traktWatchlistLoaded: Boolean = false,
    val traktWatchlisted: Boolean = false,
    val traktWatchlistBusy: Boolean = false,
    val traktWatchlistFailure: TraktWatchlistFailure? = null,
    val traktUserRating: Int? = null,
    val traktRatingBusy: Boolean = false,
    val traktResolvedTmdbId: Long? = null,
    val traktResolvedSeriesId: Long? = null,
    val traktLookupPending: Boolean = false,
    val traktLookupFailed: Boolean = false,
    /** The lookup got no answer, which says nothing about the show. */
    val traktUnreachable: Boolean = false,
)

private enum class CastPlaybackReportMode {
    NONE,
    FAILURES_ONLY,
    SUCCESS_AND_FAILURE
}

/** The row on screen and every other version grouped with it. */
private fun Series.versionIds(): List<Long> = (listOf(id) + variants.map { it.rawSeriesId }).distinct()
