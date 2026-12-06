package com.streamvault.feature.playback.player

import com.streamvault.domain.model.Channel

internal fun resolveLiveChannelIndex(
    channelList: List<Channel>,
    currentChannelIndex: Int,
    currentContentId: Long,
    currentStreamUrl: String
): Int {
    if (channelList.isEmpty()) return -1

    val currentIndexMatchesChannel = currentChannelIndex in channelList.indices && run {
        val currentChannel = channelList[currentChannelIndex]
        currentChannel.id == currentContentId || currentChannel.streamUrl == currentStreamUrl
    }
    if (currentIndexMatchesChannel) {
        return currentChannelIndex
    }

    val indexByContentId = when {
        currentContentId > 0 -> channelList.indexOfFirst { it.id == currentContentId }
        else -> -1
    }
    if (indexByContentId != -1) {
        return indexByContentId
    }

    return channelList.indexOfFirst { it.streamUrl == currentStreamUrl }
}

internal fun computeWrappedChannelIndex(
    resolvedIndex: Int,
    channelCount: Int,
    offset: Int
): Int {
    if (resolvedIndex == -1 || channelCount <= 0) return -1
    return ((resolvedIndex + offset) % channelCount + channelCount) % channelCount
}

/**
 * Virtual "current" index used to step when the playing channel left the zapping list. [anchorIndex]
 * is the last valid position; the channel that slid into it is the next one, so stepping forward
 * lands on [anchorIndex] and stepping back on the one before it. Returns -1 without an anchor.
 */
internal fun computeAnchoredCurrentIndex(
    anchorIndex: Int,
    channelCount: Int,
    direction: Int
): Int {
    if (anchorIndex < 0 || channelCount <= 0) return -1
    val anchor = anchorIndex.coerceAtMost(channelCount)
    return if (direction >= 0) {
        ((anchor - 1) % channelCount + channelCount) % channelCount
    } else {
        anchor % channelCount
    }
}
