package com.streamvault.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import com.streamvault.domain.repository.PlaybackHistoryRepository
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class GetContinueWatchingTest {

    @Test
    fun collapses_multiple_episode_entries_into_one_series_resume() = runTest {
        val useCase = GetContinueWatching(
            playbackHistoryRepository = FakePlaybackHistoryRepository(
                history = listOf(
                    history(contentId = 21L, type = ContentType.SERIES_EPISODE, seriesId = 7L, lastWatchedAt = 300L, resumePositionMs = 50_000L),
                    history(contentId = 20L, type = ContentType.SERIES_EPISODE, seriesId = 7L, lastWatchedAt = 200L, resumePositionMs = 40_000L),
                    history(contentId = 11L, type = ContentType.MOVIE, lastWatchedAt = 100L, resumePositionMs = 10_000L)
                )
            )
        )

        val result = useCase(providerId = 1L, limit = 5).collectOnce()

        assertThat(result).hasSize(2)
        assertThat(result.first().contentId).isEqualTo(21L)
        assertThat(result.last().contentId).isEqualTo(11L)
    }

    @Test
    fun a_finished_latest_episode_takes_the_series_off_the_shelf_instead_of_an_older_unfinished_one() = runTest {
        // #411: episodes 5 and 6 were watched to the end; episode 3 was left half-way long before.
        val useCase = GetContinueWatching(
            playbackHistoryRepository = FakePlaybackHistoryRepository(
                history = listOf(
                    history(contentId = 6L, type = ContentType.SERIES_EPISODE, seriesId = 7L, lastWatchedAt = 500L, resumePositionMs = 120_000L),
                    history(contentId = 5L, type = ContentType.SERIES_EPISODE, seriesId = 7L, lastWatchedAt = 400L, resumePositionMs = 120_000L),
                    history(contentId = 11L, type = ContentType.MOVIE, lastWatchedAt = 300L, resumePositionMs = 10_000L),
                    history(contentId = 3L, type = ContentType.SERIES_EPISODE, seriesId = 7L, lastWatchedAt = 100L, resumePositionMs = 60_000L)
                )
            )
        )

        val result = useCase(providerId = 1L, limit = 5).collectOnce()

        assertThat(result.map { it.contentId }).containsExactly(11L)
    }

    @Test
    fun an_episode_marked_watched_short_of_the_threshold_still_counts_as_finished() = runTest {
        val useCase = GetContinueWatching(
            playbackHistoryRepository = FakePlaybackHistoryRepository(
                history = listOf(
                    history(
                        contentId = 6L, type = ContentType.SERIES_EPISODE, seriesId = 7L, lastWatchedAt = 500L,
                        resumePositionMs = 100_000L, status = PlaybackWatchedStatus.COMPLETED_MANUAL
                    ),
                    history(contentId = 5L, type = ContentType.SERIES_EPISODE, seriesId = 7L, lastWatchedAt = 400L, resumePositionMs = 30_000L),
                    history(
                        contentId = 12L, type = ContentType.MOVIE, lastWatchedAt = 300L,
                        resumePositionMs = 60_000L, status = PlaybackWatchedStatus.COMPLETED_MANUAL
                    )
                )
            )
        )

        val result = useCase(providerId = 1L, limit = 5).collectOnce()

        assertThat(result).isEmpty()
    }

    @Test
    fun the_series_card_follows_the_latest_episode_even_when_an_older_one_is_further_along() = runTest {
        val useCase = GetContinueWatching(
            playbackHistoryRepository = FakePlaybackHistoryRepository(
                history = listOf(
                    history(contentId = 7L, type = ContentType.SERIES_EPISODE, seriesId = 7L, lastWatchedAt = 500L, resumePositionMs = 20_000L),
                    history(contentId = 6L, type = ContentType.SERIES_EPISODE, seriesId = 7L, lastWatchedAt = 400L, resumePositionMs = 120_000L),
                    history(contentId = 5L, type = ContentType.SERIES_EPISODE, seriesId = 7L, lastWatchedAt = 300L, resumePositionMs = 90_000L)
                )
            )
        )

        val result = useCase(providerId = 1L, limit = 5).collectOnce()

        assertThat(result.map { it.contentId }).containsExactly(7L)
    }

    @Test
    fun marking_an_earlier_season_leaves_the_half_watched_episode_on_the_shelf() = runTest {
        val marks = (1L..3L).map {
            episode(id = 100L + it, season = 1, number = it.toInt(), at = 500L, status = PlaybackWatchedStatus.COMPLETED_MANUAL)
        }
        val halfWatched = episode(id = 305L, season = 3, number = 5, at = 100L, positionMs = 30_000L)
        val useCase = GetContinueWatching(FakePlaybackHistoryRepository(history = marks + halfWatched))

        assertThat(useCase(providerId = 1L, limit = 5).collectOnce().map { it.contentId }).containsExactly(305L)
    }

    @Test
    fun marking_past_the_half_watched_episode_takes_the_series_off_the_shelf() = runTest {
        val useCase = GetContinueWatching(
            FakePlaybackHistoryRepository(
                history = listOf(
                    episode(id = 106L, season = 1, number = 6, at = 500L, status = PlaybackWatchedStatus.COMPLETED_MANUAL),
                    episode(id = 105L, season = 1, number = 5, at = 100L, positionMs = 30_000L)
                )
            )
        )

        assertThat(useCase(providerId = 1L, limit = 5).collectOnce()).isEmpty()
    }

    @Test
    fun a_marked_special_does_not_replace_the_half_watched_episode() = runTest {
        val special = episode(id = 9L, season = 0, number = 9, at = 500L, status = PlaybackWatchedStatus.COMPLETED_MANUAL)
        val halfWatched = episode(id = 101L, season = 1, number = 1, at = 100L, positionMs = 30_000L)

        assertThat(listOf(special, halfWatched).decidingSeriesRow()).isEqualTo(halfWatched)
        // The other way round the regular episode comes first, so the special stays.
        val halfSpecial = special.copy(watchedStatus = PlaybackWatchedStatus.IN_PROGRESS, resumePositionMs = 30_000L, lastWatchedAt = 100L)
        val markedRegular = halfWatched.copy(watchedStatus = PlaybackWatchedStatus.COMPLETED_MANUAL, lastWatchedAt = 500L)
        assertThat(listOf(markedRegular, halfSpecial).decidingSeriesRow()).isEqualTo(halfSpecial)
    }

    @Test
    fun movie_scope_keeps_only_movies() = runTest {
        val useCase = GetContinueWatching(
            playbackHistoryRepository = FakePlaybackHistoryRepository(
                history = listOf(
                    history(contentId = 1L, type = ContentType.MOVIE, lastWatchedAt = 300L, resumePositionMs = 15_000L),
                    history(contentId = 2L, type = ContentType.SERIES_EPISODE, seriesId = 9L, lastWatchedAt = 200L, resumePositionMs = 15_000L)
                )
            )
        )

        val result = useCase(providerId = 1L, scope = ContinueWatchingScope.MOVIES).collectOnce()

        assertThat(result.map { it.contentId }).containsExactly(1L)
    }

    @Test
    fun require_resume_position_filters_out_unstarted_movies_and_episodes() = runTest {
        val useCase = GetContinueWatching(
            playbackHistoryRepository = FakePlaybackHistoryRepository(
                history = listOf(
                    history(contentId = 1L, type = ContentType.MOVIE, lastWatchedAt = 400L, resumePositionMs = 0L),
                    history(contentId = 2L, type = ContentType.SERIES, seriesId = 2L, lastWatchedAt = 300L, resumePositionMs = 0L),
                    history(contentId = 3L, type = ContentType.SERIES_EPISODE, seriesId = 3L, lastWatchedAt = 200L, resumePositionMs = 0L),
                    history(contentId = 4L, type = ContentType.MOVIE, lastWatchedAt = 100L, resumePositionMs = 25_000L)
                )
            )
        )

        val result = useCase(providerId = 1L, requireResumePosition = true).collectOnce()

        assertThat(result.map { it.contentId }).containsExactly(2L, 4L).inOrder()
    }

    @Test
    fun aggregates_selected_provider_ids_only() = runTest {
        val useCase = GetContinueWatching(
            playbackHistoryRepository = FakePlaybackHistoryRepository(
                history = listOf(
                    history(contentId = 20L, type = ContentType.SERIES_EPISODE, providerId = 2L, seriesId = 5L, lastWatchedAt = 300L, resumePositionMs = 15_000L),
                    history(contentId = 10L, type = ContentType.MOVIE, providerId = 1L, lastWatchedAt = 200L, resumePositionMs = 12_000L),
                    history(contentId = 30L, type = ContentType.MOVIE, providerId = 3L, lastWatchedAt = 100L, resumePositionMs = 9_000L)
                )
            )
        )

        val result = useCase(setOf(1L, 2L), limit = 5).collectOnce()

        assertThat(result.map { it.providerId to it.contentId }).containsExactly(
            2L to 20L,
            1L to 10L
        ).inOrder()
    }

    @Test
    fun multi_provider_requests_use_provider_set_repository_path() = runTest {
        val repository = FakePlaybackHistoryRepository(
            history = listOf(
                history(contentId = 99L, type = ContentType.MOVIE, providerId = 99L, lastWatchedAt = 500L, resumePositionMs = 12_000L)
            ),
            multiProviderHistory = listOf(
                history(contentId = 20L, type = ContentType.SERIES_EPISODE, providerId = 2L, seriesId = 5L, lastWatchedAt = 300L, resumePositionMs = 15_000L),
                history(contentId = 10L, type = ContentType.MOVIE, providerId = 1L, lastWatchedAt = 200L, resumePositionMs = 12_000L)
            )
        )
        val useCase = GetContinueWatching(playbackHistoryRepository = repository)

        val result = useCase(setOf(1L, 2L), limit = 5).collectOnce()

        assertThat(result.map { it.providerId to it.contentId }).containsExactly(
            2L to 20L,
            1L to 10L
        ).inOrder()
        assertThat(repository.lastRequestedProviderIds).containsExactly(1L, 2L)
    }

    @Test
    fun recent_live_zapping_does_not_push_resumable_movie_out_of_the_window() = runTest {
        val liveZaps = (1L..40L).map { index ->
            history(contentId = 1_000L + index, type = ContentType.LIVE, lastWatchedAt = 1_000L + index, resumePositionMs = 0L)
        }.reversed()
        val movie = history(contentId = 7L, type = ContentType.MOVIE, lastWatchedAt = 10L, resumePositionMs = 30_000L)
        val useCase = GetContinueWatching(
            playbackHistoryRepository = FakePlaybackHistoryRepository(history = liveZaps + movie)
        )

        val result = useCase(providerId = 1L, limit = 12, requireResumePosition = true).collectOnce()

        assertThat(result.map { it.contentId }).containsExactly(7L)
    }

    @Test
    fun returns_degraded_on_recoverable_io_failure() = runTest {
        val useCase = GetContinueWatching(
            playbackHistoryRepository = FakePlaybackHistoryRepository(
                historyFlow = flow { throw IOException("network failure") }
            )
        )

        val result = useCase(providerId = 1L).first()

        assertThat(result).isEqualTo(ContinueWatchingResult.Degraded)
    }

    @Test
    fun degrades_on_database_style_runtime_failures() = runTest {
        class FakeSQLiteException(message: String) : RuntimeException(message)
        listOf<Throwable>(
            FakeSQLiteException("disk full"),
            IllegalStateException("Room cannot verify the data integrity")
        ).forEach { failure ->
            val useCase = GetContinueWatching(
                playbackHistoryRepository = FakePlaybackHistoryRepository(historyFlow = flow { throw failure })
            )

            assertThat(useCase(providerId = 1L).first()).isEqualTo(ContinueWatchingResult.Degraded)
        }
    }

    @Test
    fun rethrows_errors_and_cancellation() = runTest {
        listOf<Throwable>(OutOfMemoryError("oom"), NoClassDefFoundError("x"), CancellationException("cancelled"))
            .forEach { failure ->
                val useCase = GetContinueWatching(
                    playbackHistoryRepository = FakePlaybackHistoryRepository(historyFlow = flow { throw failure })
                )

                val thrown = try {
                    useCase(providerId = 1L).first()
                    null
                } catch (error: Throwable) {
                    error
                }

                assertThat(thrown).isInstanceOf(failure::class.java)
            }
    }

    private suspend fun Flow<ContinueWatchingResult>.collectOnce(): List<PlaybackHistory> =
        first().let { result ->
            check(result is ContinueWatchingResult.Items) { "Expected Items but got $result" }
            result.items
        }

    private fun episode(
        id: Long, season: Int, number: Int, at: Long, positionMs: Long = 120_000L,
        status: PlaybackWatchedStatus = PlaybackWatchedStatus.IN_PROGRESS
    ) = history(
        contentId = id, type = ContentType.SERIES_EPISODE, seriesId = 7L, lastWatchedAt = at,
        resumePositionMs = positionMs, status = status
    ).copy(seasonNumber = season, episodeNumber = number)

    private fun history(
        contentId: Long,
        type: ContentType,
        providerId: Long = 1L,
        seriesId: Long? = null,
        lastWatchedAt: Long,
        resumePositionMs: Long,
        status: PlaybackWatchedStatus = PlaybackWatchedStatus.IN_PROGRESS
    ) = PlaybackHistory(
        contentId = contentId,
        contentType = type,
        providerId = providerId,
        title = "$type-$contentId",
        streamUrl = "https://example.com/$contentId",
        resumePositionMs = resumePositionMs,
        totalDurationMs = 120_000L,
        lastWatchedAt = lastWatchedAt,
        seriesId = seriesId,
        watchedStatus = status
    )

    private class FakePlaybackHistoryRepository(
        private val history: List<PlaybackHistory> = emptyList(),
        private val multiProviderHistory: List<PlaybackHistory> = history,
        private val historyFlow: Flow<List<PlaybackHistory>>? = null
    ) : PlaybackHistoryRepository {
        var lastRequestedProviderIds: Set<Long>? = null

        override fun getRecentlyWatched(limit: Int): Flow<List<PlaybackHistory>> = historyFlow ?: flowOf(history.take(limit))
        override fun getRecentlyWatchedByProvider(providerId: Long, limit: Int): Flow<List<PlaybackHistory>> =
            historyFlow ?: flowOf(history.filter { it.providerId == providerId }.take(limit))
        override fun getRecentlyWatchedByProviders(providerIds: Set<Long>, limit: Int): Flow<List<PlaybackHistory>> {
            lastRequestedProviderIds = providerIds
            return historyFlow ?: flowOf(multiProviderHistory.filter { it.providerId in providerIds }.take(limit))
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
        override suspend fun markAsWatched(history: PlaybackHistory) = com.streamvault.domain.model.Result.success(Unit)
        override suspend fun recordPlayback(history: PlaybackHistory) = com.streamvault.domain.model.Result.success(Unit)
        override suspend fun updateResumePosition(history: PlaybackHistory) = com.streamvault.domain.model.Result.success(Unit)
        override suspend fun flushPendingProgress() = com.streamvault.domain.model.Result.success(Unit)
        override suspend fun removeFromHistory(contentId: Long, contentType: ContentType, providerId: Long) = com.streamvault.domain.model.Result.success(Unit)
        override suspend fun clearAllHistory() = com.streamvault.domain.model.Result.success(Unit)
        override suspend fun clearHistoryForProvider(providerId: Long) = com.streamvault.domain.model.Result.success(Unit)
        override suspend fun clearLiveHistoryForProvider(providerId: Long) = com.streamvault.domain.model.Result.success(Unit)
    }
}
