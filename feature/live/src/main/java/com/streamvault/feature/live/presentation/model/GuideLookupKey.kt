package com.streamvault.feature.live.presentation.model

import com.streamvault.domain.model.Channel

/**
 * The channel's key in one provider's guide data, as the repositories return it. Stream ids repeat
 * between providers, so maps that hold several providers use [guideRowKey] instead.
 */
fun Channel.guideLookupKey(): String? {
    return streamId.takeIf { it > 0L }?.toString()
        ?: epgChannelId?.trim()?.takeIf { it.isNotEmpty() }
}

/** The channel's key in guide maps that can merge several providers (guide rows, Live TV). */
fun Channel.guideRowKey(): String? = guideLookupKey()?.let { "$providerId:$it" }
