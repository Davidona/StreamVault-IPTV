package com.streamvault.feature.catalog.presentation.vod

import com.streamvault.domain.model.*
import com.streamvault.domain.repository.*
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.trakt.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*

@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeVodFeatured(
    series: Boolean, preferences: SettingsPreferences, sources: Flow<VodSectionSource?>,
    movies: MovieRepository?, shows: SeriesRepository?, playback: PlaybackHistoryRepository,
    watchlist: TraktWatchlist, account: TraktAccount,
): Flow<VodFeaturedSelection?> {
    val seed = kotlin.random.Random.nextInt()
    val activeWatchlist = combine(watchlist.state, account.state, preferences.isIncognitoMode) { watch, signedIn, incognito ->
        if (!incognito && signedIn.connected && signedIn.username == watch.accountUsername) watch
        else TraktWatchlistState()
    }
    val mode = (if (series) preferences.seriesFeaturedMode else preferences.movieFeaturedMode).distinctUntilChanged()
    val type = if (series) ContentType.SERIES else ContentType.MOVIE
    // The hero shows what the screen browses: one provider, or the members of a combined source.
    return sources.distinctUntilChangedBy { it?.scopeId to it?.memberProviderIds }.flatMapLatest { source ->
        if (source == null) return@flatMapLatest flowOf(null)
        val memberIds = source.memberProviderIds
        mode.flatMapLatest { stored ->
            val selectedMode = VodFeaturedMode.fromStorage(stored, series)
            if (selectedMode == VodFeaturedMode.HIDDEN) return@flatMapLatest flowOf(null)
            val recent = if (memberIds.size == 1) playback.getRecentlyWatchedByProvider(memberIds.single(), 5000)
                else playback.getRecentlyWatchedByProviders(memberIds.toSet(), 5000)
            val resumeMode = selectedMode == VodFeaturedMode.CONTINUE_WATCHING || selectedMode == VodFeaturedMode.UP_NEXT
            // Each member's own hidden categories, plus those hidden in the combined list.
            val combinedHidden = if (source.isCombined) preferences.getHiddenCategoryIds(source.scopeId, type)
                else flowOf(emptySet())
            val hiddenByMember = combine(memberIds.map { id ->
                combine(preferences.getHiddenCategoryIds(id, type), combinedHidden, ::Pair).flatMapLatest { (own, combined) ->
                    if (combined.isEmpty()) flowOf(id to own)
                    else (if (series) shows!!.getCategories(id) else movies!!.getCategories(id)).map { categories ->
                        id to own + categories.map { it.id }.filter { CombinedVodScope.categoryId(id, it) in combined }
                    }
                }
            }) { it.toMap() }.distinctUntilChanged()
            // Titles with history: the resume modes pick among them, Random and For you need them to know what was seen.
            val watchedIds = recent.map { rows ->
                rows.filter {
                    if (series) it.contentType == ContentType.SERIES || it.contentType == ContentType.SERIES_EPISODE
                    else it.contentType == ContentType.MOVIE || it.contentType == ContentType.VOD
                }.map { if (series) it.seriesId ?: it.contentId else it.contentId }.distinct()
            }.distinctUntilChanged()
            val order = when (selectedMode) {
                VodFeaturedMode.LATEST_RELEASE -> FeaturedPoolOrder.LATEST_RELEASE
                VodFeaturedMode.RANDOM -> FeaturedPoolOrder.SAMPLE
                else -> FeaturedPoolOrder.NEWEST
            }
            val needsWatched = selectedMode == VodFeaturedMode.RANDOM || selectedMode == VodFeaturedMode.FOR_YOU
            val poolRequests = combine(hiddenByMember, preferences.parentalControlLevel) { hidden, level ->
                hidden.mapValues { (_, ids) -> FeaturedPoolRequest(order, ids, excludeAdult = level > 0, seed = seed) }
            }.distinctUntilChanged()
            fun <T> rows(
                pool: (Long, FeaturedPoolRequest) -> Flow<List<T>>,
                byIds: (List<Long>) -> Flow<List<T>>,
                idOf: (T) -> Long,
            ): Flow<List<T>> {
                val watched = watchedIds.flatMapLatest { ids -> if (ids.isEmpty()) flowOf(emptyList()) else byIds(ids) }
                if (resumeMode) return watched
                val pooled = poolRequests.flatMapLatest { requests ->
                    requests.map { (id, request) -> pool(id, request) }
                        .reduce { all, next -> all.combine(next) { a, b -> a + b } }
                }
                return if (!needsWatched) pooled
                    else pooled.combine(watched) { items, seen -> (items + seen).distinctBy(idOf) }
            }
            val movieRows = if (series) null else rows(
                { id, request -> movies!!.getFeaturedPool(id, request) }, { movies!!.getMoviesByIds(it) }, Movie::id)
            val seriesRows = if (!series) null else rows(
                { id, request -> shows!!.getFeaturedPool(id, request) }, { shows!!.getSeriesByIds(it) }, Series::id)
            val candidates = if (series) seriesRows!!.map { items -> items.map {
                FeaturedCandidate(it.id, it.providerId, it.name, it.plot, it.releaseDate, it.lastModified,
                    it.genre, it.rating, it.tmdbId, series = it)
            } } else movieRows!!.combine(activeWatchlist) { items, watch ->
                if (selectedMode != VodFeaturedMode.FOR_YOU || !watch.connected) items
                else {
                    // Browse projections omit movie TMDB IDs; enrich watchlist seeds through the identity query.
                    val ids = watch.items.filter { it.type == TraktWatchlistType.MOVIE }.map { it.tmdbId }
                    val seeds = if (ids.isEmpty()) emptyList() else movies!!.getMoviesByTmdbIds(source.scopeId, ids)
                    (items + seeds).associateBy { it.id }.values.toList()
                }
            }.map { items -> items.map {
                FeaturedCandidate(it.id, it.providerId, it.name, it.plot, it.releaseDate?.takeIf { date -> releaseTimestamp(date) != Long.MIN_VALUE } ?: it.year, it.addedAt,
                    it.genre, it.rating, it.tmdbId, movie = it)
            } }
            combine(candidates, recent,
                hiddenByMember,
                preferences.parentalControlLevel, activeWatchlist) { items, history, hidden, level, watch ->
                val safe = items.filter { item ->
                    val category = item.movie?.categoryId ?: item.series?.categoryId
                    category !in hidden[item.providerId].orEmpty() && (level == 0 ||
                        !(item.movie?.let { it.isAdult || it.isUserProtected }
                            ?: item.series?.let { it.isAdult || it.isUserProtected } ?: false))
                }
                val relevantHistory = history.filter { if (series) it.contentType == ContentType.SERIES ||
                    it.contentType == ContentType.SERIES_EPISODE else it.contentType == ContentType.MOVIE || it.contentType == ContentType.VOD }
                val identities = if (watch.connected) watch.items.filter {
                    it.type == if (series) TraktWatchlistType.SHOW else TraktWatchlistType.MOVIE
                }.map { it.tmdbId }.toSet() else emptySet()
                Triple(selectFeatured(selectedMode, safe, relevantHistory, identities, seed), relevantHistory, selectedMode)
            }.distinctUntilChanged().mapLatest { (selection, history, selectedMode) ->
                if (selection == null || selectedMode != VodFeaturedMode.UP_NEXT) return@mapLatest selection
                // Try recently watched shows in order; a caught-up show must not mask another show's next episode.
                val remaining = mutableListOf<PlaybackHistory>().apply { addAll(history) }
                var proposal: VodFeaturedSelection? = selection
                val candidatesForNext = candidates.first()
                repeat(10) {
                    val proposed = proposal ?: return@mapLatest null
                    val current = proposed.history ?: return@mapLatest null
                    val completed = current.watchedStatus != PlaybackWatchedStatus.IN_PROGRESS ||
                        current.totalDurationMs > 0 && current.resumePositionMs.toDouble() / current.totalDurationMs >= .9
                    if (!completed) return@mapLatest proposed
                    val owner = proposed.candidate.providerId
                    val details = shows!!.getSeriesDetails(owner, proposed.candidate.id).getOrNull()
                    val next = details?.let { nextFeaturedEpisode(it, current, history) }
                    if (next != null) {
                        val progress = history.firstOrNull { it.providerId == owner && it.contentId == next.id }
                        return@mapLatest proposed.copy(episode = next.copy(
                            providerId = owner, seriesId = proposed.candidate.id,
                            watchProgress = progress?.resumePositionMs ?: next.watchProgress))
                    }
                    val showId = current.seriesId ?: current.contentId
                    remaining.removeAll { (it.seriesId ?: it.contentId) == showId }
                    proposal = selectFeatured(selectedMode, candidatesForNext, remaining, emptySet(), seed)
                }
                null
            }.catch { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                java.util.logging.Logger.getLogger("VodFeatured").warning("Selection unavailable: ${error.javaClass.simpleName}")
                emit(null)
            }
        }.onStart { emit(null) }
    }.flowOn(kotlinx.coroutines.Dispatchers.Default)
}
