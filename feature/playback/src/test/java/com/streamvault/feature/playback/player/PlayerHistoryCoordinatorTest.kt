package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.stremio.StremioPlaybackHistory
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.StremioPlaybackHistoryRepository
import com.streamvault.domain.usecase.MarkAsWatched
import com.streamvault.feature.playback.api.PlaybackSurfaceRefreshPort
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PlayerHistoryCoordinatorTest {

    @Test
    fun `markAsWatched delegates to the use case`() = runTest {
        val repository = mock<PlaybackHistoryRepository>()
        val history = PlaybackHistory(
            contentId = 1L,
            contentType = ContentType.MOVIE,
            providerId = 1L,
            title = "Movie",
            streamUrl = "https://example.com/movie.mkv",
            resumePositionMs = 40_000L,
            totalDurationMs = 100_000L
        )
        val expected = Result.success(Unit)
        val played = history.copy(watchedStatus = com.streamvault.domain.model.PlaybackWatchedStatus.COMPLETED_AUTO)
        whenever(repository.markAsWatched(played)).thenReturn(expected)
        val coordinator = PlayerHistoryCoordinator(
            repository = repository,
            stremioRepository = mock<StremioPlaybackHistoryRepository>(),
            playbackSurfaceRefreshPort = mock<PlaybackSurfaceRefreshPort>(),
            markAsWatched = MarkAsWatched(repository),
            watchProgressSync = mock<com.streamvault.domain.sync.progress.WatchProgressSync>()
        )

        val result = coordinator.markAsWatched(history)

        assertThat(result).isEqualTo(expected)
        verify(repository).markAsWatched(eq(played))
    }

    @Test
    fun `a stremio title is saved only outside incognito mode`() = runTest {
        val repository = mock<PlaybackHistoryRepository>()
        val stremio = mock<StremioPlaybackHistoryRepository>()
        val history = StremioPlaybackHistory(
            contentKey = "key", mediaType = "movie", exactVideoId = "tt1", title = "Title",
            resumePositionMs = 60_000L, totalDurationMs = 600_000L, catalogOriginKey = "origin"
        )
        whenever(stremio.save(history)).thenReturn(Result.success(Unit))
        val coordinator = PlayerHistoryCoordinator(
            repository = repository,
            stremioRepository = stremio,
            playbackSurfaceRefreshPort = mock<PlaybackSurfaceRefreshPort>(),
            markAsWatched = MarkAsWatched(repository),
            watchProgressSync = mock<com.streamvault.domain.sync.progress.WatchProgressSync>()
        )

        whenever(repository.isIncognitoModeEnabled()).thenReturn(true)
        assertThat(coordinator.saveStremioPlaybackHistory(history).isSuccess).isTrue()
        verify(stremio, never()).save(any())

        whenever(repository.isIncognitoModeEnabled()).thenReturn(false)
        coordinator.saveStremioPlaybackHistory(history)
        verify(stremio).save(history)
    }

    @Test
    fun `requestImmediateProgressUpload asks for an immediate push`() {
        val sync = mock<com.streamvault.domain.sync.progress.WatchProgressSync>()
        val coordinator = PlayerHistoryCoordinator(
            repository = mock<PlaybackHistoryRepository>(),
            stremioRepository = mock<StremioPlaybackHistoryRepository>(),
            playbackSurfaceRefreshPort = mock<PlaybackSurfaceRefreshPort>(),
            markAsWatched = MarkAsWatched(mock<PlaybackHistoryRepository>()),
            watchProgressSync = sync
        )

        coordinator.requestImmediateProgressUpload()

        verify(sync).requestPush(true)
    }
}
