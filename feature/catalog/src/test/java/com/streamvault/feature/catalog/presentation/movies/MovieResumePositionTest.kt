package com.streamvault.feature.catalog.presentation.movies

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus
import org.junit.Test

class MovieResumePositionTest {
    private val movie = Movie(id = 1L, name = "Movie", providerId = 1L)

    private fun history(status: PlaybackWatchedStatus) = PlaybackHistory(
        contentId = 1L, contentType = ContentType.MOVIE, providerId = 1L, title = "Movie", streamUrl = "",
        resumePositionMs = 600_000L, totalDurationMs = 0L, watchedStatus = status
    )

    @Test
    fun `a watched movie of unknown duration offers no resume`() {
        assertThat(movieResumePositionMs(movie, history(PlaybackWatchedStatus.COMPLETED_AUTO), 0L)).isEqualTo(0L)
        assertThat(movieResumePositionMs(movie, history(PlaybackWatchedStatus.IN_PROGRESS), 0L)).isEqualTo(600_000L)
    }
}
