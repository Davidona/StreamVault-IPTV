package com.streamvault.feature.playback.player

import android.os.Bundle
import com.streamvault.core.navigation.PlaybackStartMode
import com.streamvault.domain.model.ContentType
import java.security.MessageDigest

/** SavedStateHandle key of the player's process-death snapshot. */
internal const val PLAYER_PROCESS_RESTORE_KEY = "player.process_restore"

/**
 * The minimum needed to put the same item back on screen after Android killed the process while
 * the player was in the back stack: the item that was playing (a zapped channel, an auto-advanced
 * episode), its context, and the VOD position. It is tied to the route by [routeDigest], so a
 * different route never restores it. Stremio items and catch-up are not captured (their request
 * headers and archive windows are not saved); those fall back to the route's own item.
 */
internal data class PlayerProcessRestoreSnapshot(
    val routeDigest: String,
    val streamUrl: String,
    val epgChannelId: String?,
    val internalChannelId: Long,
    val categoryId: Long,
    val providerId: Long,
    val isVirtual: Boolean,
    val combinedProfileId: Long?,
    val combinedSourceFilterProviderId: Long?,
    val contentType: String,
    val title: String,
    val artworkUrl: String?,
    val seriesId: Long?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val episodeId: Long?,
    val remoteContentId: String?,
    val remoteSeriesId: String?,
    val positionMs: Long
) {
    val isLive: Boolean get() = contentType.equals(ContentType.LIVE.name, ignoreCase = true)

    /** VOD restarts at the saved position; live just tunes the saved channel. */
    val startMode: PlaybackStartMode get() = if (isLive) PlaybackStartMode.PROMPT else PlaybackStartMode.RESUME

    val restorePositionMs: Long? get() = positionMs.takeIf { !isLive && it > 0L }

    fun toBundle(): Bundle = Bundle().apply {
        putInt(KEY_VERSION, VERSION)
        putString(KEY_ROUTE, routeDigest)
        putString(KEY_STREAM_URL, streamUrl)
        putString(KEY_EPG_CHANNEL_ID, epgChannelId)
        putLong(KEY_INTERNAL_ID, internalChannelId)
        putLong(KEY_CATEGORY_ID, categoryId)
        putLong(KEY_PROVIDER_ID, providerId)
        putBoolean(KEY_IS_VIRTUAL, isVirtual)
        combinedProfileId?.let { putLong(KEY_COMBINED_PROFILE_ID, it) }
        combinedSourceFilterProviderId?.let { putLong(KEY_COMBINED_FILTER_PROVIDER_ID, it) }
        putString(KEY_CONTENT_TYPE, contentType)
        putString(KEY_TITLE, title)
        putString(KEY_ARTWORK_URL, artworkUrl)
        seriesId?.let { putLong(KEY_SERIES_ID, it) }
        seasonNumber?.let { putInt(KEY_SEASON, it) }
        episodeNumber?.let { putInt(KEY_EPISODE, it) }
        episodeId?.let { putLong(KEY_EPISODE_ID, it) }
        putString(KEY_REMOTE_CONTENT_ID, remoteContentId)
        putString(KEY_REMOTE_SERIES_ID, remoteSeriesId)
        putLong(KEY_POSITION, positionMs)
    }

    companion object {
        private const val VERSION = 1
        private const val KEY_VERSION = "v"
        private const val KEY_ROUTE = "route"
        private const val KEY_STREAM_URL = "streamUrl"
        private const val KEY_EPG_CHANNEL_ID = "epgChannelId"
        private const val KEY_INTERNAL_ID = "internalId"
        private const val KEY_CATEGORY_ID = "categoryId"
        private const val KEY_PROVIDER_ID = "providerId"
        private const val KEY_IS_VIRTUAL = "isVirtual"
        private const val KEY_COMBINED_PROFILE_ID = "combinedProfileId"
        private const val KEY_COMBINED_FILTER_PROVIDER_ID = "combinedFilterProviderId"
        private const val KEY_CONTENT_TYPE = "contentType"
        private const val KEY_TITLE = "title"
        private const val KEY_ARTWORK_URL = "artworkUrl"
        private const val KEY_SERIES_ID = "seriesId"
        private const val KEY_SEASON = "season"
        private const val KEY_EPISODE = "episode"
        private const val KEY_EPISODE_ID = "episodeId"
        private const val KEY_REMOTE_CONTENT_ID = "remoteContentId"
        private const val KEY_REMOTE_SERIES_ID = "remoteSeriesId"
        private const val KEY_POSITION = "positionMs"

        fun fromBundle(bundle: Bundle?): PlayerProcessRestoreSnapshot? {
            if (bundle == null || bundle.getInt(KEY_VERSION, 0) != VERSION) return null
            val route = bundle.getString(KEY_ROUTE)?.takeIf { it.isNotBlank() } ?: return null
            val streamUrl = bundle.getString(KEY_STREAM_URL)?.takeIf { it.isNotBlank() } ?: return null
            val contentType = bundle.getString(KEY_CONTENT_TYPE)?.takeIf { it.isNotBlank() } ?: return null
            fun optLong(key: String) = if (bundle.containsKey(key)) bundle.getLong(key) else null
            fun optInt(key: String) = if (bundle.containsKey(key)) bundle.getInt(key) else null
            return PlayerProcessRestoreSnapshot(
                routeDigest = route,
                streamUrl = streamUrl,
                epgChannelId = bundle.getString(KEY_EPG_CHANNEL_ID),
                internalChannelId = bundle.getLong(KEY_INTERNAL_ID, -1L),
                categoryId = bundle.getLong(KEY_CATEGORY_ID, -1L),
                providerId = bundle.getLong(KEY_PROVIDER_ID, -1L),
                isVirtual = bundle.getBoolean(KEY_IS_VIRTUAL, false),
                combinedProfileId = optLong(KEY_COMBINED_PROFILE_ID),
                combinedSourceFilterProviderId = optLong(KEY_COMBINED_FILTER_PROVIDER_ID),
                contentType = contentType,
                title = bundle.getString(KEY_TITLE).orEmpty(),
                artworkUrl = bundle.getString(KEY_ARTWORK_URL),
                seriesId = optLong(KEY_SERIES_ID),
                seasonNumber = optInt(KEY_SEASON),
                episodeNumber = optInt(KEY_EPISODE),
                episodeId = optLong(KEY_EPISODE_ID),
                remoteContentId = bundle.getString(KEY_REMOTE_CONTENT_ID),
                remoteSeriesId = bundle.getString(KEY_REMOTE_SERIES_ID),
                positionMs = bundle.getLong(KEY_POSITION, 0L).coerceAtLeast(0L)
            )
        }
    }
}

