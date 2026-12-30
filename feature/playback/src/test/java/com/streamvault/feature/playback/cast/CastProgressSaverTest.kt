package com.streamvault.feature.playback.cast

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.feature.playback.api.PlaybackSurfaceRefreshPort
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class CastProgressSaverTest {

    private val movie = PlaybackHistory(
        contentId = 7L,
        contentType = ContentType.MOVIE,
        providerId = 1L,
        title = "Movie",
        streamUrl = "",
        totalDurationMs = 5_400_000L
    )

    @Test
    fun `the same position is written once`() = runBlocking<Unit> {
        val repository = mock<PlaybackHistoryRepository>()
        val surfaces = mock<PlaybackSurfaceRefreshPort>()
        whenever(repository.updateResumePosition(any())).thenReturn(Result.success(Unit))
        whenever(repository.flushPendingProgress()).thenReturn(Result.success(Unit))
        val saver = CastProgressSaver(repository, surfaces)
        val first = movie.copy(resumePositionMs = 60_000L, lastWatchedAt = 1L)

        saver.save(first)
        saver.save(first.copy(lastWatchedAt = 2L))

        verify(repository).updateResumePosition(first)
        verify(surfaces).updateWatchNextProgress(first)

        saver.save(first.copy(resumePositionMs = 90_000L))

        verify(repository, times(2)).updateResumePosition(any())
    }

    @Test
    fun `a converted cast saves the receiver position although the phone's player was stopped`() {
        val tracker = CastRemoteProgressTracker()
        tracker.onMediaLoaded(isLive = false, item = movie)
        tracker.onProgress(4_200_000L)
        // The receiver closed the media.
        tracker.onProgress(0L)

        val saved = castProgressToSave(tracker.consume(), nowMs = 99L)

        assertThat(saved).isEqualTo(movie.copy(resumePositionMs = 4_200_000L, lastWatchedAt = 99L))
    }

    @Test
    fun `the receiver supplies the duration of an item the phone never loaded`() {
        val tracker = CastRemoteProgressTracker()
        tracker.onMediaLoaded(isLive = false, item = movie.copy(totalDurationMs = 0L))
        tracker.onProgress(60_000L, durationMs = 90_000L)

        assertThat(castProgressToSave(tracker.consume(), nowMs = 1L)?.totalDurationMs).isEqualTo(90_000L)
    }

    @Test
    fun `nothing is saved for live, position 0, an unknown duration or an unknown item`() {
        val live = movie.copy(contentType = ContentType.LIVE)

        assertThat(castProgressToSave(CastRemoteProgress(60_000L, live), 1L)).isNull()
        assertThat(castProgressToSave(CastRemoteProgress(0L, movie), 1L)).isNull()
        assertThat(castProgressToSave(CastRemoteProgress(60_000L, movie.copy(totalDurationMs = 0L)), 1L)).isNull()
        assertThat(castProgressToSave(CastRemoteProgress(60_000L, null), 1L)).isNull()
        assertThat(castProgressToSave(null, 1L)).isNull()
    }
}
