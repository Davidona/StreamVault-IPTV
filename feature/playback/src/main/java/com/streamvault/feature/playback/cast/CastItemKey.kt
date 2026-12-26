package com.streamvault.feature.playback.cast

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.PlaybackHistory

/**
 * Names one playable item, so a player can tell that what it opens is what the receiver already plays.
 * Null when nothing identifies it, which never counts as the same item.
 */
internal fun castItemKey(
    contentType: ContentType,
    contentId: Long,
    seriesId: Long? = null,
    seasonNumber: Int? = null,
    episodeNumber: Int? = null,
    stremioContentKey: String? = null,
    singleStreamUrl: String? = null,
    archiveStartMs: Long? = null
): String? = when {
    singleStreamUrl != null -> "url:$singleStreamUrl"
    stremioContentKey != null -> "stremio:$stremioContentKey"
    // An episode's row can be replaced by a refresh; its place in the series stays.
    contentType == ContentType.SERIES_EPISODE && seriesId != null && seriesId > 0L &&
        seasonNumber != null && episodeNumber != null -> "series:$seriesId:$seasonNumber:$episodeNumber"
    contentId <= 0L -> null
    contentType == ContentType.LIVE ->
        if (archiveStartMs != null) "archive:$contentId:$archiveStartMs" else "live:$contentId"
    contentType == ContentType.SERIES_EPISODE -> "episode:$contentId"
    else -> "movie:$contentId"
}

/** For a cast started outside the player, which only names the item it saves progress for. */
internal fun castItemKey(item: PlaybackHistory): String? = castItemKey(
    contentType = item.contentType,
    contentId = item.contentId,
    seriesId = item.seriesId,
    seasonNumber = item.seasonNumber,
    episodeNumber = item.episodeNumber
)
