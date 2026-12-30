package com.streamvault.feature.catalog.presentation.dashboard

import com.streamvault.core.ui.localization.AppliedAppLocale
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamvault.domain.playback.orderedByRequestedRawIds
import com.streamvault.data.preferences.PreferencesRepository
import com.streamvault.data.sync.ProviderSyncStateSource
import com.streamvault.feature.catalog.presentation.vod.filledShelf
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.api.CatalogAppUpdatePort
import com.streamvault.feature.catalog.api.CatalogUpdateAction
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.AppHomeDashboardShelf
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.CombinedVodScope
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Favorite
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.LegacyProvider as Provider
import com.streamvault.domain.model.ProviderStatus
import com.streamvault.domain.model.ProviderType
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.SyncState
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.repository.CombinedM3uRepository
import com.streamvault.domain.repository.FavoriteRepository
import com.streamvault.domain.repository.MovieRepository
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.SeriesRepository
import com.streamvault.feature.catalog.presentation.series.HeroSeriesResolver
import com.streamvault.feature.catalog.presentation.movies.HeroMovieResolver
import com.streamvault.feature.catalog.presentation.vod.CardLocks
import com.streamvault.feature.catalog.presentation.vod.VodParentalAccess
import com.streamvault.feature.catalog.presentation.components.toVodHeroModel
import com.streamvault.feature.catalog.presentation.components.VodHeroModel
import com.streamvault.domain.usecase.ContinueWatchingResult
import com.streamvault.domain.usecase.ContinueWatchingScope
import com.streamvault.domain.usecase.GetContinueWatching
import com.streamvault.domain.usecase.MarkAsWatched
import com.streamvault.domain.usecase.RemoveContinueWatchingItem
import com.streamvault.domain.usecase.GetCustomCategories
import com.streamvault.domain.manager.RecordingManager
import com.streamvault.domain.model.RecordingStatus
import com.streamvault.domain.trakt.TraktAccount
import com.streamvault.domain.trakt.TraktCustomListRefreshResult
import com.streamvault.domain.trakt.TraktCustomLists
import com.streamvault.domain.trakt.TraktWatchlist
import com.streamvault.domain.trakt.TraktWatchlistState
import com.streamvault.domain.trakt.TraktWatchlistType
import android.content.Context
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import java.time.Year
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import com.streamvault.domain.util.AdultContentVisibilityPolicy
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val providerRepository: ProviderRepository,
    private val combinedM3uRepository: CombinedM3uRepository,
    private val favoriteRepository: FavoriteRepository,
    private val channelRepository: ChannelRepository,
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val movieRepository: MovieRepository,
    private val seriesRepository: SeriesRepository,
    private val preferencesRepository: PreferencesRepository,
    private val getContinueWatching: GetContinueWatching,
    private val removeContinueWatchingItem: RemoveContinueWatchingItem,
    private val markAsWatched: MarkAsWatched,
    private val getCustomCategories: GetCustomCategories,
    private val syncManager: ProviderSyncStateSource,
    private val appUpdatePort: CatalogAppUpdatePort,
    private val recordingManager: RecordingManager,
    private val traktAccount: TraktAccount,
    private val traktWatchlist: TraktWatchlist,
    private val traktCustomLists: TraktCustomLists,
    private val vodParentalAccess: VodParentalAccess
) : ViewModel() {
    private companion object {
        // Candidates loaded before the parental filter so protected favourites don't starve the shelf.
        const val FAVORITE_CHANNEL_CANDIDATE_LIMIT = 200
        const val RECENT_CHANNEL_LIMIT = 12
        const val CONTINUE_WATCHING_LIMIT = 12
        const val MOVIE_SHELF_LIMIT = 12
        const val SERIES_SHELF_LIMIT = 12
        const val HOME_SHORTCUT_LIMIT = 4
    }

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    /** Incognito skips writing watch history, so "Mark watched" would do nothing; the menu hides it. */
    val isIncognito: StateFlow<Boolean> = preferencesRepository.isIncognitoMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _recordingChannelIds = MutableStateFlow<Set<Long>>(emptySet())
    val recordingChannelIds: StateFlow<Set<Long>> = _recordingChannelIds.asStateFlow()

    private val _scheduledChannelIds = MutableStateFlow<Set<Long>>(emptySet())
    val scheduledChannelIds: StateFlow<Set<Long>> = _scheduledChannelIds.asStateFlow()

    init {
        viewModelScope.launch {
            traktAccount.state
                .map { state -> state.username.takeIf { state.connected } }
                .distinctUntilChanged()
                .collect { username ->
                    if (username != null) traktWatchlist.refresh()
                }
        }
        viewModelScope.launch { traktWatchlist.refresh() }
        viewModelScope.launch {
            // Custom list shelves are only fetched while a Trakt shelf is enabled on Home.
            combine(
                traktAccount.state.map { state -> state.username.takeIf { state.connected } },
                preferencesRepository.appHomeDashboardShelves.map(::traktListShelvesEnabled)
            ) { username, enabled -> username.takeIf { enabled } }
                .distinctUntilChanged()
                .collectLatest { username ->
                    if (username != null) refreshHomeTraktLists()
                }
        }
        viewModelScope.launch {
            recordingManager.observeRecordingItems().collect { items ->
                _recordingChannelIds.value = items
                    .filter { it.status == RecordingStatus.RECORDING }
                    .map { it.channelId }.toSet()
                _scheduledChannelIds.value = items
                    .filter { it.status == RecordingStatus.SCHEDULED }
                    .map { it.channelId }.toSet()
            }
        }
        viewModelScope.launch {
            // Home keeps resolved strings, so a language change builds it again.
            combine(
                observeDashboardSource(combinedM3uRepository, providerRepository),
                AppliedAppLocale.languageTag
            ) { source, _ -> source }
                .flatMapLatest { (activeSource, activeProvider, combinedMemberIds) ->
                    flow {
                        if (activeSource == null && activeProvider == null) {
                            emit(DashboardUiState(isLoading = false))
                            return@flow
                        }

                        when (activeSource) {
                            is ActiveLiveSource.ProviderSource -> {
                                val provider = activeProvider?.takeIf { it.id == activeSource.providerId }
                                    ?: providerRepository.getProvider(activeSource.providerId)
                                    ?: run {
                                        emit(DashboardUiState(isLoading = false))
                                        return@flow
                                    }
                                emitAll(observeDashboard(provider, listOf(provider.id), combinedProfileId = null))
                            }

                            is ActiveLiveSource.CombinedM3uSource -> {
                                val liveProviderIds = combinedMemberIds
                                val provider = activeProvider?.takeIf { it.id in liveProviderIds }
                                    ?: liveProviderIds.firstOrNull()?.let { providerRepository.getProvider(it) }
                                    ?: run {
                                        emit(DashboardUiState(isLoading = false, currentCombinedProfileId = activeSource.profileId))
                                        return@flow
                                    }
                                emitAll(observeDashboard(provider, liveProviderIds, combinedProfileId = activeSource.profileId))
                            }

                            null -> emit(DashboardUiState(isLoading = false))
                        }
                    }
                }
                .collect { state ->
                    _uiState.value = state.withContentSwitches()
                }
        }
    }

    /** Loads the account's lists, then the items of the few lists Home shows. */
    private suspend fun refreshHomeTraktLists() {
        if (traktCustomLists.refreshLists() is TraktCustomListRefreshResult.Failure) return
        traktCustomLists.state.value.lists.take(HOME_TRAKT_LIST_LIMIT).forEach { list ->
            // A failed list leaves its shelf out; the remaining lists still load.
            traktCustomLists.refreshItems(list.id)
        }
    }

    private fun observePinnedMovieCategories(providerId: Long): Flow<List<DashboardPinnedShelf<Movie>>> =
        preferencesRepository.getPinnedCategoryIds(providerId, ContentType.MOVIE)
            .flatMapLatest { pinnedIds ->
                if (pinnedIds.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    combine(
                        movieRepository.getCategories(providerId),
                        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.MOVIE),
                        preferencesRepository.parentalControlLevel
                    ) { categories, hiddenCategoryIds, level ->
                        categories.filter { category ->
                            category.id in pinnedIds &&
                                category.id !in hiddenCategoryIds &&
                                !shouldHideVodCategoryFromHome(category, level)
                        }
                    }.flatMapLatest { pinned ->
                        if (pinned.isEmpty()) {
                            flowOf(emptyList())
                        } else {
                            val flows = pinned.map { category ->
                                preferencesRepository.parentalControlLevel.flatMapLatest { level ->
                                    filledShelf<Movie>(MOVIE_SHELF_LIMIT, { !shouldHideVodFromHome(it, level) }) { limit ->
                                        movieRepository.getMoviesByCategoryPreview(providerId, category.id, limit)
                                    }
                                }.map { DashboardPinnedShelf(category.id, category.oneLineLabel, it) }
                            }
                            combine(flows) { results -> results.toList() }
                        }
                    }
                }
            }

    private fun observePinnedSeriesCategories(providerId: Long): Flow<List<DashboardPinnedShelf<Series>>> =
        preferencesRepository.getPinnedCategoryIds(providerId, ContentType.SERIES)
            .flatMapLatest { pinnedIds ->
                if (pinnedIds.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    combine(
                        seriesRepository.getCategories(providerId),
                        preferencesRepository.getHiddenCategoryIds(providerId, ContentType.SERIES),
                        preferencesRepository.parentalControlLevel
                    ) { categories, hiddenCategoryIds, level ->
                        categories.filter { category ->
                            category.id in pinnedIds &&
                                category.id !in hiddenCategoryIds &&
                                !shouldHideVodCategoryFromHome(category, level)
                        }
                    }.flatMapLatest { pinned ->
                        if (pinned.isEmpty()) {
                            flowOf(emptyList())
                        } else {
                            val flows = pinned.map { category ->
                                preferencesRepository.parentalControlLevel.flatMapLatest { level ->
                                    filledShelf<Series>(SERIES_SHELF_LIMIT, { !shouldHideVodFromHome(it, level) }) { limit ->
                                        seriesRepository.getSeriesByCategoryPreview(providerId, category.id, limit)
                                    }
                                }.map { DashboardPinnedShelf(category.id, category.oneLineLabel, it) }
                            }
                            combine(flows) { results -> results.toList() }
                        }
                    }
                }
            }

    private fun observeDashboard(
        provider: Provider,
        liveProviderIds: List<Long>,
        combinedProfileId: Long?
    ): Flow<DashboardUiState> {
        val combinedScopeId = combinedProfileId?.let(CombinedVodScope::scopeId)
        val movieShelf = preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.MOVIE)
            .flatMapLatest { hiddenCategoryIds ->
                preferencesRepository.parentalControlLevel.flatMapLatest { level ->
                    filledShelf<Movie>(MOVIE_SHELF_LIMIT, { !shouldHideVodFromHome(it, level) }) { limit ->
                        movieRepository.getFreshPreviewExcludingHiddenCategories(provider.id, hiddenCategoryIds, limit)
                    }
                }
            }
        val topRatedMovieShelf = preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.MOVIE)
            .flatMapLatest { hiddenCategoryIds ->
                preferencesRepository.parentalControlLevel.flatMapLatest { level ->
                    filledShelf<Movie>(MOVIE_SHELF_LIMIT, { !shouldHideVodFromHome(it, level) }) { limit ->
                        movieRepository.getTopRatedPreviewExcludingHiddenCategories(provider.id, hiddenCategoryIds, limit)
                    }
                }
            }
        val recommendedMovieShelf = preferencesRepository.parentalControlLevel.flatMapLatest { level ->
            filledShelf<Movie>(MOVIE_SHELF_LIMIT, { !shouldHideVodFromHome(it, level) }) { limit ->
                movieRepository.getRecommendations(provider.id, limit)
            }
        }
        val seriesShelf = preferencesRepository.getHiddenCategoryIds(provider.id, ContentType.SERIES)
            .flatMapLatest { hiddenCategoryIds ->
                preferencesRepository.parentalControlLevel.flatMapLatest { level ->
                    filledShelf<Series>(SERIES_SHELF_LIMIT, { !shouldHideVodFromHome(it, level) }) { limit ->
                        seriesRepository.getFreshPreviewExcludingHiddenCategories(provider.id, hiddenCategoryIds, limit)
                    }
                }
            }
        val activeTraktWatchlistState = combine(traktAccount.state, traktWatchlist.state) { account, watchlist ->
            if (account.connected && account.username == watchlist.accountUsername) {
                watchlist
            } else {
                TraktWatchlistState(accountUsername = account.username, connected = account.connected)
            }
        }.distinctUntilChanged()
        val traktWatchlistMoviesShelf = combine(
            activeTraktWatchlistState,
            preferencesRepository.parentalControlLevel
        ) { watchlist, level -> watchlist to level }
            .flatMapLatest { (watchlist, level) ->
                val movieTmdbIds = watchlist.items.asSequence()
                    .filter { it.type == TraktWatchlistType.MOVIE }
                    .map { it.tmdbId }
                    .toList()
                if (movieTmdbIds.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    flow {
                        val movies = movieRepository.getMoviesByTmdbIds(provider.id, movieTmdbIds)
                        emit(
                            orderedWatchlistItems(
                                watchlistItems = watchlist.items,
                                type = TraktWatchlistType.MOVIE,
                                catalogItems = movies.filter { !shouldHideVodFromHome(it, level) },
                                tmdbIdOf = Movie::tmdbId,
                                idOf = Movie::id,
                                limit = MOVIE_SHELF_LIMIT
                            )
                        )
                    }
                }
            }
        val traktWatchlistSeriesShelf = combine(
            activeTraktWatchlistState,
            preferencesRepository.parentalControlLevel
        ) { watchlist, level -> watchlist to level }
            .flatMapLatest { (watchlist, level) ->
                val seriesTmdbIds = watchlist.items.asSequence()
                    .filter { it.type == TraktWatchlistType.SHOW }
                    .map { it.tmdbId }
                    .toList()
                if (seriesTmdbIds.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    flow {
                        val series = seriesRepository.getSeriesByTmdbIds(provider.id, seriesTmdbIds)
                        emit(
                            orderedWatchlistItems(
                                watchlistItems = watchlist.items,
                                type = TraktWatchlistType.SHOW,
                                catalogItems = series.filter { !shouldHideVodFromHome(it, level) },
                                tmdbIdOf = Series::tmdbId,
                                idOf = Series::id,
                                limit = SERIES_SHELF_LIMIT
                            )
                        )
                    }
                }
            }
        val traktListShelves = combine(
            traktAccount.state,
            traktCustomLists.state,
            preferencesRepository.parentalControlLevel
        ) { account, lists, level -> Triple(account, lists, level) }
            .flatMapLatest { (account, lists, level) ->
                flow {
                    emit(
                        buildTraktListShelves(
                            account = account,
                            lists = lists,
                            loadMovies = { ids ->
                                movieRepository.getMoviesByTmdbIds(provider.id, ids)
                                    .filter { !shouldHideVodFromHome(it, level) }
                            },
                            loadSeries = { ids ->
                                seriesRepository.getSeriesByTmdbIds(provider.id, ids)
                                    .filter { !shouldHideVodFromHome(it, level) }
                            },
                            movieLimit = MOVIE_SHELF_LIMIT,
                            seriesLimit = SERIES_SHELF_LIMIT
                        )
                    )
                }
            }
            .distinctUntilChanged()
        val loads = DashboardShelfLoads()
        val baseContentShelves = combine(
            loads.track(observeFavoriteChannels(liveProviderIds), emptyList()),
            loads.track(observeRecentChannels(liveProviderIds), emptyList()),
            loads.track(observeContinueWatching(liveProviderIds.toSet(), combinedScopeId), ContinueWatchingShelf()),
            loads.track(movieShelf, emptyList()),
            loads.track(seriesShelf, emptyList())
        ) { favoriteChannels, recentChannels, continueWatchingShelf, recentMovies, recentSeries ->
            DashboardContentShelves(
                favoriteChannels = favoriteChannels,
                recentChannels = recentChannels,
                continueWatching = continueWatchingShelf.items,
                continueWatchingSeries = continueWatchingShelf.series,
                continueWatchingBlockedMovieIds = continueWatchingShelf.blockedMovieIds,
                continueWatchingDegraded = continueWatchingShelf.isDegraded,
                recentMovies = recentMovies,
                recentSeries = recentSeries
            )
        }
        val contentShelvesWithFavorites = combine(
            baseContentShelves,
            loads.track(observeFavoriteMovies(liveProviderIds), emptyList()),
            loads.track(observeFavoriteSeries(liveProviderIds), emptyList()),
            loads.track(
                observeContinueWatchingByScope(liveProviderIds.toSet(), ContinueWatchingScope.MOVIES, combinedScopeId),
                emptyList()
            ),
            loads.track(
                observeContinueWatchingByScope(liveProviderIds.toSet(), ContinueWatchingScope.SERIES, combinedScopeId),
                emptyList()
            )
        ) { shelves, favoriteMovies, favoriteSeries, continueWatchingMovies, continueWatchingSeriesItems ->
            shelves.copy(
                favoriteMovies = favoriteMovies,
                favoriteSeries = favoriteSeries,
                continueWatchingMovies = continueWatchingMovies,
                continueWatchingSeriesItems = continueWatchingSeriesItems
            )
        }
        val contentShelves = contentShelvesWithFavorites
            .combine(loads.track(topRatedMovieShelf, emptyList())) { shelves, topRatedMovies ->
                shelves.copy(topRatedMovies = topRatedMovies)
            }
            .combine(loads.track(recommendedMovieShelf, emptyList())) { shelves, recommendedMovies ->
            shelves.copy(
                recommendedMovies = recommendedMovies
            )
        }
        val pinnedMovieCategoriesShelf = loads.track(observePinnedMovieCategories(provider.id), emptyList())
        val pinnedSeriesCategoriesShelf = loads.track(observePinnedSeriesCategories(provider.id), emptyList())
        val contentShelvesWithPinned = combine(
            contentShelves,
            pinnedMovieCategoriesShelf,
            pinnedSeriesCategoriesShelf,
            loads.track(traktWatchlistMoviesShelf, emptyList()),
            loads.track(traktWatchlistSeriesShelf, emptyList())
        ) { shelves, pinnedMovies, pinnedSeries, watchlistMovies, watchlistSeries ->
            shelves.copy(
                pinnedMovieCategories = pinnedMovies,
                pinnedSeriesCategories = pinnedSeries,
                traktWatchlistMovies = watchlistMovies,
                traktWatchlistSeries = watchlistSeries
            )
        }.combine(loads.track(traktListShelves, emptyList())) { shelves, listShelves ->
            shelves.copy(traktListShelves = listShelves)
        }

        val baseSnapshot = combine(
            contentShelvesWithPinned,
            loads.track(
                buildLiveContext(
                    providerIds = liveProviderIds,
                    lastVisitedProviderId = provider.id.takeIf { combinedProfileId == null }
                ),
                DashboardLiveContext(lastVisitedCategory = null, shortcuts = emptyList())
            ),
            observeLiveChannelCount(liveProviderIds).onStart { emit(0) },
            movieRepository.getLibraryCount(provider.id).onStart { emit(0) },
            seriesRepository.getLibraryCount(provider.id).onStart { emit(0) }
        ) { shelves, liveContext, liveChannelCount, movieCount, seriesCount ->
            DashboardSnapshot(
                shelves = shelves,
                liveContext = liveContext,
                liveChannelCount = liveChannelCount,
                movieCount = movieCount,
                seriesCount = seriesCount,
                homeDashboardShelves = AppHomeDashboardShelf.defaultOrder,
                updateNotice = null,
                pinnedMovieCategories = shelves.pinnedMovieCategories,
                pinnedSeriesCategories = shelves.pinnedSeriesCategories
            )
        }

        // The account row changes with a sync, which must not rebuild all of Home.
        val accountProvider = providerRepository.getProviders()
            .map { providers -> providers.firstOrNull { it.id == provider.id } ?: provider }
            .onStart { emit(provider) }
            .distinctUntilChanged { old, new ->
                old.status == new.status && old.expirationDate == new.expirationDate
            }

        val snapshotWithFavoriteKeys = baseSnapshot.combine(
            loads.track(preferencesRepository.appHomeDashboardShelves, AppHomeDashboardShelf.defaultOrder)
        ) { snapshot, homeDashboardShelves ->
            snapshot.copy(homeDashboardShelves = homeDashboardShelves)
        }.combine(observeUpdateNotice().onStart { emit(null) }) { snapshot, updateNotice ->
            snapshot.copy(updateNotice = updateNotice)
        }.combine(observeFavoriteChannelKeys(liveProviderIds).onStart { emit(emptySet()) }) { snapshot, favoriteKeys ->
            snapshot.copy(favoriteChannelKeys = favoriteKeys)
        }

        // Read with the rows they belong to, so a protected card is never drawn open first.
        val lockedSnapshot = vodParentalAccess.withCardLocks(snapshotWithFavoriteKeys) { snapshot ->
            with(snapshot.shelves) { continueWatching + continueWatchingMovies + continueWatchingSeriesItems }
        }.map { (snapshot, locks) -> snapshot.copy(cardLocks = locks) }

        return combine(
            lockedSnapshot,
            syncManager.syncStateForProvider(provider.id).onStart { emit(SyncState.Idle) },
            accountProvider
        ) { snapshot, syncState, account ->
            DashboardUiState(
                provider = provider,
                cardLocks = snapshot.cardLocks,
                homeDashboardShelves = snapshot.homeDashboardShelves,
                favoriteChannels = snapshot.shelves.favoriteChannels,
                favoriteChannelKeys = snapshot.favoriteChannelKeys,
                recentChannels = snapshot.shelves.recentChannels,
                continueWatching = snapshot.shelves.continueWatching,
                continueWatchingSeries = snapshot.shelves.continueWatchingSeries,
                continueWatchingBlockedMovieIds = snapshot.shelves.continueWatchingBlockedMovieIds,
                continueWatchingMovies = snapshot.shelves.continueWatchingMovies,
                continueWatchingSeriesItems = snapshot.shelves.continueWatchingSeriesItems,
                continueWatchingDegraded = snapshot.shelves.continueWatchingDegraded,
                favoriteMovies = snapshot.shelves.favoriteMovies,
                favoriteSeries = snapshot.shelves.favoriteSeries,
                traktWatchlistMovies = snapshot.shelves.traktWatchlistMovies,
                traktWatchlistSeries = snapshot.shelves.traktWatchlistSeries,
                traktListShelves = snapshot.shelves.traktListShelves,
                recentMovies = snapshot.shelves.recentMovies,
                recentSeries = snapshot.shelves.recentSeries,
                topRatedMovies = snapshot.shelves.topRatedMovies,
                recommendedMovies = snapshot.shelves.recommendedMovies,
                pinnedMovieCategories = snapshot.pinnedMovieCategories,
                pinnedSeriesCategories = snapshot.pinnedSeriesCategories,
                lastLiveCategory = snapshot.liveContext.lastVisitedCategory,
                liveShortcuts = snapshot.liveContext.shortcuts,
                currentCombinedProfileId = combinedProfileId,
                stats = DashboardStats(
                    liveChannelCount = snapshot.liveChannelCount,
                    favoriteChannelCount = snapshot.shelves.favoriteChannels.size,
                    recentChannelCount = snapshot.shelves.recentChannels.size,
                    continueWatchingCount = snapshot.shelves.continueWatching.size,
                    movieLibraryCount = snapshot.movieCount,
                    seriesLibraryCount = snapshot.seriesCount
                ),
                feature = buildFeature(
                    providerName = provider.name,
                    recentChannels = snapshot.shelves.recentChannels,
                    continueWatching = snapshot.shelves.continueWatching,
                    continueWatchingDegraded = snapshot.shelves.continueWatchingDegraded,
                    recentMovies = snapshot.shelves.recentMovies,
                    recentSeries = snapshot.shelves.recentSeries
                ),
                providerHealth = DashboardProviderHealth(
                    status = account.status,
                    type = account.type,
                    lastSyncedAt = account.lastSyncedAt,
                    expirationDate = account.expirationDate,
                    maxConnections = account.maxConnections
                ),
                providerWarnings = listOfNotNull(
                    dashboardAccountNotice(account.type, account.status, account.expirationDate, System.currentTimeMillis())
                        ?.message(appContext)
                ) + SyncWarningFormatter.formatState(appContext, syncState),
                updateNotice = snapshot.updateNotice,
                contentSettled = loads.isSettled,
                isLoading = false
            )
        }
    }

    /** True when opening [channel] from Home must first be unlocked with the parental PIN. */
    suspend fun channelRequiresPin(channel: Channel): Boolean =
        (channel.isAdult || channel.isUserProtected) &&
            AdultContentVisibilityPolicy.requiresPin(preferencesRepository.parentalControlLevel.first())

    suspend fun requiresPin(movie: Movie): Boolean = vodParentalAccess.requiresPin(movie)

    suspend fun requiresPin(series: Series): Boolean = vodParentalAccess.requiresPin(series)

    suspend fun requiresPin(history: PlaybackHistory): Boolean = vodParentalAccess.requiresPin(history)

    suspend fun verifyPin(pin: String): Boolean = preferencesRepository.verifyParentalPin(pin)

    suspend fun explainRejectedPin(): com.streamvault.domain.usecase.ParentalPinRejection =
        com.streamvault.domain.usecase.parentalPinRejection(
            hasParentalPin = preferencesRepository.hasParentalPin.first(),
            lockoutRemainingMs = preferencesRepository.parentalPinLockoutRemainingMs()
        )

    private fun observeFavoriteChannels(providerIds: List<Long>): Flow<List<Channel>> =
        observeLiveFavorites(providerIds)
            .map { favorites ->
                favorites
                    .filter { it.groupId == null }
                    .sortedBy { it.position }
                    .map { it.contentId }
                    .take(FAVORITE_CHANNEL_CANDIDATE_LIMIT)
            }
            .flatMapLatest(::loadChannelsByOrderedIds)
            .combine(preferencesRepository.parentalControlLevel) { channels, level ->
                filterFavoriteChannelsForHome(channels, level)
            }

    /** Every favorite channel, also the ones the shelf leaves out, as (provider id, channel row id). */
    private fun observeFavoriteChannelKeys(providerIds: List<Long>): Flow<Set<Pair<Long, Long>>> =
        observeLiveFavorites(providerIds).map { favorites ->
            favorites.filter { it.groupId == null }.mapTo(HashSet()) { it.providerId to it.contentId }
        }

    private fun observeFavoriteMovies(providerIds: List<Long>): Flow<List<Movie>> =
        observeFavorites(providerIds, ContentType.MOVIE)
            .map { favorites ->
                favorites
                    .filter { it.groupId == null }
                    .sortedBy { it.position }
                    .map { it.contentId }
                    .take(MOVIE_SHELF_LIMIT)
            }
            .flatMapLatest(::loadMoviesByOrderedIds)
            .combine(preferencesRepository.parentalControlLevel) { movies, level ->
                movies
                    .filter { !shouldHideVodFromHome(it, level) }
                    .take(MOVIE_SHELF_LIMIT)
            }

    private fun observeFavoriteSeries(providerIds: List<Long>): Flow<List<Series>> =
        observeFavorites(providerIds, ContentType.SERIES)
            .map { favorites ->
                favorites
                    .filter { it.groupId == null }
                    .sortedBy { it.position }
                    .map { it.contentId }
                    .take(SERIES_SHELF_LIMIT)
            }
            .flatMapLatest(::loadSeriesByOrderedIds)
            .combine(preferencesRepository.parentalControlLevel) { series, level ->
                series
                    .filter { !shouldHideVodFromHome(it, level) }
                    .take(SERIES_SHELF_LIMIT)
            }

    private fun observeRecentChannels(providerIds: List<Long>): Flow<List<Channel>> =
        combine(
            preferencesRepository.showRecentChannelsCategory.flatMapLatest { show ->
                if (!show) flowOf(emptyList())
                else observeRecentLiveIds(providerIds, RECENT_CHANNEL_LIMIT)
                    .flatMapLatest(::loadChannelsByOrderedIds)
            },
            preferencesRepository.parentalControlLevel
        ) { channels, level ->
            AdultContentVisibilityPolicy.filterForAggregatedSurface(
                channels, level
            ) { isAdult || isUserProtected }
        }

    private fun observeContinueWatching(
        providerIds: Set<Long>,
        combinedScopeId: Long?
    ): Flow<ContinueWatchingShelf> =
        vodParentalAccess.filterContinueWatching(
            getContinueWatching(
                providerIds = providerIds,
                limit = CONTINUE_WATCHING_LIMIT,
                scope = ContinueWatchingScope.ALL_VOD
            ),
            combinedScopeId
        ).flatMapLatest { result ->
            when (result) {
                is ContinueWatchingResult.Items -> {
                    val seriesIds = result.items
                        .asSequence()
                        .filter { history ->
                            history.contentType == ContentType.SERIES || history.contentType == ContentType.SERIES_EPISODE
                        }
                        .map { history -> history.seriesId ?: history.contentId }
                        .distinct()
                        .toList()
                    val movieIds = result.items
                        .filter { it.contentType == ContentType.MOVIE || it.contentType == ContentType.VOD }
                        .map { it.contentId }
                        .distinct()
                    if (seriesIds.isEmpty() && movieIds.isEmpty()) {
                        flowOf(ContinueWatchingShelf(items = result.items))
                    } else {
                        combine(
                            if (seriesIds.isEmpty()) flowOf(emptyList()) else seriesRepository.getSeriesByIds(seriesIds),
                            if (movieIds.isEmpty()) flowOf(emptyList()) else movieRepository.getMoviesByIds(movieIds)
                        ) { series, movies ->
                            ContinueWatchingShelf(
                                items = result.items,
                                series = series.orderedByRequestedSeriesIds(seriesIds),
                                blockedMovieIds = movies
                                    .filter { it.isAdult || it.isUserProtected }
                                    .mapTo(HashSet()) { it.id }
                            )
                        }
                    }
                }
                ContinueWatchingResult.Degraded -> flowOf(ContinueWatchingShelf(isDegraded = true))
            }
        }

    private fun observeContinueWatchingByScope(
        providerIds: Set<Long>,
        scope: ContinueWatchingScope,
        combinedScopeId: Long?
    ): Flow<List<PlaybackHistory>> =
        vodParentalAccess.filterContinueWatching(
            getContinueWatching(
                providerIds = providerIds,
                limit = CONTINUE_WATCHING_LIMIT,
                scope = scope
            ),
            combinedScopeId
        ).map { result ->
            when (result) {
                is ContinueWatchingResult.Items -> result.items
                ContinueWatchingResult.Degraded -> emptyList()
            }
        }

    private fun buildLiveContext(
        providerIds: List<Long>,
        lastVisitedProviderId: Long?
    ): Flow<DashboardLiveContext> {
        if (providerIds.isEmpty()) {
            return flowOf(DashboardLiveContext(lastVisitedCategory = null, shortcuts = emptyList()))
        }

        return combine(
            getCustomCategories(providerIds, ContentType.LIVE),
            lastVisitedProviderId?.let(preferencesRepository::getLastLiveCategoryId) ?: flowOf(null),
            preferencesRepository.promotedLiveGroupIds
        ) { customCategories, lastVisitedCategoryId, promotedGroupIds ->
            val lastVisitedCategory = customCategories.firstOrNull { it.id == lastVisitedCategoryId }
            val shortcuts = buildList {
                lastVisitedCategory?.let {
                    add(
                        DashboardLiveShortcut(
                            label = appContext.getString(R.string.home_last_group),
                            detail = it.name,
                            categoryId = it.id,
                            type = DashboardShortcutType.LAST_GROUP
                        )
                    )
                }

                customCategories
                    .asSequence()
                    .filter { it.id != VirtualCategoryIds.FAVORITES }
                    .filter { it.count > 0 }
                    .sortedWith(
                        compareByDescending<Category> { category ->
                            val groupId = if (category.id < 0) -category.id else category.id
                            groupId in promotedGroupIds
                        }.thenByDescending { it.count }
                    )
                    .take(HOME_SHORTCUT_LIMIT)
                    .forEach { category ->
                        val groupId = if (category.id < 0) -category.id else category.id
                        add(
                            DashboardLiveShortcut(
                                label = category.name,
                                detail = if (groupId in promotedGroupIds) {
                                    appContext.resources.getQuantityString(R.plurals.dashboard_pinned_channels_format, category.count, category.count)
                                } else {
                                    appContext.resources.getQuantityString(R.plurals.dashboard_channels_format, category.count, category.count)
                                },
                                categoryId = category.id,
                                type = DashboardShortcutType.CUSTOM_GROUP
                            )
                        )
                    }
            }
                .distinctBy { it.categoryId ?: it.label }
                .take(HOME_SHORTCUT_LIMIT)

            DashboardLiveContext(
                lastVisitedCategory = lastVisitedCategory,
                shortcuts = shortcuts
            )
        }
    }

    private fun observeLiveChannelCount(providerIds: List<Long>): Flow<Int> = when (providerIds.size) {
        0 -> flowOf(0)
        1 -> channelRepository.getChannelCount(providerIds.first())
        else -> combine(providerIds.map { providerId ->
            channelRepository.getChannelCount(providerId)
        }) { counts ->
            counts.sum()
        }
    }

    private fun observeLiveFavorites(providerIds: List<Long>): Flow<List<Favorite>> = when (providerIds.size) {
        0 -> flowOf(emptyList())
        1 -> favoriteRepository.getFavorites(providerIds.first(), ContentType.LIVE)
        else -> favoriteRepository.getFavorites(providerIds, ContentType.LIVE)
    }

    private fun observeFavorites(providerIds: List<Long>, contentType: ContentType): Flow<List<Favorite>> = when (providerIds.size) {
        0 -> flowOf(emptyList())
        1 -> favoriteRepository.getFavorites(providerIds.first(), contentType)
        else -> favoriteRepository.getFavorites(providerIds, contentType)
    }

    private fun observeRecentLiveIds(providerIds: List<Long>, limit: Int): Flow<List<Long>> = when (providerIds.size) {
        0 -> flowOf(emptyList())
        1 -> playbackHistoryRepository.getRecentlyWatchedLiveByProvider(providerIds.first(), limit)
            .map { history ->
                history
                    .filter { it.contentType == ContentType.LIVE }
                    .sortedByDescending { it.lastWatchedAt }
                    .distinctBy { it.contentId }
                    .map { it.contentId }
                    .take(limit)
            }
        else -> combine(providerIds.map { providerId ->
            playbackHistoryRepository.getRecentlyWatchedLiveByProvider(providerId, limit)
        }) { histories ->
            histories.toList()
                .flatMap { it }
                .asSequence()
                .filter { it.contentType == ContentType.LIVE }
                .sortedByDescending { it.lastWatchedAt }
                .distinctBy { it.providerId to it.contentId }
                .map { it.contentId }
                .take(limit)
                .toList()
        }
    }

    private fun loadChannelsByOrderedIds(ids: List<Long>): Flow<List<Channel>> {
        if (ids.isEmpty()) return flowOf(emptyList())

        return channelRepository.getChannelsByIds(ids).map { channels ->
            channels.orderedByRequestedRawIds(ids)
        }
    }

    private fun loadMoviesByOrderedIds(ids: List<Long>): Flow<List<Movie>> {
        if (ids.isEmpty()) return flowOf(emptyList())

        return movieRepository.getMoviesByIds(ids).map { movies ->
            movies.orderedByRequestedMovieIds(ids)
        }
    }

    private fun loadSeriesByOrderedIds(ids: List<Long>): Flow<List<Series>> {
        if (ids.isEmpty()) return flowOf(emptyList())

        return seriesRepository.getSeriesByIds(ids).map { series ->
            series.orderedByRequestedSeriesIds(ids)
        }
    }

    private fun List<Movie>.orderedByRequestedMovieIds(requestedIds: List<Long>): List<Movie> {
        if (requestedIds.isEmpty()) return emptyList()
        val movieByRequestedId = buildMap<Long, Movie> {
            this@orderedByRequestedMovieIds.forEach { movie ->
                movie.rawMovieIdsForDashboard().forEach { rawMovieId ->
                    putIfAbsent(rawMovieId, movie)
                }
            }
        }
        return requestedIds.mapNotNull(movieByRequestedId::get).distinctBy { it.id }
    }

    private fun List<Series>.orderedByRequestedSeriesIds(requestedIds: List<Long>): List<Series> {
        if (requestedIds.isEmpty()) return emptyList()
        val seriesByRequestedId = buildMap<Long, Series> {
            this@orderedByRequestedSeriesIds.forEach { series ->
                series.rawSeriesIdsForDashboard().forEach { rawSeriesId ->
                    putIfAbsent(rawSeriesId, series)
                }
            }
        }
        return requestedIds.mapNotNull(seriesByRequestedId::get).distinctBy { it.id }
    }

    private fun Series.rawSeriesIdsForDashboard(): List<Long> =
        variants.map { it.rawSeriesId }.ifEmpty { listOf(selectedVariantId ?: id) }

    private fun Movie.rawMovieIdsForDashboard(): List<Long> =
        variants.map { it.rawMovieId }.ifEmpty { listOf(id) }

    private fun observeUpdateNotice(): Flow<DashboardUpdateNotice?> =
        appUpdatePort.notice.map { notice ->
            notice?.let {
                DashboardUpdateNotice(
                    latestVersionName = it.latestVersionName,
                    downloadSha256 = it.downloadSha256,
                    actionState = it.action
                )
            }
        }

    private fun buildFeature(
        providerName: String,
        recentChannels: List<Channel>,
        continueWatching: List<PlaybackHistory>,
        continueWatchingDegraded: Boolean,
        recentMovies: List<Movie>,
        recentSeries: List<Series>
    ): DashboardFeature {
        // When continue-watching is empty due to a transient IO failure, do not silently
        // fall through to an unrelated hero — surface an explicit degraded state instead.
        if (continueWatching.isEmpty() && continueWatchingDegraded) {
            return DashboardFeature(
                title = appContext.getString(R.string.dashboard_resume_unavailable),
                summary = appContext.getString(R.string.dashboard_resume_unavailable_detail),
                artworkUrl = null,
                actionLabel = appContext.getString(R.string.dashboard_continue_watching),
                actionType = DashboardFeatureAction.CONTINUE_WATCHING
            )
        }
        val resumeItem = continueWatching.firstOrNull()
        if (resumeItem != null) {
            val detail = when (resumeItem.contentType) {
                ContentType.MOVIE,
                ContentType.VOD -> appContext.getString(R.string.dashboard_resume_movie)
                ContentType.SERIES -> appContext.getString(R.string.dashboard_resume_series)
                ContentType.SERIES_EPISODE -> {
                    if (resumeItem.seasonNumber != null && resumeItem.episodeNumber != null) {
                        appContext.getString(R.string.dashboard_resume_episode_format, resumeItem.seasonNumber, resumeItem.episodeNumber)
                    } else {
                        appContext.getString(R.string.dashboard_resume_episode)
                    }
                }
                ContentType.LIVE -> appContext.getString(R.string.dashboard_resume_live)
            }
            return DashboardFeature(
                title = resumeItem.title,
                summary = detail,
                artworkUrl = resumeItem.posterUrl,
                actionLabel = appContext.getString(R.string.dashboard_continue_watching),
                actionType = DashboardFeatureAction.CONTINUE_WATCHING
            )
        }

        recentChannels.firstOrNull()?.let { channel ->
            return DashboardFeature(
                title = channel.name,
                summary = appContext.getString(R.string.dashboard_jump_back_live),
                artworkUrl = channel.logoUrl,
                actionLabel = appContext.getString(R.string.dashboard_watch_live),
                actionType = DashboardFeatureAction.LIVE
            )
        }

        recentMovies.firstOrNull()?.let { movie ->
            return DashboardFeature(
                title = movie.name,
                summary = movie.year ?: appContext.getString(R.string.dashboard_fresh_movie_pick),
                artworkUrl = movie.backdropUrl ?: movie.posterUrl,
                actionLabel = appContext.getString(R.string.dashboard_open_movies),
                actionType = DashboardFeatureAction.MOVIES
            )
        }

        recentSeries.firstOrNull()?.let { series ->
            return DashboardFeature(
                title = series.name,
                summary = appContext.getString(R.string.dashboard_updated_series),
                artworkUrl = series.backdropUrl ?: series.posterUrl,
                actionLabel = appContext.getString(R.string.dashboard_open_series),
                actionType = DashboardFeatureAction.SERIES
            )
        }

        return DashboardFeature(
            title = providerName,
            summary = appContext.getString(R.string.dashboard_library_ready),
            artworkUrl = null,
            actionLabel = appContext.getString(R.string.dashboard_open_live_tv),
            actionType = DashboardFeatureAction.LIVE
        )
    }

    private fun movieFreshnessScore(movie: Movie): Long {
        return parseDateScore(movie.releaseDate)
            ?: movie.year?.toIntOrNull()?.toLong()
            ?: movie.id
    }

    private fun seriesFreshnessScore(series: Series): Long {
        return series.lastModified
            .takeIf { it > 0L }
            ?: parseDateScore(series.releaseDate)
            ?: series.id
    }

    private fun shouldHideVodFromHome(movie: Movie, level: Int): Boolean {
        if (AdultContentVisibilityPolicy.showInAggregatedSurfaces(level)) return false
        if (movie.isAdult || movie.isUserProtected) return true
        return titleLooksExplicit(movie.name)
    }

    private fun shouldHideVodFromHome(series: Series, level: Int): Boolean {
        if (AdultContentVisibilityPolicy.showInAggregatedSurfaces(level)) return false
        if (series.isAdult || series.isUserProtected) return true
        return titleLooksExplicit(series.name)
    }

    private fun shouldHideVodCategoryFromHome(category: Category, level: Int): Boolean =
        !AdultContentVisibilityPolicy.showInAggregatedSurfaces(level) &&
            (category.isAdult || category.isUserProtected)

    private fun parseDateScore(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null

        return runCatching {
            LocalDate.parse(raw, DateTimeFormatter.ISO_LOCAL_DATE).toEpochDay()
        }.getOrNull()
            ?: runCatching {
                Year.parse(raw, DateTimeFormatter.ofPattern("yyyy")).atDay(1).toEpochDay()
            }.getOrNull()
    }

    fun setHomeDashboardShelves(shelves: List<AppHomeDashboardShelf>) {
        viewModelScope.launch {
            preferencesRepository.setAppHomeDashboardShelves(
                AppHomeDashboardShelf.normalizeForStorage(shelves)
            )
        }
    }

    fun resetHomeDashboardShelves() {
        viewModelScope.launch {
            preferencesRepository.setAppHomeDashboardShelves(AppHomeDashboardShelf.defaultOrder)
        }
    }

    fun installDownloadedUpdate() {
        viewModelScope.launch {
            val expectedSha256 = _uiState.value.updateNotice?.downloadSha256
            when (val result = appUpdatePort.installDownloadedUpdate(expectedSha256)) {
                is com.streamvault.domain.model.Result.Error -> {
                    _uiState.value = _uiState.value.copy(userMessage = result.message)
                }
                is com.streamvault.domain.model.Result.Success -> {
                    _uiState.value = _uiState.value.copy(
                        userMessage = appContext.getString(R.string.settings_update_install_started)
                    )
                }
                else -> Unit
            }
        }
    }

    fun onRemoveContinueWatching(history: PlaybackHistory) {
        viewModelScope.launch {
            if (removeContinueWatchingItem(history) is com.streamvault.domain.model.Result.Error) {
                showUserMessage(R.string.continue_watching_remove_failed)
            }
        }
    }

    fun onMarkContinueWatchingWatched(history: PlaybackHistory) {
        viewModelScope.launch {
            if (markAsWatched(history) is com.streamvault.domain.model.Result.Error) {
                showUserMessage(R.string.continue_watching_mark_watched_failed)
            }
        }
    }

    /** Removes [favoriteIds], the rows of [channel] that are favorites, or adds the channel when there are none. */
    fun onToggleChannelFavorite(channel: Channel, favoriteIds: List<Long>) {
        viewModelScope.launch {
            val results = if (favoriteIds.isNotEmpty()) {
                favoriteIds.map { favoriteRepository.removeFavorite(channel.providerId, it, ContentType.LIVE) }
            } else {
                listOf(favoriteRepository.addFavorite(channel.providerId, channel.id, ContentType.LIVE))
            }
            if (results.any { it is com.streamvault.domain.model.Result.Error }) {
                showUserMessage(R.string.channel_menu_action_failed)
            }
        }
    }

    fun onRemoveRecentChannel(channel: Channel) {
        viewModelScope.launch {
            val result = playbackHistoryRepository.removeFromHistory(channel.id, ContentType.LIVE, channel.providerId)
            if (result is com.streamvault.domain.model.Result.Error) {
                showUserMessage(R.string.channel_menu_action_failed)
            }
        }
    }

    private fun showUserMessage(messageRes: Int) {
        _uiState.value = _uiState.value.copy(userMessage = appContext.getString(messageRes))
    }

    private val heroMovieResolver = HeroMovieResolver(movieRepository)
    private val heroSeriesResolver = HeroSeriesResolver(seriesRepository)

    /** [target] with its full local row, and one provider details call when the backdrop or plot is missing. */
    internal suspend fun resolveHomeHero(target: HomeHeroTarget): VodHeroModel = when (target) {
        is HomeHeroTarget.FreshMovie -> heroMovieResolver.resolve(target.movie).toVodHeroModel()
        is HomeHeroTarget.FreshSeries -> heroSeriesResolver.resolve(target.series).toVodHeroModel()
        is HomeHeroTarget.Resume -> {
            val history = target.history
            val movie = if (history.contentType == ContentType.MOVIE || history.contentType == ContentType.VOD) {
                movieRepository.getMovie(history.contentId)
            } else {
                null
            }
            when {
                target.series != null -> heroSeriesResolver.resolve(target.series).toVodHeroModel()
                movie != null -> heroMovieResolver.resolve(movie).toVodHeroModel()
                else -> target.placeholderModel()
            }
        }
    }

    fun userMessageShown() {
        _uiState.value = _uiState.value.copy(userMessage = null)
    }
}

