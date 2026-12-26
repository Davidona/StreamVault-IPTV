package com.streamvault.domain.usecase

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.util.isPlaybackComplete
import com.streamvault.domain.util.shouldRethrowDomainFlowFailure
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.util.logging.Level
import java.util.logging.Logger

enum class ContinueWatchingScope {
    ALL_VOD,
    MOVIES,
    SERIES
}

sealed class ContinueWatchingResult {
    data class Items(val items: List<PlaybackHistory>) : ContinueWatchingResult()
    data object Degraded : ContinueWatchingResult()
}

class GetContinueWatching @Inject constructor(
    private val playbackHistoryRepository: PlaybackHistoryRepository
) {
    private val logger = Logger.getLogger("GetContinueWatching")

    operator fun invoke(
        providerId: Long,
        limit: Int = 24,
        scope: ContinueWatchingScope = ContinueWatchingScope.ALL_VOD,
        requireResumePosition: Boolean = false
    ): Flow<ContinueWatchingResult> = invoke(
        providerIds = setOf(providerId),
        limit = limit,
        scope = scope,
        requireResumePosition = requireResumePosition
    )

    operator fun invoke(
        providerIds: Set<Long>,
        limit: Int = 24,
        scope: ContinueWatchingScope = ContinueWatchingScope.ALL_VOD,
        requireResumePosition: Boolean = false
    ): Flow<ContinueWatchingResult> {
        val normalizedProviderIds = providerIds.filterTo(linkedSetOf()) { it > 0L }
        if (normalizedProviderIds.isEmpty()) {
            return flowOf(ContinueWatchingResult.Items(emptyList()))
        }

        return candidateItems(normalizedProviderIds, limit, scope, requireResumePosition, candidateWindow(limit))
            .distinctUntilChanged()
            .map<List<PlaybackHistory>, ContinueWatchingResult> { items -> ContinueWatchingResult.Items(items) }
            .catch { error ->
                if (error.shouldRethrowDomainFlowFailure()) {
                    throw error
                }
                logger.log(Level.WARNING, "Failed to build continue watching list", error)
                emit(ContinueWatchingResult.Degraded)
            }
    }

    /**
     * Scope filtering, completion and per-series de-duplication run after the SQL window, so a full
     * window that yields fewer than [limit] items is widened (bounded by [MAX_CANDIDATE_WINDOW]).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun candidateItems(
        providerIds: Set<Long>,
        limit: Int,
        scope: ContinueWatchingScope,
        requireResumePosition: Boolean,
        window: Int
    ): Flow<List<PlaybackHistory>> = playbackHistoryRepository
        .getContinueWatchingCandidates(providerIds, window)
        .flatMapLatest { rows ->
            val items = rows.toContinueWatching(limit, scope, requireResumePosition)
            if (items.size < limit && rows.size >= window && window < MAX_CANDIDATE_WINDOW) {
                candidateItems(
                    providerIds, limit, scope, requireResumePosition,
                    (window.toLong() * WIDEN_FACTOR).coerceAtMost(MAX_CANDIDATE_WINDOW.toLong()).toInt()
                )
            } else {
                flowOf(items)
            }
        }

    /**
     * The repository already drops LIVE rows and clearly finished movies in SQL, so one bounded live
     * query is enough; the window only needs headroom for scope filtering and series de-duplication.
     */
    private fun candidateWindow(limit: Int): Int =
        (limit.coerceAtLeast(1).toLong() * CANDIDATE_WINDOW_FACTOR)
            .coerceIn(MIN_CANDIDATE_WINDOW.toLong(), MAX_CANDIDATE_WINDOW.toLong()).toInt()

    /**
     * Rows arrive newest first. A series is represented by one episode, see [decidingSeriesRow], picked
     * before finished rows are dropped: when that episode is finished the series leaves the shelf
     * instead of falling back to an older episode left unfinished (#411).
     */
    private fun List<PlaybackHistory>.toContinueWatching(
        limit: Int,
        scope: ContinueWatchingScope,
        requireResumePosition: Boolean
    ): List<PlaybackHistory> = asSequence()
        .filter { entry -> scope.matches(entry.contentType) }
        .groupBy(::continueWatchingKey).values.asSequence()
        .mapNotNull { rows -> rows.decidingSeriesRow() }
        .sortedByDescending { entry -> entry.lastWatchedAt }
        .filterNot { entry -> entry.isPlaybackFinished() }
        .filter { entry -> !requireResumePosition || entry.isResumeEligible() }
        .take(limit)
        .toList()

    private fun ContinueWatchingScope.matches(contentType: ContentType): Boolean = when (this) {
        ContinueWatchingScope.ALL_VOD -> contentType != ContentType.LIVE
        ContinueWatchingScope.MOVIES -> contentType == ContentType.MOVIE
        ContinueWatchingScope.SERIES -> contentType == ContentType.SERIES || contentType == ContentType.SERIES_EPISODE
    }

    private fun continueWatchingKey(entry: PlaybackHistory): String = when (entry.contentType) {
        ContentType.MOVIE -> "movie:${entry.contentId}"
        ContentType.SERIES,
        ContentType.SERIES_EPISODE -> "series:${entry.seriesId?.takeIf { it > 0L } ?: entry.contentId}"
        ContentType.LIVE -> "live:${entry.contentId}"
        ContentType.VOD -> "vod:${entry.contentId}"
    }

    private fun PlaybackHistory.isResumeEligible(): Boolean = when (contentType) {
        ContentType.MOVIE,
        ContentType.SERIES_EPISODE -> resumePositionMs > 0L
        ContentType.SERIES -> true
        ContentType.LIVE,
        ContentType.VOD -> false
    }

    private companion object {
        const val CANDIDATE_WINDOW_FACTOR = 8
        const val WIDEN_FACTOR = 4
        const val MIN_CANDIDATE_WINDOW = 200
        const val MAX_CANDIDATE_WINDOW = 2_000
    }
}

/**
 * True when a movie or episode row is marked watched or is past the completion threshold. A watched mark counts
 * without any position: a title imported from Trakt may have no known duration. Series and live rows never count
 * as finished. Decides Continue watching, resume and the watched filters.
 */
fun PlaybackHistory.isPlaybackFinished(): Boolean = when (contentType) {
    ContentType.MOVIE,
    ContentType.SERIES_EPISODE -> watchedStatus != PlaybackWatchedStatus.IN_PROGRESS ||
        isPlaybackComplete(resumePositionMs, totalDurationMs)
    ContentType.SERIES,
    ContentType.LIVE,
    ContentType.VOD -> false
}
