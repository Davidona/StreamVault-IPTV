package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.feature.playback.cast.CastRemoteProgress
import com.streamvault.feature.playback.cast.CastRemoteProgressTracker
import org.junit.Test

class PlayerCastProgressTest {

    private val movie = PlaybackHistory(
        contentId = 7L,
        contentType = ContentType.MOVIE,
        providerId = 1L,
        title = "Movie",
        streamUrl = "",
        totalDurationMs = 5_400_000L
    )

    @Test
    fun `a converted cast saves the receiver position although the phone's player was stopped`() {
        val tracker = CastRemoteProgressTracker()
        tracker.onMediaLoaded(isLive = false, item = movie)
        tracker.onProgress(4_200_000L)
        // The receiver closed the media.
        tracker.onProgress(0L)

        val saved = castProgressToSave(tracker.consume(), currentItemDurationMs = 0L, nowMs = 99L)

        assertThat(saved).isEqualTo(movie.copy(resumePositionMs = 4_200_000L, lastWatchedAt = 99L))
    }

    @Test
    fun `an unknown duration is taken from the player only for the same item`() {
        val progress = CastRemoteProgress(60_000L, movie.copy(totalDurationMs = 0L))

        assertThat(castProgressToSave(progress, currentItemDurationMs = 90_000L, nowMs = 1L)?.totalDurationMs)
            .isEqualTo(90_000L)
        assertThat(castProgressToSave(progress, currentItemDurationMs = null, nowMs = 1L)).isNull()
    }

    @Test
    fun `the receiver supplies the duration of an item the phone never loaded`() {
        val tracker = CastRemoteProgressTracker()
        tracker.onMediaLoaded(isLive = false, item = movie.copy(totalDurationMs = 0L))
        tracker.onProgress(60_000L, durationMs = 90_000L)

        assertThat(castProgressToSave(tracker.consume(), null, nowMs = 1L)?.totalDurationMs).isEqualTo(90_000L)
    }

    @Test
    fun `nothing is saved for live, position 0 or an unknown item`() {
        val live = movie.copy(contentType = ContentType.LIVE)

        assertThat(castProgressToSave(CastRemoteProgress(60_000L, live), null, 1L)).isNull()
        assertThat(castProgressToSave(CastRemoteProgress(0L, movie), null, 1L)).isNull()
        assertThat(castProgressToSave(CastRemoteProgress(60_000L, null), 90_000L, 1L)).isNull()
        assertThat(castProgressToSave(null, 90_000L, 1L)).isNull()
    }
}