private data class DashboardLiveContext(
    val lastVisitedCategory: Category?,
    val shortcuts: List<DashboardLiveShortcut>
)

private data class ContinueWatchingShelf(
    val items: List<PlaybackHistory> = emptyList(),
    val series: List<Series> = emptyList(),
    val blockedMovieIds: Set<Long> = emptySet(),
    val isDegraded: Boolean = false
)

private data class DashboardContentShelves(
    val favoriteChannels: List<Channel>,
    val recentChannels: List<Channel>,
    val continueWatching: List<PlaybackHistory>,
    val continueWatchingSeries: List<Series> = emptyList(),
    val continueWatchingBlockedMovieIds: Set<Long> = emptySet(),
    val continueWatchingMovies: List<PlaybackHistory> = emptyList(),
    val continueWatchingSeriesItems: List<PlaybackHistory> = emptyList(),
    val continueWatchingDegraded: Boolean = false,
    val favoriteMovies: List<Movie> = emptyList(),
    val favoriteSeries: List<Series> = emptyList(),
    val traktWatchlistMovies: List<Movie> = emptyList(),
    val traktWatchlistSeries: List<Series> = emptyList(),
    val traktListShelves: List<DashboardTraktListShelf> = emptyList(),
    val recentMovies: List<Movie>,
    val recentSeries: List<Series>,
    val topRatedMovies: List<Movie> = emptyList(),
    val recommendedMovies: List<Movie> = emptyList(),
    val pinnedMovieCategories: List<DashboardPinnedShelf<Movie>> = emptyList(),
    val pinnedSeriesCategories: List<DashboardPinnedShelf<Series>> = emptyList()
)

