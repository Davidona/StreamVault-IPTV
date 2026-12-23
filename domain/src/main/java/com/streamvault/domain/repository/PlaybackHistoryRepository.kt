package com.streamvault.domain.repository

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.SeriesWatchState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

interface PlaybackHistoryRepository {
    /** Nonblocking actual-playing-time sample; persistence and privacy checks belong to the repository. */
    fun sampleLiveUsage(sample: com.streamvault.domain.model.LiveWatchSample) = Unit
    suspend fun isIncognitoModeEnabled(): Boolean = false
    fun getRecentlyWatched(limit: Int = 100): Flow<List<PlaybackHistory>>
    suspend fun getRecentlyWatchedPage(offset: Int, limit: Int): List<PlaybackHistory> {
        require(offset >= 0)
        require(limit > 0)
        val endExclusive = offset.toLong() + limit
        require(endExclusive <= Int.MAX_VALUE)
        return getRecentlyWatched(endExclusive.toInt()).first().drop(offset).take(limit)
    }
    fun getRecentlyWatchedByProvider(providerId: Long, limit: Int = 100): Flow<List<PlaybackHistory>>
    fun getRecentlyWatchedByProviders(providerIds: Set<Long>, limit: Int = 100): Flow<List<PlaybackHistory>>
    /** Newest-first live rows only, so that films and episodes do not push channels out of [limit]. */
    fun getRecentlyWatchedLiveByProvider(providerId: Long, limit: Int): Flow<List<PlaybackHistory>> =
        getRecentlyWatchedByProvider(providerId).map { rows ->
            rows.filter { it.contentType == ContentType.LIVE }.take(limit)
        }
    /**
     * Newest-first history rows that can still be continue-watching candidates: never LIVE and
     * not clearly finished. Exact completion, scope and de-duplication are applied by the caller.
     * One bounded query, so callers do not need to widen a window over live zapping history.
     */
    fun getContinueWatchingCandidates(providerIds: Set<Long>, limit: Int): Flow<List<PlaybackHistory>> =
        getRecentlyWatchedByProviders(providerIds, limit).map { rows ->
            rows.filter { it.contentType != ContentType.LIVE }
        }
    fun getUnwatchedCount(providerId: Long, seriesId: Long): Flow<Int>
    /** For lists filtered in memory; [seriesIds] may come from several providers. */
    suspend fun getSeriesWatchState(seriesIds: List<Long>): SeriesWatchState = SeriesWatchState()
    /** Exact provider/series match, including progress waiting to be flushed. */
    suspend fun getLatestEpisodeHistoryForSeries(providerId: Long, seriesId: Long): PlaybackHistory? = null
    /** All episode history of these series, plus the provider's episode rows that name no series. */
    suspend fun getEpisodeHistoryForSeries(providerId: Long, seriesIds: List<Long>): List<PlaybackHistory> = emptyList()
    suspend fun getPlaybackHistory(
        contentId: Long,
        contentType: ContentType,
        providerId: Long,
        seriesId: Long? = null,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null
    ): PlaybackHistory?

    suspend fun markAsWatched(history: PlaybackHistory): Result<Unit>
    suspend fun importTraktHistory(history: PlaybackHistory,
        identity: com.streamvault.domain.trakt.TraktMediaIdentity,
        match: com.streamvault.domain.trakt.TraktHistoryMatch): Result<Boolean> =
        Result.error("History import is unavailable")
    suspend fun recordPlayback(history: PlaybackHistory): Result<Unit>
    suspend fun updateResumePosition(history: PlaybackHistory): Result<Unit>
    suspend fun flushPendingProgress(): Result<Unit>
    suspend fun removeFromHistory(contentId: Long, contentType: ContentType, providerId: Long): Result<Unit>
    suspend fun clearAllHistory(): Result<Unit>
    suspend fun clearHistoryForProvider(providerId: Long): Result<Unit>
    suspend fun clearLiveHistoryForProvider(providerId: Long): Result<Unit>

    /**
     * Emits after a local change other devices should see: a progress save, a completion, a removal or a clear.
     * Changes written by [applyRemoteProgress] do not emit, so a pull never triggers an upload of itself.
     */
    val syncableHistoryChanges: Flow<Unit> get() = kotlinx.coroutines.flow.emptyFlow()

    /** Newest-first movie and episode rows that have a provider id, including progress waiting to be flushed. */
    suspend fun getSyncableHistory(limit: Int): List<PlaybackHistory> = emptyList()

    /** Removals recorded at or after [sinceMs], newest first. */
    suspend fun getHistoryRemovals(sinceMs: Long): List<com.streamvault.domain.sync.progress.PlaybackHistoryRemoval> =
        emptyList()

    /**
     * Whether [history], a title that has no history row, was removed from history at or after [watchedAtMs].
     */
    suspend fun wasRemovedFromHistorySince(history: PlaybackHistory, watchedAtMs: Long): Result<Boolean> =
        Result.success(false)

    /** Deletes removal records older than [beforeMs]. */
    suspend fun pruneHistoryRemovals(beforeMs: Long): Result<Unit> = Result.success(Unit)

    /**
     * Merges progress from another device with [com.streamvault.domain.sync.progress.WatchProgressMergePolicy].
     * Does nothing while incognito mode is on. Returns the rows written or deleted, and the newer changes held back
     * because their title is playing here.
     */
    suspend fun applyRemoteProgress(
        changes: List<com.streamvault.domain.sync.progress.RemoteProgressChange>,
        nowMs: Long,
    ): Result<com.streamvault.domain.sync.progress.RemoteProgressApplyResult> =
        Result.success(com.streamvault.domain.sync.progress.RemoteProgressApplyResult(applied = 0))
}
