package com.streamvault.feature.playback.player

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.PlaybackQualityPreferenceScopeType

/**
 * Where the limit of the playing item is saved. Live limits belong to the playing version; [sharedLiveScope]
 * is where a limit for all versions of the channel was saved earlier, and applies until the version has its own.
 */
internal data class ContentQualityScope(
    val scope: PlaybackQualityPreferenceScope,
    val sharedLiveScope: PlaybackQualityPreferenceScope? = null
)

internal fun buildContentQualityScope(
    providerId: Long,
    contentType: ContentType,
    remoteContentId: String?,
    remoteSeriesId: String?,
    liveLogicalGroupId: String? = null,
    liveRemoteStreamId: Long? = null
): ContentQualityScope? {
    if (providerId <= 0L) return null
    fun single(type: PlaybackQualityPreferenceScopeType, key: String?) =
        PlaybackQualityPreferenceScope(providerId, type, key?.trim().orEmpty())
            .takeIf { it.isValid() }
            ?.let { ContentQualityScope(it) }
    return when (contentType) {
        ContentType.LIVE -> {
            val group = PlaybackQualityPreferenceScope.liveChannelGroup(providerId, liveLogicalGroupId)
            val version = PlaybackQualityPreferenceScope.liveChannel(providerId, liveRemoteStreamId ?: 0L)
            (version ?: group)?.let { ContentQualityScope(it, group.takeIf { version != null }) }
        }
        ContentType.MOVIE -> single(PlaybackQualityPreferenceScopeType.MOVIE, remoteContentId)
        ContentType.SERIES_EPISODE -> single(PlaybackQualityPreferenceScopeType.SERIES, remoteSeriesId)
        else -> null
    }
}
