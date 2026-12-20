package com.streamvault.feature.playback.player

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.settings.PlaybackQualityConstraintSource
import com.streamvault.domain.settings.VideoQualityIssue
import com.streamvault.feature.playback.R
import com.streamvault.player.PlaybackQualityNotice

/** Another version of the playing channel that is known to fit the limit. */
data class PlayerQualityVersion(val rawChannelId: Long, val height: Int)

private const val MIN_QUALITY_NOTICE_MS = 8_000L

internal fun versionWithinHeightLimit(channel: Channel?, maxHeight: Int?): PlayerQualityVersion? {
    if (channel == null || maxHeight == null) return null
    return channel.variants
        .filter { it.rawChannelId != channel.selectedVariantId && it.rawChannelId != channel.id }
        .mapNotNull { variant ->
            val height = variant.attributes.declaredHeight?.takeIf { it > 0 }
                ?: variant.observedQuality.lastObservedHeight.takeIf { it > 0 }
            height?.takeIf { it <= maxHeight }?.let { PlayerQualityVersion(variant.rawChannelId, it) }
        }
        .maxByOrNull { it.height }
}

/** What the notice may remove. A limit from Settings covers more than this stream, so it returns null. */
internal fun removableQualityLimitTarget(source: PlaybackQualityConstraintSource): PlayerQualityLimitTarget? =
    when (source) {
        PlaybackQualityConstraintSource.TEMPORARY_SELECTION -> PlayerQualityLimitTarget.PLAYBACK
        PlaybackQualityConstraintSource.CONTENT_PREFERENCE -> PlayerQualityLimitTarget.CONTENT
        PlaybackQualityConstraintSource.PROVIDER_DEFAULT -> PlayerQualityLimitTarget.PROVIDER
        else -> null
    }

internal fun qualityNoticeSourceLabel(source: PlaybackQualityConstraintSource, isLive: Boolean): Int =
    when (removableQualityLimitTarget(source)) {
        PlayerQualityLimitTarget.PLAYBACK -> R.string.player_quality_source_playback
        PlayerQualityLimitTarget.CONTENT ->
            if (isLive) R.string.player_quality_source_channel else R.string.player_quality_source_title
        PlayerQualityLimitTarget.PROVIDER -> R.string.player_quality_source_provider
        null -> R.string.player_quality_source_settings
    }

/** Says once per stream and limit while the player is open that it plays above the limit, which limit that is, and how to change it. */
internal fun PlayerViewModel.onPlaybackQualityNotice(notice: PlaybackQualityNotice?) {
    if (notice == null) {
        val shown = shownQualityNoticeMessage ?: return
        if (playerNotice.value?.message == shown) dismissPlayerNotice()
        return
    }
    val key = currentStreamUrl to notice
    if (key in shownQualityNoticeKeys) return
    val message = qualityNoticeMessage(notice) ?: return
    shownQualityNoticeKeys += key
    shownQualityNoticeMessage = message
    val version = versionWithinHeightLimit(currentChannelFlow.value, notice.limit.maxVideoHeight)
        ?.takeIf { currentContentType == ContentType.LIVE && !isCatchUpPlayback.value }
    showPlayerNotice(
        message = message,
        actions = buildList {
            if (version != null) add(PlayerNoticeAction.PLAY_QUALITY_VERSION)
            if (removableQualityLimitTarget(notice.source) != null) add(PlayerNoticeAction.REMOVE_QUALITY_LIMIT)
        },
        durationMs = maxOf(playerNoticeTimeoutMs, MIN_QUALITY_NOTICE_MS),
        qualityVersion = version
    )
}

private fun PlayerViewModel.qualityNoticeMessage(notice: PlaybackQualityNotice): String? {
    val source = appContext.getString(
        qualityNoticeSourceLabel(notice.source, isLive = currentContentType == ContentType.LIVE)
    )
    val text = when (notice.exceeded) {
        VideoQualityIssue.EXCEEDS_HEIGHT_LIMIT -> appContext.getString(
            R.string.player_quality_notice_height,
            notice.videoHeight ?: return null,
            notice.limit.maxVideoHeight ?: return null,
            source
        )
        VideoQualityIssue.EXCEEDS_BITRATE_LIMIT -> appContext.getString(
            R.string.player_quality_notice_bitrate,
            qualityMbps(notice.videoBitrateBps ?: return null),
            qualityMbps(notice.limit.maxVideoBitrateBps ?: return null),
            source
        )
    }
    return text + " " + appContext.getString(R.string.player_quality_notice_hint)
}
