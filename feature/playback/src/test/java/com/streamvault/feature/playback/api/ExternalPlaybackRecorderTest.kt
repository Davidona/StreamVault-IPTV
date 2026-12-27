package com.streamvault.feature.playback.api

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.stremio.StremioPlaybackHistory
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.repository.StremioPlaybackHistoryRepository
import com.streamvault.domain.sync.progress.WatchProgressSync
import com.streamvault.domain.usecase.MarkAsWatched
import com.streamvault.feature.playback.player.PlayerHistoryCoordinator
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class ExternalPlaybackRecorderTest {

    private val repository: PlaybackHistoryRepository = mock()
    private val stremio: StremioPlaybackHistoryRepository = mock()
    private val surfaces: PlaybackSurfaceRefreshPort = mock()
    private val sync: WatchProgressSync = mock()
    private val recorder = ExternalPlaybackRecorder(
        PlayerHistoryCoordinator(repository, stremio, surfaces, MarkAsWatched(repository), sync)
    )

    private val movie = ExternalPlaybackSubject(contentId = 1L, contentType = ContentType.MOVIE, providerId = 2L)
    private val episode = ExternalPlaybackSubject(
        contentId = 5L, contentType = ContentType.SERIES_EPISODE, providerId = 2L,
        seriesId = 9L, seasonNumber = 1, episodeNumber = 3
    )

    private fun stored(subject: ExternalPlaybackSubject) = PlaybackHistory(
        contentId = subject.contentId,
        contentType = subject.contentType,
        providerId = subject.providerId,
        seriesId = subject.seriesId,
        seasonNumber = subject.seasonNumber,
        episodeNumber = subject.episodeNumber,
        title = "Title",
        streamUrl = "xtream://2/movie/1",
        resumePositionMs = 2_400_000L,
        totalDurationMs = 5_400_000L
    )

    private suspend fun givenStored(history: PlaybackHistory?) {
        whenever(repository.isIncognitoModeEnabled()).thenReturn(false)
        whenever(repository.getPlaybackHistory(any(), any(), any(), anyOrNull(), anyOrNull(), anyOrNull()))
            .thenReturn(history)
        whenever(repository.updateResumePosition(any())).thenReturn(Result.success(Unit))
        whenever(repository.markAsWatched(any())).thenReturn(Result.success(Unit))
        whenever(repository.flushPendingProgress()).thenReturn(Result.success(Unit))
    }

    private suspend fun savedPosition(): PlaybackHistory {
        val saved = argumentCaptor<PlaybackHistory>()
        verify(repository).updateResumePosition(saved.capture())
        return saved.firstValue
    }

    @Test
    fun `a movie position is saved like the player saves it`() = runTest {
        givenStored(stored(movie))

        recorder.save(movie, ExternalPlaybackReport(positionMs = 3_000_000L, durationMs = 5_400_000L))

        val saved = savedPosition()
        assertThat(saved.resumePositionMs).isEqualTo(3_000_000L)
        assertThat(saved.streamUrl).isEqualTo("xtream://2/movie/1")
        verify(surfaces).updateWatchNextProgress(saved)
        verify(repository).flushPendingProgress()
        verify(sync).requestPush(immediate = true)
    }

    @Test
    fun `an episode that played to the end is marked watched`() = runTest {
        givenStored(stored(episode))

        recorder.save(episode, ExternalPlaybackReport(null, null, completed = true))

        val saved = argumentCaptor<PlaybackHistory>()
        verify(repository).markAsWatched(saved.capture())
        assertThat(saved.firstValue.resumePositionMs).isEqualTo(5_400_000L)
        assertThat(saved.firstValue.episodeNumber).isEqualTo(3)
        verify(surfaces).refreshWatchNext()
    }

    @Test
    fun `a stremio title is saved under its own key`() = runTest {
        val subject = movie.copy(contentId = -1L, providerId = -1L, stremioContentKey = "key")
        whenever(stremio.get("key")).thenReturn(
            StremioPlaybackHistory(
                contentKey = "key", mediaType = "movie", exactVideoId = "tt1", title = "Title",
                resumePositionMs = 60_000L, totalDurationMs = 0L, catalogOriginKey = "origin"
            )
        )
        whenever(stremio.save(any())).thenReturn(Result.success(Unit))
        whenever(repository.isIncognitoModeEnabled()).thenReturn(false)

        recorder.save(subject, ExternalPlaybackReport(positionMs = 100_000L, durationMs = 600_000L))

        val saved = argumentCaptor<StremioPlaybackHistory>()
        verify(stremio).save(saved.capture())
        assertThat(saved.firstValue.resumePositionMs).isEqualTo(100_000L)
        assertThat(saved.firstValue.totalDurationMs).isEqualTo(600_000L)
        assertThat(saved.firstValue.watched).isFalse()
    }

    @Test
    fun `nothing is saved in private mode`() = runTest {
        givenStored(stored(movie))
        whenever(repository.isIncognitoModeEnabled()).thenReturn(true)

        recorder.save(movie, ExternalPlaybackReport(3_000_000L, 5_400_000L))
        recorder.save(movie.copy(stremioContentKey = "key"), ExternalPlaybackReport(3_000_000L, 5_400_000L))

        verify(repository, never()).updateResumePosition(any())
        verify(stremio, never()).save(any())
    }

    @Test
    fun `an entry removed meanwhile does not come back`() = runTest {
        givenStored(null)

        recorder.save(movie, ExternalPlaybackReport(3_000_000L, 5_400_000L))

        verify(repository, never()).updateResumePosition(any())
    }

    @Test
    fun `nonsense positions are ignored`() {
        fun progress(position: Long?, duration: Long?) =
            externalProgress(ExternalPlaybackReport(position, duration), storedDurationMs = 0L)

        assertThat(progress(0L, 600_000L)).isNull()
        assertThat(progress(null, 600_000L)).isNull()
        assertThat(progress(-1L, 600_000L)).isNull()
        assertThat(progress(700_000L, 600_000L)).isNull()
        assertThat(progress(10_000L, null)).isNull()
        // The stored length stands in for a player that reports none.
        assertThat(externalProgress(ExternalPlaybackReport(10_000L, null), 600_000L)?.durationMs)
            .isEqualTo(600_000L)
    }

    @Test
    fun `the player continues where the other app stopped`() {
        assertThat(externalReturnPosition(ExternalPlaybackReport(100_000L, 600_000L))).isEqualTo(100_000L)
        assertThat(externalReturnPosition(ExternalPlaybackReport(590_000L, 600_000L))).isEqualTo(0L)
        assertThat(externalReturnPosition(ExternalPlaybackReport(null, null, completed = true))).isEqualTo(0L)
        assertThat(externalReturnPosition(ExternalPlaybackReport(0L, 600_000L))).isNull()
    }
}
