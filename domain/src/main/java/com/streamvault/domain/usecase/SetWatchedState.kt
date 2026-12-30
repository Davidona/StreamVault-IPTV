package com.streamvault.domain.usecase

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.Series
import com.streamvault.domain.model.titleOrCode
import com.streamvault.domain.repository.PlaybackHistoryRepository
import com.streamvault.domain.trakt.HandMarkListener
import javax.inject.Inject

/**
 * Marks movies and episodes as watched or unwatched by hand.
 *
 * Unwatched deletes the history row, with the resume position. The removal is recorded, so neither another device
 * nor Trakt brings the title back.
 */
class SetWatchedState @Inject constructor(
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val listener: HandMarkListener = HandMarkListener.None
) {
    suspend fun markMovieWatched(movie: Movie): Result<Unit> =
        setWatched(listOf(movie.toHistoryRow()), watched = true)

    /**
     * [versionIds] are the movie's own id and those of the versions grouped with it. A movie without a row of its
     * own shows the history of any copy of the same title, so the finished rows of those copies go too.
     */
    suspend fun markMovieUnwatched(movie: Movie, versionIds: List<Long>): Result<Unit> {
        val row = movie.toHistoryRow()
        val removed = setWatched(
            (listOf(movie.id) + versionIds).distinct().map { row.copy(contentId = it) }, watched = false
        )
        if (removed is Result.Error) return removed
        repeat(MAX_COPIES) {
            val copy = playbackHistoryRepository.getPlaybackHistory(movie.id, ContentType.MOVIE, movie.providerId)
                ?.takeIf { it.isPlaybackFinished() } ?: return Result.success(Unit)
            val result = setWatched(listOf(copy), watched = false)
            if (result is Result.Error) return result
        }
        return Result.success(Unit)
    }

    /** Episodes that are finished already keep their row, so they still say when they were really watched. */
    suspend fun markEpisodesWatched(series: Series, episodes: List<Episode>): Result<Unit> =
        setWatched(episodes.map { it.toHistoryRow(series) }, watched = true)

    /** [episodes] include every version of an episode: one finished version makes the episode watched. */
    suspend fun markEpisodesUnwatched(series: Series, episodes: List<Episode>): Result<Unit> {
        if (episodes.isEmpty()) return Result.success(Unit)
        val rows = episodes.map { it.toHistoryRow(series) }
        val ids = rows.mapTo(HashSet()) { it.contentId }
        val slots = rows.mapTo(HashSet()) { it.slot() }
        // An episode without a row of its own shows the last one for its season and number.
        val sameSlot = playbackHistoryRepository
            .getEpisodeHistoryForSeries(series.providerId, rows.mapNotNull { it.seriesId }.distinct())
            .filter { it.contentId !in ids && it.seasonNumber != null && it.episodeNumber != null && it.slot() in slots }
        return setWatched(rows + sameSlot, watched = false)
    }

    private suspend fun setWatched(rows: List<PlaybackHistory>, watched: Boolean): Result<Unit> =
        playbackHistoryRepository.setWatched(rows, watched).also {
            if (it is Result.Success) listener.onMarked(rows, watched)
        }

    private fun PlaybackHistory.slot() = Triple(seriesId, seasonNumber, episodeNumber)

    private fun Movie.toHistoryRow() = PlaybackHistory(
        contentId = id,
        contentType = ContentType.MOVIE,
        providerId = providerId,
        title = name,
        posterUrl = posterUrl,
        streamUrl = streamUrl,
        totalDurationMs = durationSeconds * 1000L
    )

    private fun Episode.toHistoryRow(series: Series) = PlaybackHistory(
        contentId = id,
        contentType = ContentType.SERIES_EPISODE,
        providerId = series.providerId,
        title = "${series.name} - ${titleOrCode()}",
        posterUrl = coverUrl ?: series.posterUrl,
        streamUrl = streamUrl,
        totalDurationMs = durationSeconds * 1000L,
        seriesId = seriesId.takeIf { it > 0L } ?: series.id,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber
    )

    private companion object {
        const val MAX_COPIES = 50
    }
}
