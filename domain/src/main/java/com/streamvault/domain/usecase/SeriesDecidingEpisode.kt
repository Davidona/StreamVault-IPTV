package com.streamvault.domain.usecase

import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackWatchedStatus

/** True when a person marked the title as watched, so its time says nothing about what was played last. */
fun PlaybackHistory.isMarkedByHand(): Boolean = watchedStatus == PlaybackWatchedStatus.COMPLETED_MANUAL

/**
 * The row that decides what a series offers, out of the history rows of that one series.
 *
 * It is the episode played last (#411). Marking episodes by hand does not count as playing them: marking season 1
 * while season 3 is half watched must not take season 3's place. Only when the episode played last is unfinished
 * and a later episode was marked after it, that mark decides, so the unfinished one does not come back.
 */
fun List<PlaybackHistory>.decidingSeriesRow(): PlaybackHistory? {
    val newestFirst = sortedWith(
        compareByDescending<PlaybackHistory> { it.lastWatchedAt }.thenByDescending { it.contentId }
    )
    val played = newestFirst.firstOrNull { !it.isMarkedByHand() } ?: return newestFirst.firstOrNull()
    if (played.isPlaybackFinished()) return played
    return newestFirst.firstOrNull {
        it.isMarkedByHand() && it.lastWatchedAt > played.lastWatchedAt && it.isFurtherOnThan(played)
    } ?: played
}

/**
 * A special (season 0) is never further on than a regular episode, nor the other way round. Without numbers the
 * newer row counts as the later one.
 */
private fun PlaybackHistory.isFurtherOnThan(other: PlaybackHistory): Boolean {
    val season = seasonNumber ?: return true
    val episode = episodeNumber ?: return true
    val otherSeason = other.seasonNumber ?: return true
    val otherEpisode = other.episodeNumber ?: return true
    if ((season <= 0) != (otherSeason <= 0)) return false
    return if (season == otherSeason) episode > otherEpisode else season > otherSeason
}