private data class DashboardSnapshot(
    val shelves: DashboardContentShelves,
    val liveContext: DashboardLiveContext,
    val liveChannelCount: Int,
    val movieCount: Int,
    val seriesCount: Int,
    val homeDashboardShelves: List<AppHomeDashboardShelf>,
    val updateNotice: DashboardUpdateNotice?,
    val pinnedMovieCategories: List<DashboardPinnedShelf<Movie>> = emptyList(),
    val pinnedSeriesCategories: List<DashboardPinnedShelf<Series>> = emptyList(),
    val favoriteChannelKeys: Set<Pair<Long, Long>> = emptySet(),
    val cardLocks: CardLocks = CardLocks()
)

data class DashboardUiState(
    val provider: Provider? = null,
    val cardLocks: CardLocks = CardLocks(),
    val homeDashboardShelves: List<AppHomeDashboardShelf> = AppHomeDashboardShelf.defaultOrder,
    val favoriteChannels: List<Channel> = emptyList(),
    val favoriteChannelKeys: Set<Pair<Long, Long>> = emptySet(),
    val recentChannels: List<Channel> = emptyList(),
    val continueWatching: List<PlaybackHistory> = emptyList(),
    val continueWatchingSeries: List<Series> = emptyList(),
    val continueWatchingBlockedMovieIds: Set<Long> = emptySet(),
    val continueWatchingMovies: List<PlaybackHistory> = emptyList(),
    val continueWatchingSeriesItems: List<PlaybackHistory> = emptyList(),
    val continueWatchingDegraded: Boolean = false,
    val favoriteMovies: List<Movie> = emptyList(),
    val favoriteSeries: List<Series> = emptyList(),
    val traktWatchlistMovies: List<Movie> = emptyList(),
    val traktWatchlistSeries: List<Series> = emptyList(),
    val traktListShelves: List<DashboardTraktListShelf> = emptyList(),
    val recentMovies: List<Movie> = emptyList(),
    val recentSeries: List<Series> = emptyList(),
    val topRatedMovies: List<Movie> = emptyList(),
    val recommendedMovies: List<Movie> = emptyList(),
    val pinnedMovieCategories: List<DashboardPinnedShelf<Movie>> = emptyList(),
    val pinnedSeriesCategories: List<DashboardPinnedShelf<Series>> = emptyList(),
    val lastLiveCategory: Category? = null,
    val liveShortcuts: List<DashboardLiveShortcut> = emptyList(),
    val feature: DashboardFeature = DashboardFeature(),
    val providerHealth: DashboardProviderHealth = DashboardProviderHealth(),
    val providerWarnings: List<String> = emptyList(),
    val currentCombinedProfileId: Long? = null,
    val updateNotice: DashboardUpdateNotice? = null,
    val stats: DashboardStats = DashboardStats(),
    val userMessage: String? = null,
    /** Every shelf has delivered its data, so an empty shelf really is empty. */
    val contentSettled: Boolean = false,
    val isLoading: Boolean = true
)

