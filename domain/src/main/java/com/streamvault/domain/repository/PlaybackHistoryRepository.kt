package com.streamvault.domain.repository

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Result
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
    /** Exact provider/series match, including progress waiting to be flushed. */
    suspend fun getLatestEpisodeHistoryForSeries(providerId: Long, seriesId: Long): PlaybackHistory? = null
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
}
