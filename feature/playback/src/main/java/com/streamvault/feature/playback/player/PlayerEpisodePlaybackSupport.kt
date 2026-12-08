package com.streamvault.feature.playback.player

import android.content.Context
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.Series
import com.streamvault.feature.playback.R

internal fun resolveEpisode(
    series: Series,
    episodeId: Long,
    seasonNumber: Int?,
    episodeNumber: Int?
): Episode? {
    val episodes = series.seasons
        .sanitizedForPlayer()
        .sortedBy { it.seasonNumber }
        .flatMap { season -> season.episodes.sortedBy { it.episodeNumber } }
    episodes.firstOrNull { it.id == episodeId }?.let { return it }
    if (episodeId > 0L) {
        episodes.firstOrNull { it.playbackEpisodeIdentity() == episodeId }?.let { return it }
    }
    // Episode number 0 is a "unknown" placeholder (common for M3U series), never an identity.
    if (seasonNumber == null || episodeNumber == null || episodeNumber <= 0) return null
    return episodes.firstOrNull { it.seasonNumber == seasonNumber && it.episodeNumber == episodeNumber }
}

/**
 * Locates [episode] in [ordered]. Matches by id first, then playback identity, and only then by
 * (season, number) - and never by number when the episode number is non-positive, since those
 * are not unique.
 */
internal fun indexOfPlaybackEpisode(ordered: List<Episode>, episode: Episode): Int {
    ordered.indexOfFirst { it.id == episode.id }.takeIf { it >= 0 }?.let { return it }
    ordered.indexOfFirst { it.playbackEpisodeIdentity() == episode.playbackEpisodeIdentity() }
        .takeIf { it >= 0 }?.let { return it }
    if (episode.episodeNumber <= 0) return -1
    return ordered.indexOfFirst {
        it.seasonNumber == episode.seasonNumber && it.episodeNumber == episode.episodeNumber
    }
}

internal fun findNextEpisode(series: Series, episode: Episode): Episode? {
    val orderedEpisodes = orderedEpisodesForPlayer(series)
    val currentIndex = indexOfPlaybackEpisode(orderedEpisodes, episode)
    if (currentIndex < 0) return null
    return orderedEpisodes.getOrNull(currentIndex + 1)
}

internal fun findPreviousEpisode(series: Series, episode: Episode): Episode? {
    val orderedEpisodes = orderedEpisodesForPlayer(series)
    val currentIndex = indexOfPlaybackEpisode(orderedEpisodes, episode)
    if (currentIndex < 0) return null
    return orderedEpisodes.getOrNull(currentIndex - 1)
}

internal fun orderedEpisodesForPlayer(series: Series): List<Episode> = series.seasons
    .sanitizedForPlayer()
    .sortedBy { it.seasonNumber }
    .flatMap { season -> season.episodes.sortedBy { it.episodeNumber } }

internal fun Episode.playbackEpisodeIdentity(): Long =
    episodeId.takeIf { it > 0L } ?: id

internal fun Episode.matchesPlaybackEpisode(
    requestedEpisodeId: Long,
    requestedSeasonNumber: Int?,
    requestedEpisodeNumber: Int?
): Boolean {
    val identity = playbackEpisodeIdentity()
    return (requestedEpisodeId > 0L && identity == requestedEpisodeId) ||
        (requestedSeasonNumber != null &&
            requestedEpisodeNumber != null &&
            seasonNumber == requestedSeasonNumber &&
            episodeNumber == requestedEpisodeNumber)
}

internal fun buildEpisodePlaybackTitle(context: Context, episode: Episode): String =
    episode.title.takeIf { it.isNotBlank() }?.let {
        context.getString(R.string.player_episode_title_format, it, episode.seasonNumber, episode.episodeNumber)
    } ?: context.getString(R.string.player_episode_code_format, episode.seasonNumber, episode.episodeNumber)