/** A pinned category's row on Home. Two categories can share a [label], so the id tells them apart. */
data class DashboardPinnedShelf<T>(
    val categoryId: Long,
    val label: String,
    val items: List<T>
)

data class DashboardUpdateNotice(
    val latestVersionName: String,
    val downloadSha256: String?,
    val actionState: CatalogUpdateAction
) {
    val installReady: Boolean
        get() = actionState == CatalogUpdateAction.InstallLatest

    val installPermissionRequired: Boolean
        get() = actionState == CatalogUpdateAction.InstallPermissionRequired
}

data class DashboardProviderHealth(
    val status: ProviderStatus = ProviderStatus.UNKNOWN,
    val type: ProviderType = ProviderType.M3U,
    val lastSyncedAt: Long = 0L,
    val expirationDate: Long? = null,
    val maxConnections: Int = 1
)

data class DashboardStats(
    val liveChannelCount: Int = 0,
    val favoriteChannelCount: Int = 0,
    val recentChannelCount: Int = 0,
    val continueWatchingCount: Int = 0,
    val movieLibraryCount: Int = 0,
    val seriesLibraryCount: Int = 0
)

data class DashboardFeature(
    val title: String = "",
    val summary: String = "",
    val artworkUrl: String? = null,
    val actionLabel: String = "",
    val actionType: DashboardFeatureAction = DashboardFeatureAction.LIVE
)

