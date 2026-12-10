package com.streamvault.domain.usecase

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.util.isPlaybackComplete
import com.streamvault.domain.util.shouldRethrowDomainFlowFailure
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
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

        return continueWatchingWindow(
            providerIds = normalizedProviderIds,
            limit = limit,
            scope = scope,
            requireResumePosition = requireResumePosition,
            fetchLimit = limit.coerceAtLeast(1)
        )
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
     * History mixes live zapping and finished titles with resumable ones, and the repository
     * applies its LIMIT before this filter. Widen the window until [limit] eligible rows are
     * found, the history is exhausted, or [MAX_HISTORY_WINDOW] rows have been scanned.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun continueWatchingWindow(
        providerIds: Set<Long>,
        limit: Int,
        scope: ContinueWatchingScope,
        requireResumePosition: Boolean,
        fetchLimit: Int
    ): Flow<List<PlaybackHistory>> = recentHistory(providerIds, fetchLimit).flatMapLatest { rows ->
        val items = rows.toContinueWatching(limit, scope, requireResumePosition)
        if (items.size >= limit || rows.size < fetchLimit || fetchLimit >= MAX_HISTORY_WINDOW) {
            flowOf(items)
        } else {
            continueWatchingWindow(
                providerIds = providerIds,
                limit = limit,
                scope = scope,
                requireResumePosition = requireResumePosition,
                fetchLimit = (fetchLimit.toLong() * HISTORY_WINDOW_GROWTH)
                    .coerceAtMost(MAX_HISTORY_WINDOW.toLong()).toInt()
            )
        }
    }

    private fun recentHistory(providerIds: Set<Long>, fetchLimit: Int): Flow<List<PlaybackHistory>> =
        if (providerIds.size == 1) {
            playbackHistoryRepository.getRecentlyWatchedByProvider(providerIds.first(), fetchLimit)
        } else {
            playbackHistoryRepository.getRecentlyWatchedByProviders(providerIds, fetchLimit)
        }

    private fun List<PlaybackHistory>.toContinueWatching(
        limit: Int,
        scope: ContinueWatchingScope,
        requireResumePosition: Boolean
    ): List<PlaybackHistory> = asSequence()
        .filter { entry -> scope.matches(entry.contentType) }
        .filterNot { entry -> entry.isPlaybackFinished() }
        .filter { entry -> !requireResumePosition || entry.isResumeEligible() }
        .distinctBy(::continueWatchingKey)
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
        const val HISTORY_WINDOW_GROWTH = 4
        const val MAX_HISTORY_WINDOW = 2_000
    }
}

/**
 * True when a movie or episode row is past the completion threshold, so the shelf drops it. Series and live rows
 * never count as finished. Shared with [RemoveContinueWatchingItem] so both agree on what is still on the shelf.
 */
internal fun PlaybackHistory.isPlaybackFinished(): Boolean = when (contentType) {
    ContentType.MOVIE,
    ContentType.SERIES_EPISODE -> isPlaybackComplete(resumePositionMs, totalDurationMs)
    ContentType.SERIES,
    ContentType.LIVE,
    ContentType.VOD -> false
}