/**
 * Stable identity of a player route across process death (the route itself is restored by
 * navigation). Hashed so request headers inside the route key are never written to saved state.
 */
internal fun playerRouteDigest(routeKey: Any): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(routeKey.toString().toByteArray(Charsets.UTF_8))
    return digest.joinToString(separator = "") { byte -> "%02x".format(byte) }
}

/** The snapshot to restore for [routeKey], or null when it belongs to another route. */
internal fun PlayerProcessRestoreSnapshot?.matchingRoute(routeKey: Any): PlayerProcessRestoreSnapshot? =
    this?.takeIf { it.routeDigest == playerRouteDigest(routeKey) }

/** Captures what is on screen now; null when nothing restorable is playing. */
internal fun PlayerViewModel.buildProcessRestoreSnapshot(): PlayerProcessRestoreSnapshot? {
    val routeDigest = preparedRouteDigest ?: return null
    if (currentStreamUrl.isBlank()) return null
    if (currentStremioPlaybackReference != null || isCatchUpPlayback.value) return null
    // The route re-prepares itself, headers included; the snapshot never stores request headers.
    if (isSingleStreamFlow.value) return null
    val live = currentContentType == ContentType.LIVE
    val channel = currentChannelFlow.value.takeIf { live }
    return PlayerProcessRestoreSnapshot(
        routeDigest = routeDigest,
        streamUrl = channel?.streamUrl?.takeIf { it.isNotBlank() } ?: currentStreamUrl,
        epgChannelId = channel?.epgChannelId,
        internalChannelId = channel?.id ?: currentContentId,
        categoryId = currentCategoryId,
        providerId = currentProviderId,
        isVirtual = isVirtualCategory,
        combinedProfileId = currentCombinedProfileId,
        combinedSourceFilterProviderId = currentCombinedSourceFilterProviderId,
        contentType = currentContentType.name,
        title = currentTitle,
        artworkUrl = currentArtworkUrl,
        seriesId = currentSeriesId,
        seasonNumber = currentSeasonNumber,
        episodeNumber = currentEpisodeNumber,
        episodeId = currentStableEpisodeId,
        remoteContentId = currentRemoteContentId,
        remoteSeriesId = currentRemoteSeriesId,
        // 0 restores from watch history, which is right while the resume choice is open.
        positionMs = if (live || isResumeChoiceOpen) 0L else playerEngine.currentPosition.value.coerceAtLeast(0L)
    )
}

/** Prepares the snapshot's item in place of the route's original one. */
internal fun PlayerViewModel.restoreAfterProcessDeath(snapshot: PlayerProcessRestoreSnapshot) {
    pendingProcessRestorePosition = snapshot.restorePositionMs?.let { snapshot.internalChannelId to it }
    prepare(
        streamUrl = snapshot.streamUrl,
        epgChannelId = snapshot.epgChannelId,
        internalChannelId = snapshot.internalChannelId,
        categoryId = snapshot.categoryId,
        providerId = snapshot.providerId,
        isVirtual = snapshot.isVirtual,
        combinedProfileId = snapshot.combinedProfileId,
        combinedSourceFilterProviderId = snapshot.combinedSourceFilterProviderId,
        contentType = snapshot.contentType,
        title = snapshot.title,
        artworkUrl = snapshot.artworkUrl,
        seriesId = snapshot.seriesId,
        seasonNumber = snapshot.seasonNumber,
        episodeNumber = snapshot.episodeNumber,
        episodeId = snapshot.episodeId,
        remoteContentId = snapshot.remoteContentId,
        remoteSeriesId = snapshot.remoteSeriesId,
        startMode = snapshot.startMode
    )
}

/** The saved position for [contentId], consumed once; another item never inherits it. */
internal fun PlayerViewModel.consumeProcessRestorePosition(contentId: Long): Long? {
    val pending = pendingProcessRestorePosition ?: return null
    pendingProcessRestorePosition = null
    return pending.second.takeIf { pending.first == contentId }
}