enum class DashboardFeatureAction {
    LIVE,
    CONTINUE_WATCHING,
    MOVIES,
    SERIES
}

data class DashboardLiveShortcut(
    val label: String,
    val detail: String,
    val categoryId: Long?,
    val type: DashboardShortcutType
)

enum class DashboardShortcutType {
    FAVORITES,
    RECENT,
    LAST_GROUP,
    CUSTOM_GROUP
}

internal const val FAVORITE_CHANNEL_LIMIT = 12

/**
 * Favourite channels shelf follows the same aggregated-surface rule as recent channels: adult or
 * user-protected channels are hidden from Home unless the parental level allows them. At levels
 * that show them (see [DashboardViewModel.channelRequiresPin]) a click asks for the PIN first. The
 * limit is applied after the filter so protected favourites cannot empty the shelf.
 */
internal fun filterFavoriteChannelsForHome(channels: List<Channel>, level: Int): List<Channel> =
    AdultContentVisibilityPolicy.filterForAggregatedSurface(channels, level) { isAdult || isUserProtected }
        .take(FAVORITE_CHANNEL_LIMIT)

/** The rows of [channel] (one per quality when channels are grouped) that are favorites. */
internal fun favoriteRowIds(channel: Channel, favoriteKeys: Set<Pair<Long, Long>>): List<Long> =
    channel.allVariantRawIds().filter { (channel.providerId to it) in favoriteKeys }

// Only words that no innocent title uses: "Sex Education", "Young Adult" and "Adult Swim" are not
// adult by their title. Adult categories are flagged separately.
private val explicitTitleRegex = Regex("porn|xxx|hentai|\\berotic|\\badults only\\b|18\\+")

internal fun titleLooksExplicit(title: String): Boolean =
    explicitTitleRegex.containsMatchIn(title.lowercase())
