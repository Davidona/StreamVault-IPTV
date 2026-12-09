package com.streamvault.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.PlaybackHistoryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class GetContinueWatchingWindowTest {

    @Test
    fun `single bounded candidate query finds resumable rows under many live zaps`() = runTest {
        val repository = RecordingRepository(liveRows(count = 3_000, startAt = 10_000L) + movie(contentId = 5L, lastWatchedAt = 10L))

        val result = GetContinueWatching(repository)(providerId = 1L, limit = 2).items()

        assertThat(result.map { it.contentId }).containsExactly(5L)
        assertThat(repository.requestedLimits).hasSize(1)
        assertThat(repository.requestedLimits.single()).isAtMost(2_000)
    }

    @Test
    fun `result matches legacy window filtering on mixed history`() = runTest {
        val mixed = liveRows(count = 500, startAt = 50_000L) +
            (1L..6L).map { movie(contentId = it, lastWatchedAt = 40_000L - it, resume = 118_000L) } +
            (20L..40L).map {
                movie(contentId = it, lastWatchedAt = 30_000L - it).copy(
                    contentType = if (it % 2L == 0L) ContentType.SERIES_EPISODE else ContentType.MOVIE,
                    seriesId = if (it % 2L == 0L) it % 3L + 1L else null
                )
            } +
            movie(contentId = 99L, lastWatchedAt = 1L, resume = 30_000L)
        val repository = RecordingRepository(mixed)

        val result = GetContinueWatching(repository)(providerId = 1L, limit = 5).items()

        assertThat(result).isEqualTo(legacyResult(mixed, limit = 5))
        assertThat(result).isNotEmpty()
    }

    // The previous implementation: widen the raw window until enough eligible rows are found.
    private fun legacyResult(history: List<PlaybackHistory>, limit: Int): List<PlaybackHistory> {
        var fetch = limit
        while (true) {
            val rows = history.take(fetch)
            val items = rows.asSequence()
                .filter { it.contentType != ContentType.LIVE }
                .filterNot {
                    (it.contentType == ContentType.MOVIE || it.contentType == ContentType.SERIES_EPISODE) &&
                        com.streamvault.domain.util.isPlaybackComplete(it.resumePositionMs, it.totalDurationMs)
                }
                .distinctBy {
                    when (it.contentType) {
                        ContentType.SERIES, ContentType.SERIES_EPISODE -> "series:${it.seriesId?.takeIf { id -> id > 0L } ?: it.contentId}"
                        else -> "${it.contentType}:${it.contentId}"
                    }
                }
                .take(limit).toList()
            if (items.size >= limit || rows.size < fetch) return items
            fetch *= 4
        }
    }

    @Test
    fun `movies scope widens the window past many newer episodes`() = runTest {
        val episodes = (1L..450L).map {
            movie(contentId = it, lastWatchedAt = 100_000L - it).copy(
                contentType = ContentType.SERIES_EPISODE,
                seriesId = it
            )
        }
        val repository = RecordingRepository(episodes + movie(contentId = 9_000L, lastWatchedAt = 1L))

        val result = GetContinueWatching(repository)(
            providerId = 1L,
            limit = 2,
            scope = ContinueWatchingScope.MOVIES
        ).items()

        assertThat(result.map { it.contentId }).containsExactly(9_000L)
        assertThat(repository.requestedLimits.first()).isEqualTo(200)
        assertThat(repository.requestedLimits.size).isGreaterThan(1)
        assertThat(repository.requestedLimits.max()).isAtMost(2_000)
    }

    @Test
    fun `completed movies are skipped`() = runTest {
        val finished = (1L..6L).map {
            movie(contentId = it, lastWatchedAt = 1_000L - it, resume = 118_000L)
        }
        val open = movie(contentId = 99L, lastWatchedAt = 1L, resume = 30_000L)
        val repository = RecordingRepository(finished + open)

        val result = GetContinueWatching(repository)(providerId = 1L, limit = 1).items()

        assertThat(result.map { it.contentId }).containsExactly(99L)
    }

    @Test
    fun `non-positive provider ids are dropped and an empty set skips the repository`() = runTest {
        val repository = RecordingRepository(listOf(movie(contentId = 1L, lastWatchedAt = 5L)))

        val result = GetContinueWatching(repository)(providerIds = setOf(0L, -3L), limit = 5).items()

        assertThat(result).isEmpty()
        assertThat(repository.requestedLimits).isEmpty()
    }

    @Test
    fun `zero limit coerces the first fetch to one row and returns nothing`() = runTest {
        val repository = RecordingRepository(listOf(movie(contentId = 1L, lastWatchedAt = 5L)))

        val result = GetContinueWatching(repository)(providerId = 1L, limit = 0).items()

        assertThat(result).isEmpty()
        assertThat(repository.requestedLimits).hasSize(1)
    }

    private suspend fun Flow<ContinueWatchingResult>.items(): List<PlaybackHistory> {
        val result = first()
        check(result is ContinueWatchingResult.Items) { "Expected Items but got $result" }
        return result.items
    }

    private fun liveRows(count: Int, startAt: Long): List<PlaybackHistory> =
        (0 until count).map { index ->
            PlaybackHistory(
                contentId = 100_000L + index,
                contentType = ContentType.LIVE,
                providerId = 1L,
                title = "live-$index",
                streamUrl = "https://example.com/live/$index",
                lastWatchedAt = startAt + count - index
            )
        }

    private fun movie(contentId: Long, lastWatchedAt: Long, resume: Long = 30_000L) = PlaybackHistory(
        contentId = contentId,
        contentType = ContentType.MOVIE,
        providerId = 1L,
        title = "movie-$contentId",
        streamUrl = "https://example.com/movie/$contentId",
        resumePositionMs = resume,
        totalDurationMs = 120_000L,
        lastWatchedAt = lastWatchedAt
    )

    private class RecordingRepository(private val history: List<PlaybackHistory>) : PlaybackHistoryRepository {
        val requestedLimits = mutableListOf<Int>()

        override fun getRecentlyWatched(limit: Int): Flow<List<PlaybackHistory>> = flowOf(history.take(limit))
        override fun getRecentlyWatchedByProvider(providerId: Long, limit: Int): Flow<List<PlaybackHistory>> {
            requestedLimits += limit
            return flowOf(history.filter { it.providerId == providerId }.take(limit))
        }
        override fun getRecentlyWatchedByProviders(providerIds: Set<Long>, limit: Int): Flow<List<PlaybackHistory>> {
            requestedLimits += limit
            return flowOf(history.filter { it.providerId in providerIds }.take(limit))
        }
        override fun getContinueWatchingCandidates(providerIds: Set<Long>, limit: Int): Flow<List<PlaybackHistory>> {
            requestedLimits += limit
            return flowOf(history.filter { it.providerId in providerIds && it.contentType != ContentType.LIVE }.take(limit))
        }
        override fun getUnwatchedCount(providerId: Long, seriesId: Long): Flow<Int> = flowOf(0)
        override suspend fun getPlaybackHistory(
            contentId: Long,
            contentType: ContentType,
            providerId: Long,
            seriesId: Long?,
            seasonNumber: Int?,
            episodeNumber: Int?
        ): PlaybackHistory? = null
        override suspend fun markAsWatched(history: PlaybackHistory) = Result.success(Unit)
        override suspend fun recordPlayback(history: PlaybackHistory) = Result.success(Unit)
        override suspend fun updateResumePosition(history: PlaybackHistory) = Result.success(Unit)
        override suspend fun flushPendingProgress() = Result.success(Unit)
        override suspend fun removeFromHistory(contentId: Long, contentType: ContentType, providerId: Long) = Result.success(Unit)
        override suspend fun clearAllHistory() = Result.success(Unit)
        override suspend fun clearHistoryForProvider(providerId: Long) = Result.success(Unit)
        override suspend fun clearLiveHistoryForProvider(providerId: Long) = Result.success(Unit)
    }
}
