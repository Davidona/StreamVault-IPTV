package com.streamvault.domain.playback

import com.streamvault.domain.model.Channel

/** Whether any quality variant of this channel is in [ids]; saved items keep the variant that was shown then. */
fun Channel.hasAnyRawId(ids: Set<Long>): Boolean =
    id in ids || variants.any { it.rawChannelId in ids }

fun List<Channel>.associateByAnyRawId(): Map<Long, Channel> = buildMap {
    this@associateByAnyRawId.forEach { channel ->
        channel.allVariantRawIds().forEach { rawId ->
            putIfAbsent(rawId, channel)
        }
    }
}

fun List<Channel>.orderedByRequestedRawIds(
    requestedIds: List<Long>,
    requiredProviderId: Long? = null
): List<Channel> {
    val filtered = requiredProviderId?.let { providerId ->
        filter { it.providerId == providerId }
    } ?: this
    val byRawId = filtered.associateByAnyRawId()
    val orderedChannels = requestedIds.mapNotNull { rawId ->
        byRawId[rawId]
    }
    val shouldCollapseGroupedDuplicates = orderedChannels.any { channel ->
        channel.allVariantRawIds().size > 1
    }
    if (!shouldCollapseGroupedDuplicates) {
        return orderedChannels
    }

    val seenKeys = linkedSetOf<String>()
    return orderedChannels.filter { channel ->
        seenKeys.add(channel.logicalGroupId.ifBlank { channel.id.toString() })
    }
}
